package tau.ui.inspect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpServer;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.venue.Config;
import tau.AppConfig;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.SessionHistory;
import tau.SharedVenue;
import tau.chat.ChatSession;
import tau.chat.LiveTurn;
import tau.ui.EventThread;
import tau.ui.ReadsLook;
import tau.ui.chat.ChatPanel;

/**
 * A chat left while its assistant is still thinking, and come back to: the
 * progress bubble shows again while the model has written nothing, and goes
 * once the reply is in. The provider is a local stand-in, which the venue must
 * be told it may call, so the class has a venue of its own.
 */
@ReadsLook
class ReopenedChatTest {
	private static final int T = 15;
	private static final String AGENT = "thinker";

	@Test
	void aTurnStillShowsWhenItsChatIsOpenedAgain(@TempDir Path home) throws Exception {
		CountDownLatch asked = new CountDownLatch(1), answer = new CountDownLatch(1);
		HttpServer provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		var executor = Executors.newVirtualThreadPerTaskExecutor();
		provider.setExecutor(executor);
		provider.createContext("/v1/chat/completions", exchange -> {
			exchange.getRequestBody().readAllBytes();
			exchange.getResponseHeaders().set("content-type", "text/event-stream");
			exchange.sendResponseHeaders(200, 0);
			try (var out = exchange.getResponseBody()) {
				out.write(": thinking\n\n".getBytes(StandardCharsets.UTF_8));
				out.flush();
				asked.countDown();
				answer.await(T, TimeUnit.SECONDS);
				out.write(("data: {\"id\":\"c\",\"object\":\"chat.completion.chunk\",\"created\":1,\"model\":\"gpt\",\"choices\":"
					+ "[{\"index\":0,\"delta\":{\"content\":\"Done\"},\"finish_reason\":\"stop\"}]}\n\n").getBytes(StandardCharsets.UTF_8));
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		});
		provider.start();
		AMap<AString, ACell> config = SharedVenue.config(home);
		AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		config = config.assoc(Config.ADAPTERS, adapters.assoc(Strings.create("http"), Maps.of("allowedHosts", Vectors.of("127.0.0.1"))));
		try (EmbeddedVenue venue = EmbeddedVenue.launch(config)) {
			String owner = Identity.of("reopened-chat").userDID(venue.did());
			venue.clientAs(owner).invoke("v/ops/agent/create", Maps.of(Fields.AGENT_ID, AGENT, Fields.CONFIG, Maps.of(
				Fields.OPERATION, AppConfig.DEFAULT_OPERATION, "llmOperation", "v/ops/langchain/openai",
				"url", "http://127.0.0.1:" + provider.getAddress().getPort() + "/v1", "apiKey", "scripted", "model", "gpt",
				"defaultTools", false))).get(T, TimeUnit.SECONDS).future().get(T, TimeUnit.SECONDS);
			ChatSession session = new ChatSession(venue.clientAs(owner), new AppConfig.Chat(AGENT, AppConfig.DEFAULT_OPERATION,
				"v/ops/langchain/openai", ""), null, false);
			ChatPanel chat = EventThread.get(ChatPanel::new);
			SessionViewsTest.Idle idle = new SessionViewsTest.Idle();
			SessionViews views = EventThread.get(() -> {
				SessionViews v = new SessionViews(chat, idle);
				v.showing = () -> true;
				chat.setSession(session);
				v.bind(venue, owner, session, List.of());
				chat.sendAsOwner("question");
				return v;
			});
			try {
				asked.await(T, TimeUnit.SECONDS);
				String sid = until(session::sessionId);

				EventThread.get(() -> {
					views.newConversation();
					assertNull(chat.turnStatus(), "a new conversation has no turn");
					views.openSession(sid);
					return null;
				});
				assertEquals(LiveTurn.THINKING, until(chat::turnStatus));

				answer.countDown();
				until(() -> chat.turnStatus() == null ? "gone" : null);
				var reply = new SessionHistory.Message("assistant", "Done");
				assertNotNull(until(() -> chat.shows(reply) ? "shown" : null));

				// The same chat bound again, as when its owner goes by another name, leaves words being written on the agent's page.
				EventThread.get(() -> {
					views.setTabsVisible(true);
					views.select(SessionViews.View.AGENT);
					views.showAgent(AGENT, idle.agentVersion, AgentCardsTest.scout(), null, true);
					AgentCards cards = views.agentCards();
					cards.edit();
					cards.editor().text().append(" More.");
					views.bind(venue, owner, session, List.of());
					assertSame(cards, views.agentCards());
					assertTrue(cards.editing());
					return null;
				});
			} finally {
				EventThread.get(() -> {
					views.close();
					return null;
				});
			}
		} finally {
			answer.countDown();
			provider.stop(0);
			executor.close();
		}
	}

	/** The first answer that isn't null, asked for on the event thread. */
	private static String until(Supplier<String> asked) throws Exception {
		long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(T);
		while (true) {
			String got = EventThread.get(asked::get);
			if (got != null) return got;
			if (System.nanoTime() > end) throw new AssertionError("nothing after " + T + " s");
			Thread.sleep(20);
		}
	}
}
