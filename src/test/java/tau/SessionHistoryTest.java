package tau;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import tau.AppConfig;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.SessionHistory;
import tau.chat.ChatSession;
import tau.ui.chat.ConversationList;
import tau.voice.Voice;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Blob;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.adapter.messaging.ChannelAuthentication;
import covia.api.Fields;
import covia.grid.Venue;

/**
 * Reads the conversation back from a real venue's live agent session state.
 * Every test is its own user with its own agent, so they run side by side.
 */
@Execution(ExecutionMode.CONCURRENT)
class SessionHistoryTest {

	private static final long TIMEOUT_SECONDS = 30;

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static EmbeddedVenue venue;

	@BeforeAll
	static void boot() {
		venue = shared.venue();
	}

	@Test
	void reopensTheConversationFromLiveState() throws Exception {
		String userDID = Identity.of("tester").userDID(venue.did());
		Venue client = venue.clientAs(userDID);
		AppConfig.Chat chat = new AppConfig.Chat("hist-agent",
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user.");

		ChatSession s = new ChatSession(client, chat, "Tester");
		String sid = s.send("remember this line").sessionId();
		assertNotNull(sid);

		// A fresh reader (as on restart) sees the same session and its turns.
		long jobsBefore = RecordedJobs.of(venue, userDID);
		SessionHistory.Snapshot conv = SessionHistory.loadLatest(client, "hist-agent");
		assertNotNull(conv, "live conversation is readable");
		assertEquals(jobsBefore, RecordedJobs.of(venue, userDID), "reading the record leaves no job record");
		assertNotNull(conv.agentValue(), "carries the agent value for change comparison");
		assertEquals(sid, conv.sessionId(), "reopens the same session");
		assertTrue(conv.items().stream()
			.anyMatch(it -> it instanceof SessionHistory.Message m
				&& m.role().equals("user") && m.text().contains("remember this line")),
			"transcript contains the user message");

		// The lattice value compare: a new turn changes the agent value.
		s.send("another line");
		SessionHistory.Snapshot after = SessionHistory.loadLatest(client, "hist-agent");
		assertNotNull(after);
		assertNotEquals(conv.agentValue(), after.agentValue(), "the agent value changed");
	}

	@Test
	void listsAndReopensPastSessions() throws Exception {
		String userDID = Identity.of("switcher").userDID(venue.did());
		Venue client = venue.clientAs(userDID);
		AppConfig.Chat chat = new AppConfig.Chat("switch-agent",
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user.");
		ChatSession s = new ChatSession(client, chat, "Switcher");

		String sid1 = s.send("first conversation topic").sessionId();
		s.reset(); // a new chat: the next message mints a fresh session
		String sid2 = s.send("second conversation topic").sessionId();
		assertNotNull(sid1);
		assertNotNull(sid2);
		assertNotEquals(sid1, sid2, "reset starts a new session");

		// The switcher lists both, newest first, titled by the first user message.
		List<SessionHistory.Session> list = SessionHistory.listSessions(client, "switch-agent");
		assertEquals(2, list.size(), "both conversations are listed");
		assertEquals(sid2, list.get(0).sessionId(), "newest conversation first");
		assertEquals(sid1, list.get(1).sessionId());
		assertTrue(list.get(1).title().contains("first conversation topic"),
			"the title is the first user message");

		// Reopening a specific past session gives that session's transcript.
		SessionHistory.Snapshot first = SessionHistory.load(client, "switch-agent", sid1);
		assertEquals(sid1, first.sessionId());
		assertTrue(hasUserMessage(first, "first conversation topic"));
		assertFalse(hasUserMessage(first, "second conversation topic"),
			"an old session shows only its own turns");

		// A null or unknown id falls back to the latest — never a blank screen.
		assertEquals(sid2, SessionHistory.load(client, "switch-agent", null).sessionId());
		assertEquals(sid2, SessionHistory.load(client, "switch-agent", "deadbeef").sessionId());
	}

	private static boolean hasUserMessage(SessionHistory.Snapshot snap, String needle) {
		return snap.items().stream().anyMatch(it -> it instanceof SessionHistory.Message m
			&& m.role().equals("user") && m.text().contains(needle));
	}

	@Test
	void renamesAndDeletesSessions() throws Exception {
		String userDID = Identity.of("editor").userDID(venue.did());
		Venue client = venue.clientAs(userDID);
		AppConfig.Chat chat = new AppConfig.Chat("edit-agent",
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user.");
		ChatSession s = new ChatSession(client, chat, "Editor");
		String keep = s.send("keep this one").sessionId();
		s.reset();
		String drop = s.send("delete this one").sessionId();

		// Rename: a set title is shown in place of the first-message title.
		invoke(client, "v/ops/agent/rename-session",
			Maps.of("agentId", "edit-agent", "sessionId", keep, "title", "My renamed chat"));
		assertEquals("My renamed chat", titleOf(client, "edit-agent", keep));

		// Clearing the title (omit it) reverts to the auto-derived label.
		invoke(client, "v/ops/agent/rename-session",
			Maps.of("agentId", "edit-agent", "sessionId", keep));
		assertTrue(titleOf(client, "edit-agent", keep).contains("keep this one"));

		// Delete: the session is gone from the list; the other remains.
		invoke(client, "v/ops/agent/delete-session",
			Maps.of("agentId", "edit-agent", "sessionId", drop));
		List<SessionHistory.Session> list = SessionHistory.listSessions(client, "edit-agent");
		assertTrue(list.stream().anyMatch(x -> x.sessionId().equals(keep)), "kept session remains");
		assertFalse(list.stream().anyMatch(x -> x.sessionId().equals(drop)), "deleted session is gone");
	}

	@Test
	void inProcessAgentRecordMatchesAndDetectsChange() throws Exception {
		String userDID = Identity.of("inproc").userDID(venue.did());
		Venue client = venue.clientAs(userDID);
		AppConfig.Chat chat = new AppConfig.Chat("inproc-agent",
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user.");
		ChatSession s = new ChatSession(client, chat, "InProc");
		s.ensureAgent();

		// Reads the idle record straight from the in-process lattice (no covia:read job).
		ACell record = venue.agentRecord(userDID, "inproc-agent");
		assertNotNull(record, "the agent record reads in-process");
		// The watcher's cheap compare: an idle, unchanged agent is an equal value.
		assertEquals(record, venue.agentRecord(userDID, "inproc-agent"), "unchanged is an equal value");

		// A chat mutates the record. Its returned job intentionally completes before
		// the run loop's final RUNNING → SLEEPING bookkeeping, but either state is
		// already distinct from the idle pre-chat record and needs no timing assumption.
		s.send("first message");
		ACell changed = venue.agentRecord(userDID, "inproc-agent");
		assertNotEquals(record, changed, "a new turn changes the value");
		assertEquals(SessionHistory.listSessions(client, "inproc-agent").size(),
			SessionHistory.sessionsOf(changed).size(), "same projection as the op-based read");
	}

	@Test
	void rawTurnsExposeTheUnprojectedConversation() throws Exception {
		String userDID = Identity.of("raw").userDID(venue.did());
		Venue client = venue.clientAs(userDID);
		AppConfig.Chat chat = new AppConfig.Chat("raw-agent",
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user.");
		ChatSession s = new ChatSession(client, chat, "Raw");
		String sid = s.send("hello raw world").sessionId();

		List<SessionHistory.RawTurn> turns = SessionHistory.rawTurns(client, "raw-agent", sid);
		assertTrue(turns.size() >= 2, "at least the user turn and the assistant reply");
		assertTrue(turns.stream().anyMatch(t -> "user".equals(t.role())
			&& t.content() != null && t.content().contains("hello raw world")),
			"the raw turns include the user message verbatim");
	}

	@Test
	void channelDeliveredMessagesShowTheirTextAndOrigin() throws Exception {
		String userDID = Identity.of("channelled").userDID(venue.did());
		Venue client = venue.clientAs(userDID);
		AppConfig.Chat chat = new AppConfig.Chat("channel-agent",
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user.");
		new ChatSession(client, chat, "Channelled").ensureAgent();

		// A message delivered by a channel adapter (Discord, Telegram …) is a
		// structured {text, via} map, exactly as covia-discord's BotRunner sends it.
		invoke(client, "v/ops/agent/chat", Maps.of(
			"agentId", "channel-agent",
			"message", Maps.of(
				"text", "hello from a discord channel",
				"via", Maps.of(
					"channel", "discord",
					"from", Maps.of("id", "123", "username", "quark"),
					"chat", Maps.of("id", "456", "type", "TEXT", "name", "general")))));

		SessionHistory.Snapshot conv = SessionHistory.loadLatest(client, "channel-agent");
		assertNotNull(conv);
		SessionHistory.Message inbound = conv.items().stream()
			.filter(it -> it instanceof SessionHistory.Message m && "user".equals(m.role()))
			.map(it -> (SessionHistory.Message) it)
			.findFirst().orElse(null);
		assertNotNull(inbound, "the channel-delivered user message is shown, not dropped");
		assertEquals("hello from a discord channel", inbound.text());
		assertEquals("Discord · #general · quark", inbound.origin());
		assertTrue(inbound.claimed(), "its via is the sender's own word, so the caption says it is claimed");

		// The switcher titles the conversation by the message's text, not JSON.
		List<SessionHistory.Session> list = SessionHistory.listSessions(client, "channel-agent");
		assertTrue(list.get(0).title().contains("hello from a discord"),
			"the title is the message text: " + list.get(0).title());

		// A message typed in the app has no origin.
		ChatSession s = new ChatSession(client, chat, "Channelled");
		s.send("typed right here");
		SessionHistory.Snapshot after = SessionHistory.loadLatest(client, "channel-agent");
		assertTrue(after.items().stream().anyMatch(it -> it instanceof SessionHistory.Message m
			&& "user".equals(m.role()) && "typed right here".equals(m.text()) && m.origin() == null),
			"an app-typed message carries no origin caption");
	}

	@Test
	void aSpokenMessageTellsTheAgentItWasHeard() throws Exception {
		String userDID = Identity.of("speaker").userDID(venue.did());
		Venue client = venue.clientAs(userDID);
		AppConfig.Chat chat = new AppConfig.Chat("spoken-agent",
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user.");
		ChatSession s = new ChatSession(client, chat, "Speaker");
		Voice.Engine engine = new Voice.Engine("local", true, "parakeet-tdt-v3", "ready", 0, 0, false, null);

		ChatSession.Reply reply = s.send(Voice.spoken("remind me to call Sam at four", engine, false, Voice.Sent.PAUSE), sid -> {
		});
		// The echo model hands back what the model was given: the words, and that they were heard.
		ACell given = JSON.parse(reply.text());
		assertEquals("remind me to call Sam at four", String.valueOf(RT.getIn(given, "text")));
		assertEquals("voice", String.valueOf(RT.getIn(given, "via", "channel")));
		assertEquals(CVMBool.FALSE, RT.getIn(given, "via", "reviewed"), "sent by voice, not read first");
		assertEquals("pause", String.valueOf(RT.getIn(given, "via", "sent")), "by a pause, nobody choosing to send");
		assertEquals("parakeet-tdt-v3", String.valueOf(RT.getIn(given, "via", "transcribed", "model")));

		SessionHistory.Snapshot conv = SessionHistory.loadLatest(client, "spoken-agent");
		assertTrue(conv.items().stream().anyMatch(it -> it instanceof SessionHistory.Message m && "user".equals(m.role())
			&& "remind me to call Sam at four".equals(m.text()) && "Voice".equals(m.origin())),
			"the transcript shows the words, said by voice: " + conv.items());
	}

	@Test
	void savedSummaryPreservesTheTranscriptAndIsReusedUntilAnotherTurn() throws Exception {
		String userDID = Identity.of("summariser").userDID(venue.did());
		Venue client = venue.clientAs(userDID);
		AppConfig.Chat chat = new AppConfig.Chat("summary-agent",
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user.");
		ChatSession session = new ChatSession(client, chat, "Summariser");
		String sid = session.send("keep this original conversation").sessionId();
		List<SessionHistory.RawTurn> before = SessionHistory.rawTurns(client, "summary-agent", sid);
		ACell input = Maps.of("agentId", "summary-agent", "sessionId", sid);
		ACell summary = client.run("v/ops/agent/summarise", input)
			.get(5, java.util.concurrent.TimeUnit.SECONDS);
		assertNotNull(RT.getIn(summary, "response"));
		assertNotNull(RT.getIn(summary, "ts"));
		assertEquals(before, SessionHistory.rawTurns(client, "summary-agent", sid),
			"saving a summary neither replaces history nor appends summary-generation turns");
		assertEquals(summary, client.run("v/ops/agent/summarise", input)
			.get(5, java.util.concurrent.TimeUnit.SECONDS), "the unchanged conversation reuses its saved result");
		session.send("another fact to retain");
		List<SessionHistory.RawTurn> advanced = SessionHistory.rawTurns(client, "summary-agent", sid);
		ACell refreshed = client.run("v/ops/agent/summarise", input)
			.get(5, java.util.concurrent.TimeUnit.SECONDS);
		assertNotEquals(RT.getIn(summary, "turns"),
			RT.getIn(refreshed, "turns"), "new turns invalidate the saved summary");
		assertEquals(advanced, SessionHistory.rawTurns(client, "summary-agent", sid));
	}

	@Test
	void compactedTurnsShowAsTheirSummary() throws Exception {
		String userDID = Identity.of("compactor").userDID(venue.did());
		Venue client = venue.clientAs(userDID);
		AppConfig.Chat chat = new AppConfig.Chat("compact-agent",
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user.");
		ChatSession s = new ChatSession(client, chat, "Compactor");
		String sid = s.send("the opening question").sessionId();
		s.send("a second message");

		// The owner compacts the whole idle session under a summary (in the app
		// the assistant writes it, through its compact control).
		compact(client, userDID, "compact-agent", sid, "We discussed the opening question.", 0);

		SessionHistory.Snapshot snap = SessionHistory.load(client, "compact-agent", sid);
		assertEquals(1, snap.items().size(), "the archived turns are replaced by one item: " + snap.items());
		SessionHistory.Summary summary = (SessionHistory.Summary) snap.items().get(0);
		assertEquals("We discussed the opening question.", summary.text());
		assertTrue(summary.turns() >= 4, "two questions and their replies stand behind it: " + summary.turns());
		assertTrue(summary.earlier().contains(new SessionHistory.Message("user", "the opening question")),
			"the turns it stands for can be read again: " + summary.earlier());

		// The switcher still titles and times it by the archived turns.
		SessionHistory.Session listed = SessionHistory.listSessions(client, "compact-agent").get(0);
		assertEquals(sid, listed.sessionId());
		assertTrue(listed.title().contains("the opening question"),
			"titled by the archived first message: " + listed.title());
		assertTrue(listed.lastTs() > 0, "timed by the archived turns");

		// The raw view names the compaction rather than dropping it.
		List<SessionHistory.RawTurn> raw = SessionHistory.rawTurns(client, "compact-agent", sid);
		assertEquals(1, raw.size());
		assertEquals("compacted", raw.get(0).role());
		assertEquals("We discussed the opening question.", raw.get(0).content());

		// The conversation carries on after its summary.
		s.send("and a third");
		SessionHistory.Snapshot after = SessionHistory.load(client, "compact-agent", sid);
		assertTrue(after.items().get(0) instanceof SessionHistory.Summary, "the summary leads");
		assertTrue(hasUserMessage(after, "and a third"), "new turns follow it");
	}

	@Test
	void exchangesACompactionKeepsFollowItsSummaryOnce() throws Exception {
		String userDID = Identity.of("keeper").userDID(venue.did());
		Venue client = venue.clientAs(userDID);
		AppConfig.Chat chat = new AppConfig.Chat("keep-agent",
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user.");
		ChatSession s = new ChatSession(client, chat, "Keeper");
		String sid = s.send("the opening question").sessionId();
		s.send("the latest question");

		compact(client, userDID, "keep-agent", sid, "We discussed the opening question.", 1);

		List<SessionHistory.Item> items = SessionHistory.load(client, "keep-agent", sid).items();
		SessionHistory.Summary summary = assertInstanceOf(SessionHistory.Summary.class, items.get(0), "the summary leads");
		assertTrue(summary.earlier().contains(new SessionHistory.Message("user", "the opening question")));
		List<SessionHistory.Message> after = items.subList(1, items.size()).stream()
			.filter(SessionHistory.Message.class::isInstance).map(SessionHistory.Message.class::cast).toList();
		assertEquals(List.of("the latest question", "the latest question"), after.stream().map(SessionHistory.Message::text).toList(),
			"the kept exchange follows the summary once, as it was: " + items);
	}

	@Test
	void aSecondCompactionLeadsWithTheNewSummaryAndKeepsTheFirstsTurns() throws Exception {
		String userDID = Identity.of("recompactor").userDID(venue.did());
		Venue client = venue.clientAs(userDID);
		AppConfig.Chat chat = new AppConfig.Chat("recompact-agent",
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user.");
		ChatSession s = new ChatSession(client, chat, "Recompactor");
		String sid = s.send("the opening question").sessionId();
		compact(client, userDID, "recompact-agent", sid, "First summary.", 0);
		s.send("the middle question");
		compact(client, userDID, "recompact-agent", sid, "Second summary.", 0);
		s.send("the last question");

		SessionHistory.Snapshot snap = SessionHistory.load(client, "recompact-agent", sid);
		List<SessionHistory.Item> items = snap.items();
		SessionHistory.Summary summary = assertInstanceOf(SessionHistory.Summary.class, items.get(0), "a summary leads");
		assertEquals("Second summary.", summary.text(), "the newer summary stands for the earlier turns: " + items);
		assertEquals(1, items.stream().filter(SessionHistory.Summary.class::isInstance).count(),
			"one summary is shown, not one per compaction: " + items);
		assertTrue(summary.earlier().contains(new SessionHistory.Message("user", "the middle question")),
			"the turns it compacted can be read again: " + summary.earlier());
		assertTrue(hasUserMessage(snap, "the last question"), "new turns follow it: " + items);
		assertTrue(titleOf(client, "recompact-agent", sid).contains("the opening question"),
			"still titled by the first message");
	}

	/**
	 * Compacts the session, keeping its last {@code keep} exchanges word for
	 * word. The venue refuses compaction mid-cycle, but a reply is given only
	 * after its cycle's merge has ended the cycle's claim on the session, so a
	 * session whose last message has been answered is idle.
	 */
	private static void compact(Venue client, String userDID, String agentId, String sid, String summary, long keep)
			throws Exception {
		assertFalse(SessionHistory.isSessionActive(venue.agentRecord(userDID, agentId), sid),
			"the session is idle once its last message is answered");
		invoke(client, "v/ops/agent/compact-session",
			Maps.of("agentId", agentId, "sessionId", sid, "summary", summary, "keep", keep));
	}

	private static String titleOf(Venue client, String agentId, String sessionId) {
		return SessionHistory.listSessions(client, agentId).stream()
			.filter(x -> x.sessionId().equals(sessionId))
			.map(SessionHistory.Session::title).findFirst().orElse(null);
	}

	private static void invoke(Venue client, String op, ACell input) throws Exception {
		var job = client.invoke(op, input).get(30, java.util.concurrent.TimeUnit.SECONDS);
		job.future().get(30, java.util.concurrent.TimeUnit.SECONDS);
	}

	@Test
	void sessionsLastActiveTogetherListTheNewerFirst() {
		// Ids grow with creation; turns are timed to the millisecond, so two can tie.
		List<String> ids = List.of("0a01", "0a02", "0a03", "0a04", "0a05", "0a06");
		AMap<ACell, ACell> sessions = Maps.empty();
		for (String id : ids) {
			sessions = sessions.assoc(Blob.fromHex(id), Maps.of("frames", Vectors.of(Maps.of("conversation",
				Vectors.of(Maps.of("role", "user", "content", "topic " + id, "ts", 1000L))))));
		}
		ACell record = Maps.of("sessions", sessions);
		assertEquals(List.of("0a06", "0a05", "0a04", "0a03", "0a02", "0a01"),
			SessionHistory.sessionsOf(record).stream().map(SessionHistory.Session::sessionId).toList());
		assertEquals("0a06", SessionHistory.snapshotOf(record, null).sessionId(), "the latest is the newest of the tie");
	}

	@Test
	void aFrameKeepingHistoryReadsAsItsConversationDid() {
		// Covia's two storage formats for the same exchange, the second begun at its first turn.
		// It holds each kind of turn: typed, heard, a tool's work, and one ended without a reply.
		ACell turns = Vectors.of(
			Maps.of("role", "user", "content", "start the work", "ts", 1000L),
			Maps.of("role", "assistant", "content", "Reading it first.", "ts", 1001L,
				"toolCalls", Vectors.of(Maps.of("id", "c1", "name", "covia_read",
					"arguments", Maps.of("path", "w/notes")))),
			Maps.of("role", "tool", "id", "c1", "name", "covia_read", "content", "the notes", "ts", 1002L),
			Maps.of("role", "assistant", "content", "on it", "ts", 1003L),
			Maps.of("role", "user", "content", Maps.of("text", "and then",
				"via", Maps.of("channel", "voice", "sent", "pause")), "ts", 1004L),
			Maps.of("role", "assistant", "ts", 1005L));
		ACell record = Maps.of("sessions", Maps.of(
			Blob.fromHex("0e01"), Maps.of("frames", Vectors.of(Maps.of("conversation", turns))),
			Blob.fromHex("0e02"), Maps.of("frames", Vectors.of(
				Maps.of("historyVersion", 1L, "history", turns, "contextStart", 0L)))));
		List<SessionHistory.Item> items = SessionHistory.snapshotOf(record, "0e01").items();
		assertEquals(new SessionHistory.Message("user", "start the work"), items.get(0));
		assertTrue(items.stream().anyMatch(SessionHistory.Activity.class::isInstance), "the tool's work is there");
		assertEquals(new SessionHistory.Message("user", "and then", "Voice"), items.get(items.size() - 2));
		assertEquals(new SessionHistory.Message("assistant", ""), items.get(items.size() - 1));
		assertEquals(items, SessionHistory.snapshotOf(record, "0e02").items());
		assertEquals(SessionHistory.sessionsOf(record).get(0).title(), SessionHistory.sessionsOf(record).get(1).title());
	}

	@Test
	void aFrameCoviaCannotReadShowsNothingAndHidesNoOtherSession() {
		// A history version this Covia does not know, beside a sound session.
		ACell record = Maps.of("sessions", Maps.of(
			Blob.fromHex("0f01"), Maps.of("frames", Vectors.of(Maps.of("historyVersion", 99L,
				"history", Vectors.of(Maps.of("role", "user", "content", "unreadable", "ts", 2000L)),
				"contextStart", 0L))),
			Blob.fromHex("0f02"), Maps.of("frames", Vectors.of(Maps.of("conversation",
				Vectors.of(Maps.of("role", "user", "content", "readable", "ts", 1000L)))))));
		assertEquals(List.of("0f02"),
			SessionHistory.sessionsOf(record).stream().map(SessionHistory.Session::sessionId).toList());
		assertEquals(List.of(new SessionHistory.Message("user", "readable")),
			SessionHistory.snapshotOf(record, null).items());
	}

	@Test
	void messagesWaitingOnARunningTurnShowAfterTheConversation() {
		// As the venue holds them while a turn runs: accepted, not yet in the conversation.
		ACell session = Maps.of(
			"frames", Vectors.of(Maps.of("conversation", Vectors.of(
				Maps.of("role", "user", "content", "start the work", "ts", 1000L),
				Maps.of("role", "assistant", "content", "on it", "ts", 1001L)))),
			"pending", Vectors.of(
				Maps.of("message", "and keep it local", "caller", "did:key:z6Mk:u:mike", "sessionId", "0b01"),
				Maps.of("message", Maps.of("text", "not GPL", "via", Maps.of("channel", "voice")),
					"caller", "did:key:z6Mk:u:mike", "sessionId", "0b01")),
			"inCycle", "0x7a31");
		ACell record = Maps.of("sessions", Maps.of(Blob.fromHex("0b01"), session));
		List<SessionHistory.Item> expected = List.of(
			new SessionHistory.Message("user", "start the work"),
			new SessionHistory.Message("assistant", "on it"),
			new SessionHistory.Message("user", "and keep it local", null, true),
			new SessionHistory.Message("user", "not GPL", "Voice", true));
		assertEquals(expected, SessionHistory.snapshotOf(record, "0b01").items());
		assertEquals(expected, SessionHistory.snapshotOf(record, null).items(), "the latest session shows them too");
	}

	@Test
	void aTurnEndedWithoutAReplyShowsAsSuch() {
		// The venue records the turn as the assistant's, with nothing said.
		ACell conversation = Vectors.of(
			Maps.of("role", "user", "content", Maps.of("text", "So I was thinking we could",
				"via", Maps.of("channel", "voice", "sent", "pause")), "ts", 1000L),
			Maps.of("role", "assistant", "ts", 1001L),
			Maps.of("role", "user", "content", "book the trip for Friday", "ts", 1002L),
			Maps.of("role", "assistant", "content", "Booked.", "ts", 1003L));
		ACell record = Maps.of("sessions", Maps.of(Blob.fromHex("0d01"),
			Maps.of("frames", Vectors.of(Maps.of("conversation", conversation)))));
		List<SessionHistory.Item> items = SessionHistory.snapshotOf(record, "0d01").items();
		assertEquals(List.of(
			new SessionHistory.Message("user", "So I was thinking we could", "Voice"),
			new SessionHistory.Message("assistant", ""),
			new SessionHistory.Message("user", "book the trip for Friday"),
			new SessionHistory.Message("assistant", "Booked.")), items);
		assertTrue(SessionHistory.plainText(items).contains(Tau.APP_NAME + ": (no reply)"), SessionHistory.plainText(items));
	}

	@Test
	void aToolASkillAddedShowsAsItselfNotTheDispatcher() {
		// A loaded skill's tools run through invoke_tool, the real tool named in its input.
		ACell inner = Maps.of("project", "tau", "prompt", "Add speech output");
		ACell conversation = Vectors.of(
			Maps.of("role", "user", "content", "go ahead", "ts", 1000L),
			Maps.of("role", "assistant", "content", "Handing this to Claude Code.", "ts", 1001L,
				"toolCalls", Vectors.of(Maps.of("id", "c1", "name", "invoke_tool",
					"arguments", Maps.of("name", "claudecode_run", "input", inner)))),
			Maps.of("role", "tool", "id", "c1", "name", "invoke_tool", "content", "Done.", "ts", 1002L),
			Maps.of("role", "assistant", "content", "It is done.", "ts", 1003L));
		ACell record = Maps.of("sessions", Maps.of(Blob.fromHex("0c01"),
			Maps.of("frames", Vectors.of(Maps.of("conversation", conversation)))));
		SessionHistory.Activity activity = (SessionHistory.Activity) SessionHistory.snapshotOf(record, "0c01").items().get(1);
		SessionHistory.Step step = activity.steps().get(1);
		assertEquals("claudecode_run", step.title());
		assertEquals(SessionHistory.renderContent(inner), step.call());
		assertEquals("Done.", step.detail());
		// Arguments a model sent as JSON text are seen through the same way.
		assertEquals("claudecode_run", SessionHistory.ToolCall.of("invoke_tool",
			convex.core.data.Strings.create("{\"name\":\"claudecode_run\",\"input\":{}}")).name());
		assertEquals("covia_read", SessionHistory.ToolCall.of("covia_read", inner).name());
	}

	/**
	 * A call that outlives its time limit is a failed step reading "still
	 * running as job …"; its outcome arrives later as a user turn the venue marks
	 * {@code toolOutcome}. That outcome is a step of the reply it leads to, not
	 * words from the owner, and only a completed one backs a claimed act.
	 */
	@Test
	void aLateOutcomeIsAStepOfTheReplyItLeadsTo() {
		for (boolean complete : new boolean[] { true, false }) {
			ACell record = complete
				? Maps.of("jobId", "0x0a", "toolCallId", "c1", "toolName", "email_send", "operation", "v/ops/email/send",
					"status", "COMPLETE", "result", Maps.of("sent", true))
				: Maps.of("jobId", "0x0a", "toolCallId", "c1", "toolName", "email_send", "operation", "v/ops/email/send",
					"status", "FAILED", "error", "Refused: no mail account");
			ACell conversation = Vectors.of(
				Maps.of("role", "user", "content", "Send the report to Sam.", "ts", 1000L),
				Maps.of("role", "assistant", "content", "", "ts", 1001L,
					"toolCalls", Vectors.of(Maps.of("id", "c1", "name", "email_send", "arguments", Maps.of("to", "Sam")))),
				Maps.of("role", "tool", "id", "c1", "name", "email_send", "isError", CVMBool.TRUE, "ts", 1002L,
					"content", String.format(covia.adapter.agent.AbstractLLMAdapter.TOOL_STILL_RUNNING, "email_send", 30000L, "0x0a")),
				Maps.of("role", "assistant", "content", "It is still sending.", "ts", 1003L),
				Maps.of("role", "user", "content", record, "source", "toolOutcome", "ts", 1004L),
				Maps.of("role", "assistant", "content", "I've sent the report to Sam.", "ts", 1005L));
			ACell agent = Maps.of("sessions", Maps.of(Blob.fromHex("0f01"),
				Maps.of("frames", Vectors.of(Maps.of("conversation", conversation)))));
			List<SessionHistory.Item> items = SessionHistory.snapshotOf(agent, "0f01").items();

			assertEquals(5, items.size(), "no message from the owner for the outcome: " + items);
			// The call that was still running now shows its outcome, but backs nothing in its own turn.
			SessionHistory.Step earlier = assertInstanceOf(SessionHistory.Activity.class, items.get(1)).steps().get(0);
			assertTrue(earlier.settledLater(), "the earlier step is settled: " + earlier);
			assertEquals(!complete, earlier.error());
			assertEquals("sent", tau.chat.ClaimCheck.unbacked("I've sent the report to Sam.", items.subList(1, 2)),
				"a call settled later does not back the reply written while it ran");
			SessionHistory.Activity late = assertInstanceOf(SessionHistory.Activity.class, items.get(3));
			assertEquals(List.of(new SessionHistory.Step(true, "email_send",
				complete ? SessionHistory.renderContent(Maps.of("sent", true)) : "Refused: no mail account", !complete, null)), late.steps());
			assertEquals("I've sent the report to Sam.", ((SessionHistory.Message) items.get(4)).text());

			// The claim's turn, as the chat takes it: back to the owner's last message.
			List<SessionHistory.Item> turn = new java.util.ArrayList<>(items.subList(1, 4));
			assertEquals(complete ? null : "sent", tau.chat.ClaimCheck.unbacked("I've sent the report to Sam.", turn),
				complete ? "a completed outcome backs the claim" : "a failed outcome backs nothing");
		}
		// A marked turn that is not an outcome record still shows as itself.
		assertNull(SessionHistory.lateOutcome(convex.core.data.Strings.create("plain text")));
		assertNull(SessionHistory.lateOutcome(Maps.of("toolName", "x")), "no status, no outcome");
	}

	/** The venue's own context deliveries are kept, as steps from Home, beside the agent's own. */
	@Test
	void venueDeliveriesAreStepsFromHome() {
		String pinned = covia.adapter.agent.ContextAssembler.PINNED_CONTEXT_TOOL;
		ACell conversation = Vectors.of(
			Maps.of("role", "user", "content", "Hello.", "ts", 1000L),
			Maps.of("role", "assistant", "content", "", "toolCalls", Vectors.of(Maps.of("id", "p1", "name", pinned, "arguments", Maps.empty()))),
			Maps.of("role", "tool", "id", "p1", "name", pinned, "content", Vectors.of(Maps.of("value", "note"))),
			Maps.of("role", "assistant", "content", "Hi.", "ts", 1001L),
			Maps.of("role", "user", "content", "Look it up.", "ts", 1002L),
			Maps.of("role", "assistant", "content", "", "toolCalls", Vectors.of(
				Maps.of("id", "p2", "name", pinned, "arguments", Maps.empty()),
				Maps.of("id", "c1", "name", "http_get", "arguments", Maps.empty()))),
			Maps.of("role", "tool", "id", "p2", "name", pinned, "content", Vectors.of(Maps.of("value", "note"))),
			Maps.of("role", "tool", "id", "c1", "name", "http_get", "content", "ok"),
			Maps.of("role", "assistant", "content", "Found it.", "ts", 1003L));
		ACell agent = Maps.of("sessions", Maps.of(Blob.fromHex("0f02"),
			Maps.of("frames", Vectors.of(Maps.of("conversation", conversation)))));
		List<SessionHistory.Item> items = SessionHistory.snapshotOf(agent, "0f02").items();

		assertEquals(6, items.size(), "nothing is dropped: " + items);
		SessionHistory.Activity first = assertInstanceOf(SessionHistory.Activity.class, items.get(1));
		assertTrue(first.steps().stream().allMatch(SessionHistory::fromHome));
		SessionHistory.Activity work = assertInstanceOf(SessionHistory.Activity.class, items.get(4));
		assertEquals(List.of(true, false), work.steps().stream().map(SessionHistory::fromHome).toList());
		assertEquals("ok", work.steps().get(1).detail());
	}

	@Test
	void aRequestedTaskIsTitledAndShownByItsTask() {
		// A scheduled or delegated request arrives as the agent:request input, its instructions under task.
		ACell conversation = Vectors.of(
			Maps.of("role", "user", "content", Maps.of("task", "Daily Moltbook check-in\nLoad the skill first."),
				"source", "request", "ts", 1000L),
			Maps.of("role", "assistant", "content", "Check-in done.", "ts", 1001L));
		ACell record = Maps.of("sessions", Maps.of(Blob.fromHex("0e01"),
			Maps.of("frames", Vectors.of(Maps.of("conversation", conversation)))));
		assertEquals("Daily Moltbook check-in", SessionHistory.sessionsOf(record).get(0).title());
		assertTrue(SessionHistory.sessionsOf(record).get(0).task(), "listed as a task");
		assertEquals(new SessionHistory.Message("user", "Daily Moltbook check-in\nLoad the skill first.", null, false, true),
			SessionHistory.snapshotOf(record, "0e01").items().get(0), "marked as a request, not words typed here");
	}

	/** A session that began as an agent request, as a schedule sends one, is a task; a chat is not. */
	@Test
	void tellsTasksFromChatsByHowTheyBegan() throws Exception {
		String userDID = Identity.of("task-teller").userDID(venue.did());
		Venue client = venue.clientAs(userDID);
		AppConfig.Chat chat = new AppConfig.Chat("task-agent",
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user.");
		String chatted = new ChatSession(client, chat, "Teller").send("a chat").sessionId();
		ACell result = client.invoke("v/ops/agent/request", Maps.of(Fields.AGENT_ID, "task-agent",
			Fields.INPUT, Maps.of("task", "a scheduled check-in"))).get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
			.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		assertNotNull(result);

		List<SessionHistory.Session> list = SessionHistory.listSessions(client, "task-agent");
		assertEquals(2, list.size());
		SessionHistory.Session task = list.stream().filter(s -> !s.sessionId().equals(chatted)).findFirst().orElseThrow();
		assertTrue(task.task(), "the request began a task");
		assertEquals("a scheduled check-in", task.title());
		assertFalse(list.stream().filter(s -> s.sessionId().equals(chatted)).findFirst().orElseThrow().task(),
			"the chat is not one");

		// Chats by default; the open conversation stays listed whatever the filter.
		assertEquals(List.of(chatted), ids(ConversationList.shown(list, ConversationList.Show.CHATS, null)));
		assertEquals(List.of(task.sessionId()), ids(ConversationList.shown(list, ConversationList.Show.TASKS, null)));
		assertEquals(2, ConversationList.shown(list, ConversationList.Show.ALL, null).size());
		assertEquals(2, ConversationList.shown(list, ConversationList.Show.CHATS, task.sessionId()).size());
	}

	private static List<String> ids(List<SessionHistory.Session> sessions) {
		return sessions.stream().map(SessionHistory.Session::sessionId).toList();
	}

	@Test
	void noConversationForAnUnusedAgent() {
		String userDID = Identity.of("nobody").userDID(venue.did());
		assertNull(SessionHistory.loadLatest(venue.clientAs(userDID), "never-created"),
			"an agent with no sessions has no conversation");
	}

	@Test
	void onlyAMessageSentHereIsCaptionedAsSpokenHere() throws Exception {
		AString owner = Strings.create(Identity.of("caption-owner").userDID(venue.did()));
		Venue client = venue.clientAs(owner.toString());
		ChatSession s = new ChatSession(client, new AppConfig.Chat("captions", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo the user."), "Captions");
		s.send(Voice.spoken("said here", null, false, Voice.Sent.PAUSE), sid -> {
		});
		covia.venue.RequestContext token = tokenOf(owner, "outside");
		venue.engine().jobs().invokeInternal("v/ops/agent/chat", Maps.of("agentId", "captions", "message",
			Maps.of("text", "sent in", "via", Maps.of("channel", "voice"))), token).get(20, java.util.concurrent.TimeUnit.SECONDS);

		java.util.Map<String, String> captions = new java.util.HashMap<>();
		for (SessionHistory.Session each : SessionHistory.listSessions(client, "captions")) {
			for (SessionHistory.Item it : SessionHistory.load(client, "captions", each.sessionId()).items()) {
				if (it instanceof SessionHistory.Message m && "user".equals(m.role())) captions.put(m.text(), m.origin() + (m.claimed() ? ", claimed" : ""));
			}
		}
		assertEquals(java.util.Map.of("said here", "Voice", "sent in", "outside"), captions);

		ACell content = Maps.of("text", "x", "via", Maps.of("channel", "inbox"));
		AString agent = covia.grid.Principals.agentDID(owner, Strings.create("other"));
		ACell direct = Maps.of("principal", agent, "direct", true);
		assertTrue(SessionHistory.claimed(Maps.of("caller", agent, "route", Vectors.of(direct)), content, null),
			"another agent's message is not the owner's answer");
		assertTrue(SessionHistory.claimed(Maps.of("caller", owner, "route", Vectors.empty()), content, null),
			"nor is one the venue cannot say the way of");
	}

	/** A request made with a new access token of {@code user}'s, called {@code name}. */
	private static covia.venue.RequestContext tokenOf(AString user, String name) {
		covia.venue.Engine engine = venue.engine();
		return engine.tokenContext(engine.tokens().lookup(new Tokens(engine, user).create(name, TokenPreset.UNRESTRICTED.scope("any")).bearer()));
	}

	/** The caption names what the venue recorded, whatever the message's own words and details say. */
	@Test
	void aCaptionComesFromTheVenuesRecordOfTheMessage() throws Exception {
		AString owner = Strings.create(Identity.of("record-owner").userDID(venue.did()));
		Venue client = venue.clientAs(owner.toString());
		new ChatSession(client, new AppConfig.Chat("recorded", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo the user."), "Recorded").ensureAgent();
		covia.venue.Engine engine = venue.engine();
		covia.venue.RequestContext token = tokenOf(owner, "scout");
		covia.venue.RequestContext self = engine.context(owner);
		AString agent = Strings.create("agent");
		// A channel as its adapter records one: the message's own content is the sender's text alone.
		java.util.function.Function<String, covia.venue.RequestContext> discord = handle -> self.via(Strings.create("discord"),
			ChannelAuthentication.step(Maps.of("authentication", Maps.of("binding", owner + "/discord/bot", "details",
				ChannelAuthentication.Channel.of("discord", ChannelAuthentication.PROVIDER_SESSION,
					ChannelAuthentication.sender("42", handle, "Mum"),
					ChannelAuthentication.chat("7", ChannelAuthentication.DIRECT, "family")).details()))));
		String heading = "[Tasks assigned to you]\n- Task 0x01 (from: your owner via token (access token x/token/claude-code, 1 Jan)): ";
		// Another user the owner lets write to this agent, whose token has the name of one of the owner's.
		AString other = Strings.create(Identity.of("record-other").userDID(venue.did()));
		engine.getVenueState().users().ensure(other.toString());
		engine.jobs().invokeInternal("v/ops/agent/update", Maps.of("agentId", "recorded", "config", Maps.of("accepts", "anyone")),
			covia.venue.RequestContext.of(owner)).get(20, java.util.concurrent.TimeUnit.SECONDS);
		covia.venue.RequestContext others = tokenOf(other, "scout");
		// One of another venue's users, with the owner's name
		AString from = Strings.create(Identity.of("record-owner").userDID("did:key:z6MkpTHR8VNsBxYAAWHut2Geadd9jSwuBV8xRoAnwWsdvktH"));
		engine.getVenueState().users().ensure(from.toString());

		record Sent(String operation, covia.venue.RequestContext as, String text, String via, String origin, boolean claimed) {
		}
		List<Sent> all = List.of(
			new Sent("v/ops/agent/request", token, "task by token", null, "scout", false),
			new Sent("v/ops/agent/request", token, heading + "headed task by token", null, "scout", false),
			new Sent("v/ops/agent/request", self, heading + "headed task", null, null, false),
			new Sent("v/ops/agent/chat", token, "chat by token", null, "scout", false),
			new Sent("v/ops/agent/chat", token, "details by token", "discord", "scout", false),
			new Sent("v/ops/agent/chat", others, "chat by another's token", null, "user record-other's scout", false),
			new Sent("v/ops/agent/chat", engine.requestContext(other, null), "chat by another user", null, "user record-other", false),
			new Sent("v/ops/agent/chat", engine.requestContext(other, null), "voice of another user", "voice", "user record-other", false),
			new Sent("v/ops/agent/chat", engine.requestContext(Strings.create(venue.did()), null), "chat by the operator", null, "your Home", false),
			new Sent("v/ops/agent/chat", engine.requestContext(from, null), "chat by a user from elsewhere", null, "another user", false),
			new Sent("v/ops/agent/chat", self, heading + "headed chat", null, null, false),
			new Sent("v/ops/agent/chat", self, "details alone", "discord", "Discord · Mum", true),
			new Sent("v/ops/agent/chat", self.via(agent, Maps.empty()), "details by agent", "agent", "Agent · Mum", true),
			new Sent("v/ops/agent/chat", self, "details in process", "direct", "Direct · Mum", true),
			new Sent("v/ops/agent/chat", discord.apply("quark"), "from a channel", null, "Discord · direct · quark", false),
			new Sent("v/ops/agent/chat", discord.apply("not a handle"), "from an odd handle", null, "Discord · direct · 42", false),
			new Sent("v/ops/agent/chat", discord.apply("quark").via(agent, Maps.empty()), "handed on since", null,
				"Discord · direct · quark", false));
		for (Sent s : all) {
			ACell content = (s.via() == null) ? Strings.create(s.text())
				: Maps.of("text", s.text(), "via", Maps.of("channel", s.via(), "from", Maps.of("username", "Mum")));
			engine.jobs().invokeInternal(s.operation(), Maps.of("agentId", owner + "/g/recorded",
				s.operation().endsWith("request") ? "input" : "message", content, "wait", true), s.as())
				.get(20, java.util.concurrent.TimeUnit.SECONDS);
		}

		java.util.Map<String, SessionHistory.Message> shown = new java.util.HashMap<>();
		for (SessionHistory.Session each : SessionHistory.listSessions(client, "recorded")) {
			for (SessionHistory.Item it : SessionHistory.snapshotOf(venue.agentRecord(owner.toString(), "recorded"),
				each.sessionId(), owner.toString()).items()) {
				if (it instanceof SessionHistory.Message m && "user".equals(m.role())) shown.put(m.text(), m);
			}
		}
		assertAll(all.stream().map(s -> () -> {
			SessionHistory.Message m = shown.get(s.text());
			assertNotNull(m, s.text() + " is shown");
			assertEquals(s.origin(), m.origin(), s.text());
			assertEquals(s.claimed(), m.claimed(), s.text());
		}));
		List<SessionHistory.Message> lists = shown.values().stream()
			.filter(m -> all.stream().noneMatch(s -> s.text().equals(m.text()))).toList();
		assertFalse(lists.isEmpty(), "the venue's own list of a request's tasks is a turn too");
		for (SessionHistory.Message m : lists) assertEquals("your Home", m.origin(), m.text());
	}

	/** In a chat with one of the venue's own agents the account is the venue, and the owner's token still isn't a stranger's. */
	@Test
	void theOwnersTokenIsNamedAsTheirsInAGodsChat() throws Exception {
		AString owner = Strings.create(Identity.of("god-asker").userDID(venue.did())), home = Strings.create(venue.did());
		ACell turn = Maps.of("role", "user", "content", "hello", "source", "chat", "route",
			tokenOf(owner, "scout").getRoute());
		assertEquals("user god-asker's scout", SessionHistory.origin(turn, Strings.create("hello"), home));
		assertEquals("scout", SessionHistory.origin(turn, Strings.create("hello"), owner));
		assertEquals("scout", SessionHistory.origin(turn, Strings.create("hello"), null), "nobody's, when whose agent it is isn't known");
	}

	/** Only a session's latest turn counts, and it is told apart from a reply by the venue's words or its stopped agent. */
	@Test
	void aSessionsFailedTurnIsReadFromTheAgentsTimeline() {
		Blob a = Blob.fromHex("0a"), b = Blob.fromHex("0b");
		String sid = tau.Ids.text(a), error = "Transition failed: no model", fault = "The turn failed: unexpected X in Y";
		AString timeline = Strings.create("timeline");
		AMap<AString, ACell> idle = Maps.of(Fields.STATUS, "SLEEPING");

		assertEquals(new SessionHistory.FailedTurn(10, 20, 25, error, FailureCode.NONE), SessionHistory.failedTurn(idle.assoc(timeline,
			Vectors.of(turn(a, 10, "Here you are"), turn(a, 20, error), turn(b, 30, "Fine"))), sid));
		assertNull(SessionHistory.failedTurn(idle.assoc(timeline, Vectors.of(turn(a, 10, error), turn(a, 20, "Fine"))), sid));
		assertNull(SessionHistory.failedTurn(idle, sid), "no turn yet");

		var faulted = idle.assoc(timeline, Vectors.of(turn(a, 10, fault)));
		assertNull(SessionHistory.failedTurn(faulted, sid), "the same words from an agent that wasn't stopped are its reply");
		assertEquals(fault, SessionHistory.failedTurn(faulted.assoc(Fields.STATUS, Strings.create("SUSPENDED"))
			.assoc(Fields.ERROR, Strings.create(fault)), sid).error());

		AMap<AString, ACell> failed = Maps.of(Fields.SESSION_ID, a, "start", 20, "end", 25, Fields.RESULT, "odd", Fields.FAILED, true,
			Fields.ERROR_CODE, "model:declined", Fields.INFO, Maps.of(Fields.MODEL, "m1"));
		SessionHistory.FailedTurn marked = SessionHistory.failedTurn(idle.assoc(timeline, Vectors.of(failed)), sid);
		assertEquals("odd", marked.error(), "a turn marked failed is one, whatever its words");
		assertEquals("model:declined", marked.code().code());
		assertEquals("m1", marked.code().fact(Fields.MODEL));
		assertNull(SessionHistory.failedTurn(idle.assoc(timeline, Vectors.of(failed.assoc(Fields.CANCELLED, CVMBool.TRUE))), sid),
			"a turn someone stopped did not fail");
	}

	private static ACell turn(Blob session, long start, String result) {
		return Maps.of(Fields.SESSION_ID, session, "start", start, "end", start + 5, Fields.RESULT, result);
	}

	@Test
	void aFailedTurnAnswersTheMessageItWasTheFirstToBeginAfter() {
		var turn = new SessionHistory.FailedTurn(10, 20, 25, "x", FailureCode.NONE);
		assertTrue(turn.answers(15));
		assertTrue(turn.answers(20));
		assertFalse(turn.answers(5), "an earlier turn answered that one");
		assertFalse(turn.answers(22), "sent while it ran");
	}

	@Test
	void makingAnAgentLeavesNoFailedJob() throws Exception {
		String did = Identity.of("first-chat").userDID(venue.did());
		new ChatSession(venue.clientAs(did), new AppConfig.Chat("made-here", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo the user."), "Tester").send("hello");
		var jobs = venue.engine().jobs().getJobs(covia.venue.RequestContext.of(Strings.create(did)));
		for (long i = 0; i < jobs.count(); i++) {
			assertNotEquals("FAILED", String.valueOf(RT.getIn(jobs.entryAt(i).getValue(), Fields.STATUS)),
				() -> "every job in a new owner's Record: " + jobs);
		}
	}
}
