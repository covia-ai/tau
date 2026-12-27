package tau.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import tau.model.Providers.Model;

/**
 * Makes a picker's list from the models a provider or the bundled catalogue
 * names: each model once, no two reading alike, the ones to recommend first.
 */
public final class ModelListing {

	/** A model as its source names it: {@code label} null when it gives none, {@code created} 0 when it doesn't say. */
	public record Entry(String id, String label, long created) {
	}

	private ModelListing() {
	}

	/**
	 * The list to show for {@code entries}: those in {@code leading} first, in
	 * its order, then the newest, and otherwise as they came. A dated snapshot
	 * goes when the model's standing id is there too.
	 */
	public static List<Model> arrange(List<String> leading, List<Entry> entries) {
		List<Entry> kept = new ArrayList<>(withoutTwins(entries));
		kept.sort(Comparator.comparingInt((Entry e) -> rank(leading, e.id()))
			.thenComparing(Comparator.comparingLong(Entry::created).reversed()));
		Set<String> seen = new HashSet<>(), shared = new HashSet<>();
		for (Entry e : kept) {
			if (!seen.add(labelOf(e))) shared.add(labelOf(e));
		}
		return kept.stream()
			.map(e -> new Model(e.id(), shared.contains(labelOf(e)) ? labelOf(e) + " (" + e.id() + ")" : labelOf(e)))
			.toList();
	}

	private static int rank(List<String> leading, String id) {
		int at = leading.indexOf(id);
		return (at < 0) ? leading.size() : at;
	}

	private static String labelOf(Entry e) {
		return (e.label() == null || e.label().isBlank()) ? ModelNames.label(e.id()) : e.label().strip();
	}

	/** One entry for each model with a standing id, {@code -latest} before the plain one; every snapshot of the others. */
	private static List<Entry> withoutTwins(List<Entry> entries) {
		Map<String, Entry> standing = new LinkedHashMap<>();
		for (Entry e : entries) {
			if (ModelNames.isDated(e.id())) continue;
			standing.merge(ModelNames.undated(e.id()), e, (a, b) -> b.id().endsWith("-latest") ? b : a);
		}
		Set<String> ids = new HashSet<>();
		return entries.stream()
			.filter(e -> standing.getOrDefault(ModelNames.undated(e.id()), e).id().equals(e.id()))
			.filter(e -> ids.add(e.id()))
			.toList();
	}
}
