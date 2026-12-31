package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.grid.Venue;
import tau.chat.ChatSession;

/**
 * An install from before the rename ({@code src/test/resources/tau/v0-install},
 * see {@link CoviaMigrationIT}) opened by this build: what its agents hold
 * under the old names still works, and bringing one up to date moves it to
 * the new ones.
 */
class OlderInstallIT {

	@Test
	void agentsMadeBeforeTheRenameKeepWorkingAndCanBeBroughtUpToDate() throws Exception {
		try (StoreTestDirectory directory = new StoreTestDirectory()) {
			unzip(directory.path());
			try (V0Install.Launched launched = V0Install.launch(directory.path())) {
				EmbeddedVenue venue = launched.venue();
				String userDID = Identity.of(V0Install.OWNER).userDID(venue.did());
				Venue user = venue.clientAs(userDID);

				// A skill pinned or listed under the old directory is this build's, not the copy the old one left.
				for (String path : Stream.of(TauSkillsAdapter.SHIPPED, TauSkillsAdapter.NOW_COVIAS,
						List.copyOf(TauSkillsAdapter.NOW_COVIAS_CONVEX.keySet())).flatMap(List::stream).toList()) {
					ACell now = RT.getIn(venue.resolve(userDID, path), "content");
					assertNotNull(now, path);
					String old = OlderInstall.skillPath(path);
					assertEquals(now, RT.getIn(venue.resolve(userDID, old), "content"), old);
				}

				// Its agents hold the context load under its old name alone.
				ACell before = loads(venue, userDID);
				assertNotNull(RT.getIn(before, OlderInstall.CONTEXT_LOAD_KEY));
				assertNull(RT.getIn(before, ChatSession.CONTEXT_LOAD_KEY));

				AMap<AString, ACell> upgrade = Maps.of(Fields.AGENT_ID, V0Install.NOTES_AGENT);
				assertEquals(Strings.create("updated"), RT.getIn(run(user, upgrade), "outcome"));
				ACell after = loads(venue, userDID);
				assertEquals(RT.getIn(before, OlderInstall.CONTEXT_LOAD_KEY, "input"),
					RT.getIn(after, ChatSession.CONTEXT_LOAD_KEY, "input"), "told the same model and owner's name");
				assertNull(RT.getIn(after, OlderInstall.CONTEXT_LOAD_KEY), "and told once");
				assertEquals(Strings.create("unchanged"), RT.getIn(run(user, upgrade), "outcome"), "nothing left to do");

				ChatSession chat = new ChatSession(user, new AppConfig.Chat(V0Install.NOTES_AGENT, AppConfig.DEFAULT_OPERATION,
					AppConfig.ECHO_LLM_OPERATION, "Echo the user."), "Owner");
				String sid = chat.send("after the upgrade").sessionId();
				List<String> loaded = AgentContext.load(user, V0Install.NOTES_AGENT, sid).loads().stream().map(l -> l.ref()).toList();
				assertTrue(loaded.contains(ChatSession.CONTEXT_LOAD_KEY), "the context reaches the model: " + loaded);
				assertFalse(loaded.contains(OlderInstall.CONTEXT_LOAD_KEY.toString()), "without the old one beside it: " + loaded);
			}
		}
	}

	private static ACell loads(EmbeddedVenue venue, String userDID) {
		return RT.getIn(venue.agentRecord(userDID, V0Install.NOTES_AGENT), Fields.CONFIG, Fields.LOADS);
	}

	private static ACell run(Venue user, AMap<AString, ACell> input) throws Exception {
		return user.invoke("v/ops/tau/upgrade-agent", input).get(30, TimeUnit.SECONDS).future().get(30, TimeUnit.SECONDS);
	}

	private static void unzip(Path into) throws IOException {
		try (ZipInputStream zip = new ZipInputStream(OlderInstallIT.class.getResourceAsStream("/tau/v0-install/venue.etch.zip"))) {
			for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
				Files.copy(zip, into.resolve(entry.getName()));
			}
		}
	}
}
