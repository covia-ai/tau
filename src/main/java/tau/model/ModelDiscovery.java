package tau.model;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.MapEntry;
import convex.core.data.Maps;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import convex.core.util.JSON;

/**
 * The models each provider lists when asked with the owner's key, which may
 * hold some that key can't use or that take no chat. Asked for only when the
 * owner looks: {@link #open} when a model picker, Settings or the New agent
 * form opens, {@link #refresh} when they press Refresh, {@link #keyChanged} when
 * they save a key. The venue does the
 * asking ({@code v/ops/langchain/models} with {@code live: true}); this class
 * knows nothing of any provider.
 *
 * <p>An answer is kept in one plain JSON file, the owner's own, holding ids
 * and labels and when each was asked: never a key. {@link #open} asks again
 * only when that is missing or older than {@link #MAX_AGE_MILLIS}. There is no
 * timer and no retry: a failed ask leaves the last list in place, and that
 * provider is not asked again until the owner presses Refresh or saves its key.</p>
 */
public final class ModelDiscovery {

	private static final Logger log = LoggerFactory.getLogger(ModelDiscovery.class);

	/** How long an answer stands before opening a picker asks again. */
	public static final long MAX_AGE_MILLIS = TimeUnit.HOURS.toMillis(24);

	/** Longer than the venue's own limit on the provider's answer, so the venue's failure is the one seen. */
	private static final long ANSWER_SECONDS = 40;

	private static final String FAILED = "Couldn't get the list. Check your key and connection, then try again.";
	private static final String UNSUPPORTED = "This version can't ask a provider for its models yet.";

	/** One provider's list and when it was asked for, in epoch milliseconds. */
	public record Listing(long askedAt, List<Providers.Model> models) {
	}

	private final Path file;
	private final LongSupplier clock;
	private final Function<String, CompletableFuture<ACell>> ask;
	private final BiConsumer<String, List<Providers.Model>> show;
	private final BiConsumer<String, String> say;
	private final Executor executor;
	/**
	 * Providers being asked now, so opening a picker twice asks once. The value
	 * says what follows: nothing, or one more ask because a key was saved or
	 * Refresh pressed meanwhile, since the ask under way may hold the old key.
	 */
	private final Map<String, Next> asking = new ConcurrentHashMap<>();

	private enum Next { NOTHING, ASK, ASK_AND_SAY }
	/** Providers whose last ask failed: opening a picker does not ask them again, only Refresh or a new key does. */
	private final Set<String> failed = ConcurrentHashMap.newKeySet();

	/**
	 * @param file  the owner's cache file; its folder is made on the first answer
	 * @param clock epoch milliseconds
	 * @param ask   asks the venue for one provider's list, by provider id
	 * @param show  takes a provider's list, cached or new; called off the event thread
	 * @param say   takes why a {@link #refresh} got no list, for the owner; called off the event thread
	 */
	public ModelDiscovery(Path file, LongSupplier clock, Function<String, CompletableFuture<ACell>> ask,
			BiConsumer<String, List<Providers.Model>> show, BiConsumer<String, String> say, Executor executor) {
		this.file = file;
		this.clock = clock;
		this.ask = ask;
		this.show = show;
		this.say = say;
		this.executor = executor;
	}

	/**
	 * Shows the kept list, and asks the provider only if it is missing or
	 * stale and the last ask did not fail. Done when shown.
	 */
	public CompletableFuture<Void> open(String providerId) {
		return CompletableFuture.runAsync(() -> discover(providerId, false, false), executor);
	}

	/** The owner saved a key for this provider: asks it whatever the last ask gave. Done when shown. */
	public CompletableFuture<Void> keyChanged(String providerId) {
		return CompletableFuture.runAsync(() -> discover(providerId, true, false), executor);
	}

	/** Shows the kept list and asks the provider whatever its age, saying so if that fails. Done when shown. */
	public CompletableFuture<Void> refresh(String providerId) {
		return CompletableFuture.runAsync(() -> discover(providerId, true, true), executor);
	}

	private void discover(String providerId, boolean asked, boolean sayFailure) {
		Listing kept = read(file).get(providerId);
		if (kept != null) show.accept(providerId, kept.models());
		boolean settled = isFresh(kept, clock.getAsLong()) || failed.contains(providerId);
		if (settled && !asked) return;
		Next next = !asked ? Next.NOTHING : sayFailure ? Next.ASK_AND_SAY : Next.ASK;
		boolean[] mine = new boolean[1];
		asking.compute(providerId, (id, was) -> {
			if (was == null) mine[0] = true;
			return (was == null) ? Next.NOTHING : (next.compareTo(was) > 0) ? next : was;
		});
		if (!mine[0]) return;
		try {
			List<Providers.Model> models = available(ask.apply(providerId).get(ANSWER_SECONDS, TimeUnit.SECONDS));
			if (models == null) {
				// Covia before covia#965 answers without a list, and with no error.
				failed.add(providerId);
				log.info("This Covia does not list the models {} offers", providerId);
				if (sayFailure) say.accept(providerId, UNSUPPORTED);
				return;
			}
			// Nothing to choose from is no answer: it must not take the place of a list that has some.
			if (models.isEmpty()) throw new IllegalStateException("the list has no models");
			keep(providerId, new Listing(clock.getAsLong(), models));
			failed.remove(providerId);
			show.accept(providerId, models);
		} catch (Exception e) {
			if (e instanceof InterruptedException) Thread.currentThread().interrupt();
			// The kept list stays as shown. No key yet is the usual cause, so only Refresh asks again.
			failed.add(providerId);
			log.warn("Could not list the models {} offers: {}", providerId, e.toString());
			if (sayFailure) say.accept(providerId, FAILED);
		} finally {
			Next then = asking.remove(providerId);
			if (then != Next.NOTHING) discover(providerId, true, then == Next.ASK_AND_SAY);
		}
	}

	/** Whether {@code listing} still stands at {@code now}. One from the future (a clock set back) does not. */
	public static boolean isFresh(Listing listing, long now) {
		if (listing == null) return false;
		long age = now - listing.askedAt();
		return age >= 0 && age < MAX_AGE_MILLIS;
	}

	/**
	 * The list in a {@code live} report: {@code providers[0].availableModels},
	 * each {@code {id, name}}. Null when the report holds none; a model
	 * without a name goes by its id.
	 */
	public static List<Providers.Model> available(ACell report) {
		if (!(RT.getIn(report, "providers") instanceof AVector<?> providers) || providers.isEmpty()) return null;
		return models(RT.getIn((ACell) providers.get(0), "availableModels"), "name");
	}

	/** The models in {@code cell}, each called what its {@code nameKey} says, or else its id. */
	private static List<Providers.Model> models(ACell cell, String nameKey) {
		if (!(cell instanceof AVector<?> entries)) return null;
		List<Providers.Model> models = new ArrayList<>();
		for (long i = 0; i < entries.count(); i++) {
			ACell entry = (ACell) entries.get(i);
			AString id = RT.ensureString(RT.getIn(entry, "id"));
			if (id == null || id.toString().isBlank()) continue;
			AString name = RT.ensureString(RT.getIn(entry, nameKey));
			boolean named = name != null && !name.toString().isBlank();
			models.add(new Providers.Model(id.toString(), named ? name.toString() : id.toString()));
		}
		return List.copyOf(models);
	}

	/** The file's listings by provider id; a missing or unreadable file, or a malformed entry, is none. */
	static Map<String, Listing> read(Path file) {
		Map<String, Listing> listings = new TreeMap<>();
		ACell parsed;
		try {
			parsed = JSON.parseJSON5(Files.readString(file));
		} catch (IOException | RuntimeException e) {
			return listings;
		}
		if (!(parsed instanceof AMap<?, ?> byProvider)) return listings;
		for (long i = 0; i < byProvider.count(); i++) {
			MapEntry<?, ?> e = byProvider.entryAt(i);
			CVMLong askedAt = RT.ensureLong(RT.getIn(e.getValue(), "askedAt"));
			List<Providers.Model> models = models(RT.getIn(e.getValue(), "models"), "label");
			if (!(e.getKey() instanceof AString provider) || askedAt == null || models == null) continue;
			listings.put(provider.toString(), new Listing(askedAt.longValue(), models));
		}
		return listings;
	}

	/** Two providers may answer at once: each adds to what the other wrote. */
	private synchronized void keep(String providerId, Listing listing) throws IOException {
		Map<String, Listing> listings = read(file);
		listings.put(providerId, listing);
		Files.createDirectories(file.getParent());
		// Written beside the file and moved over it, so a crash leaves the old list or the new one.
		Path beside = file.resolveSibling(file.getFileName() + ".tmp");
		Files.writeString(beside, JSON.printPretty(encode(listings)).toString());
		Files.move(beside, file, StandardCopyOption.REPLACE_EXISTING);
	}

	private static AMap<AString, ACell> encode(Map<String, Listing> listings) {
		AMap<AString, ACell> byProvider = Maps.empty();
		for (Map.Entry<String, Listing> e : listings.entrySet()) {
			AVector<ACell> models = Vectors.empty();
			for (Providers.Model m : e.getValue().models()) {
				models = models.conj(Maps.of("id", m.id(), "label", m.label()));
			}
			byProvider = byProvider.assoc(convex.core.data.Strings.create(e.getKey()),
				Maps.of("askedAt", e.getValue().askedAt(), "models", models));
		}
		return byProvider;
	}
}
