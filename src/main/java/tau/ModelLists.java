package tau;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.adapter.AAdapter;
import tau.connections.Grants;
import tau.connections.WholeAnswer;
import tau.model.ModelListing;
import tau.model.ModelSources;
import tau.model.Providers;
import tau.model.Providers.Model;

/**
 * Each provider's own list of models, asked for with the owner's stored key.
 * The key is read for the one request, sent to its provider's address alone,
 * and never logged or kept here. A check changes only what the pickers list,
 * never the model in use.
 *
 * <p>What each event does to a provider's list:</p>
 * <pre>
 * state \ event | day's look       | Refresh | key saved | listed   | failed or empty   | no key
 * never listed  | check            | check   | check     | -        | -                 | -
 * listed        | check if not yet | check   | check     | -        | -                 | -
 *               | today            |         |           |          |                   |
 * checking      | -                | -       | restart   | replaced | kept, with reason | dropped
 * </pre>
 * <p>The day's look is between 08:00 and 22:00, so a computer that was off or
 * asleep in the morning checks soon after it is back. After a failure it waits
 * an hour. Checks are numbered, and only the latest one's answer counts: an
 * older one was asked with a key since replaced.</p>
 *
 * <p>The lists are public, so they are kept in {@value #FILE}, a plain file
 * that can be deleted at any time.</p>
 */
public final class ModelLists implements AutoCloseable {

	private static final Logger log = LoggerFactory.getLogger(ModelLists.class);

	static final String FILE = "models.json";

	static final LocalTime OPENS = LocalTime.of(8, 0), CLOSES = LocalTime.of(22, 0);
	private static final Duration RETRY = Duration.ofHours(1);
	private static final long FIRST_MINUTES = 1, LOOK_MINUTES = 10;

	private static final Duration WITHIN = Duration.ofSeconds(20);
	private static final int MAX_ANSWER = 16 << 20;
	private static final int MOST_PAGES = 10;

	/** What Settings says of a provider's list: when it was last had (null: never), why the last check failed, and whether one is under way. */
	public record Status(Instant checked, String problem, boolean checking) {
	}

	/** {@code models} is null until the provider has listed some; {@code asking} is the number of the check under way, or 0. */
	record State(Instant checked, List<Model> models, String problem, Instant tried, long asking) {
		static final State NEW = new State(null, null, null, null, 0);
	}

	private sealed interface Answer {
		record Listed(List<Model> models) implements Answer {
		}

		record Failed(String reason) implements Answer {
		}

		record NoKey() implements Answer {
		}
	}

	private final Path file;
	private final Supplier<UpdateCheck.Home> home;
	private final Supplier<ZonedDateTime> clock;
	private final UnaryOperator<URI> route;
	private final Runnable changed;
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
		.followRedirects(HttpClient.Redirect.NEVER).build();
	private final Map<String, State> states;
	private long checks;
	private ScheduledExecutorService timer;
	private boolean closed;

	/** {@code home}: the owner's venue, or null while Tau is locked. {@code changed} runs after each change, on any thread. */
	public ModelLists(Path folder, Supplier<UpdateCheck.Home> home, Runnable changed) {
		this(folder, home, () -> ZonedDateTime.now(ZoneId.systemDefault()), UnaryOperator.identity(), changed);
	}

	/** {@code route} turns a provider's address into the one asked: for tests. */
	ModelLists(Path folder, Supplier<UpdateCheck.Home> home, Supplier<ZonedDateTime> clock, UnaryOperator<URI> route,
			Runnable changed) {
		this.file = folder.resolve(FILE);
		this.home = home;
		this.clock = clock;
		this.route = route;
		this.changed = changed;
		this.states = read(file);
	}

	/** Each provider's models as last listed, by provider id; none for a provider that has not listed any. */
	public synchronized Map<String, List<Model>> lists() {
		Map<String, List<Model>> lists = new HashMap<>();
		states.forEach((provider, s) -> {
			if (s.models() != null) lists.put(provider, s.models());
		});
		return lists;
	}

	/** How {@code provider}'s list stands, or null for one that isn't asked. */
	public synchronized Status status(String provider) {
		if (ModelSources.of(provider) == null) return null;
		State s = state(provider);
		return new Status(s.checked(), s.problem(), s.asking() != 0);
	}

	/** Begins the day's looks. Once; more calls do nothing. */
	public synchronized void start() {
		if (timer != null || closed) return;
		timer = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "tau-model-lists");
			t.setDaemon(true);
			return t;
		});
		// Often, since the timer stands still while the computer sleeps: a day's look follows waking by minutes.
		timer.scheduleWithFixedDelay(this::look, FIRST_MINUTES, LOOK_MINUTES, TimeUnit.MINUTES);
	}

	private void look() {
		try {
			checkDue();
		} catch (RuntimeException e) { // or the timer would stop
			log.warn("Could not look for new models: {}", e.getClass().getSimpleName());
		}
	}

	/** Asks each provider whose list is due. Completes when all have answered. */
	CompletableFuture<Void> checkDue() {
		if (home.get() == null) return CompletableFuture.completedFuture(null);
		ZonedDateTime now = clock.get();
		return CompletableFuture.allOf(ModelSources.ALL.stream()
			.filter(source -> isDue(stateOf(source.provider()), now))
			.map(source -> check(source, false)).toArray(CompletableFuture[]::new));
	}

	/** Whether the day's look should ask: by day, not yet asked today, and not just after a failure. */
	static boolean isDue(State s, ZonedDateTime now) {
		LocalTime time = now.toLocalTime();
		if (time.isBefore(OPENS) || !time.isBefore(CLOSES)) return false;
		return !isBetween(s.checked(), now.with(OPENS).toInstant(), now.toInstant())
			&& !isBetween(s.tried(), now.toInstant().minus(RETRY), now.toInstant());
	}

	/** A time after {@code to} is from before a clock was put right, and counts for nothing. */
	private static boolean isBetween(Instant at, Instant from, Instant to) {
		return at != null && !at.isBefore(from) && !at.isAfter(to);
	}

	/** The owner's Refresh: asks now, unless a check is already under way. */
	public CompletableFuture<Void> refresh(String provider) {
		return checkNow(provider, false);
	}

	/** Asks now with the key just saved, in place of any check under way with the one before. */
	public CompletableFuture<Void> keySaved(String provider) {
		return checkNow(provider, true);
	}

	private CompletableFuture<Void> checkNow(String provider, boolean restart) {
		ModelSources.Source source = ModelSources.of(provider);
		return (source == null) ? CompletableFuture.completedFuture(null) : check(source, restart);
	}

	private CompletableFuture<Void> check(ModelSources.Source source, boolean restart) {
		long number;
		synchronized (this) {
			State s = state(source.provider());
			if (closed || (s.asking() != 0 && !restart)) return CompletableFuture.completedFuture(null);
			number = ++checks;
			states.put(source.provider(), new State(s.checked(), s.models(), s.problem(), clock.get().toInstant(), number));
		}
		changed.run();
		return CompletableFuture.runAsync(() -> {
			Answer answer;
			try {
				answer = ask(source);
			} catch (RuntimeException e) { // its words could quote the key
				log.warn("Asking {} for its models failed: {}", source.provider(), e.getClass().getSimpleName());
				answer = new Answer.Failed("Something went wrong in Tau.");
			}
			if (settle(source.provider(), number, answer)) changed.run();
		}, AAdapter.VIRTUAL_EXECUTOR);
	}

	/** Applies check {@code number}'s answer; false when a later one has taken its place. */
	private synchronized boolean settle(String provider, long number, Answer answer) {
		State s = state(provider);
		if (closed || s.asking() != number) return false;
		State next = switch (answer) {
			case Answer.Listed l -> new State(clock.get().toInstant(), l.models(), null, s.tried(), 0);
			case Answer.Failed f -> new State(s.checked(), s.models(), f.reason(), s.tried(), 0);
			case Answer.NoKey n -> new State(null, null, "There's no key for it yet.", s.tried(), 0);
		};
		states.put(provider, next);
		if (next.models() != s.models()) write();
		return true;
	}

	private Answer ask(ModelSources.Source source) {
		String label = Providers.byId(source.provider()).label();
		UpdateCheck.Home at = home.get();
		if (at == null) return new Answer.Failed(Tau.APP_NAME + " is still starting.");
		String key = at.engine().resolveSecret("s/" + Providers.byId(source.provider()).secretName(),
			at.engine().context(Strings.create(at.owner())), Grants.origin(source.address().getHost()));
		if (key == null || key.isBlank()) return new Answer.NoKey();
		List<ModelListing.Entry> found = new ArrayList<>();
		URI next = source.address();
		try {
			for (int page = 0; next != null && page < MOST_PAGES; page++) {
				HttpResponse<byte[]> answer = WholeAnswer.send(http, request(source, next, key), MAX_ANSWER + 1, WITHIN);
				if (answer.statusCode() != 200) return new Answer.Failed(refusal(label, answer.statusCode()));
				if (answer.body().length > MAX_ANSWER) return new Answer.Failed(unreadable(label));
				ModelSources.Page read = ModelSources.read(source, next, new String(answer.body(), StandardCharsets.UTF_8),
					clock.get().toLocalDate());
				found.addAll(read.models());
				next = read.next();
			}
		} catch (IllegalArgumentException e) {
			// A key no header can carry, whose exception quotes it, or an answer that isn't a list.
			return new Answer.Failed(found.isEmpty() && !sendable(key) ? "The stored key can't be used: paste it again."
				: unreadable(label));
		} catch (IOException e) {
			return new Answer.Failed(label + " couldn't be reached.");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return new Answer.Failed("The check was stopped.");
		}
		List<Model> models = ModelListing.arrange(Providers.leading(source.provider()), found);
		return models.isEmpty() ? new Answer.Failed(label + " listed no models an agent can use.") : new Answer.Listed(models);
	}

	private HttpRequest request(ModelSources.Source source, URI address, String key) {
		HttpRequest.Builder request = HttpRequest.newBuilder(route.apply(address)).timeout(WITHIN)
			.header("Accept", "application/json").header("User-Agent", "Tau")
			.header(source.keyHeader(), source.keyPrefix() + key);
		source.headers().forEach(request::header);
		return request.build();
	}

	private static boolean sendable(String key) {
		return key.chars().allMatch(c -> c > ' ' && c < 127);
	}

	private static String refusal(String label, int status) {
		return switch (status) {
			case 401, 403 -> label + " refused the key.";
			case 429 -> label + " is busy: try again later.";
			default -> label + " answered with an error (HTTP " + status + ").";
		};
	}

	private static String unreadable(String label) {
		return label + " sent an answer " + Tau.APP_NAME + " couldn't read.";
	}

	private synchronized State stateOf(String provider) {
		return state(provider);
	}

	private State state(String provider) {
		return states.getOrDefault(provider, State.NEW);
	}

	/** Saves every list there is. One that can't be saved is still used, and asked for again after a restart. */
	private void write() {
		AMap<AString, ACell> all = Maps.empty();
		for (Map.Entry<String, State> e : states.entrySet()) {
			State s = e.getValue();
			if (s.models() == null) continue;
			AVector<ACell> models = Vectors.empty();
			for (Model m : s.models()) models = models.conj(Maps.of("id", m.id(), "label", m.label()));
			all = all.assoc(Strings.create(e.getKey()), Maps.of("checked", s.checked().toString(), "models", models));
		}
		try {
			Files.createDirectories(file.getParent());
			Path temporary = Files.createTempFile(file.getParent(), "models-", ".tmp");
			try {
				Files.writeString(temporary, JSON.toStringPretty(all) + "\n");
				Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			} finally {
				Files.deleteIfExists(temporary);
			}
		} catch (IOException e) {
			log.warn("Could not save {}: {}", FILE, e.toString());
		}
	}

	/** The lists as saved. What isn't a list is left out: it is asked for again. */
	private static Map<String, State> read(Path file) {
		Map<String, State> states = new HashMap<>();
		if (Files.notExists(file)) return states;
		try {
			ACell root = JSON.parse(Files.readString(file));
			for (ModelSources.Source source : ModelSources.ALL) {
				State saved = saved(RT.getIn(root, source.provider()));
				if (saved != null) states.put(source.provider(), saved);
			}
		} catch (IOException | RuntimeException | StackOverflowError e) {
			log.warn("Left {} unread: {}", FILE, e.getClass().getSimpleName());
		}
		return states;
	}

	private static State saved(ACell entry) {
		if (!(entry instanceof AMap<?, ?>) || !(RT.getIn(entry, "models") instanceof AVector<?> list)) return null;
		List<Model> models = new ArrayList<>();
		for (long i = 0; i < list.count(); i++) {
			String id = String.valueOf(RT.getIn((ACell) list.get(i), "id"));
			String label = ModelSources.cleanLabel(String.valueOf(RT.getIn((ACell) list.get(i), "label")));
			if (ModelSources.validId(id) && label != null) models.add(new Model(id, label));
		}
		try {
			Instant checked = Instant.parse(String.valueOf(RT.getIn(entry, "checked")));
			return models.isEmpty() ? null : new State(checked, List.copyOf(models), null, null, 0);
		} catch (DateTimeParseException e) {
			return null;
		}
	}

	/** Stops looking, and drops the answer of any check under way. */
	@Override
	public synchronized void close() {
		closed = true;
		if (timer != null) timer.shutdownNow();
	}
}
