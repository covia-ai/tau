package tau;

import static covia.adapter.agent.Skills.K_SKILL;
import static covia.adapter.agent.Skills.K_SKILLS;
import static covia.adapter.agent.Skills.K_SKILLSETS;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import covia.adapter.AAdapter;
import covia.api.Fields;
import covia.venue.Engine;
import covia.venue.RequestContext;

/**
 * Turn the declared child references into flat, ordered skillsets. Covia
 * searches individual refs before any directory, so exposing children as
 * individual refs would let them jump ahead of w/skills. Apply the same
 * choice of variant on every route, including indirect Covia reveals.
 * The original adapters and their consumers keep their own definitions.
 *
 * <p>A skill is listed by the last part of its address, so two skills that
 * share one cannot both be listed: {@link #standIns()} names each place where
 * one was listed for another, and {@code SkillLibraryTest} holds the list of
 * those that are meant.</p>
 */
final class SkillLibrary {
	static final String BRANCH = "v/skills/tau-";
	private static final AString K_INLINE = Strings.intern("inline");

	/**
	 * What Covia's skill for a service doesn't say: where Tau's owner connects
	 * one, and that a change waits for them, which Covia says for some services.
	 */
	static final String IN_TAU = """

		## In Tau
		- The owner connects this service in Settings → Connections, which asks for their site where it needs one. Send them there: don't have them write the credential or a site record by hand. What its form doesn't ask for, Tau can't use yet.
		- Before anything that creates, changes, sends, deploys, refunds or deletes, say exactly what will change and wait for the owner's word, unless they have already asked for exactly that. A stricter rule above still holds.
		""";

	/**
	 * What Covia's Convex skills leave to the venue: who signs, and who its
	 * operator is. Tau's {@code convex} is the skill they point to, and it
	 * sends every transaction through Njord.
	 */
	static final String IN_TAU_CONVEX = """

		## In Tau
		Only Njord, the treasurer, signs: he holds the owner's keys, and signs and pays within the owner's limits. Every other agent holds no Convex key, and where this calls for a transaction asks him. Tau's convex skill has how, and treasury has the tool and what to tell him. The owner is also this venue's operator.
		""";
	/** Covia's Convex skills that speak of sending a transaction. Two of them are listed where Tau's {@code convex} is not the parent. */
	private static final Set<String> SENDS_TRANSACTIONS = Stream.of("convex-accounts", "convex-lisp", "convex-contracts",
		"convex-trust", "cns", "convex-costs", "protonet", "convex-lattice", "convex-peer")
		.map(name -> TauSkillsAdapter.COVIA_CONVEX + "/" + name).collect(Collectors.toUnmodifiableSet());

	/**
	 * What Covia's skill on storage encryption can't know of a venue: that Tau
	 * set this one up, and how. Tau's {@code etch} has the rest, and is not
	 * on every route to that skill.
	 */
	static final String IN_TAU_STORE = """

		## In Tau
		- Tau itself turns the store's encryption on, at every start, with Etch v3 and ChaCha20, and has no setting that turns it off. So what this says of a default does not hold here, and you need not read the venue's report first: you can tell the owner that Tau encrypts the store. That report is where it shows for this store; if the owner wants it checked and you can't read the report, Eir can (the diagnostics skill, under system). Tau does not encrypt the index.
		- The store's key is made from the owner's seed at each start and kept in no file. The seed is on the same disk, wrapped under the vault passphrase.
		- Tau's etch skill has the rest: system, then harness or backups.
		""";

	private final Map<String, AMap<AString, ACell>> sources = new LinkedHashMap<>();
	private final Map<String, String> preferred = new HashMap<>();
	private final Map<String, AMap<AString, ACell>> compiled = new HashMap<>();
	/** The address each listed name was built from. */
	private final Map<String, String> compiledFrom = new HashMap<>();
	private final Map<String, String> standIns = new TreeMap<>();
	private final Set<String> unavailable;

	SkillLibrary(Engine engine) {
		// During bootstrap the catalogue may still be awaiting publication.
		for (String id : engine.getAdapterNamesInRegistrationOrder()) {
			AAdapter adapter = engine.getAdapter(id);
			adapter.pendingCatalogEntries.forEach((path, hash) -> {
				if (path.startsWith("v/skills/")) sources.put(path, inTau(path, adapter.installedMetadata(hash)));
			});
		}
		keepOwn(engine);
		unavailable = unavailable(engine);
	}

	/** Where Covia's connections are switched off, an install keeps the skills it has at {@link TauSkillsAdapter#NOW_COVIAS}. */
	private void keepOwn(Engine engine) {
		RequestContext venue = RequestContext.of(engine.getDIDString());
		for (String path : TauSkillsAdapter.NOW_COVIAS) {
			String covias = TauSkillsAdapter.COVIA_CONNECTIONS + "/" + name(path);
			if (sources.containsKey(covias)) continue;
			AMap<AString, ACell> kept = RT.ensureMap(engine.resolvePath(Strings.create(path), venue));
			if (kept == null) kept = RT.ensureMap(engine.resolvePath(Strings.create(OlderInstall.skillPath(path)), venue));
			if (kept != null) sources.put(covias, kept);
		}
	}

	/** The shipped skills this venue lists under no parent, because the adapter each needs is not on it. */
	static Set<String> unavailable(Engine engine) {
		Set<String> out = new HashSet<>();
		if (!engine.hasAdapter("speech")) {
			out.add(TauSkillsAdapter.VOICE);
			out.add(TauSkillsAdapter.SPEAKING);
		}
		if (!engine.hasAdapter("claudecode")) out.add(TauSkillsAdapter.CODING_CLAUDE_CODE);
		return out;
	}

	/**
	 * Each skill that another takes the place of, by address: the one a parent
	 * named, then the one that name leads to. Two addresses of one skill, such
	 * as a venue entry point and its copy in its own family, are not counted.
	 * Filled by {@link #publish}.
	 */
	Map<String, String> standIns() {
		return standIns;
	}

	void addTau(String path, AMap<AString, ACell> metadata) {
		if (metadata == null || !Strings.create(name(path)).equals(metadata.get(Fields.NAME))) {
			throw new IllegalStateException("Missing or misnamed Tau skill at " + path);
		}
		sources.put(path, metadata);
		preferred.putIfAbsent(name(path), path);
	}

	/** Covia's {@code skill} with what Tau adds at its end ({@link #addedInTau}); any other skill as it is. */
	private static AMap<AString, ACell> inTau(String path, AMap<AString, ACell> skill) {
		String added = addedInTau(path);
		AMap<AString, ACell> content = added == null ? null : RT.ensureMap(skill.get(Fields.CONTENT));
		if (content == null) return skill;
		return skill.assoc(Fields.CONTENT, content.assoc(K_INLINE, Strings.create(content.get(K_INLINE) + added)));
	}

	/**
	 * The section Tau puts at the end of Covia's skill at {@code path}, or
	 * null: {@link #IN_TAU} for a service, {@link #IN_TAU_CONVEX} where a
	 * Convex skill speaks of sending a transaction, and {@link #IN_TAU_STORE}
	 * for storage encryption at either of its addresses.
	 */
	static String addedInTau(String path) {
		if (path.startsWith(TauSkillsAdapter.COVIA_CONNECTIONS + "/")) return IN_TAU;
		if (SENDS_TRANSACTIONS.contains(path)) return IN_TAU_CONVEX;
		if (path.equals("v/skills/venue/storage-encryption") || path.equals("v/skills/crypto/storage-encryption")) return IN_TAU_STORE;
		return null;
	}

	static String name(String path) {
		return path.substring(path.lastIndexOf('/') + 1);
	}

	/** The name a skill is listed under: its own, but for the two messaging bots, which share theirs with a platform. */
	static String listedAs(String path) {
		return switch (path) {
			case "v/skills/adapters/discord", "v/skills/adapters/telegram" -> name(path) + "-bot";
			default -> name(path);
		};
	}

	/** Publish canonical Tau paths, those of skills Covia now ships among them, as well as the directories reached by name. */
	void publish(BiConsumer<String, AMap<AString, ACell>> publish) {
		for (String path : TauSkillsAdapter.SHIPPED) {
			if (!compiled.containsKey(name(path))) compile(path, publish);
		}
		for (String path : TauSkillsAdapter.SHIPPED) publish.accept(path, compiled.get(name(path)));
		// After PLATFORMS, above them: publishing a skill replaces all the venue held beneath its address.
		for (String path : TauSkillsAdapter.NOW_COVIAS) {
			String covias = TauSkillsAdapter.COVIA_CONNECTIONS + "/" + name(path);
			if (!sources.containsKey(covias)) continue;
			if (!compiled.containsKey(name(path))) compile(covias, publish);
			publish.accept(path, compiled.get(name(path)));
		}
		// Likewise for the Convex skills, each under the name Covia gives it.
		TauSkillsAdapter.NOW_COVIAS_CONVEX.forEach((path, name) -> {
			String covias = TauSkillsAdapter.COVIA_CONVEX + "/" + name;
			if (!sources.containsKey(covias)) return;
			if (!compiled.containsKey(name)) compile(covias, publish);
			publish.accept(path, compiled.get(name));
		});
		for (String path : TauSkillsAdapter.ENTRIES) {
			publish.accept(TauSkillsAdapter.ROOT + "/" + name(path), compiled.get(name(path)));
		}
	}

	private void compile(String path, BiConsumer<String, AMap<AString, ACell>> publish) {
		String name = listedAs(path);
		compiledFrom.put(name, path);
		AMap<AString, ACell> metadata = sources.get(path);
		if (!name.equals(name(path))) metadata = metadata.assoc(Fields.NAME, Strings.create(name));
		AMap<AString, ACell> facet = RT.ensureMap(metadata.get(K_SKILL));
		if (facet == null) {
			compiled.put(name, metadata);
			return;
		}
		Map<String, String> children = new LinkedHashMap<>();
		if (facet.get(K_SKILLS) instanceof AVector<?> refs) {
			for (var ref : refs) addChild(children, ref.toString());
		}
		if (facet.get(K_SKILLSETS) instanceof AVector<?> dirs) {
			for (var dir : dirs) {
				String prefix = dir + "/";
				for (String candidate : sources.keySet()) {
					if (candidate.startsWith(prefix) && candidate.lastIndexOf('/') == prefix.length() - 1) {
						addChild(children, candidate);
					}
				}
			}
		}
		children.remove(name); // Covia mirrors its entry points in their own families.
		String directory = BRANCH + name;
		facet = facet.dissoc(K_SKILLS).dissoc(K_SKILLSETS);
		if (!children.isEmpty()) facet = facet.assoc(K_SKILLSETS, Vectors.of(directory));
		if (unavailable.contains(TauSkillsAdapter.CODING_CLAUDE_CODE)) facet = withoutClaudeCode(facet);
		// Record before following edges, so a cycle ends without losing a route.
		compiled.put(name, metadata.assoc(K_SKILL, facet));
		children.forEach((child, source) -> {
			if (!compiled.containsKey(child)) compile(source, publish);
			standsIn(source, compiledFrom.get(child));
			publish.accept(directory + "/" + child, compiled.get(child));
		});
	}

	/**
	 * The facet without Claude Code's tools, for a venue that has no Claude
	 * Code: a skill that is still of use there, such as {@code coding} or
	 * {@code self-improvement}, keeps its other tools and names none that
	 * would not resolve.
	 */
	private static AMap<AString, ACell> withoutClaudeCode(AMap<AString, ACell> facet) {
		if (!(facet.get(Fields.TOOLS) instanceof AVector<?> tools)) return facet;
		AVector<ACell> kept = Vectors.empty();
		for (var tool : tools) {
			if (!tool.toString().startsWith("v/ops/claudecode/")) kept = kept.conj(tool);
		}
		if (kept.count() == tools.count()) return facet;
		return kept.isEmpty() ? facet.dissoc(Fields.TOOLS) : facet.assoc(Fields.TOOLS, kept);
	}

	/** Note that {@code listed} takes the place of {@code named}, unless they are one skill at two addresses. */
	private void standsIn(String named, String listed) {
		if (named.equals(listed)) return;
		AMap<AString, ACell> asked = sources.get(named);
		if (asked != null && !asked.equals(sources.get(listed))) standIns.put(named, listed);
	}

	private void addChild(Map<String, String> children, String path) {
		String name = listedAs(path);
		String source = preferred.getOrDefault(name, path);
		standsIn(path, source);
		if (unavailable.contains(source)) return;
		if (sources.containsKey(source)) {
			String earlier = children.put(name, source);
			// A parent that names two skills of one name lists the later alone.
			if (earlier != null) standsIn(earlier, source);
		} else if (path.startsWith(TauSkillsAdapter.SKILLSET + "/")) {
			throw new IllegalStateException("Unknown Tau skill " + path);
		}
	}
}
