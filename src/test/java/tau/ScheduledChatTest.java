package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Blob;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.grid.Principals;
import covia.venue.RequestContext;
import tau.chat.ChatSession;

/**
 * a schedule the owner wrote that runs {@code agent:chat} into one of
 * their existing chats. Covia's Scheduler.fireContext rebuilds the owner's
 * own context, so the turn it records has the source and caller a typed
 * message has, and PrivateChats.unattended answers "someone is at the
 * window". SKILLS.md says a scheduled run, with nobody there, is refused with
 * a note. Covia does record the difference: the turn's {@code route} names
 * {@code via: "scheduler"}.
 */
class ScheduledChatTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@Test
	void aScheduledMessageIntoAChatIsUnattended() throws Exception {
		EmbeddedVenue venue = shared.venue();
		AString owner = Strings.create(Identity.of("scheduled-chat").userDID(venue.did()));
		venue.engine().getVenueState().users().ensure(owner.toString());
		String agentId = "scheduled-agent";
		ChatSession chat = new ChatSession(venue.clientAs(owner.toString()), new AppConfig.Chat(agentId,
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user."), "Owner");
		String sid = chat.send("typed by the owner").sessionId();
		assertNotNull(sid);

		// The owner schedules a message into that chat (Settings, Schedule, New takes any operation and input), then it fires.
		ACell scheduled = venue.engine().jobs().invokeOperation("v/ops/scheduler/schedule", Maps.of(
			"operation", "v/ops/agent/chat", "after", 3_600_000L, "track", true,
			"input", Maps.of("agentId", agentId, "sessionId", sid, "message", "sent by the schedule")),
			RequestContext.of(owner)).awaitResult(30_000);
		ACell handle = RT.getIn(scheduled, "handle");
		venue.engine().jobs().invokeOperation("v/ops/scheduler/trigger", Maps.of("handle", handle),
			RequestContext.of(owner)).awaitResult(30_000);

		PrivateChats chats = new PrivateChats(venue.engine());
		try {
			ACell session = chats.session(owner.toString(), agentId, Strings.create(sid));
			AVector<ACell> conversation = PrivateChats.conversation(session);
			List<String> users = new ArrayList<>();
			AMap<AString, ACell> typed = null, fired = null;
			for (long i = 0; i < conversation.count(); i++) {
				ACell turn = conversation.get(i);
				if (!"user".equals(String.valueOf(RT.getIn(turn, "role")))) continue;
				users.add(turn.toString());
				AMap<AString, ACell> t = RT.ensureMap(turn);
				String content = String.valueOf(t.get(Strings.create("content")));
				AMap<AString, ACell> shape = t.dissoc(Strings.create("content")).dissoc(Strings.create("ts"))
					.dissoc(Strings.create("jobId"));
				if (content.contains("typed by the owner")) typed = shape;
				if (content.contains("sent by the schedule")) fired = shape;
			}
			assertNotNull(fired, "the scheduled message reached the chat: " + users);
			// Same source and caller as a typed message; only Covia's route provenance tells them apart.
			assertEquals(typed.get(Strings.create("source")), fired.get(Strings.create("source")), "the recorded turns: " + users);
			assertEquals(typed.get(Strings.create("caller")), fired.get(Strings.create("caller")), "the recorded turns: " + users);
			assertEquals(Strings.create("scheduler"), RT.getIn(fired, "route", 0, "via"), "the route names the scheduler: " + users);

			// The agent's run in that chat, as the venue scopes it: its session, no task.
			Blob session0 = Blob.fromHex(sid.startsWith("0x") ? sid.substring(2) : sid);
			RequestContext run = venue.engine().context(owner, Principals.agentDID(owner, Strings.create(agentId)))
				.inExecution(new RequestContext.ExecutionScope(owner, Strings.create(agentId), null, session0, null, -1L, null));
			assertTrue(chats.unattended(owner.toString(), agentId, run),
				"a scheduled run has nobody at the window, so a private chat's fetch is refused with a note, not carded");
		} finally {
			chats.close();
		}
	}

	/**
	 * An agent's own later work, asked for as the automation skill says: the
	 * agent by the id its context gives it, this chat's session and an input. It
	 * wakes the agent in that chat, where the owner reads it.
	 */
	@Test
	void anAgentsOwnLaterWorkRunsInItsChat() throws Exception {
		EmbeddedVenue venue = shared.venue();
		AString owner = Strings.create(Identity.of("scheduled-request").userDID(venue.did()));
		venue.engine().getVenueState().users().ensure(owner.toString());
		String agentId = "later-agent";
		AString agent = Principals.agentDID(owner, Strings.create(agentId));
		ChatSession chat = new ChatSession(venue.clientAs(owner.toString()), new AppConfig.Chat(agentId,
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user."), "Owner");
		String sid = chat.send("remind me later").sessionId();

		// The id comes from Tau's context, assembled as for the agent's own cycle.
		RequestContext cycle = RequestContext.of(owner).withAgentId(Strings.create(agentId));
		String told = String.valueOf(venue.engine().jobs().invokeOperation(ChatSession.CONTEXT_OP, Maps.empty(), cycle).awaitResult(30_000));
		assertTrue(told.contains(agentId), "Tau tells the agent its id: " + told);

		// Scheduled by the agent itself, with its own authority.
		RequestContext asAgent = venue.engine().context(owner, agent);
		ACell scheduled = venue.engine().jobs().invokeOperation("v/ops/scheduler/schedule", Maps.of(
			"operation", "v/ops/agent/request", "after", 3_600_000L, "track", true,
			"input", Maps.of("agentId", agentId, "sessionId", sid, "input", Maps.of("task", "say it is time"))),
			asAgent).awaitResult(30_000);
		venue.engine().jobs().invokeOperation("v/ops/scheduler/trigger",
			Maps.of("handle", RT.getIn(scheduled, "handle")), RequestContext.of(owner)).awaitResult(30_000);

		PrivateChats chats = new PrivateChats(venue.engine());
		try {
			long until = System.nanoTime() + 15_000_000_000L;
			String said;
			do {
				said = String.valueOf(PrivateChats.conversation(chats.session(owner.toString(), agentId, Strings.create(sid))));
				if (said.contains("say it is time")) return;
				Thread.sleep(20);
			} while (System.nanoTime() < until);
			assertTrue(said.contains("say it is time"), "the scheduled work never reached the chat: " + said);
		} finally {
			chats.close();
		}
	}
}
