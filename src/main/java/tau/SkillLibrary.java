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

	/** Covia's {@code skill} for a service with {@link #IN_TAU} at its end; any other skill as it is. */
	private static AMap<AString, ACell> inTau(String path, AMap<AString, ACell> skill) {
		if (!path.startsWith(TauSkillsAdapter.COVIA_CONNECTIONS + "/")) return skill;
		AMap<AString, ACell> content = RT.ensureMap(skill.get(Fields.CONTENT));
		return skill.assoc(Fields.CONTENT, content.assoc(K_INLINE, Strings.create(content.get(K_INLINE) + IN_TAU)));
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
