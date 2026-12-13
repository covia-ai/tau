package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Blob;
import convex.core.data.Maps;
import covia.grid.AContent;
import covia.grid.Job;
import covia.venue.RequestContext;

/**
 * A relaunch from a jar other than the one this process runs waits for the
 * owner: the Inbox card names the jar and its SHA-256, nothing starts before
 * a yes, and what starts is exactly the bytes the card showed, even if the
 * file changes while the card waits.
 */
class RelaunchApprovalTest {

	private static final String OP_RELAUNCH = "v/ops/brightside/relaunch";
	private static final long TIMEOUT = 10;

	@TempDir
	Path home;

	@Test
	void aJarThatIsNotThisProgramWaitsForTheOwnersYes() throws Exception {
		AtomicInteger starts = new AtomicInteger();
		AtomicReference<Blob> given = new AtomicReference<>();
		TauAdapter.App app = new TauAdapter.App() {
			@Override
			public void shutdown() {
			}

			@Override
			public ProcessHandle relaunch(AContent jar) throws Exception {
				starts.incrementAndGet();
				given.set((jar != null) ? jar.getBlob().toFlatBlob() : null);
				return ProcessHandle.current();
			}
		};
		byte[] shown = { 'P', 'K', 3, 4, 1 };
		Path file = Files.write(Files.createDirectories(home.resolve("code/tau/target")).resolve("tau.jar"), shown);
		String sha = HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(shown));
		try (EmbeddedVenue venue = EmbeddedVenue.launch(SharedVenue.config(home), app)) {
			Job declined = asOdin(venue, Maps.of("jar", "file://code/tau/target/tau.jar"));
			Inbox.Request card = card(venue, sha);
			assertTrue(String.valueOf(card.description()).contains("file://code/tau/target/tau.jar"), "the card names the jar");
			assertFalse(declined.isComplete(), "nothing starts before the owner answers");
			Inbox.answer(venue.operator(), card.id(), new Inbox.Answer(Map.of("ok", false), Map.of(), List.of(), null));
			assertThrows(Exception.class, () -> declined.future().get(TIMEOUT, TimeUnit.SECONDS), "declined");
			assertEquals(0, starts.get(), "and nothing was started");

			Job approved = asOdin(venue, Maps.of("jar", "file://code/tau/target/tau.jar"));
			card = card(venue, sha);
			// Swapped while the card waits: the approval covers the bytes it showed.
			Files.write(file, new byte[] { 'P', 'K', 3, 4, 2 });
			Inbox.answer(venue.operator(), card.id(), new Inbox.Answer(Map.of("ok", true), Map.of(), List.of(), null));
			approved.future().get(TIMEOUT, TimeUnit.SECONDS);
			assertEquals(1, starts.get());
			assertEquals(Blob.wrap(shown), given.get(), "what starts is what the card showed");
		}
	}

	@Test
	void relaunchingThisProgramAsksNothing() throws Exception {
		AtomicReference<AContent> given = new AtomicReference<>(null);
		AtomicInteger starts = new AtomicInteger();
		TauAdapter.App app = new TauAdapter.App() {
			@Override
			public void shutdown() {
			}

			@Override
			public ProcessHandle relaunch(AContent jar) {
				starts.incrementAndGet();
				given.set(jar);
				return ProcessHandle.current();
			}
		};
		try (EmbeddedVenue venue = EmbeddedVenue.launch(SharedVenue.config(home), app)) {
			asOdin(venue, Maps.empty()).future().get(TIMEOUT, TimeUnit.SECONDS);
			assertEquals(1, starts.get(), "no jar named: this program again, with no card");
			assertNull(given.get());
		}
	}

	private static Job asOdin(EmbeddedVenue venue, AMap<AString, ACell> input) throws Exception {
		Odin.ensure(venue, AppConfig.ECHO_LLM_OPERATION);
		RequestContext odin = GodContexts.of(venue, Odin.AGENT_ID);
		return venue.engine().jobs().invokeOperation(OP_RELAUNCH, input, odin);
	}

	private static Inbox.Request card(EmbeddedVenue venue, String text) {
		long until = System.currentTimeMillis() + TIMEOUT * 1000;
		while (System.currentTimeMillis() < until) {
			for (Inbox.Request r : Inbox.parse(venue.inbox(venue.did()), venue.did())) {
				if (r.open() && String.valueOf(r.description()).contains(text)) return r;
			}
			Thread.onSpinWait();
		}
		throw new AssertionError("no open Inbox card showing " + text);
	}
}
