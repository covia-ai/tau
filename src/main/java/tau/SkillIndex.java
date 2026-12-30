package tau;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.MapEntry;
import convex.core.lang.RT;

/**
 * The skills an agent can discover: every entry of every skillset its record
 * names, then everything those skills would reveal once loaded, read straight
 * from the in-process lattice as the owner — no job. This is the discovery
 * surface behind the model's {@code [Skills]} index — the same names and
 * descriptions, in the order the index searches — followed by the hierarchy
 * beneath it, which the index shows only as parents are loaded. A later
 * namesake is marked {@linkplain Skill#shadowed shadowed} because the index
 * keeps the first. Shared definitions keep every address so the tree can
 * show each route. A skill's tools and reveals come from its {@code skill} block.
 */
public final class SkillIndex {

	/**
	 * One discoverable skill.
	 *
	 * @param name        what the model loads it by: its key in a directory, whatever its own name says
	 * @param path        its lattice path, {@code <skillset>/<key>} — what loads refer to
	 * @param skillset    the directory it lives in: a configured skillset, a revealed
	 *                    one, or the parent skill whose map holds it
	 * @param description its one-line description, as the index shows it
	 * @param tools       the operations it grants when loaded
	 * @param children    revealed skills and directories, with Tau's generated branches expanded
	 * @param shadowed    an earlier skill has this name, so the index shows that one
	 * @param origin      what it stands in place of, when it is the owner's copy of a skill or their note that it is off; else null
	 * @param instead     the skill found in its place, when it is shadowed; else null
	 */
	public record Skill(String name, String path, String skillset, String description,
			List<String> tools, List<String> children, boolean shadowed, SkillCopies.Origin origin, Instead instead) {

		public Skill(String name, String path, String skillset, String description,
				List<String> tools, List<String> children, boolean shadowed, SkillCopies.Origin origin) {
			this(name, path, skillset, description, tools, children, shadowed, origin, null);
		}

		public Skill(String name, String path, String skillset, String description,
				List<String> tools, List<String> children, boolean shadowed) {
			this(name, path, skillset, description, tools, children, shadowed, null);
		}

		/** Whether it stands for one the owner switched off. */
		public boolean off() {
			return origin != null && origin.off();
		}
	}

	/** The skill at {@code path}, found in place of a later one of its name, and why. */
	public record Instead(String path, Why why) {
	}

	/** Why one skill is found in place of another. */
	public enum Why {
		/** The owner switched it off: what is found is the note saying so. */
		OFF,
		/** The owner has a copy of it, which they may have changed. */
		COPY,
		/** Two skills happen to share a name, and an earlier directory has the other. */
		NAME
	}

	/** One of the owner's agents: the name it goes by, and the identity its mark is made from. */
	public record Finder(String name, String did) {
	}

	/** What the venue says of an operation a skill grants: its {@code name} and one-line {@code description}, either possibly null. */
	public record Tool(String name, String description) {
	}

	/**
	 * What the venue says of each operation the skills in {@code index} grant,
	 * by its reference; one the venue cannot resolve for {@code userDID} is
	 * left out, and shows by its reference alone.
	 */
	public static java.util.Map<String, Tool> tools(EmbeddedVenue venue, String userDID, List<Skill> index) {
		java.util.Map<String, Tool> out = new java.util.HashMap<>();
		covia.grid.Venue client;
		try {
			client = venue.clientAs(userDID);
		} catch (RuntimeException e) {
			return java.util.Map.of(); // the venue is closing: the skills still show, by reference
		}
		for (Skill s : index) {
			List<String> granted = new ArrayList<>(s.tools());
			if (s.off() && s.origin().was() != null) granted.addAll(s.origin().was().tools());
			for (String op : granted) {
				if (out.containsKey(op)) continue;
				try {
					covia.grid.Asset asset = client.getAsset(op);
					if (asset == null) continue;
					String name = str(RT.getIn(asset.meta(), "name"));
					String description = str(RT.getIn(asset.meta(), "description"));
					if (name != null || description != null) out.put(op, new Tool(name, description));
				} catch (Exception e) {
					// Not resolvable here (removed, remote): shown by its reference.
				}
			}
		}
		return java.util.Map.copyOf(out);
	}

	private SkillIndex() {
	}

	/** The skillsets an agent's record names, in configured order — empty when it names none. */
	public static List<String> skillsetsOf(ACell agentRecord) {
		return strings(RT.getIn(agentRecord, "config", "skillsets"));
	}

	/**
	 * Every skill of every skillset {@code agentRecord} names, then what those
	 * reveal, breadth-first, resolved as {@code userDID}. Skills come grouped by
	 * directory: the configured skillsets first, in order, then each revealed
	 * directory as it is reached. A shadowed skill's reveals are not followed —
	 * the index never offers it by name.
	 */
	public static List<Skill> of(EmbeddedVenue venue, String userDID, ACell agentRecord) {
		Walk walk = new Walk(venue, userDID);
		for (String skillset : skillsetsOf(agentRecord)) walk.pending.add(new Ref(true, skillset));
		walk.run();
		List<Skill> out = new ArrayList<>();
		for (List<Skill> group : walk.groups.values()) {
			for (Skill skill : group) out.add(walk.expandBranch(skill));
		}
		return List.copyOf(out);
	}

	/**
	 * Which of {@code userDID}'s agents can find each skill: the path of every
	 * skill an agent's libraries lead to (a shadowed one aside, which it never
	 * sees by name), against those agents by {@code name}, in name order.
	 * Agents with the same libraries share one walk, and {@code known}, the
	 * index already read for the libraries {@code knownFor} (either may be
	 * null), saves that one. Only an agent's libraries are followed: a skill
	 * it was given directly in its configuration is not counted.
	 */
	public static Map<String, List<Finder>> users(EmbeddedVenue venue, String userDID,
			java.util.function.BiFunction<ACell, String, String> name, List<String> knownFor, List<Skill> known) {
		Map<List<String>, List<Skill>> walked = new HashMap<>();
		if (knownFor != null && known != null) walked.put(knownFor, known);
		Map<String, List<Finder>> out = new HashMap<>();
		for (String agentId : venue.agents(userDID)) {
			ACell record = venue.agentRecord(userDID, agentId);
			if (record == null) continue;
			Finder finder = new Finder(name.apply(record, agentId),
				covia.grid.Principals.agentDID(convex.core.data.Strings.create(userDID), convex.core.data.Strings.create(agentId)).toString());
			List<Skill> index = walked.computeIfAbsent(skillsetsOf(record), libraries -> of(venue, userDID, record));
			Set<String> found = new HashSet<>();
			for (Skill skill : index) {
				if (skill.shadowed() || !found.add(skill.path())) continue;
				// Each agent once: two agents of one name are two lines.
				out.computeIfAbsent(skill.path(), path -> new ArrayList<>()).add(finder);
			}
		}
		out.replaceAll((path, agents) -> agents.stream()
			.sorted(Comparator.comparing(Finder::name, String.CASE_INSENSITIVE_ORDER)).toList());
		return Map.copyOf(out);
	}

	/** A discovery source: a directory of skills, or one skill. */
	private record Ref(boolean directory, String path) {
	}

	/** A skill as read, with its raw metadata (for spotting the same skill twice) and what it reveals. */
	private record Found(Skill skill, ACell cell, List<Ref> reveals) {
	}

	private static final class Walk {
		private final EmbeddedVenue venue;
		private final String userDID;
		final Map<String, List<Skill>> groups = new LinkedHashMap<>();
		final List<Ref> pending = new ArrayList<>();
		private final Map<String, Found> named = new HashMap<>();
		private final Set<String> seenPaths = new HashSet<>();

		Walk(EmbeddedVenue venue, String userDID) {
			this.venue = venue;
			this.userDID = userDID;
		}

		/** Show the next load directly in the tree and context inspector. */
		private Skill expandBranch(Skill skill) {
			String dir = SkillLibrary.BRANCH + skill.name();
			if (!skill.children().equals(List.of(dir)) || !groups.containsKey(dir)) return skill;
			List<String> paths = groups.get(dir).stream().map(Skill::path).toList();
			return new Skill(skill.name(), skill.path(), skill.skillset(), skill.description(),
				skill.tools(), paths, skill.shadowed(), skill.origin(), skill.instead());
		}

		void run() {
			// pending grows as skills reveal more; each ref is walked once.
			for (int i = 0; i < pending.size(); i++) {
				Ref ref = pending.get(i);
				if (ref.directory()) directory(ref.path());
				else skill(ref.path());
			}
		}

		private void directory(String dir) {
			ACell set = venue.resolve(userDID, dir);
			if (!(set instanceof AMap<?, ?> m)) return;
			@SuppressWarnings("unchecked")
			AMap<ACell, ACell> entries = (AMap<ACell, ACell>) m;
			List<Found> here = new ArrayList<>();
			for (long i = 0; i < entries.count(); i++) {
				MapEntry<ACell, ACell> entry = entries.entryAt(i);
				String key = str(entry.getKey());
				if (key == null || !(entry.getValue() instanceof AMap)) continue;
				String path = dir + "/" + key;
				if (seenPaths.add(path)) here.add(describe(key, path, dir, entry.getValue()));
			}
			here.sort(Comparator.comparing(f -> f.skill().name()));
			for (Found f : here) place(f);
		}

		private void skill(String path) {
			if (!seenPaths.add(path)) return;
			ACell cell = venue.resolve(userDID, path);
			if (!(cell instanceof AMap)) return;
			int slash = path.lastIndexOf('/');
			String key = (slash >= 0) ? path.substring(slash + 1) : path;
			String dir = (slash >= 0) ? path.substring(0, slash) : "";
			String name = str(RT.getIn(cell, "name"));
			place(describe((name != null) ? name : key, path, dir, cell));
		}

		/** Files the skill under its directory, marks a namesake shadowed, and queues what it reveals. */
		private void place(Found f) {
			Skill s = f.skill();
			Found prior = named.putIfAbsent(s.name(), f);
			boolean shadowed = prior != null && !prior.cell().equals(f.cell());
			groups.computeIfAbsent(s.skillset(), k -> new ArrayList<>()).add(shadowed
				? new Skill(s.name(), s.path(), s.skillset(), s.description(), s.tools(),
					led(s.name(), s.children()), true, s.origin(), instead(prior.skill(), f))
				: s);
			if (prior == null) pending.addAll(f.reveals());
		}

		private Instead instead(Skill first, Found second) {
			SkillCopies.Origin of = first.origin();
			Why why = (of == null) ? Why.NAME : of.off() ? Why.OFF
				// One skill can be listed in several places: a copy of it made from any of them stands for all.
				: of.path().equals(second.skill().path()) || second.cell().equals(venue.resolve(userDID, of.path())) ? Why.COPY : Why.NAME;
			return new Instead(first.path(), why);
		}

		/** What a skill whose reveals are not followed would lead to: {@code children}, with Tau's generated branch as the skills in it. */
		private List<String> led(String name, List<String> children) {
			String dir = SkillLibrary.BRANCH + name;
			if (!children.equals(List.of(dir)) || !(venue.resolve(userDID, dir) instanceof AMap<?, ?> set)) return children;
			List<String> out = new ArrayList<>();
			for (long i = 0; i < set.count(); i++) out.add(dir + "/" + set.entryAt(i).getKey());
			return out.stream().sorted().toList();
		}

		private SkillCopies.Origin origin(String name, ACell cell) {
			SkillCopies.Origin of = SkillCopies.origin(cell, at -> venue.resolve(userDID, at));
			if (of == null || !of.off()) return of;
			ACell was = SkillCopies.before(cell, at -> venue.resolve(userDID, at));
			if (was == null) return of;
			List<String> children = new ArrayList<>(strings(RT.getIn(was, "skill", "skills")));
			children.addAll(strings(RT.getIn(was, "skill", "skillsets")));
			return of.with(new SkillCopies.Was(str(RT.getIn(was, "description")), strings(RT.getIn(was, "skill", "tools")),
				led(name, List.copyOf(children)), SkillCopies.kept(cell) != null));
		}

		private Found describe(String name, String path, String dir, ACell cell) {
			List<String> skills = strings(RT.getIn(cell, "skill", "skills"));
			List<String> sets = strings(RT.getIn(cell, "skill", "skillsets"));
			List<String> children = new ArrayList<>(skills);
			children.addAll(sets);
			List<Ref> reveals = new ArrayList<>();
			for (String s : skills) reveals.add(new Ref(false, s));
			for (String s : sets) reveals.add(new Ref(true, s));
			return new Found(new Skill(name, path, dir,
				str(RT.getIn(cell, "description")), strings(RT.getIn(cell, "skill", "tools")),
				List.copyOf(children), false, origin(name, cell)), cell, List.copyOf(reveals));
		}
	}

	private static List<String> strings(ACell cell) {
		if (!(cell instanceof AVector<?> v)) return List.of();
		List<String> out = new ArrayList<>();
		for (long i = 0; i < v.count(); i++) {
			String s = str((ACell) v.get(i));
			if (s != null && !s.isBlank()) out.add(s); // a blank reference names nothing

		}
		return List.copyOf(out);
	}

	private static String str(ACell cell) {
		AString s = RT.ensureString(cell);
		return (s != null) ? s.toString() : null;
	}
}
