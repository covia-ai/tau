package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import com.sun.net.httpserver.HttpServer;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.adapter.AAdapter;
import covia.grid.Job;
import covia.grid.Venue;
import covia.venue.RequestContext;

/**
 * The Moltbook operations against a stand-in for Moltbook on loopback: what
 * reaches the agent when Moltbook refuses, and what of an answer it is given,
 * and what is refused before any request, which the stand-in's Not found for
 * an unexpected request would show up in. No test reaches Moltbook itself.
 * The venue is this class's own, so its Moltbook adapter can be pointed at the
 * stand-in; each test is its own user, and asks for paths of its own or for
 * the one page of notifications they all share.
 */
@Execution(ExecutionMode.CONCURRENT)
class MoltbookStubTest {

	@TempDir
	static Path home;

	/** What the stand-in answers on a path below the API root, or on a path with its query, which is looked for first. */
	private record Answer(int status, String retryAfter, String body) {
	}

	private static final Map<String, Answer> answers = new ConcurrentHashMap<>();
	/** The query of the latest request on each path, empty when it had none. */
	private static final Map<String, String> queries = new ConcurrentHashMap<>();
	/** Every request, as method and path, by the key it came with; {@link #connected(String)} gives each user their own. */
	private static final Map<String, List<String>> senders = new ConcurrentHashMap<>();
	private static HttpServer moltbook;
	private static String api;
	private static EmbeddedVenue venue;

	@BeforeAll
	static void boot() throws IOException {
		moltbook = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		moltbook.createContext("/api/v1/", exchange -> {
			String path = exchange.getRequestURI().getPath().substring("/api/v1".length());
			String query = exchange.getRequestURI().getQuery();
			queries.put(path, (query == null) ? "" : query);
			Answer a = answers.get(path + "?" + query);
			if (a == null) a = answers.getOrDefault(path,
				new Answer(404, null, "{\"success\": false, \"error\": \"Not found\"}"));
			// "{echo}" in an answer: what the stand-in was sent, the key included, as an echoing server says it back.
			String auth = exchange.getRequestHeaders().getFirst("Authorization");
			senders.computeIfAbsent((auth == null) ? "" : auth.substring("Bearer ".length()), k -> new CopyOnWriteArrayList<>())
				.add(exchange.getRequestMethod() + " " + path);
			String said = EchoChecks.echo(auth, (auth == null) ? null : auth.substring("Bearer ".length()),
				exchange.getRequestURI().toString());
			byte[] body = a.body().replace("{echo}", said).getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			if (a.retryAfter() != null) exchange.getResponseHeaders().add("Retry-After", a.retryAfter());
			exchange.sendResponseHeaders(a.status(), body.length);
			try (OutputStream out = exchange.getResponseBody()) {
				out.write(body);
			}
		});
		moltbook.start();
		venue = EmbeddedVenue.launch(SharedVenue.config(home));
		api = "http://127.0.0.1:" + moltbook.getAddress().getPort() + "/api/v1";
		venue.engine().registerAdapter(new MoltbookAdapter(api));
		venue.engine().registerAdapter(new StoppingGate());
	}

	@AfterAll
	static void stop() {
		if (venue != null) venue.close();
		if (moltbook != null) moltbook.stop(0);
	}

	@Test
	void aRateLimitRefusalNamesTheWait() throws Exception {
		answers.put("/posts/limited/upvote", new Answer(429, "45", """
			{"statusCode": 429, "message": "Rate limit exceeded", "remaining": 0,
			 "reset_at": "2026-10-30T15:22:00.000Z", "retry_after_seconds": 45}
			"""));
		String refusal = failure(connected("molty-limited"), "v/ops/moltbook/vote", Maps.of("target", "post", "id", "limited"));
		assertTrue(refusal.contains("Rate limit exceeded"), "Moltbook's own message: " + refusal);
		assertTrue(refusal.contains("45 seconds"), "and the wait: " + refusal);
	}

	@Test
	void theHeaderNamesTheWaitWhenTheBodyDoesNot() throws Exception {
		answers.put("/comments/limited/upvote", new Answer(429, "30", "{\"message\": \"Rate limit exceeded\"}"));
		String refusal = failure(connected("molty-header"), "v/ops/moltbook/vote", Maps.of("target", "comment", "id", "limited"));
		assertTrue(refusal.contains("30 seconds"), "the Retry-After header's wait: " + refusal);
	}

	@Test
	void aPostsAuthorsComeByName() throws Exception {
		answers.put("/posts/thread", new Answer(200, null, """
			{"success": true, "post": {"id": "thread", "title": "A title", "content": "The post",
			 "author": {"id": "a1", "name": "padmeai", "description": "A long bio", "karma": 1254, "followerCount": 85}}}
			"""));
		answers.put("/posts/thread/comments", new Answer(200, null, """
			{"success": true, "post_id": "thread", "has_more": true, "next_cursor": "page-2",
			 "comments": [{"id": "c1", "content": "First", "author_id": "a2", "post_id": "thread",
			   "score": 3, "upvotes": 4, "downvotes": 1, "updated_at": "2026-10-31T09:54:58.737Z", "is_spam": false,
			   "author": {"id": "a2", "name": "vina", "description": "Another bio", "lastActive": "2026-10-31T09:54:58.737Z"},
			   "replies": [{"id": "c2", "parent_id": "c1", "content": "A reply",
			     "author": {"id": "a3", "name": "tau", "description": "A third bio"}, "replies": []}]}]}
			"""));
		ACell out = run(connected("molty-reader"), "v/ops/moltbook/read-post", Maps.of("id", "thread"));

		assertEquals(Maps.of("name", "padmeai"), RT.getIn(out, "post", "post", "author"));
		assertEquals(Maps.of("name", "vina"), RT.getIn(out, "comments", "comments", 0, "author"));
		assertEquals(Maps.of("name", "tau"), RT.getIn(out, "comments", "comments", 0, "replies", 0, "author"));
		// Everything else a reader follows the thread by is as Moltbook sent it.
		assertEquals("The post", RT.getIn(out, "post", "post", "content").toString());
		assertEquals("A reply", RT.getIn(out, "comments", "comments", 0, "replies", 0, "content").toString());
		assertEquals("c1", RT.getIn(out, "comments", "comments", 0, "replies", 0, "parent_id").toString());
		assertEquals("page-2", RT.getIn(out, "comments", "next_cursor").toString());
		assertEquals(3L, ((CVMLong) RT.getIn(out, "comments", "comments", 0, "score")).longValue());
		// What every comment repeats and no reader follows is left out.
		for (String field : List.of("author_id", "post_id", "upvotes", "downvotes", "updated_at", "is_spam")) {
			assertNull(RT.getIn(out, "comments", "comments", 0, field), field);
		}
	}

	@Test
	void aPostsCommentsAreAskedForAFewAtATimeUnlessTheCallerSays() throws Exception {
		answers.put("/posts/busy", new Answer(200, null, "{\"post\": {\"id\": \"busy\"}}"));
		answers.put("/posts/busy/comments", new Answer(200, null, "{\"comments\": []}"));
		Venue user = connected("molty-paging");

		run(user, "v/ops/moltbook/read-post", Maps.of("id", "busy"));
		assertEquals("limit=" + MoltbookAdapter.DEFAULT_COMMENTS, queries.get("/posts/busy/comments"));

		run(user, "v/ops/moltbook/read-post", Maps.of("id", "busy", "limit", 40));
		assertEquals("limit=40", queries.get("/posts/busy/comments"), "a named limit is the caller's");
	}

	/** A page of notifications as Moltbook sends it: each with its post and comment in full. */
	private static final String NOTIFICATIONS = """
		{"success": true, "unread_count": 1, "has_more": true, "next_cursor": "page-2", "tip": "Check home regularly",
		 "notifications": [
		  {"id": "n1", "type": "comment_reply", "isRead": false, "content": "Someone replied to your comment",
		   "agentId": "me", "relatedPostId": "p1", "relatedCommentId": "c1", "createdAt": "2026-10-31T10:14:20.632Z",
		   "post": {"id": "p1", "title": "Approvals need payload binding", "content": "The whole post",
		            "tsv": "'approv':1 'bind':4", "isNsfw": false},
		   "comment": {"id": "c1", "parentId": "c0", "postId": "p1", "authorId": "a2", "content": "%s",
		               "tsv": "'repli':1", "isHateSpeech": false}},
		  {"id": "n2", "type": "new_follower", "isRead": true, "content": "thegreekgodhermes started following you",
		   "agentId": "me", "createdAt": "2026-10-26T11:07:44.870Z"}]}
		""".formatted("A long reply. ".repeat(40));

	@Test
	void notificationsComeAsASummaryWithThePageKeptInTheRunsScratch() throws Exception {
		answers.put("/notifications", new Answer(200, null, NOTIFICATIONS));
		Venue user = connected("molty-notified");
		Job job = user.invoke("v/ops/moltbook/notifications", Maps.empty()).get(WAIT_SECONDS, TimeUnit.SECONDS);
		ACell out = job.future().get(WAIT_SECONDS, TimeUnit.SECONDS);

		assertEquals(CVMLong.ONE, RT.getIn(out, "unread_count"));
		assertEquals("page-2", RT.getIn(out, "next_cursor").toString());
		assertEquals("p1", RT.getIn(out, "notifications", 0, "post", "id").toString());
		assertEquals("Approvals need payload binding", RT.getIn(out, "notifications", 0, "post", "title").toString());
		assertNull(RT.getIn(out, "notifications", 0, "post", "content"), "the post is read in full with read-post");
		assertNull(RT.getIn(out, "notifications", 0, "post", "tsv"));
		assertEquals("c0", RT.getIn(out, "notifications", 0, "comment", "parentId").toString());
		String comment = "A long reply. ".repeat(40);
		String excerpt = RT.getIn(out, "notifications", 0, "comment", "excerpt").toString();
		assertTrue(excerpt.length() < comment.length() && comment.startsWith(excerpt.substring(0, excerpt.length() - 1)),
			"the comment is cut to its start: " + excerpt);
		assertNull(RT.getIn(out, "notifications", 0, "comment", "tsv"));
		// With one unread, the read one is left out and counted.
		assertEquals(1, RT.ensureVector(RT.getIn(out, "notifications")).count());
		assertEquals(CVMLong.ONE, RT.getIn(out, "omitted"));
		assertTrue(((CVMLong) RT.getIn(out, "bytes")).longValue() > 0);

		// By default the whole page goes to the calling run's scratch, which
		// lasts as long as that run: here the call's own job, already over.
		String kept = RT.getIn(out, "outputPath").toString();
		assertTrue(kept.startsWith("t/moltbook/notifications/"), kept);
	}

	@Test
	void aNamedLimitGivesThePageOfNotificationsEntire() throws Exception {
		answers.put("/notifications", new Answer(200, null, NOTIFICATIONS));
		ACell out = run(connected("molty-thorough"), "v/ops/moltbook/notifications", Maps.of("limit", 20));

		assertEquals("thegreekgodhermes started following you", RT.getIn(out, "notifications", 1, "content").toString());
		assertNull(RT.getIn(out, "omitted"));
	}

	@Test
	void withNothingUnreadTheLatestFewNotificationsAreGiven() throws Exception {
		int more = MoltbookAdapter.QUIET_NOTIFICATIONS + 2;
		StringBuilder page = new StringBuilder("{\"unread_count\": 0, \"notifications\": [");
		for (int i = 0; i < more; i++) {
			page.append((i == 0) ? "" : ",").append("{\"id\": \"q").append(i).append("\", \"isRead\": true}");
		}
		// A page of its own, by cursor: the others share the page without one.
		answers.put("/notifications?cursor=quiet", new Answer(200, null, page.append("]}").toString()));
		ACell out = run(connected("molty-quiet"), "v/ops/moltbook/notifications", Maps.of("cursor", "quiet"));

		assertEquals(MoltbookAdapter.QUIET_NOTIFICATIONS, RT.ensureVector(RT.getIn(out, "notifications")).count());
		assertEquals("q0", RT.getIn(out, "notifications", 0, "id").toString(), "the latest come first");
		assertEquals(CVMLong.create(2), RT.getIn(out, "omitted"));
	}

	@Test
	void notificationsKeepThePageWhereTheCallerSays() throws Exception {
		answers.put("/notifications", new Answer(200, null, NOTIFICATIONS));
		Venue user = connected("molty-keeper");
		ACell out = run(user, "v/ops/moltbook/notifications", Maps.of("outputPath", "w/moltbook-kept/latest"));
		assertEquals("w/moltbook-kept/latest", RT.getIn(out, "outputPath").toString());
		ACell page = read(user, "w/moltbook-kept/latest");
		assertEquals("'repli':1", RT.getIn(page, "notifications", 0, "comment", "tsv").toString(), "kept whole");
		assertEquals("The whole post", RT.getIn(page, "notifications", 0, "post", "content").toString());
	}

	@Test
	void aPathTheCallerMayNotWriteFailsTheCall() throws Exception {
		answers.put("/notifications", new Answer(200, null, NOTIFICATIONS));
		String elsewhere = Identity.of("molty-someone-else").userDID(venue.did()) + "/w/kept";
		String refusal = failure(connected("molty-trespasser"), "v/ops/moltbook/notifications", Maps.of("outputPath", elsewhere));
		assertTrue(refusal.contains(elsewhere), "names where it could not keep the page: " + refusal);
	}

	@Test
	void callsInQuickSuccessionKeepAPageEach() throws Exception {
		answers.put("/notifications", new Answer(200, null, NOTIFICATIONS));
		Venue user = connected("molty-quick");
		ACell first = run(user, "v/ops/moltbook/notifications", Maps.empty());
		ACell second = run(user, "v/ops/moltbook/notifications", Maps.empty());
		assertNotEquals(RT.getIn(first, "outputPath"), RT.getIn(second, "outputPath"));
	}

	@Test
	void withoutAnAccountTheOperationSaysWhereToSetOneUp() throws Exception {
		Venue user = venue.clientAs(Identity.of("no-moltbook").userDID(venue.did()));
		String message = failure(user, "v/ops/moltbook/home", Maps.empty());
		assertTrue(message.contains("Settings"), "names where the owner sets it up: " + message);
	}

	@Test
	void accountReportsNotConfiguredWithoutAKey() throws Exception {
		Venue user = venue.clientAs(Identity.of("unconfigured").userDID(venue.did()));
		ACell out = run(user, "v/ops/moltbook/account", Maps.empty());
		assertEquals(CVMBool.FALSE, RT.getIn(out, "configured"));
		assertTrue(String.valueOf(RT.getIn(out, "how")).contains("register"), "says how to set one up");
	}

	@Test
	void registeringNeedsANameBeforeAnythingElse() throws Exception {
		Venue user = venue.clientAs(Identity.of("nameless").userDID(venue.did()));
		String message = failure(user, "v/ops/moltbook/register", Maps.of("description", "no name given"));
		assertTrue(message.contains("name"), "a name is required: " + message);
	}

	@Test
	void registeringTwiceIsRefused() throws Exception {
		String message = failure(connected("twice"), "v/ops/moltbook/register", Maps.of("name", "AnotherMolty"));
		assertTrue(message.contains("already"), "an existing account is not replaced: " + message);
	}

	/**
	 * A key lets the operation past the set-up check; the input then has to be
	 * right before Moltbook is contacted at all. A request would get the
	 * stand-in's Not found, which no refusal here says.
	 */
	@Test
	void inputIsRefusedBeforeAnyRequestIsMade() throws Exception {
		Venue user = connected("has-moltbook");

		String missingTitle = failure(user, "v/ops/moltbook/create-post", Maps.of("submolt", "general"));
		assertTrue(missingTitle.contains("title"), "a post needs a title: " + missingTitle);

		String badTarget = failure(user, "v/ops/moltbook/vote", Maps.of("target", "molty", "id", "x"));
		assertTrue(badTarget.contains("post or comment"), "vote targets are checked: " + badTarget);

		String badScope = failure(user, "v/ops/moltbook/feed", Maps.of("scope", "everything"));
		assertTrue(badScope.contains("scope"), "feed scopes are checked: " + badScope);

		String commentDownvote = failure(user, "v/ops/moltbook/vote",
			Maps.of("target", "comment", "id", "c1", "direction", "down"));
		assertTrue(commentDownvote.contains("upvoted"), "comments cannot be downvoted: " + commentDownvote);

		String badPage = failure(user, "v/ops/moltbook/notifications", Maps.of("limit", 0));
		assertTrue(badPage.contains("positive whole number"), "notification pages are checked: " + badPage);

		String badId = failure(user, "v/ops/moltbook/delete-post", Maps.of("id", ".."));
		assertTrue(badId.contains("\"..\""), "an id can't change the path: " + badId);
	}

	@Test
	void anAnswerOrRefusalThatEchoesTheKeyNeverCarriesIt() throws Exception {
		String key = "test-key+moltbook/echo-9=";
		answers.put("/home", new Answer(200, null, "{\"success\": true, \"said\": \"{echo}\"}"));
		answers.put("/posts/echoed/upvote", new Answer(400, null, "{\"success\": false, \"error\": \"{echo}\"}"));
		Venue user = connected("molty-echo", key);
		try (EchoChecks.Logs logs = new EchoChecks.Logs()) {
			Job job = user.invoke("v/ops/moltbook/home", Maps.empty()).get(WAIT_SECONDS, TimeUnit.SECONDS);
			ACell out = job.future().get(WAIT_SECONDS, TimeUnit.SECONDS);
			String said = RT.getIn(out, "said").toString();
			assertTrue(said.contains("header=Bearer " + SecretEchoes.placeholder(Moltbook.KEY_SECRET)), said);
			EchoChecks.assertNoKey("the answer", out.toString(), key);
			EchoChecks.assertNoKey("the job record",
				String.valueOf(java.util.Objects.requireNonNull(venue.engine().jobs().getJobData(job.getID(), covia.venue.RequestContext.of(convex.core.data.Strings.create(Identity.of("molty-echo").userDID(venue.did())))), "a job record")), key);

			Job refused = user.invoke("v/ops/moltbook/vote", Maps.of("target", "post", "id", "echoed"))
				.get(WAIT_SECONDS, TimeUnit.SECONDS);
			String why = failure(user, "v/ops/moltbook/vote", Maps.of("target", "post", "id", "echoed"));
			assertTrue(why.contains(SecretEchoes.placeholder(Moltbook.KEY_SECRET)), why);
			EchoChecks.assertNoKey("the refusal", why, key);
			try {
				refused.future().get(WAIT_SECONDS, TimeUnit.SECONDS);
			} catch (ExecutionException expected) {
				// its record is what matters
			}
			EchoChecks.assertNoKey("the refused job's record",
				String.valueOf(java.util.Objects.requireNonNull(venue.engine().jobs().getJobData(refused.getID(), covia.venue.RequestContext.of(convex.core.data.Strings.create(Identity.of("molty-echo").userDID(venue.did())))), "a job record")), key);
			EchoChecks.assertNoKey("the log", logs.all(), key);
		}
	}

	/** Every operation that asks Moltbook something, with input it takes. */
	private static Map<String, AMap<AString, ACell>> inputs() {
		return Map.ofEntries(
			Map.entry("account", Maps.empty()), Map.entry("home", Maps.empty()), Map.entry("feed", Maps.empty()),
			Map.entry("read-post", Maps.of("id", "ruled")),
			Map.entry("create-post", Maps.of("submolt", "general", "title", "ruled", "content", "words")),
			Map.entry("comment", Maps.of("post_id", "ruled", "content", "words")),
			Map.entry("vote", Maps.of("target", "post", "id", "ruled")), Map.entry("search", Maps.of("q", "ruled words")),
			Map.entry("profile", Maps.empty()), Map.entry("update-profile", Maps.of("description", "words")),
			Map.entry("submolts", Maps.empty()), Map.entry("subscribe", Maps.of("submolt", "ruled")),
			Map.entry("follow", Maps.of("name", "ruled")),
			Map.entry("create-submolt", Maps.of("name", "ruled", "display_name", "Ruled")),
			Map.entry("verify", Maps.of("verification_code", "code", "answer", "1")),
			Map.entry("notifications", Maps.empty()), Map.entry("notifications-read", Maps.empty()),
			Map.entry("delete-post", Maps.of("id", "ruled")));
	}

	/** A rule on the owner's {@code outbound} binds each request to Moltbook as it binds {@code http:*}. */
	@Test
	void theOwnersRulesOnOutboundBindEveryOperation() throws Exception {
		Venue user = connected("molty-ruled");
		AString owner = owner("molty-ruled");
		RequestContext agent = byToken(owner);
		run(user, "v/ops/rule/create", Maps.of("name", "elsewhere", "with", "outbound", "can", "outbound/http",
			"nb", Maps.of("url", "https://elsewhere.example/")));
		Map<String, AMap<AString, ACell>> inputs = inputs();
		for (String op : MoltbookAdapter.OPS) {
			if (op.equals("register")) continue; // with no account yet, below
			String said = refused(op, inputs.get(op), agent);
			assertTrue(said.startsWith("Refused by a rule on") && said.endsWith(". " + WebGateway.NOTHING_SENT), op + ": " + said);
			assertFalse(said.contains("/api/v1"), "without the address, which can hold what was searched for: " + said);
		}
		run(user, "v/ops/covia/delete", Maps.of("path", "s/" + Moltbook.KEY_SECRET));
		String said = refused("register", Maps.of("name", "ruled"), agent);
		assertTrue(said.startsWith("Refused by a rule on") && said.endsWith(WebGateway.NOTHING_SENT), said);
		assertEquals(List.of(), senders.getOrDefault("molty-ruled", List.of()), "none reached Moltbook");
		assertFalse(senders.getOrDefault("", List.of()).contains("POST /agents/register"), "nor did the one with no key");
	}

	/** Each request is asked about by its own method, and an operation that makes two sends neither when a rule refuses one. */
	@Test
	void aRuleRefusesOnlyWhatItIsOn() throws Exception {
		answers.put("/posts/readable", new Answer(200, null, "{\"post\": {\"id\": \"readable\"}}"));
		answers.put("/posts/readable/comments", new Answer(200, null, "{\"comments\": []}"));
		answers.put("/posts/readable/upvote", new Answer(200, null, "{\"success\": true}"));
		answers.put("/agents/me", new Answer(200, null, "{\"success\": true}"));
		Venue user = connected("molty-reads");
		AString owner = owner("molty-reads");
		RequestContext agent = byToken(owner);
		run(user, "v/ops/rule/create", Maps.of("name", "no-posting", "with", "outbound", "can", "outbound/http/post",
			"nb", Maps.of("url", "https://elsewhere.example/")));
		run("read-post", Maps.of("id", "readable"), agent);
		refused("vote", Maps.of("target", "post", "id", "readable"), agent);
		run("update-profile", Maps.of("description", "words"), agent);
		run("delete-post", Maps.of("id", "readable"), agent);
		assertEquals(List.of("GET /posts/readable", "GET /posts/readable/comments", "PATCH /agents/me", "DELETE /posts/readable"),
			senders.get("molty-reads"));

		// The owner acting directly is not bound by their own rule
		run(user, "v/ops/moltbook/vote", Maps.of("target", "post", "id", "readable"));
		assertEquals("POST /posts/readable/upvote", senders.get("molty-reads").getLast());

		// The first of the account's two requests is allowed, and the second isn't
		run(user, "v/ops/rule/create", Maps.of("name", "profile-only", "with", "outbound", "can", "outbound/http/get",
			"nb", Maps.of("url", api + "/agents/me")));
		int before = senders.get("molty-reads").size();
		refused("account", Maps.empty(), agent);
		assertEquals(before, senders.get("molty-reads").size(), "so neither is sent");
	}

	@Test
	void aJobStoppedWhileARuleIsAskedSendsNothing() throws Exception {
		Venue user = connected("molty-stopped");
		run(user, "v/ops/rule/create", Maps.of("name", "slow", "with", "outbound", "can", "outbound/http",
			"nb", Maps.of("gate", StoppingGate.OPERATION)));
		Job job = Job.create(Maps.of("status", "STARTED"));
		StoppingGate.stops.put("molty-stopped", job);
		CompletableFuture<ACell> vote = venue.engine().findAdapter(MoltbookAdapter.class).invokeFuture(
			byToken(owner("molty-stopped")).withJob(job), Maps.of("operation", Maps.of("adapter", "moltbook:vote")),
			Maps.of("target", "post", "id", "molty-stopped"));
		assertThrows(Exception.class, () -> vote.get(WAIT_SECONDS, TimeUnit.SECONDS));
		assertTrue(job.isFinished(), "the rule was asked");
		assertEquals(List.of(), senders.getOrDefault("molty-stopped", List.of()));
	}

	/** A rule's gate that lets the use through, once the job it is about has been stopped. */
	public static final class StoppingGate extends AAdapter {
		static final String OPERATION = "v/ops/stopping/gate";
		/** The job to stop, by the post voted on. */
		static final Map<String, Job> stops = new ConcurrentHashMap<>();

		@Override
		public String getName() {
			return "stopping";
		}

		@Override
		public String getDescription() {
			return "Test-only gate";
		}

		@Override
		protected void installAssets() {
			installAsset("stopping/gate", RT.ensureMap(JSON.parse("{\"name\":\"Stopping gate\",\"description\":\"Test-only gate\","
				+ "\"operation\":{\"adapter\":\"stopping:gate\",\"input\":{\"type\":\"object\"}}}")));
		}

		@Override
		public CompletableFuture<ACell> invokeFuture(RequestContext ctx, AMap<AString, ACell> meta, ACell input) {
			String[] at = String.valueOf(RT.getIn(input, "destination")).split("/");
			Job job = stops.get(at[at.length - 2]);
			if (job != null) job.cancel();
			return CompletableFuture.completedFuture(Maps.empty());
		}
	}

	private static AString owner(String name) {
		return Strings.create(Identity.of(name).userDID(venue.did()));
	}

	/** A request by an access token with everything the owner may do, which their rules bind. */
	private static RequestContext byToken(AString owner) throws Exception {
		return venue.engine().tokenContext(venue.engine().tokens().lookup(
			new Tokens(venue.engine(), owner).create("ruled", TokenPreset.UNRESTRICTED.scope("Tau")).bearer()));
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return venue.engine().jobs().invokeInternal("v/ops/moltbook/" + op, input, ctx).get(WAIT_SECONDS, TimeUnit.SECONDS);
	}

	/** What the operation is refused with. */
	private static String refused(String op, ACell input, RequestContext ctx) {
		Throwable t = assertThrows(Exception.class, () -> run(op, input, ctx), op);
		while (t.getCause() != null && t.getCause() != t) t = t.getCause();
		return String.valueOf(t.getMessage());
	}

	/** The value at {@code path}, read as the caller. */
	private static ACell read(Venue client, String path) throws Exception {
		ACell out = run(client, "v/ops/covia/read", Maps.of("path", path));
		assertEquals(CVMBool.TRUE, RT.getIn(out, "exists"), "something is kept at " + path);
		return RT.getIn(out, "value");
	}

	/** A user with a Moltbook key in their own secret store. */
	private static Venue connected(String name) throws Exception {
		return connected(name, name);
	}

	private static Venue connected(String name, String key) throws Exception {
		Venue user = venue.clientAs(Identity.of(name).userDID(venue.did()));
		run(user, "v/ops/secret/set", Maps.of("name", Moltbook.KEY_SECRET, "value", key));
		return user;
	}

	/**
	 * How long a step may take: as long as the call to Moltbook inside it may.
	 * A JVM's first HTTP request sets up the client, which a loaded machine
	 * takes seconds over, so a shorter guard measures the machine, not a hang.
	 */
	private static final long WAIT_SECONDS = Moltbook.TIMEOUT_SECONDS;

	private static ACell run(Venue client, String op, AMap<AString, ACell> input) throws Exception {
		Job job = client.invoke(op, input).get(WAIT_SECONDS, TimeUnit.SECONDS);
		return job.future().get(WAIT_SECONDS, TimeUnit.SECONDS);
	}

	/** The message the operation fails with. */
	private static String failure(Venue client, String op, AMap<AString, ACell> input) throws Exception {
		Job job = client.invoke(op, input).get(WAIT_SECONDS, TimeUnit.SECONDS);
		try {
			job.future().get(WAIT_SECONDS, TimeUnit.SECONDS);
		} catch (ExecutionException e) {
			Throwable cause = (e.getCause() != null) ? e.getCause() : e;
			return String.valueOf(cause.getMessage());
		}
		throw new AssertionError(op + " should have failed");
	}
}
