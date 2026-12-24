package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import convex.auth.ucan.UCAN;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Blob;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.exception.AuthException;
import covia.exception.UnavailableException;
import covia.grid.Principals;
import covia.venue.Engine;
import covia.venue.RequestContext;
import covia.venue.server.VenueServer;
import tau.peers.Node;
import tau.peers.P2PSource;

/** Each Home runs Tau's embedded venue in its own JVM. Only the Covia hub listens for P2P. */
class PeerAgentsIT {
	private static final String SEND = "v/ops/p2p/send";
	private static final String MARK = "tau-peer-test ";
	private static final BufferedReader CONTROL = new BufferedReader(new InputStreamReader(System.in));

	@Test
	void agentsAskEachOtherThroughTheHub(@TempDir Path root) throws Exception {
		var server = VenueServer.launch(SharedVenue.config(root.resolve("hub")));
		try {
			Engine hub = server.getEngine();
			// Older Covia snapshots support discovery only. An explicit large-message run must exercise send.
			ACell operation = hub.resolvePathUnchecked(Strings.create(SEND), hub.venueContext());
			if (Boolean.getBoolean("tau.tests.p2pLarge")) assertNotNull(operation, SEND);
			Assumptions.assumeTrue(operation != null, "Install a Covia snapshot providing " + SEND);
			hub.configureAdapter("p2p", Maps.of("join", true, "port", 0,
				"url", "tcp://127.0.0.1:0", "allowPrivateURL", true));
			ACell self = RT.getIn(peers(hub), "self");
			String did = RT.getIn(self, "did").toString();
			String address = RT.getIn(self, "transports", 0).toString();
			long jobs = hub.jobs().getJobs(hub.venueContext()).count();
			try (var a = new Home(root.resolve("first"), did, address);
					var b = new Home(root.resolve("second"), did, address)) {
				ACell first = a.read("discovered");
				ACell second = b.read("discovered");
				assertNotEquals(RT.getIn(first, "self"), RT.getIn(second, "self"));
				assertEquals(RT.getIn(first, "self"), RT.getIn(second, "peer"));
				assertEquals(RT.getIn(second, "self"), RT.getIn(first, "peer"));
				assertEquals(RT.getIn(first, "offered"), RT.getIn(second, "target"));
				assertEquals(RT.getIn(second, "offered"), RT.getIn(first, "target"));
				for (String stage : new String[] {"refused", "admitted"}) {
					a.proceed();
					b.proceed();
					a.read(stage);
					b.read(stage);
				}
				a.proceed();
				b.proceed();
				ACell fromA = a.read("completed");
				ACell fromB = b.read("completed");
				assertNotEquals(RT.getIn(fromA, "message"), RT.getIn(fromB, "message"));
				assertEquals(jobs, hub.jobs().getJobs(hub.venueContext()).count());
				// Check each returned task against the other JVM's own job record.
				a.proceed(RT.getIn(fromB, "task").toString());
				b.proceed(RT.getIn(fromA, "task").toString());
				a.read("checked");
				b.read("checked");
				a.proceed("withdraw");
				b.proceed("observe");
				a.read("withdrawn");
				b.read("withdrawn");
				hub.configureAdapter("p2p", Maps.empty());
				a.proceed();
				a.finish();
				b.proceed();
				b.finish();
			}
		} finally {
			server.close();
		}
	}

	/** The parent controls the barriers. It never supplies a destination or carries a request or reply. */
	private static final class Home implements AutoCloseable {
		private final Process process;
		private final Path errors;

		Home(Path dir, String hub, String address) throws IOException {
			errors = Files.createDirectories(dir).resolve("stderr.log");
			process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
				"-Djava.awt.headless=true", "-XX:TieredStopAtLevel=1", "-cp",
				System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
				PeerAgentsIT.class.getName(), dir.toString(), hub, address, Boolean.toString(Boolean.getBoolean("tau.tests.p2pLarge")))
				.redirectError(errors.toFile()).start();
		}

		ACell read(String stage) throws Exception {
			var line = new CompletableFuture<String>();
			Thread.startVirtualThread(() -> {
				try {
					String s;
					do {
						s = process.inputReader().readLine();
					} while (s != null && !s.startsWith(MARK));
					line.complete(s);
				} catch (IOException e) {
					line.completeExceptionally(e);
				}
			});
			try {
				String s = line.get(45, TimeUnit.SECONDS);
				if (s == null) return fail(stage + " failed: " + Files.readString(errors));
				ACell result = JSON.parse(s.substring(MARK.length()));
				assertEquals(stage, String.valueOf(RT.getIn(result, "stage")));
				return result;
			} catch (TimeoutException timeout) {
				return fail(stage + " timed out: " + Files.readString(errors), timeout);
			}
		}

		void proceed() throws IOException {
			process.outputWriter().newLine();
			process.outputWriter().flush();
		}

		void proceed(String command) throws IOException {
			process.outputWriter().write(command);
			proceed();
		}

		void finish() throws Exception {
			assertTrue(process.waitFor(30, TimeUnit.SECONDS));
			assertEquals(0, process.exitValue(), Files.readString(errors));
		}

		@Override
		public void close() throws Exception {
			if (process.isAlive()) process.destroyForcibly().onExit().get(10, TimeUnit.SECONDS);
		}
	}

	private static String barrier(String stage, Object... details) throws IOException {
		System.out.println(MARK + JSON.print(Maps.of(details).assoc(Strings.create("stage"), Strings.create(stage))));
		String line = CONTROL.readLine();
		if (line == null) throw new IOException("Test controller stopped");
		return line;
	}

	public static void main(String[] args) throws Exception {
		try (var home = EmbeddedVenue.launch(SharedVenue.config(Path.of(args[0])))) {
			var engine = home.engine();
			var model = new SteppingModel();
			engine.registerAdapter(model);
			var operator = engine.venueContext();
			var self = UCAN.toDIDKey(engine.getAccountKey());
			String user = Identity.of("Sam").userDID(home.did());
			run(engine, operator, "v/ops/user/create", Maps.of("did", user));
			var owner = engine.requestContext(Strings.create(user), null);
			String offered = user + "/g/Desk";
			run(engine, owner, "v/ops/agent/create", Maps.of("agentId", "Desk", "config",
				Maps.of("operation", "v/test/ops/taskcomplete", "acceptTasks", true)));
			run(engine, operator, "v/ops/agent/create", Maps.of("agentId", "Courier", "config",
				Maps.of("llmOperation", SteppingModel.OPERATION, "tools", Vectors.of(SEND),
					"caps", Vectors.of(God.cap(SEND, "invoke"), God.cap(SteppingModel.OPERATION, "invoke"),
						God.cap(home.did() + "/p2p", "p2p/send")))));
			AMap<AString, ACell> network = Maps.of("join", true, "relay", false,
				"peers", Vectors.of(Maps.of("did", args[1], "address", args[2])));
			engine.configureAdapter("p2p", network.assoc(Strings.create("agents"), Vectors.of(offered)));
			var source = new P2PSource(() -> home);
			source.setView(P2PSource.View.ALL);
			var changes = new ArrayBlockingQueue<Boolean>(1);
			var courier = engine.context(Strings.create(home.did()),
				Principals.agentDID(Strings.create(home.did()), Strings.create("Courier")));
			Node target;
			try (var watch = source.onChange(() -> changes.offer(true))) {
				target = discover(source, changes, args[1]);
				String peer = target.belongsTo();
				String address = target.reference().value();
				assertEquals(Node.NOT_CONNECTED, source.graph().get(peer).status());
				assertTrue(RT.ensureVector(RT.getIn(peers(engine), "self", "transports")).isEmpty());
				barrier("discovered", "self", self, "peer", peer, "offered", offered, "target", address);

				run(engine, operator, "v/ops/user/create", Maps.of("did", peer));
				var denied = assertThrows(ExecutionException.class, () -> run(engine, courier, SEND,
					Maps.of("did", peer, "agentId", address, "text", "before admission")));
				assertInstanceOf(AuthException.class, denied.getCause());
				barrier("refused");
				assertEquals(0, RecordedJobs.of(home, peer));
				run(engine, owner, "v/ops/agent/update", Maps.of("agentId", "Desk", "config",
					Maps.of("accepts", Vectors.of(peer))));
				barrier("admitted");

				ACell result = ask(home, model, peer, address, Boolean.parseBoolean(args[3]));
				assertEquals(Node.NOT_CONNECTED, source.graph().get(peer).status());
				String task = barrier("completed", "message", RT.getIn(result, "messageId"), "task", RT.getIn(result, "taskId"));
				var job = engine.jobs().getJobData(Blob.fromHex(task), RequestContext.of(Strings.create(peer)));
				assertEquals(Strings.create(peer), RT.getIn(job, "caller"));
				if ("observe".equals(barrier("checked"))) {
					// The peer remains on the map. Its withdrawn address cannot be used, even with a live hub.
					long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
					while (source.graph().get(target.key()) != null) {
						assertNotNull(changes.poll(end - System.nanoTime(), TimeUnit.NANOSECONDS), "Offer still visible");
					}
					assertNotNull(source.graph().get(peer));
					assertEquals(Node.CONNECTED, source.graph().get(args[1]).status());
					unavailable(engine, courier, target);
					barrier("withdrawn");
					return;
				}
			}

			// Withdraw our Desk. Read the new adapter's snapshot before asking the hub to leave.
			engine.configureAdapter("p2p", network);
			try (var watch = source.onChange(() -> changes.offer(true))) {
				assertEquals(target.key(), discover(source, changes, args[1]).key());
				barrier("withdrawn");
				long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
				while (source.graph().nodes().stream().anyMatch(n -> Node.CONNECTED.equals(n.status()))) {
					assertNotNull(changes.poll(until - System.nanoTime(), TimeUnit.NANOSECONDS), "Hub still connected");
				}
				// The other offer remains and both HTTP servers are up. There is no fallback.
				assertNotNull(source.graph().get(target.key()));
				unavailable(engine, courier, target);
			}
		}
	}

	private static void unavailable(Engine engine, RequestContext courier, Node target) {
		var failure = assertThrows(ExecutionException.class, () -> run(engine, courier, SEND,
			Maps.of("did", target.belongsTo(), "agentId", target.reference().value(), "text", "unavailable")));
		assertInstanceOf(UnavailableException.class, failure.getCause());
	}

	private static ACell ask(EmbeddedVenue home, SteppingModel model, String peer, String address, boolean large)
			throws Exception {
		// A real agent tool turn. Only the model's choice of tool is scripted.
		String text = UUID.randomUUID().toString();
		if (large) text += "x".repeat(8192 - text.length());
		String step = model.step("ask", "p2p_send", Maps.of("did", peer, "agentId", address, "text", text));
		run(home.engine(), home.engine().venueContext(), "v/ops/agent/chat", Maps.of("agentId", "Courier", "message", step));
		String answer = model.result("ask");
		assertNotNull(answer);
		ACell result = JSON.parse(answer);
		assertEquals(peer, String.valueOf(RT.getIn(result, "did")), answer);
		assertEquals(address, String.valueOf(RT.getIn(result, "agentId")));
		assertNotNull(RT.getIn(result, "messageId"));
		assertEquals(RT.getIn(result, "messageId"), RT.getIn(result, "output", "completed", "messageId"));
		assertEquals(text, String.valueOf(RT.getIn(result, "output", "completed", "parts", 0, "text")));
		var sent = Tau.departures(home, home.did(), false).stream().filter(s -> SEND.equals(s.operation())).toList();
		assertEquals(1, sent.size());
		assertEquals(Departures.Kind.REMOTE_AGENT, sent.getFirst().kind());
		assertEquals(peer, sent.getFirst().destination());
		return result;
	}

	private static Node discover(P2PSource source, ArrayBlockingQueue<Boolean> changes, String hub) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
		do {
			var graph = source.graph();
			if (graph.get(hub) == null || !Node.CONNECTED.equals(graph.get(hub).status())) continue;
			for (Node n : graph.nodes()) {
				if (!n.is(Node.AGENT)) continue;
				assertNotEquals(hub, n.belongsTo());
				assertEquals(1, graph.partsOf(n.belongsTo()).size());
				return n;
			}
		} while (changes.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) != null);
		return fail("No advertised agent in " + source.snapshot());
	}

	private static ACell peers(Engine engine) throws Exception {
		return run(engine, engine.venueContext(), "v/ops/p2p/peers", Maps.empty());
	}

	private static ACell run(Engine engine, RequestContext caller, String op, ACell input) throws Exception {
		return engine.jobs().invokeInternal(op, input, caller).get(25, TimeUnit.SECONDS);
	}
}
