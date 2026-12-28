package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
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
import covia.grid.Job;
import covia.grid.Venue;
import covia.venue.Config;
import covia.venue.RequestContext;
import tau.chat.ChatSession;
import tau.model.LinkedAgent;

/**
 * A linked agent that asks a question back. In a chat the question is its
 * reply and the next message answers it. Handed a task, its job waits on the
 * owner with the question, and a message sent from Jobs answers it. The agent
 * is a stand-in on this computer, so the class has a venue of its own.
 */
class LinkedQuestionTest {

	private static final int T = 30;

	@Test
	void aQuestionAskedBackIsShownAndAnsweredInTheChatAndFromJobs(@TempDir Path home) throws Exception {
		List<String> got = new CopyOnWriteArrayList<>();
		java.util.concurrent.atomic.AtomicBoolean answered = new java.util.concurrent.atomic.AtomicBoolean();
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
			got.add(String.valueOf(sent));
			ACell taskId = RT.getIn(sent, "params", "message", "taskId");
			boolean send = "SendMessage".equals(String.valueOf(RT.getIn(sent, "method")));
			if (send) answered.set(taskId != null);
			ACell result = !answered.get()
				? Maps.of("task", Maps.of("id", "task-1", "contextId", "ctx-1", "status", Maps.of("state", "TASK_STATE_INPUT_REQUIRED",
					"message", Maps.of("messageId", "q1", "role", "ROLE_AGENT", "parts", Vectors.of(Maps.of("text", "Which account do you mean?"))))))
				: Maps.of("task", Maps.of("id", "task-1", "contextId", "ctx-1", "status", Maps.of("state", "TASK_STATE_COMPLETED"),
					"artifacts", Vectors.of(Maps.of("artifactId", "a1", "parts", Vectors.of(Maps.of("text", "Paid from savings."))))));
			byte[] reply = JSON.toString(Maps.of("jsonrpc", "2.0", "id", RT.getIn(sent, "id"), "result", result)).getBytes(StandardCharsets.UTF_8);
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
			String owner = Identity.of("question").userDID(venue.did());
			venue.engine().getVenueState().users().ensure(owner);
			Venue client = venue.clientAs(owner);
			String id = LinkedAgents.link(client, new LinkedAgents.Link("Mina", base, "", LinkedAgent.Accepts.AGENTS),
				taken -> venue.agentRecord(owner, taken) != null, null, null);
			ChatSession chat = new ChatSession(client,
				new AppConfig.Chat(id, AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, ""), null, false);
			assertEquals("Which account do you mean?", chat.send("Pay the bill").text(), "the question is the agent's reply");
			assertEquals("Paid from savings.", chat.send("Savings").text(), "and the next message answers it");
			assertEquals(List.of("Pay the bill", "Which account do you mean?", "Savings", "Paid from savings."),
				SessionHistory.snapshotOf(venue.agentRecord(owner, id), null).items().stream()
					.map(item -> ((SessionHistory.Message) item).text()).toList(), "the chat reads back the same");

			// Handed a task, it asks the same: the job waits on the owner, and Jobs shows what it asks.
			answered.set(false);
			Job handed = client.invoke("v/ops/agent/request", Maps.of("agentId", id, "input", "Pay the other bill")).get(T, TimeUnit.SECONDS);
			RequestContext as = RequestContext.of(Strings.create(owner));
			String jobId = handed.getID().toHexString();
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(T);
			JobList.Job row = JobList.find(venue.engine().jobs().getJobs(as), owner, jobId);
			// The record says it waits a moment before it carries the question.
			while ((row == null || row.question() == null) && System.nanoTime() < deadline) {
				Thread.sleep(10);
				row = JobList.find(venue.engine().jobs().getJobs(as), owner, jobId);
			}
			assertNotNull(row, "the task has a job");
			assertEquals("INPUT_REQUIRED", row.status());
			assertTrue(row.agentTask(), row.operation() + " " + row.record().get(covia.api.Fields.ADAPTER) + " " + row.agentAddress());
			assertEquals("Which account do you mean?", row.question());
			assertTrue(row.canMessage());
			got.clear();
			JobList.message(client, row, "Current account");
			assertEquals("Paid from savings.", String.valueOf(RT.getIn(handed.future().get(T, TimeUnit.SECONDS), "output")));
			assertTrue(got.stream().anyMatch(sent -> sent.contains("Current account")), "the answer reached the agent: " + got);
			assertNull(JobList.find(venue.engine().jobs().getJobs(as), owner, jobId).question(), "a finished job asks nothing");

			// Gone away, it is said to be out of reach: nothing was sent, by Covia's own code.
			agent.stop(0);
			Exception down = org.junit.jupiter.api.Assertions.assertThrows(Exception.class, () -> chat.send("Are you there?"));
			assertTrue(FailureCode.of(down).agentNotSent(), String.valueOf(down));
			assertEquals(tau.ui.Problems.SEND_AGAIN, tau.ui.Problems.describe(down).tryThis());
		} finally {
			agent.stop(0);
			executor.close();
		}
	}
}
