package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * so, a message it refuses meanwhile goes back to the box, and its reply
 * still arrives. The
 * agent is a stand-in on this computer that holds its answer until the line
 * has shown, so the class has a venue of its own that may call it.
 */
@ReadsLook
class LinkedSlowReplyTest {

	private static final int T = 30;

	@Test
	void aSlowLinkedAgentIsSaidToBeSlowAndItsReplyStillComes(@TempDir Path home) throws Exception {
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
		CompletableFuture<Void> release = new CompletableFuture<>(), followed = new CompletableFuture<>();
		java.util.List<String> onTask = new java.util.concurrent.CopyOnWriteArrayList<>();
		agent.createContext("/rpc", ex -> {
			ACell sent = JSON.parse(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			boolean send = "SendMessage".equals(String.valueOf(RT.getIn(sent, "method")));
			ACell answer;
			if (send && RT.getIn(sent, "params", "message", "taskId") != null) {
				// Like many agents, it takes no message while it works on a reply.
				onTask.add(String.valueOf(RT.getIn(sent, "params", "message", "parts")));
				answer = Maps.of("jsonrpc", "2.0", "id", RT.getIn(sent, "id"), "error", Maps.of("code", -32001, "message", "Task not found"));
			} else {
				// It takes the task at once and is asked how it goes; it is done once the test lets it be.
				if (!send) followed.complete(null);
				answer = Maps.of("jsonrpc", "2.0", "id", RT.getIn(sent, "id"), "result", Maps.of("task", release.isDone()
					? Maps.of("id", "task-1", "contextId", "ctx-1", "status", Maps.of("state", "TASK_STATE_COMPLETED"),
						"artifacts", Vectors.of(Maps.of("artifactId", "a1", "parts", Vectors.of(Maps.of("text", "here at last")))))
					: Maps.of("id", "task-1", "contextId", "ctx-1", "status", Maps.of("state", "TASK_STATE_WORKING"))));
			}
			byte[] reply = JSON.toString(answer).getBytes(StandardCharsets.UTF_8);
			ex.getResponseHeaders().set("Content-Type", "application/json");
			ex.sendResponseHeaders(200, reply.length);
			ex.getResponseBody().write(reply);
			ex.close();
		});
		agent.start();
		AMap<AString, ACell> config = SharedVenue.config(home);
		AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		config = config.assoc(Config.ADAPTERS, adapters.assoc(Strings.create("http"), Maps.of("allowedHosts", Vectors.of("localhost"))));
		try (var logs = tau.ExpectedLogs.warn(ChatPanel.class, "Queued chat delivery failed");
				EmbeddedVenue venue = EmbeddedVenue.launch(config)) {
			String owner = Identity.of("slow-link").userDID(venue.did());
			venue.engine().getVenueState().users().ensure(owner);
			String id = LinkedAgents.link(venue.clientAs(owner), new LinkedAgents.Link("Mina", base, "", LinkedAgent.Accepts.AGENTS),
				taken -> venue.agentRecord(owner, taken) != null, null, null);
			ChatSession session = new ChatSession(venue.clientAs(owner),
				new AppConfig.Chat(id, AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, ""), null, false);
			ChatPanel chat = EventThread.get(ChatPanel::new);
			CompletableFuture<Void> replied = new CompletableFuture<>(), refused = new CompletableFuture<>();
			String notTaken = tau.ui.Problems.classify("Remote agent rejected the message: x").what();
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
						if (says(e.getChild(), notTaken)) refused.complete(null);
					}
				});
				return null;
			});
			assertEquals(id, asked.get(T, TimeUnit.SECONDS), "asked of the agent the chat is with, while its reply is awaited");
			// The venue follows the task by now, so a message meanwhile reaches the agent.
			followed.get(T, TimeUnit.SECONDS);
			EventThread.get(() -> {
				assertTrue(chat.rows().stream().anyMatch(row -> says(row, LinkedAgent.slowReplyNote("Mina"))), "the line is in the chat");
				// A message typed meanwhile is refused by the agent: it is not left marked as queued.
				chat.input.setText("half a thought");
				chat.sendAsOwner("and another thing");
				assertTrue(chat.rows().stream().anyMatch(row -> says(row, "Queued")));
				return null;
			});
			refused.get(T, TimeUnit.SECONDS);
			EventThread.get(() -> {
				assertFalse(chat.rows().stream().anyMatch(row -> says(row, "Queued")), "nothing is waiting anywhere");
				assertFalse(chat.rows().stream().anyMatch(row -> says(row, "and another thing")), "its row is gone");
				assertEquals("half a thought\nand another thing", chat.input.getText(), "its words are back in the box, under what was typed since");
				assertEquals(1, onTask.size(), "the agent itself refused it: " + onTask);
				return null;
			});
			release.complete(null);
			replied.get(T, TimeUnit.SECONDS);
			EventThread.get(() -> {
				assertTrue(chat.rows().stream().anyMatch(row -> says(row, LinkedAgent.slowReplyNote("Mina"))), "the line is in the chat");
				return null;
			});
		} finally {
			release.complete(null);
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
