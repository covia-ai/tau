package tau;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.adapter.agent.Skills;
import covia.api.Fields;
import covia.venue.RequestContext;
import tau.chat.ChatSession;
import tau.model.AgentTemplate;

/**
 * Keeps the skill an agent was made with ({@link AgentTemplate#skill}) on the
 * owner's own version of it while they have one.
 *
 * <p>A skill loaded by name is the owner's from {@code w/skills} before
 * Tau's, but a pinned one is named by its path, so an agent made from a
 * template would go on using Tau's after its owner had changed it. The pin
 * is moved to the owner's skill of that name when there is one that loads,
 * and back to Tau's when it has gone.
 */
final class SkillPins {

	private static final Logger log = LoggerFactory.getLogger(SkillPins.class);
	private static final long TIMEOUT_SECONDS = 30;
	private static final AString K_SKILL = Strings.intern("skill");

	private SkillPins() {
	}

	/** What the owner has made of the templates' skills: it changes when a pin may have to move. Throws when it can't be read. */
	static ACell own(EmbeddedVenue venue, String owner) {
		AMap<AString, ACell> own = Maps.empty();
		for (AgentTemplate template : AgentTemplate.values()) {
			if (template.skill() == null) continue;
			String path = ownPath(template.skill());
			own = own.assoc(Strings.create(path), SkillStore.kept(venue, owner, path));
		}
		return own;
	}

	/** Moves the pins of every agent of {@code owner}'s that needs it, one pass at a time. One that cannot be changed is left and logged. */
	static synchronized void follow(EmbeddedVenue venue, String owner) {
		for (String agent : venue.agents(owner)) {
			try {
				AMap<AString, ACell> moved = moved(RT.ensureMap(RT.getIn(venue.agentRecord(owner, agent), Fields.CONFIG, Fields.LOADS)),
					path -> loads(venue, owner, path));
				if (moved == null) continue;
				venue.clientAs(owner).run("v/ops/agent/update", Maps.of(Fields.AGENT_ID, agent,
					Fields.CONFIG, Maps.of(Fields.LOADS, moved))).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
				log.info("Agent '{}' now uses {}", agent, moved.entrySet().stream()
					.filter(e -> e.getValue() != null).map(e -> e.getKey().toString()).toList());
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			} catch (Exception e) {
				log.warn("Could not move the pinned skill of agent '{}': {}", agent, e.toString());
			}
		}
	}

	/**
	 * The change to {@code loads} that puts each template's skill where it
	 * should come from, or null when all are there; {@code usable} says
	 * whether the owner has a skill at a path that loads. An update merges, so
	 * the pin left behind is set to null, which Covia reads as no load.
	 */
	static AMap<AString, ACell> moved(AMap<AString, ACell> loads, Predicate<String> usable) {
		if (loads == null) return null;
		AMap<AString, ACell> change = Maps.empty();
		for (AgentTemplate template : AgentTemplate.values()) {
			String shipped = template.skill();
			if (shipped == null) continue;
			String own = ownPath(shipped);
			String to = usable.test(own) ? own : shipped;
			ACell there = loads.get(Strings.create(to));
			for (String from : List.of(shipped, OlderInstall.skillPath(shipped), own)) {
				ACell pin = loads.get(Strings.create(from));
				if (Objects.equals(from, to) || !CVMBool.TRUE.equals(RT.getIn(pin, K_SKILL))) continue;
				change = change.assoc(Strings.create(from), null);
				if (there == null) change = change.assoc(Strings.create(to), pin);
			}
		}
		return change.isEmpty() ? null : change;
	}

	/** Where the owner's own version of the skill shipped at {@code path} is, as the Skills screen's copy puts it. */
	static String ownPath(String path) {
		return ChatSession.USER_SKILLSET + path.substring(path.lastIndexOf('/'));
	}

	/**
	 * Whether something written at {@code path} in the workspace would be, or be
	 * part of, the owner's own version of a template's skill, which every agent
	 * made with it would then go by. The whole of {@code w/skills}, or of the
	 * workspace, may hold one, and a path in any other form that names one counts.
	 */
	static boolean replacesTemplates(String path) {
		if (path == null) return false;
		List<String> steps = List.of(path.split("[^A-Za-z0-9_-]+"));
		String last = steps.isEmpty() ? "" : steps.get(steps.size() - 1);
		if (last.equals("skills") || last.equals("w")) return true;
		if (!steps.contains("skills")) return false;
		for (AgentTemplate template : AgentTemplate.values()) {
			if (template.skill() != null && steps.contains(template.skill().substring(template.skill().lastIndexOf('/') + 1))) return true;
		}
		return false;
	}

	/** Whether the owner's skill at {@code path} loads. A failed read is thrown, never taken for the skill having gone. */
	private static boolean loads(EmbeddedVenue venue, String owner, String path) {
		return SkillStore.kept(venue, owner, path) != null && isSkill(venue, owner, path);
	}

	/** Whether what is at {@code path} is a skill the venue would load, read as {@code owner}. */
	static boolean isSkill(EmbeddedVenue venue, String owner, String path) {
		try {
			return Skills.resolveRef(venue.engine(), RequestContext.of(Strings.create(owner)), Strings.create(path)) != null;
		} catch (RuntimeException e) {
			// Half written, or not a skill.
			log.debug("The skill at {} does not load: {}", path, e.toString());
			return false;
		}
	}
}
