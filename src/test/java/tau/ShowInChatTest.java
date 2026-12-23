package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import covia.grid.Principals;
import covia.venue.RequestContext;
import tau.model.AgentPermissions;
import tau.model.PrivateAgent;
import tau.ui.nav.Crumb;
import tau.ui.nav.NavPoint;
import tau.ui.nav.Place;
import tau.ui.nav.Seen;

/**
 * An agent's card, from its call to the chat's own record: made on the
 * standard permissions, in a chat, for the person the window is open for, and
 * for nobody else. Real agents in real chats, with a window standing in.
 */
class ShowInChatTest {

	private static final String SHOW = "v/ops/tau/show";
	private static final ACell THEME = Maps.of("place", "settings/theme", "reason", "The colours are here.");

	@TempDir
	static Path home;
	private static EmbeddedVenue venue;
	private static AString owner;
	private static final SteppingModel model = new SteppingModel();
	private static volatile WindowOperation.View view;

	@BeforeAll
	static void boot() throws Exception {
		venue = EmbeddedVenue.launch(SharedVenue.config(home), new TauAdapter.App() {
			@Override public void shutdown() { }
			@Override public CompletableFuture<WindowOperation.View> window() { return CompletableFuture.completedFuture(view); }
		});
		venue.engine().registerAdapter(model);
		owner = user("owner");
		view = open(owner);
		agent(owner, "tau", AgentPermissions.ASSISTANT);
	}

	@AfterAll
	static void stop() {
		if (venue != null) venue.close();
	}

	@Test
	void aCardIsReadFromTheChatsOwnRecord() throws Exception {
		say(owner, "tau", model.step("theme", "tau_show", THEME));
		assertEquals(List.of(Offer.of(THEME)), offers(owner, "tau"), model.result("theme"));
	}

	@Test
	void aPlaceThatIsNotThereIsAnsweredWithNoCard() throws Exception {
		agent(owner, "lost", AgentPermissions.ASSISTANT);
		say(owner, "lost", model.step("lost", "tau_show", Maps.of("place", "settings/nowhere", "reason", "Look here.")));
		assertTrue(model.result("lost").contains("settings/nowhere"), model.result("lost"));
		assertEquals(List.of(), offers(owner, "lost"));
	}

	@Test
	void onlyAnAgentInAChatWithWhoeverTheWindowIsOpenForShowsOne() throws Exception {
		assertThrows(Exception.class, () -> run(inTau(owner), SHOW, THEME), "the owner themselves, with no chat");
		AString other = user("other");
		agent(other, "tau", AgentPermissions.ASSISTANT);
		say(other, "tau", model.step("other", "tau_show", THEME));
		assertEquals(List.of(), offers(other, "tau"), model.result("other"));
	}

	@Test
	void aPrivateAgentIsToldItIsInAWindowButNotOfToolsItMayNotUse() throws Exception {
		agent(owner, "private", PrivateAgent.CAPS);
		say(owner, "private", model.step("private", "tau_show", THEME));
		assertEquals(List.of(), offers(owner, "private"), model.result("private"));
		String told = context("private"), usual = context("tau");
		assertTrue(told.contains(TauAdapter.IN_WINDOW));
		assertFalse(told.contains(TauAdapter.IN_WINDOW_TOOLS));
		assertTrue(usual.contains(TauAdapter.IN_WINDOW + TauAdapter.IN_WINDOW_TOOLS));
	}

	private static String context(String agent) throws Exception {
		return String.valueOf(run(venue.engine().context(owner, Principals.agentDID(owner, Strings.create(agent))), "v/ops/tau/context", Maps.empty()));
	}

	private static List<Offer> offers(AString user, String agent) {
		return SessionHistory.snapshotOf(venue.agentRecord(user.toString(), agent), null).items().stream()
			.filter(SessionHistory.Activity.class::isInstance).flatMap(a -> ((SessionHistory.Activity) a).steps().stream())
			.map(Offer::of).filter(java.util.Objects::nonNull).toList();
	}

	private static WindowOperation.View open(AString user) {
		NavPoint at = NavPoint.of("home");
		return new WindowOperation.View(user.toString(), true, new Seen(List.of(new Crumb("Home", at)), List.of()), null, List.of(
			new Place("home", "Home", null, List.of()),
			new Place("settings", "Settings", null, List.of(new Place("settings/theme", "Theme", null, List.of())))));
	}

	private static AString user(String name) {
		AString did = Strings.create(Identity.of(name).userDID(venue.did()));
		venue.engine().getVenueState().users().ensure(did.toString());
		return did;
	}

	private static void agent(AString user, String id, ACell caps) throws Exception {
		run(inTau(user), "v/ops/agent/create", Maps.of("agentId", id, "config", Maps.of(
			"llmOperation", SteppingModel.OPERATION, "caps", caps, "tools", Vectors.of(SHOW))));
	}

	private static ACell say(AString user, String agent, String message) throws Exception {
		return run(inTau(user), "v/ops/agent/chat", Maps.of("agentId", agent, "message", message));
	}

	private static RequestContext inTau(AString user) {
		return venue.engine().requestContext(user, null);
	}

	private static ACell run(RequestContext ctx, String op, ACell input) throws Exception {
		return venue.engine().jobs().invokeInternal(op, input, ctx).get(20, TimeUnit.SECONDS);
	}
}
