package tau.tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import convex.core.data.Strings;
import covia.grid.Venue;
import tau.AgentContext;
import tau.AppConfig;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.SharedVenue;
import tau.chat.ChatSession;
import tau.model.AgentPermissions;

/**
 * Asks a real model each of the owner's requests in the acceptance table of
 * {@code docs/SKILL_DISCOVERY.md}, each in a chat of its own on a scratch
 * venue, and reports which skills it loaded against the route the table
 * expects. Test-only, and never part of a test run: it is a {@code main},
 * started by hand, and it does nothing unless {@code TAU_ROUTING_KEY} holds a
 * key for the model. That name is its own on purpose, so a computer that has
 * a provider's key set for other work does not start spending it here.
 *
 * <p>A model's choices vary from run to run, so the result is a report to
 * read, never a gate: the exit code is 0 unless the check itself could not
 * run. Each request is a real conversation, in which the model may use the
 * tools an assistant has, and is stopped after three minutes.</p>
 *
 * <p>Run from the repository's root, on the test classpath:
 * {@code RoutingCheck [path to SKILL_DISCOVERY.md]}, with
 * {@code TAU_ROUTING_KEY} set, and optionally {@code TAU_ROUTING_MODEL} (a
 * model's path, by default the app's own) and {@code TAU_ROUTING_SECRET} (the
 * secret the key is stored as, by default {@code ANTHROPIC_API_KEY}).</p>
 */
public final class RoutingCheck {

	static final String KEY = "TAU_ROUTING_KEY";
	/** The longest one request may take, tool calls included, before its reply is stopped. */
	private static final long TURN_SECONDS = 180;
	private static final int MODEL_SILENCE_SECONDS = 60;
	private static final Pattern NAME = Pattern.compile("`([^`]+)`");
	private static final Pattern REQUEST = Pattern.compile("“([^”]+)”");

	/** One row of the table: what the owner says and every skill the expected route passes through. */
	record Case(String request, List<String> expected) {
	}

	/** What a run found for one case. */
	record Result(Case asked, List<String> loaded) {
		boolean hit() {
			return asked.expected().isEmpty() ? loaded.isEmpty() : loaded.containsAll(asked.expected());
		}
	}

	private RoutingCheck() {
	}

	public static void main(String[] args) {
		String key = System.getenv(KEY);
		if (key == null || key.isBlank()) {
			System.out.println("Nothing was run: set " + KEY + " to a key for the model to ask.");
			System.exit(0);
		}
		int code = 0;
		try {
			Path table = Path.of(args.length > 0 ? args[0] : "docs/SKILL_DISCOVERY.md");
			String model = System.getenv().getOrDefault("TAU_ROUTING_MODEL", AppConfig.DEFAULT_LLM_OPERATION);
			String secret = System.getenv().getOrDefault("TAU_ROUTING_SECRET", "ANTHROPIC_API_KEY");
			System.out.println(report(model, run(cases(Files.readString(table)), model, secret, key)));
		} catch (Throwable t) {
			t.printStackTrace();
			System.out.println("The routing check could not run: " + t);
			code = 1;
		}
		System.exit(code);
	}

	/**
	 * The cases of the table under "Acceptance checks": a quoted request, then
	 * its route. A row that quotes several requests is a case for each, all
	 * with the row's route.
	 */
	static List<Case> cases(String doc) {
		List<Case> out = new ArrayList<>();
		int from = doc.indexOf("## Acceptance checks");
		if (from < 0) throw new IllegalArgumentException("No acceptance checks in the document");
		int to = doc.indexOf("\n### ", from);
		for (String line : doc.substring(from, to < 0 ? doc.length() : to).split("\n")) {
			String[] cells = line.split("\\|");
			if (cells.length < 3) continue;
			String request = cells[1].strip();
			if (!request.startsWith("“") || !request.endsWith("”")) continue;
			Set<String> expected = new LinkedHashSet<>();
			Matcher names = NAME.matcher(cells[2]);
			while (names.find()) {
				for (String step : names.group(1).split("→")) expected.add(step.strip());
			}
			Matcher quoted = REQUEST.matcher(request);
			while (quoted.find()) out.add(new Case(quoted.group(1), List.copyOf(expected)));
		}
		return out;
	}

	private static List<Result> run(List<Case> cases, String model, String secret, String key) throws Exception {
		Path home = Files.createTempDirectory("tau-routing-");
		List<Result> out = new ArrayList<>();
		try (EmbeddedVenue venue = EmbeddedVenue.launch(SharedVenue.config(home))) {
			AppConfig.Chat defaults = AppConfig.parse("{}", home).chat();
			AppConfig.Chat chat = new AppConfig.Chat(defaults.agentId(), defaults.operation(), model, defaults.systemPrompt());
			for (Case asked : cases) {
				// An owner of its own for each request, so nothing one chat remembered or wrote reaches the next.
				String did = Identity.of("routing-" + out.size()).userDID(venue.did());
				venue.engine().getVenueState().users().ensure(Strings.create(did));
				venue.secrets(did, true).store(secret, key, venue.secretKey());
				Venue owner = venue.clientAs(did);
				ChatSession session = new ChatSession(owner, chat, "Sam").withCaps(AgentPermissions.ASSISTANT)
					.waitingForModel(MODEL_SILENCE_SECONDS);
				List<String> loaded = new ArrayList<>();
				boolean failed = false;
				try {
					String sid = ask(session, asked.request());
					for (AgentContext.Load load : AgentContext.load(owner, chat.agentId(), sid).loads()) {
						// What the app itself counts as a loaded skill (Tau.java), named by the last step of its path.
						if (!"skill".equals(load.kind()) || load.ref() == null) continue;
						String name = load.ref().substring(load.ref().lastIndexOf('/') + 1);
						if (!loaded.contains(name)) loaded.add(name);
					}
				} catch (Exception e) {
					failed = true;
					loaded.add("(failed: " + e + ")");
				}
				out.add(new Result(asked, loaded));
				if (failed && out.size() == 1) {
					throw new IllegalStateException("The first request failed, so the rest were not asked: " + loaded.get(0));
				}
			}
		} finally {
			delete(home);
		}
		return out;
	}

	/** Sends {@code request} and waits for the whole turn, stopping the reply when it outlasts the limit. */
	private static String ask(ChatSession session, String request) throws Exception {
		ExecutorService one = Executors.newSingleThreadExecutor();
		try {
			Future<String> turn = one.submit(() -> session.send(request).sessionId());
			try {
				return turn.get(TURN_SECONDS, TimeUnit.SECONDS);
			} catch (TimeoutException e) {
				session.stopReply();
				throw new IllegalStateException("no answer within " + TURN_SECONDS + " seconds; the reply was stopped");
			}
		} finally {
			one.shutdownNow();
		}
	}

	private static void delete(Path home) {
		try (Stream<Path> files = Files.walk(home)) {
			files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
		} catch (IOException e) {
			System.out.println("Couldn't clear " + home + ": " + e);
		}
	}

	static String report(String model, List<Result> results) {
		StringBuilder s = new StringBuilder("Routing check, model " + model + "\n\n| Request | Expected | Loaded | |\n|---|---|---|---|\n");
		long hits = 0;
		for (Result r : results) {
			if (r.hit()) hits++;
			s.append("| ").append(r.asked().request()).append(" | ").append(String.join(", ", r.asked().expected())).append(" | ")
				.append(String.join(", ", r.loaded()).replace('|', '/').replaceAll("\\s+", " ")).append(" | ").append(r.hit() ? "as expected" : "DIFFERENT").append(" |\n");
		}
		return s.append("\n").append(hits).append(" of ").append(results.size()).append(" as expected.").toString();
	}
}
