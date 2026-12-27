package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpServer;

import convex.core.data.AString;
import convex.core.data.Strings;
import tau.model.Providers;

/** When each provider is asked for its models, what it is sent, and what becomes of its answer, against a stand-in. */
class ModelListsTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static final String KEY = "made-up-key";
	private static final String ONE = "{\"data\": [{\"id\": \"claude-one-1\"}]}", TWO = "{\"data\": [{\"id\": \"claude-two-2\"}]}";

	@TempDir
	Path folder;

	/** Each request as "path?query header=value", with the header that carries a key. */
	private final List<String> asked = new CopyOnWriteArrayList<>();
	private volatile ZonedDateTime now = ZonedDateTime.of(2026, 12, 27, 9, 0, 0, 0, ZoneId.of("Europe/London"));
	private volatile int status = 200;
	private volatile String body = ONE;
	private volatile CountDownLatch hold = new CountDownLatch(0);
	private volatile boolean unlocked = true;
	private HttpServer provider;
	private AString owner;
	private ModelLists lists;

	@BeforeEach
	void standIn(TestInfo info) throws Exception {
		provider = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		provider.setExecutor(covia.adapter.AAdapter.VIRTUAL_EXECUTOR);
		provider.createContext("/", exchange -> {
			String answer = body;
			CountDownLatch until = hold;
			asked.add(exchange.getRequestURI() + " " + exchange.getRequestHeaders().getFirst("x-api-key"));
			try {
				until.await(10, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			byte[] out = answer.getBytes(StandardCharsets.UTF_8);
			if (status == 302) exchange.getResponseHeaders().add("Location", "/elsewhere");
			exchange.sendResponseHeaders(status, out.length);
			exchange.getResponseBody().write(out);
			exchange.close();
		});
		provider.start();
		owner = Strings.create(Identity.of("models-" + info.getTestMethod().orElseThrow().getName()).userDID(shared.venue().did()));
		saveKey(KEY);
		lists = lists(provider.getAddress().getPort());
	}

	@AfterEach
	void stop() {
		lists.close();
		provider.stop(0);
	}

	private void saveKey(String key) {
		shared.venue().engine().getVenueState().users().ensure(owner).secrets()
			.store("ANTHROPIC_API_KEY", key, shared.venue().secretKey());
	}

	private ModelLists lists(int port) {
		return new ModelLists(folder, () -> unlocked ? new UpdateCheck.Home(shared.venue().engine(), owner.toString()) : null,
			() -> now, uri -> URI.create("http://127.0.0.1:" + port + uri.getRawPath() + "?" + uri.getRawQuery()), () -> { });
	}

	private static void done(CompletableFuture<Void> check) throws Exception {
		check.get(10, TimeUnit.SECONDS);
	}

	private String listed() {
		List<Providers.Model> models = lists.lists().get("anthropic");
		return (models == null) ? null : models.get(0).id();
	}

	@Test
	void theDaysLookAsksOnceADayAndOnlyByDay() throws Exception {
		now = now.withHour(7).withMinute(59);
		done(lists.checkDue());
		assertEquals(0, asked.size(), "too early");
		now = now.withHour(8).withMinute(0);
		done(lists.checkDue());
		assertEquals(List.of("/v1/models?limit=1000 " + KEY), asked, "a provider without a key is not asked");
		assertEquals("claude-one-1", listed());
		now = now.withHour(21);
		done(lists.checkDue());
		assertEquals(1, asked.size(), "asked today already");
		now = now.plusDays(2).withHour(22);
		done(lists.checkDue());
		assertEquals(1, asked.size(), "too late");
		now = now.plusDays(1).withHour(15);
		done(lists.checkDue());
		assertEquals(2, asked.size(), "the computer was off this morning");
		unlocked = false;
		now = now.plusDays(1);
		done(lists.checkDue());
		assertEquals(2, asked.size(), "locked");
	}

	@Test
	void aFailedCheckKeepsTheListSaysWhyAndWaitsAnHour() throws Exception {
		done(lists.refresh("anthropic"));
		var first = lists.status("anthropic").checked();
		now = now.plusDays(1);
		for (int failing : new int[] { 401, 429, 500, 302 }) {
			status = failing;
			done(lists.refresh("anthropic"));
			assertEquals("claude-one-1", listed());
			assertEquals(first, lists.status("anthropic").checked());
			assertNotNull(lists.status("anthropic").problem());
		}
		status = 200;
		for (String bad : List.of("no list", "{\"data\": []}")) {
			body = bad;
			done(lists.refresh("anthropic"));
			assertEquals("claude-one-1", listed());
			assertNotNull(lists.status("anthropic").problem());
		}
		int before = asked.size();
		assertTrue(asked.stream().noneMatch(r -> r.startsWith("/elsewhere")), "a redirect is never followed with the key");
		body = TWO;
		now = now.plusMinutes(59);
		done(lists.checkDue());
		assertEquals(before, asked.size());
		now = now.plusMinutes(2);
		done(lists.checkDue());
		assertEquals("claude-two-2", listed());
		assertNull(lists.status("anthropic").problem());
	}

	@Test
	void aProviderOutOfReachIsAFailure() throws Exception {
		try (ModelLists offline = lists(ClosedPorts.closed())) {
			done(offline.refresh("anthropic"));
			assertNotNull(offline.status("anthropic").problem());
			assertTrue(offline.lists().isEmpty());
		}
	}

	@Test
	void aKeySavedDuringACheckTakesItsPlace() throws Exception {
		CountDownLatch release = hold = new CountDownLatch(1);
		CompletableFuture<Void> old = lists.refresh("anthropic");
		assertTrue(lists.status("anthropic").checking());
		done(lists.refresh("anthropic")); // under way already
		while (asked.isEmpty()) Thread.onSpinWait();
		hold = new CountDownLatch(0);
		body = TWO;
		saveKey("newer-key");
		done(lists.keySaved("anthropic"));
		assertEquals("claude-two-2", listed());
		release.countDown();
		done(old);
		assertEquals("claude-two-2", listed(), "the answer to the old key came late");
		assertEquals(2, asked.size());
		assertTrue(asked.get(1).endsWith("newer-key"));
		assertFalse(lists.status("anthropic").checking());
	}

	@Test
	void theListsAreKeptInAPlainFileWithoutTheKey() throws Exception {
		done(lists.refresh("anthropic"));
		String saved = Files.readString(folder.resolve(ModelLists.FILE));
		assertFalse(saved.contains(KEY));
		try (ModelLists again = lists(1)) {
			assertEquals(lists.lists(), again.lists());
			assertEquals(lists.status("anthropic"), again.status("anthropic"));
		}
		for (String bad : List.of("not json", "[]", "{\"anthropic\": 7}", saved.replaceAll("\"checked\": *\"", "$0x"),
			saved.replace("claude-one-1", "<html>"))) {
			Files.writeString(folder.resolve(ModelLists.FILE), bad);
			try (var logs = ExpectedLogs.warn(ModelLists.class, "Left models.json unread"); ModelLists again = lists(1)) {
				assertTrue(again.lists().isEmpty(), bad);
			}
		}
	}

	@Test
	void withoutAKeyNothingIsSentAndTheListGoes() throws Exception {
		done(lists.refresh("anthropic"));
		saveKey(" ");
		done(lists.refresh("anthropic"));
		assertEquals(1, asked.size());
		assertNull(listed());
		assertNull(lists.status("anthropic").checked());
		saveKey("bad\nkey");
		done(lists.keySaved("anthropic"));
		assertEquals(1, asked.size(), "a key no header can carry");
		assertFalse(lists.status("anthropic").problem().contains("bad"));
	}

	@Test
	void aLongListIsReadToItsEnd() throws Exception {
		body = "{\"has_more\": true, \"last_id\": \"next\", \"data\": [{\"id\": \"claude-one-1\"}]}";
		done(lists.refresh("anthropic"));
		assertEquals(10, asked.size(), "and one without an end is given up");
		assertTrue(asked.get(1).startsWith("/v1/models?limit=1000&after_id=next"));
		assertEquals(1, lists.lists().get("anthropic").size());
	}
}
