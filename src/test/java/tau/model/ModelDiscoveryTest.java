package tau.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import convex.core.data.ACell;
import convex.core.data.Maps;
import convex.core.data.Vectors;
import tau.ExpectedLogs;
import tau.model.ModelDiscovery.Listing;
import tau.model.Providers.Model;

/** When a provider is asked for its models, and what is kept of its answer. No venue: the ask is a stand-in. */
class ModelDiscoveryTest {

	private static final Model INVENTED = new Model("gpt-invented", "GPT Invented");

	/** A provider that answers with {@link #answer}, or fails while it is null, counting the asks. */
	private static final class Asked {
		final List<String> asks = new ArrayList<>();
		final List<List<Model>> shown = new ArrayList<>();
		final List<String> said = new ArrayList<>();
		boolean supported = true;
		List<Model> answer = List.of(INVENTED);
		long now = 1_000_000;

		ModelDiscovery discovery(Path file) {
			return new ModelDiscovery(file, () -> now, provider -> {
				asks.add(provider);
				if (!supported) return CompletableFuture.completedFuture(Maps.of("providers", Vectors.of(Maps.of("provider", provider))));
				return (answer == null) ? CompletableFuture.failedFuture(new IllegalStateException("no key"))
					: CompletableFuture.completedFuture(report(answer));
			}, (provider, models) -> shown.add(models), (provider, why) -> said.add(provider), Runnable::run);
		}
	}

	private static ACell report(List<Model> models) {
		var available = Vectors.<ACell>empty();
		for (Model m : models) available = available.conj(Maps.of("id", m.id(), "name", m.label()));
		return Maps.of("providers", Vectors.of(Maps.of("provider", "openai", "availableModels", available)));
	}

	@Test
	void readsTheProvidersOwnList() {
		assertEquals(List.of(INVENTED), ModelDiscovery.available(report(List.of(INVENTED))));
		ACell unnamed = Maps.of("providers", Vectors.of(Maps.of("availableModels", Vectors.of(Maps.of("id", "x")))));
		assertEquals(List.of(new Model("x", "x")), ModelDiscovery.available(unnamed), "an id is its own name");
		assertNull(ModelDiscovery.available(Maps.of("providers", Vectors.of(Maps.of("provider", "openai")))));
		assertNull(ModelDiscovery.available(null));
	}

	@Test
	void anAnswerWithNoModelsLeavesTheListInPlace(@TempDir Path dir) {
		Asked asked = new Asked();
		Path file = dir.resolve("owner.json");
		ModelDiscovery discovery = asked.discovery(file);
		discovery.open("openai").join();
		asked.answer = List.of();
		asked.shown.clear();
		try (var logs = ExpectedLogs.warn(ModelDiscovery.class, "Could not list the models openai offers:")) {
			discovery.refresh("openai").join();
		}
		assertEquals(List.of(List.of(INVENTED)), asked.shown, "the kept list, and never an empty one");
		assertEquals(List.of("openai"), asked.said);
		assertEquals(List.of(INVENTED), ModelDiscovery.read(file).get("openai").models());
	}

	@Test
	void aListingStandsForADay() {
		Listing listing = new Listing(1000, List.of());
		assertTrue(ModelDiscovery.isFresh(listing, 1000));
		assertTrue(ModelDiscovery.isFresh(listing, 1000 + ModelDiscovery.MAX_AGE_MILLIS - 1));
		assertFalse(ModelDiscovery.isFresh(listing, 1000 + ModelDiscovery.MAX_AGE_MILLIS), "a day old");
		assertFalse(ModelDiscovery.isFresh(listing, 999), "asked after now: the clock was set back");
		assertFalse(ModelDiscovery.isFresh(null, 1000), "never asked");
	}

	@Test
	void asksOnlyWhenLookedAtAndTheListIsMissingOrStale(@TempDir Path dir) throws Exception {
		Asked asked = new Asked();
		ModelDiscovery discovery = asked.discovery(dir.resolve("lists").resolve("owner.json"));
		assertEquals(List.of(), asked.asks, "nothing is asked until a picker is looked at");

		discovery.open("openai").get();
		assertEquals(List.of("openai"), asked.asks, "no list kept: asked");
		assertEquals(List.of(List.of(INVENTED)), asked.shown);

		asked.now += ModelDiscovery.MAX_AGE_MILLIS - 1;
		discovery.open("openai").get();
		assertEquals(1, asked.asks.size(), "a fresh list is not asked for again");
		assertEquals(2, asked.shown.size(), "but is shown");

		discovery.open("anthropic").get();
		assertEquals(List.of("openai", "anthropic"), asked.asks, "another provider has no list yet");

		asked.now += 1;
		discovery.open("openai").get();
		assertEquals(3, asked.asks.size(), "a day old: asked");

		discovery.refresh("openai").get();
		assertEquals(4, asked.asks.size(), "Refresh asks whatever the age");
	}

	@Test
	void theListOutlivesTheProcessAndAFailedAsk(@TempDir Path dir) throws Exception {
		Path file = dir.resolve("owner.json");
		new Asked().discovery(file).open("openai").get();

		Asked later = new Asked();
		later.answer = null;
		later.now += ModelDiscovery.MAX_AGE_MILLIS;
		ModelDiscovery discovery = later.discovery(file);
		try (var logs = ExpectedLogs.warn(ModelDiscovery.class, "Could not list the models openai offers:")) {
			discovery.open("openai").get();
		}
		assertEquals(List.of("openai"), later.asks, "asked once, with no retry");
		assertEquals(List.of(List.of(INVENTED)), later.shown, "the kept list is still the one shown");
		assertEquals(List.of(INVENTED), ModelDiscovery.read(file).get("openai").models());
	}

	@Test
	void aProviderThatFailedIsAskedAgainOnlyByRefresh(@TempDir Path dir) throws Exception {
		Asked asked = new Asked();
		asked.answer = null;
		ModelDiscovery discovery = asked.discovery(dir.resolve("owner.json"));
		try (var logs = ExpectedLogs.warn(ModelDiscovery.class, "Could not list the models openai offers:")) {
			discovery.open("openai").get();
			discovery.open("openai").get();
			assertEquals(1, asked.asks.size(), "looking again does not repeat a failed ask");
			discovery.refresh("openai").get();
			assertEquals(2, asked.asks.size(), "Refresh asks all the same");
			discovery.open("openai").get();
			assertEquals(2, asked.asks.size(), "and its failure is not repeated either");
		}

		asked.answer = List.of(INVENTED);
		discovery.refresh("openai").get();
		asked.now += ModelDiscovery.MAX_AGE_MILLIS;
		discovery.open("openai").get();
		assertEquals(4, asked.asks.size(), "once it has answered, a stale list is asked for as before");
	}

	@Test
	void aSavedKeyAsksAgainAndOnlyRefreshSaysWhatFailed(@TempDir Path dir) throws Exception {
		Asked asked = new Asked();
		asked.answer = null;
		ModelDiscovery discovery = asked.discovery(dir.resolve("owner.json"));
		try (var logs = ExpectedLogs.warn(ModelDiscovery.class, "Could not list the models openai offers:")) {
			discovery.open("openai").get();
			assertEquals(List.of(), asked.said, "looking says nothing");
			discovery.refresh("openai").get();
			assertEquals(List.of("openai"), asked.said, "the owner asked, so is told");
		}
		asked.answer = List.of(INVENTED);
		discovery.keyChanged("openai").get();
		assertEquals(3, asked.asks.size());
		assertEquals(List.of(List.of(INVENTED)), asked.shown, "the list comes with the key");
	}

	@Test
	void aKeySavedDuringAnAskIsTriedOnceThatAskEnds(@TempDir Path dir) throws Exception {
		List<CompletableFuture<ACell>> asks = new java.util.concurrent.CopyOnWriteArrayList<>(
			List.of(new CompletableFuture<>(), CompletableFuture.completedFuture(report(List.of(INVENTED)))));
		var count = new java.util.concurrent.atomic.AtomicInteger();
		var begun = new java.util.concurrent.CountDownLatch(1);
		List<List<Model>> shown = new java.util.concurrent.CopyOnWriteArrayList<>();
		ModelDiscovery discovery = new ModelDiscovery(dir.resolve("owner.json"), () -> 1000, provider -> {
			CompletableFuture<ACell> answer = asks.get(count.getAndIncrement());
			begun.countDown();
			return answer;
		}, (provider, models) -> shown.add(models), (provider, why) -> { }, Thread::startVirtualThread);

		CompletableFuture<Void> looking = discovery.open("openai");
		assertTrue(begun.await(10, java.util.concurrent.TimeUnit.SECONDS));
		discovery.keyChanged("openai").get(10, java.util.concurrent.TimeUnit.SECONDS);
		assertEquals(1, count.get(), "one ask at a time");
		try (var logs = ExpectedLogs.warn(ModelDiscovery.class, "Could not list the models openai offers:")) {
			asks.get(0).completeExceptionally(new IllegalStateException("no key"));
			looking.get(10, java.util.concurrent.TimeUnit.SECONDS);
		}
		assertEquals(List.of(List.of(INVENTED)), shown, "the new key's list, with no Refresh");
	}

	@Test
	void aCoviaThatListsNoModelsIsNotAskedAgainByLooking(@TempDir Path dir) throws Exception {
		Asked asked = new Asked();
		asked.supported = false;
		ModelDiscovery discovery = asked.discovery(dir.resolve("owner.json"));
		discovery.open("openai").get();
		discovery.open("openai").get();
		assertEquals(1, asked.asks.size());
		discovery.refresh("openai").get();
		assertEquals(List.of("openai"), asked.said);
		assertEquals(List.of(), asked.shown);
	}

	@Test
	void keepsOnlyModelNamesAndEachUsersApart(@TempDir Path dir) throws Exception {
		Path mine = dir.resolve("mine.json");
		Path theirs = dir.resolve("theirs.json");
		new Asked().discovery(mine).open("openai").get();
		Asked other = new Asked();
		other.answer = List.of(new Model("gpt-other", "GPT Other"));
		other.discovery(theirs).open("openai").get();

		assertEquals(List.of(INVENTED), ModelDiscovery.read(mine).get("openai").models());
		assertEquals(other.answer, ModelDiscovery.read(theirs).get("openai").models());
		String kept = Files.readString(mine);
		assertEquals(new Listing(1_000_000, List.of(INVENTED)), ModelDiscovery.read(mine).get("openai"));
		assertFalse(kept.contains("gpt-other"));
		assertTrue(ModelDiscovery.read(dir.resolve("absent.json")).isEmpty());
		Files.writeString(mine, "{\"openai\": {\"models\": 3}, \"x\": [");
		assertTrue(ModelDiscovery.read(mine).isEmpty(), "a damaged file is no list, never a failure");
	}
}
