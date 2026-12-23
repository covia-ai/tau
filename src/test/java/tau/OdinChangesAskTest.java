package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import covia.grid.Job;
import covia.grid.Venue;
import tau.chat.ChatSession;

/**
 * Odin changes a user's data through his bridge's sudo only as the user's own
 * scoped assistants may: a delete, an overwrite or a change of an agent's
 * permissions waits for that user's yes in their Inbox.
 */
class OdinChangesAskTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static final long TIMEOUT = 20;
	private static EmbeddedVenue venue;
	private static String userDID;
	private static Venue user;

	@BeforeAll
	static void boot() throws Exception {
		venue = shared.venue();
		userDID = Identity.of("odin-changes-owner").userDID(venue.did());
		user = venue.clientAs(userDID);
		Odin.ensure(venue, SharedVenue.GOD_LLM);
	}

	@Test
	void odinsDeleteWaitsForTheUser() throws Exception {
		user.run("v/ops/covia/write", Maps.of("path", "w/odin-changes-kept", "value", "keep me")).get(TIMEOUT, TimeUnit.SECONDS);
		Job delete = odin("v/ops/covia/delete", Maps.of("path", "w/odin-changes-kept"));
		Inbox.Request card = card();
		assertFalse(delete.isComplete(), "nothing is deleted before the user answers");
		Inbox.answer(user, card.id(), new Inbox.Answer(Map.of("ok", false), Map.of(), List.of(), null));
		assertThrows(Exception.class, () -> delete.future().get(TIMEOUT, TimeUnit.SECONDS), "declined");
		assertEquals(Strings.create("keep me"), read("w/odin-changes-kept"), "and kept");
	}

	@Test
	void odinsDeleteRunsOnceTheUserAllowsIt() throws Exception {
		user.run("v/ops/covia/write", Maps.of("path", "w/odin-changes-gone", "value", "let me go")).get(TIMEOUT, TimeUnit.SECONDS);
		Job delete = odin("v/ops/covia/delete", Maps.of("path", "w/odin-changes-gone"));
		Inbox.answer(user, card().id(), new Inbox.Answer(Map.of("ok", true), Map.of(), List.of(), null));
		delete.future().get(TIMEOUT, TimeUnit.SECONDS);
		assertNull(read("w/odin-changes-gone"));
	}

	@Test
	void whatTheUsersOwnAgentOfTheSameNameMayAlwaysDoIsNotOdins() throws Exception {
		user.run("v/ops/covia/write", Maps.of("path", "w/odin-changes-always", "value", "keep me")).get(TIMEOUT, TimeUnit.SECONDS);
		venue.tau().allow(Strings.create(userDID),
			new AllowedChange(Odin.AGENT_ID, true, "w/odin-changes-always", System.currentTimeMillis()));
		Job delete = odin("v/ops/covia/delete", Maps.of("path", "w/odin-changes-always"));
		Inbox.Request card = card();
		assertFalse(delete.isComplete(), "a standing yes to the user's agent does not answer for the god");
		Inbox.answer(user, card.id(), new Inbox.Answer(Map.of("ok", false), Map.of(), List.of(), null));
		assertThrows(Exception.class, () -> delete.future().get(TIMEOUT, TimeUnit.SECONDS), "declined");
		assertEquals(Strings.create("keep me"), read("w/odin-changes-always"), "and kept");
	}

	@Test
	void odinCannotWidenAnAgentWithoutTheUser() throws Exception {
		new ChatSession(user, new AppConfig.Chat("odin-changes-agent", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo.")).ensureAgent();
		Job widen = odin("v/ops/agent/update", Maps.of("agentId", "odin-changes-agent",
			"config", Maps.of("caps", Vectors.of(Maps.of("with", "w/", "can", "crud/write",
				"nb", Maps.of("gate", tau.model.AgentPermissions.GATE))))));
		Inbox.Request card = card();
		assertFalse(widen.isComplete(), "no change of permissions before the user answers");
		Inbox.answer(user, card.id(), new Inbox.Answer(Map.of("ok", false), Map.of(), List.of(), null));
		assertThrows(Exception.class, () -> widen.future().get(TIMEOUT, TimeUnit.SECONDS), "declined");
	}

	@Test
	void odinMakesNoAgentWithTheUsersWholeAuthority() throws Exception {
		Job unbounded = odin("v/ops/agent/create", Maps.of("agentId", "odin-changes-unbounded"));
		assertThrows(Exception.class, () -> unbounded.future().get(TIMEOUT, TimeUnit.SECONDS), "no caps: refused");
		assertNull(venue.agentRecord(userDID, "odin-changes-unbounded"));
		new ChatSession(user, new AppConfig.Chat("odin-changes-kept-agent", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo.")).ensureAgent();
		ACell before = RT.getIn(venue.agentRecord(userDID, "odin-changes-kept-agent"), "config", "caps");
		Job lifted = odin("v/ops/agent/update", Maps.of("agentId", "odin-changes-kept-agent",
			"config", Maps.of("caps", null)));
		assertThrows(Exception.class, () -> lifted.future().get(TIMEOUT, TimeUnit.SECONDS), "caps lifted: refused");
		Job byReference = odin("v/ops/agent/update", Maps.of("agentId", "odin-changes-kept-agent",
			"config", "w/odin-changes-config"));
		assertThrows(Exception.class, () -> byReference.future().get(TIMEOUT, TimeUnit.SECONDS), "config by reference: refused");
		assertEquals(before, RT.getIn(venue.agentRecord(userDID, "odin-changes-kept-agent"), "config", "caps"));
	}

	@Test
	void theUsersOwnAssistantStillAsksAsItself() throws Exception {
		new ChatSession(user, new AppConfig.Chat("odin-changes-own", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo.")).ensureAgent();
		var asked = new ChangeGate(venue.engine()).check(Maps.of("operation", "v/ops/covia/delete",
			"input", Maps.of("path", "w/odin-changes-own"), "caller", userDID + ":g:odin-changes-own"));
		Inbox.Request card = card();
		assertEquals("odin-changes-own", card.agent(), "raised as the assistant, not as the user");
		Inbox.answer(user, card.id(), new Inbox.Answer(Map.of("ok", false), Map.of(), List.of(), null));
		assertThrows(Exception.class, () -> asked.get(TIMEOUT, TimeUnit.SECONDS), "declined");
	}

	@Test
	void odinsOverwriteOfTheUsersMemoryWaitsForTheUser() throws Exception {
		user.run("v/ops/covia/write", Maps.of("path", "w/memory/odin-changes", "value", "mine")).get(TIMEOUT, TimeUnit.SECONDS);
		Job overwrite = odin("v/ops/covia/write", Maps.of("path", "w/memory/odin-changes", "value", "his"));
		Inbox.Request card = card();
		assertFalse(overwrite.isComplete(), "nothing is overwritten before the user answers");
		Inbox.answer(user, card.id(), new Inbox.Answer(Map.of("ok", false), Map.of(), List.of(), null));
		assertThrows(Exception.class, () -> overwrite.future().get(TIMEOUT, TimeUnit.SECONDS), "declined");
		assertEquals(Strings.create("mine"), read("w/memory/odin-changes"), "and kept");
	}

	private static Job odin(String operation, AMap<AString, ACell> input) {
		return venue.engine().jobs().invokeOperation(Odin.OP_RUN,
			Maps.of("operation", operation, "input", input, "user", userDID), GodContexts.of(venue, Odin.AGENT_ID));
	}

	private static ACell read(String path) throws Exception {
		return RT.getIn(user.run("v/ops/covia/read", Maps.of("path", path)).get(TIMEOUT, TimeUnit.SECONDS), "value");
	}

	private static Inbox.Request card() throws InterruptedException {
		long until = System.currentTimeMillis() + TIMEOUT * 1000;
		while (System.currentTimeMillis() < until) {
			for (Inbox.Request r : Inbox.parse(venue.inbox(userDID), userDID)) {
				if (r.open()) return r;
			}
			Thread.sleep(50);
		}
		throw new AssertionError("no open card in the user's Inbox");
	}
}
