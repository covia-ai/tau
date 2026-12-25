package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import com.sun.net.httpserver.HttpServer;

import convex.core.data.ACell;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.venue.Engine;
import covia.venue.RequestContext;

/** The daily look for a new version, against a stand-in for GitHub: when it asks, what it sends, and what the owner is told. */
@Execution(ExecutionMode.SAME_THREAD) // the stand-in is set on the shared venue, one test at a time
class UpdateCheckTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@TempDir
	Path home;

	private final AtomicLong now = new AtomicLong(1_800_000_000_000L);
	private final List<Set<String>> asked = new CopyOnWriteArrayList<>();
	private final AtomicBoolean unlocked = new AtomicBoolean(true);
	private volatile int status = 200;
	private volatile String body = release("v1.0.1");
	private volatile String location;
	private HttpServer github;
	private Engine engine;
	private String owner;
	private Prefs prefs;

	private static String release(String tag) {
		return "{\"tag_name\": \"" + tag + "\", \"html_url\": \"https://elsewhere.example/\"}";
	}

	@BeforeEach
	void standIn(TestInfo info) throws Exception {
		github = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		github.createContext("/", exchange -> {
			asked.add(exchange.getRequestHeaders().entrySet().stream()
				.map(e -> e.getKey().toLowerCase(java.util.Locale.ROOT) + "=" + String.join(",", e.getValue())).collect(Collectors.toSet()));
			byte[] out = body.getBytes(StandardCharsets.UTF_8);
			boolean away = location != null && exchange.getRequestURI().getPath().equals("/latest");
			if (away) exchange.getResponseHeaders().add("Location", location);
			exchange.sendResponseHeaders(away ? 301 : status, out.length);
			exchange.getResponseBody().write(out);
			exchange.close();
		});
		github.start();
		engine = shared.venue().engine();
		shared.venue().tau().releases = new Releases(at("/latest"));
		owner = Identity.of("updates-" + info.getTestMethod().orElseThrow().getName()).userDID(shared.venue().did());
		engine.getVenueState().users().ensure(owner);
		prefs = Prefs.load(home);
	}

	@AfterEach
	void stop() {
		github.stop(0);
		shared.venue().tau().releases = new Releases();
	}

	private URI at(String path) {
		return URI.create("http://127.0.0.1:" + github.getAddress().getPort() + path);
	}

	private UpdateCheck check(String version) {
		return new UpdateCheck(prefs, version, () -> unlocked.get() ? new UpdateCheck.Home(engine, owner) : null, now::get);
	}

	private void nextDay(UpdateCheck check) throws Exception {
		now.addAndGet(UpdateCheck.EVERY_MILLIS);
		check.checkIfDue();
	}

	private List<Notifications.Notice> told() {
		return new Notifications.Source(engine, owner, owner).project().notices();
	}

	@Test
	void aNewVersionLeavesOneNoticeWithItsPage() throws Exception {
		UpdateCheck check = check("1.0.0");
		check.checkIfDue();
		Notifications.Notice notice = told().get(0);
		assertEquals(Notifications.Kind.NEWS, notice.kind());
		assertEquals(Notifications.Sender.TAU, notice.sender());
		assertEquals("https://github.com/covia-ai/tau/releases/tag/v1.0.1", notice.link(), "made from the version, never the answer's own link");

		// Once cleared it stays cleared, until there is a newer one.
		Notifications.withdraw(engine, owner, UpdateCheck.KEY);
		nextDay(check);
		assertEquals(2, asked.size());
		assertEquals(List.of(), told());
		body = release("v1.1.0");
		nextDay(check);
		body = release("v1.2.0");
		nextDay(check);
		assertEquals(List.of("https://github.com/covia-ai/tau/releases/tag/v1.2.0"),
			told().stream().map(Notifications.Notice::link).toList(), "the newest takes the last one's place");
	}

	@Test
	void theNoticeGoesOnceItIsInstalledOrWithdrawn() throws Exception {
		check("1.0.0").checkIfDue();
		assertEquals(1, told().size());
		UpdateCheck upgraded = check("1.0.1");
		upgraded.setOn(false);
		upgraded.checkIfDue();
		assertEquals(List.of(), told(), "with no need to ask, or to be allowed to");
		assertEquals(1, asked.size());

		upgraded.setOn(true);
		body = release("v1.0.2");
		nextDay(upgraded);
		assertEquals(1, told().size());
		body = release("v1.0.1");
		nextDay(upgraded);
		assertEquals(List.of(), told(), "that release is no longer there");
	}

	@Test
	void itAsksAtMostOnceADayAcrossRestarts() throws Exception {
		status = 503;
		check("1.0.0").checkIfDue();
		now.addAndGet(UpdateCheck.EVERY_MILLIS - 1);
		prefs = Prefs.load(home);
		check("1.0.0").checkIfDue();
		assertEquals(1, asked.size(), "a failure counts as the day's look");
		now.addAndGet(1);
		check("1.0.0").checkIfDue();
		assertEquals(2, asked.size());
		now.addAndGet(-10 * UpdateCheck.EVERY_MILLIS);
		check("1.0.0").checkIfDue();
		assertEquals(3, asked.size(), "a last look in the future is a clock put right");
	}

	@Test
	void nothingIsAskedWhenOffLockedOrADevelopmentBuild() throws Exception {
		UpdateCheck check = check("1.0.0");
		check.setOn(false);
		check.checkIfDue();
		check.setOn(true);
		unlocked.set(false);
		check.checkIfDue();
		unlocked.set(true);
		for (String version : List.of("1.0.0-SNAPSHOT", "unknown")) {
			assertFalse(check(version).applies());
			check(version).checkIfDue();
		}
		assertEquals(0, asked.size());
		check.checkIfDue();
		assertEquals(1, asked.size(), "and none of those used up the day's look");
	}

	@Test
	void theRequestSaysNothingOfWhoAsks() throws Exception {
		check("1.0.0").checkIfDue();
		Set<String> headers = asked.get(0);
		assertTrue(headers.contains("user-agent=Tau"), headers.toString());
		Set<String> names = headers.stream().map(h -> h.substring(0, h.indexOf('='))).collect(Collectors.toSet());
		assertEquals(Set.of("user-agent", "accept"), names.stream()
			.filter(n -> !Set.of("host", "connection", "upgrade", "http2-settings", "content-length").contains(n)).collect(Collectors.toSet()));
	}

	@Test
	void eachLookIsInTheRecord() throws Exception {
		status = 404; // no release yet
		check("1.0.0").checkIfDue();
		github.stop(0); // offline
		nextDay(check("1.0.0"));
		assertEquals(List.of(), told());
		var jobs = engine.jobs().getJobs(RequestContext.of(Strings.create(owner)));
		List<Departures.Step> steps = Departures.fromJobs(jobs, owner, Departures.Lookup.NONE);
		assertEquals(2, steps.size());
		for (Departures.Step step : steps) {
			assertEquals("api.github.com", step.destination());
			assertEquals(Departures.UPDATE_CHECK, step.agent());
		}
		for (long i = 0; i < jobs.count(); i++) {
			assertEquals("COMPLETE", String.valueOf(RT.getIn(jobs.entryAt(i).getValue(), "status")),
				"being offline is no failed job");
		}
	}

	@Test
	void anAnswerThatIsNotAReleaseTellsNothing() throws Exception {
		UpdateCheck check = check("1.0.0");
		for (String odd : List.of("", "[".repeat(500_000), "not json", "[]", "{}", "{\"tag_name\": 7}", release("v2.0.0-rc.1"), release("nightly"),
				release("v2.0.0/../../evil"), release("v99999999999.0.0"))) {
			body = odd;
			nextDay(check);
			assertEquals(List.of(), told());
		}
	}

	@Test
	void aRenamedRepositoryIsFollowedOnItsOwnHostOnly() throws Exception {
		location = at("/repositories/1/latest").toString();
		assertEquals("1.0.1", new Releases(at("/latest")).latest());
		location = "http://localhost:" + github.getAddress().getPort() + "/elsewhere";
		int before = asked.size();
		assertThrows(java.io.IOException.class, () -> new Releases(at("/latest")).latest());
		assertEquals(before + 1, asked.size(), "nothing was sent there");
	}

	@Test
	void nobodyElseCanMakeTheCheck() throws Exception {
		check("1.0.0").checkIfDue();
		var me = RequestContext.of(Strings.create(owner));
		ACell used = RT.getIn(engine.jobs().getJobs(me).entryAt(0).getValue(), "input");
		assertNotNull(RT.getIn(used, "ticket"));
		for (RequestContext who : List.of(me, RequestContext.ofAgent(Strings.create(owner), Strings.create("scout")))) {
			for (ACell input : List.of(Maps.of("ticket", "guess"), used)) {
				Exception refused = assertThrows(Exception.class,
					() -> engine.jobs().invokeOperation(UpdateCheck.OP, input, who).awaitResult(5000));
				assertTrue(String.valueOf(refused.getMessage()).contains(Departures.DENIED), refused.toString());
			}
		}
		assertEquals(1, asked.size());
		assertEquals(1, Departures.fromJobs(engine.jobs().getJobs(me), owner, Departures.Lookup.NONE).size(),
			"what was refused sent nothing");
	}

	@Test
	void aClearedNoticeStaysClearedWhenItsReleaseComesAndGoes() throws Exception {
		UpdateCheck check = check("1.0.0");
		check.checkIfDue();
		Notifications.withdraw(engine, owner, UpdateCheck.KEY);
		status = 404;
		nextDay(check);
		status = 200;
		nextDay(check);
		assertEquals(List.of(), told());
	}

	@Test
	void anOldNoticeGoesEvenWithoutThePreferences() throws Exception {
		check("1.0.0").checkIfDue();
		assertEquals(1, told().size());
		java.nio.file.Files.delete(home.resolve("prefs.properties"));
		prefs = Prefs.load(home);
		check("1.0.1").checkIfDue();
		assertEquals(List.of(), told());
	}

	@Test
	void versionsAreCompared() {
		assertTrue(Releases.newer("1.0.1", "1.0.0"));
		assertTrue(Releases.newer("1.10.0", "1.9.9"), "as numbers, not text");
		assertTrue(Releases.newer("1.0.0", "1.0.0-rc.1"), "a candidate hears of its release");
		assertFalse(Releases.newer("1.0.0", "1.0.0"));
		assertFalse(Releases.newer("1.0.0", "1.0.1"));
		assertFalse(Releases.newer("1.0.0", "1.0.1-rc.1"));
		assertFalse(Releases.newer("1.0.1", "unknown"));
		assertTrue(Releases.published("1.0.0-rc.1"));
		assertNotEquals(Releases.published("1.0.0"), Releases.published("1.0.0-SNAPSHOT"));
	}
}
