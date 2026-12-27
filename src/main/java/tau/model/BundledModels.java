package tau.model;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.lang.RT;
import convex.core.util.JSON;
import tau.model.Providers.Model;

/**
 * The models Covia's own catalogue names, read from the file the venue
 * publishes {@code v/models} from: the list while a provider can't be asked,
 * the ones to recommend, and which ids have a preset to run.
 */
final class BundledModels {

	private static final String RESOURCE = "/adapters/langchain/model-catalog.json";

	/** One provider's ids in the catalogue's order, and those among them it recommends. */
	private record Listed(List<String> ids, List<String> recommended) {
	}

	private static final Map<String, Listed> BY_PROVIDER = read();

	private BundledModels() {
	}

	/** Whether the venue has a preset at {@code v/models/<provider>/<id>}. */
	static boolean has(String providerId, String modelId) {
		return of(providerId).ids().contains(modelId);
	}

	/** The ids to put first in a list, {@code defaultId} before those the catalogue recommends. */
	static List<String> leading(String providerId, String defaultId) {
		List<String> leading = new ArrayList<>(List.of(defaultId));
		for (String id : of(providerId).recommended()) {
			if (!id.equals(defaultId)) leading.add(id);
		}
		return List.copyOf(leading);
	}

	/** The catalogue's models as a picker's list. */
	static List<Model> choices(String providerId, String defaultId) {
		return ModelListing.arrange(leading(providerId, defaultId), of(providerId).ids().stream()
			.map(id -> new ModelListing.Entry(id, null, 0)).toList());
	}

	private static Listed of(String providerId) {
		return BY_PROVIDER.getOrDefault(providerId, new Listed(List.of(), List.of()));
	}

	private static Map<String, Listed> read() {
		ACell root;
		try (InputStream in = BundledModels.class.getResourceAsStream(RESOURCE)) {
			if (in == null) throw new IllegalStateException("Covia's model catalogue is missing: " + RESOURCE);
			root = JSON.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		} catch (IOException e) {
			throw new IllegalStateException("Covia's model catalogue can't be read", e);
		}
		Map<String, Listed> byProvider = new HashMap<>();
		if (!(RT.getIn(root, "providers") instanceof AVector<?> providers)) return byProvider;
		for (long i = 0; i < providers.count(); i++) {
			ACell provider = (ACell) providers.get(i);
			byProvider.put(String.valueOf(RT.getIn(provider, "name")), listed(provider));
		}
		return byProvider;
	}

	/** The recommendations are a map, whose order says nothing, so they take the order of the models. */
	private static Listed listed(ACell provider) {
		Set<String> named = new HashSet<>();
		if (RT.getIn(provider, "recommended") instanceof AMap<?, ?> recommended) {
			for (long i = 0; i < recommended.count(); i++) named.add(String.valueOf(recommended.entryAt(i).getValue()));
		}
		List<String> ids = new ArrayList<>();
		if (RT.getIn(provider, "models") instanceof AVector<?> models) {
			for (long i = 0; i < models.count(); i++) {
				AString id = RT.ensureString(RT.getIn((ACell) models.get(i), "id"));
				if (id != null) ids.add(id.toString());
			}
		}
		return new Listed(List.copyOf(ids), ids.stream().filter(named::contains).toList());
	}
}
