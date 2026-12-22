package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.swing.SwingUtilities;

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
import covia.venue.AgentEvents;
import covia.venue.Config;
import tau.AppConfig;
import tau.EmbeddedVenue;
import tau.ExpectedLogs;
import tau.Identity;
import tau.SessionHistory;
import tau.SharedVenue;
import tau.chat.ChatSession;
import tau.ui.EventThread;
import tau.ui.ReadsLook;

/**
 * A reply in the chat while a provider writes it, over real HTTP: its text is
 * on screen before the reply is finished, and when the connection drops it
 * stays there as an interrupted reply, which is also what the venue's record
 * of the conversation shows. The provider is a local stand-in, which the venue
 * must be told it may call, so the class has a venue of its own.
 */
@ReadsLook
class LiveReplyTest {
	private static final int T = 15;
	private static final String AGENT = "writer", PART = "The answer is";

	@Test
	void aReplyShowsAsItIsWrittenAndStaysWhenItBreaksOff(@TempDir Path home) throws Exception {
		CompletableFuture<String> shown = new CompletableFuture<>();
		HttpServer provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		var executor = Executors.newVirtualThreadPerTaskExecutor();
		provider.setExecutor(executor);
		provider.createContext("/v1/chat/completions", exchange -> {
			exchange.getRequestBody().readAllBytes();
			exchange.getResponseHeaders().set("content-type", "text/event-stream");
			exchange.sendResponseHeaders(200, 0);
			try (var out = exchange.getResponseBody()) {
				out.write(("data: {\"id\":\"c\",\"object\":\"chat.completion.chunk\",\"created\":1,\"model\":\"gpt\",\"choices\":"
					+ "[{\"index\":0,\"delta\":{\"content\":\"" + PART + "\"},\"finish_reason\":null}]}\n\n").getBytes(StandardCharsets.UTF_8));
				out.flush();
				// The connection drops once the chat has shown the beginning.
				shown.orTimeout(T, TimeUnit.SECONDS).exceptionally(e -> null).join();
			}
		});
		provider.start();
		AMap<AString, ACell> config = SharedVenue.config(home);
		AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		config = config.assoc(Config.ADAPTERS, adapters.assoc(Strings.create("http"), Maps.of("allowedHosts", Vectors.of("127.0.0.1"))));
		try (EmbeddedVenue venue = EmbeddedVenue.launch(config);
				var send = ExpectedLogs.warn(ChatPanel.class, "Chat send failed");
				var problem = ExpectedLogs.warn(tau.ui.Problems.class, "problem ")) {
			String owner = Identity.of("live-reply").userDID(venue.did());
			venue.clientAs(owner).invoke("v/ops/agent/create", Maps.of(Fields.AGENT_ID, AGENT, Fields.CONFIG, Maps.of(
				Fields.OPERATION, AppConfig.DEFAULT_OPERATION, "llmOperation", "v/ops/langchain/openai",
				"url", "http://127.0.0.1:" + provider.getAddress().getPort() + "/v1", "apiKey", "scripted", "model", "gpt",
				"defaultTools", false))).get(T, TimeUnit.SECONDS).future().get(T, TimeUnit.SECONDS);
			ChatSession session = new ChatSession(venue.clientAs(owner), new AppConfig.Chat(AGENT, AppConfig.DEFAULT_OPERATION,
				"v/ops/langchain/openai", ""), null, false);
			ChatPanel chat = EventThread.get(ChatPanel::new);
			CompletableFuture<Void> failed = new CompletableFuture<>();
			try (AutoCloseable tap = venue.subscribeAgent(owner, AGENT, event -> SwingUtilities.invokeLater(() -> {
				chat.showActivity(event, null);
				if (AgentEvents.INFERENCE_PROGRESS.equals(event.type()) && chat.liveReplyText() != null) shown.complete(chat.liveReplyText());
			}))) {
				EventThread.get(() -> {
					chat.setSession(session);
					chat.sendAsOwner("question");
					chat.rows().get(0).getParent().addContainerListener(new java.awt.event.ContainerAdapter() {
						@Override
						public void componentAdded(java.awt.event.ContainerEvent e) {
							if (named(e.getChild(), "problem")) failed.complete(null);
						}
					});
					return null;
				});
				assertEquals(PART, shown.get(T, TimeUnit.SECONDS));
				failed.get(T, TimeUnit.SECONDS);
			}
			List<SessionHistory.Item> kept = SessionHistory.snapshotOf(venue.agentRecord(owner, AGENT), null).items();
			assertTrue(kept.contains(SessionHistory.Message.interrupted(PART)), kept.toString());
			EventThread.get(() -> {
				assertEquals(null, chat.liveReplyText(), "the live text gives way to the reply");
				assertTrue(marked(chat));
				chat.refreshTo(kept);
				assertTrue(marked(chat), "and the venue's record shows the same");
				chat.refreshTo(List.of(new SessionHistory.Message("assistant", PART)));
				assertFalse(marked(chat), "a finished reply has no mark");
				return null;
			});
		} finally {
			provider.stop(0);
			executor.close();
		}
	}

	private static boolean marked(ChatPanel chat) {
		return chat.rows().stream().anyMatch(row -> named(row, ChatPanel.INTERRUPTED_ROW));
	}

	private static boolean named(Component c, String name) {
		if (name.equals(c.getName())) return true;
		if (c instanceof Container k) for (Component child : k.getComponents()) if (named(child, name)) return true;
		return false;
	}
}
