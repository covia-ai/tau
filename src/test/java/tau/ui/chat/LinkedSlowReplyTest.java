package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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
import convex.core.util.JSON;
import covia.venue.Config;
import tau.AppConfig;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.LinkedAgents;
import tau.SharedVenue;
import tau.chat.ChatSession;
import tau.model.LinkedAgent;
import tau.ui.EventThread;
import tau.ui.ReadsLook;

/**
 * A linked agent that is slow to answer gets one line in the chat saying
 * that it may be waiting for an answer, and its reply still arrives. The
 * agent is a stand-in on this computer that holds its answer until the line
 * has shown, so the class has a venue of its own that may call it.
 */
@ReadsLook
class LinkedSlowReplyTest {

	private static final int T = 30;

	@Test
	void aSlowLinkedAgentIsSaidToBeWaitingAndItsReplyStillComes(@TempDir Path home) throws Exception {
		CompletableFuture<String> asked = new CompletableFuture<>();
		HttpServer agent = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		var executor = Executors.newVirtualThreadPerTaskExecutor();
		agent.setExecutor(executor);
		String base = "http://localhost:" + agent.getAddress().getPort();
		agent.createContext("/.well-known/agent-card.json", ex -> {
			byte[] body = JSON.toString(Maps.of("name", "Mina", "description", "A stand-in", "url", base + "/rpc",
				"supportedInterfaces", Vectors.of(Maps.of("url", base + "/rpc", "protocolBinding", "JSONRPC",
					"protocolVersion", "1.0")))).getBytes(StandardCharsets.UTF_8);
			ex.getResponseHeaders().set("Content-Type", "application/json");
			ex.sendResponseHeaders(200, body.length);
			ex.getResponseBody().write(body);
			ex.close();
		});
		agent.createContext("/rpc", ex -> {
			ACell sent = JSON.parse(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			// Held until the chat has been asked whether to say the reply is slow.
			asked.orTimeout(T, TimeUnit.SECONDS).exceptionally(e -> null).join();
			byte[] reply = JSON.toString(Maps.of("jsonrpc", "2.0", "id", RT.getIn(sent, "id"), "result",
				Maps.of("message", Maps.of("messageId", "reply", "contextId", "ctx-1", "role", "ROLE_AGENT",
					"parts", Vectors.of(Maps.of("text", "here at last")))))).getBytes(StandardCharsets.UTF_8);
			ex.getResponseHeaders().set("Content-Type", "application/json");
			ex.sendResponseHeaders(200, reply.length);
			ex.getResponseBody().write(reply);
			ex.close();
		});
		agent.start();
		AMap<AString, ACell> config = SharedVenue.config(home);
		AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		config = config.assoc(Config.ADAPTERS, adapters.assoc(Strings.create("http"), Maps.of("allowedHosts", Vectors.of("localhost"))));
		try (EmbeddedVenue venue = EmbeddedVenue.launch(config)) {
			String owner = Identity.of("slow-link").userDID(venue.did());
			venue.engine().getVenueState().users().ensure(owner);
			String id = LinkedAgents.link(venue.clientAs(owner), new LinkedAgents.Link("Mina", base, "", LinkedAgent.Accepts.AGENTS),
				taken -> venue.agentRecord(owner, taken) != null, null, null);
			ChatSession session = new ChatSession(venue.clientAs(owner),
				new AppConfig.Chat(id, AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, ""), null, false);
			ChatPanel chat = EventThread.get(ChatPanel::new);
			CompletableFuture<Void> replied = new CompletableFuture<>();
			EventThread.get(() -> {
				chat.setAgentName("Mina");
				chat.setSession(session);
				chat.slowReplyAfter(20);
				chat.noteSlowReplies(agentId -> {
					asked.complete(agentId);
					return true;
				});
				chat.sendAsOwner("are you there?");
				chat.rows().get(0).getParent().addContainerListener(new java.awt.event.ContainerAdapter() {
					@Override
					public void componentAdded(java.awt.event.ContainerEvent e) {
						if (says(e.getChild(), "here at last")) replied.complete(null);
					}
				});
				return null;
			});
			assertEquals(id, asked.get(T, TimeUnit.SECONDS), "asked of the agent the chat is with, while its reply is awaited");
			replied.get(T, TimeUnit.SECONDS);
			EventThread.get(() -> {
				assertTrue(chat.rows().stream().anyMatch(row -> says(row, LinkedAgent.slowReplyNote("Mina"))), "the line is in the chat");
				return null;
			});
		} finally {
			agent.stop(0);
			executor.close();
		}
	}

	/** Whether a component, or one inside it, shows text holding {@code words}. */
	private static boolean says(Component c, String words) {
		if (c instanceof javax.swing.text.JTextComponent t && t.getText() != null && t.getText().contains(words)) return true;
		if (c instanceof javax.swing.JLabel l && l.getText() != null && l.getText().contains(words)) return true;
		if (c instanceof Container k) for (Component child : k.getComponents()) if (says(child, words)) return true;
		return false;
	}
}
