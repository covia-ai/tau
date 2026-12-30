package tau.chat;

import java.util.ArrayList;
import java.util.List;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import covia.api.Fields;
import tau.OlderInstall;
import tau.TauSkillsAdapter;

/**
 * The parts of an agent's setup that Tau gives a default and the owner may
 * change, and how the two are told apart.
 *
 * <p>Tau brings an agent up to date with its own current defaults, but a part
 * the owner has changed stays as they made it (docs/SKILLS.md, "What the
 * assistant starts with"). To know which is which, an agent's configuration
 * records what Tau last gave it ({@link #GIVEN}): a part that differs from
 * that was changed since. An agent set up before Tau kept the record has a
 * part of its own when it is none of the defaults Tau ever gave.
 */
public final class SetupDefaults {

	/** A part of the setup: its configuration key, and what the agent's page calls it. */
	public enum Part {
		TOOLS("tools", "Always-on tools"),
		LIBRARIES("skillsets", "Skill libraries"),
		SKILLS("skills", "Single skills it can load"),
		CONTEXT("context", "Context in every turn"),
		WORKSPACE("defaultTools", "Read-only workspace access"),
		TOOL_TIME("toolCallTimeoutMs", "Time limit on a tool call"),
		TASKS("acceptTasks", "Taking tasks");

		/** The key it has in an agent's configuration. */
		public final AString key;
		/** Its name on the agent's page. */
		public final String label;

		Part(String key, String label) {
			this.key = Strings.intern(key);
			this.label = label;
		}
	}

	/** Where an agent's configuration records what Tau last gave it: a hash for each part. */
	static final AString GIVEN = Strings.intern("tauDefaults");

	/** Where the record marks the instructions the app last set ({@link tau.model.Persona#mark}). */
	static final AString PROMPT = Strings.intern("systemPrompt");

	private static final AString K_OP = Strings.intern("op"), K_INPUT = Strings.intern("input"), K_PATH = Strings.intern("path");

	/** Tau's default for each part. */
	private static final AMap<AString, ACell> DEFAULTS = Maps.of(
		// The bounded inspect (the default pack stops at read and list), the
		// memory tool, a narrow append-only channel for concrete skill misses,
		// and the harness's compact control so a long conversation can be
		// summarised in place. None exposes general workspace mutation.
		// Further tools (writes, HTTP, files, agents, telegram/discord…)
		// are exposed by loading skills. This controls model context, not
		// authority: what the agent may do is its caps.
		Part.TOOLS.key, strings(ChatSession.INSPECT_OP, ChatSession.MEMORY_OP, ChatSession.SKILL_FEEDBACK_OP,
			ChatSession.COMPACT_TOOL),
		// Personal skills stay first, even when a loaded parent opens another directory.
		Part.LIBRARIES.key, strings(ChatSession.USER_SKILLSET, TauSkillsAdapter.ROOT),
		Part.SKILLS.key, Vectors.empty(),
		// Pin memory into every turn's context, through the read-only recall op;
		// the memory tool above is for edits. What the owner is like, shared by
		// all their assistants (w/memory), then this one's own (n/memory).
		Part.CONTEXT.key, Vectors.of(
			Maps.of(
				"op", ChatSession.MEMORY_RECALL_OP,
				"trusted", CVMBool.FALSE,
				"input", Maps.of("path", ChatSession.SHARED_MEMORY_PATH),
				"label", "What you know about the user, shared with their other assistants and empty until one "
					+ "records something — edit with path " + ChatSession.SHARED_MEMORY_PATH),
			Maps.of(
				"op", ChatSession.MEMORY_RECALL_OP,
				"trusted", CVMBool.FALSE,
				"input", Maps.of("path", ChatSession.MEMORY_PATH),
				"label", "Your private memory of the user, empty until you record something — edit with path "
					+ ChatSession.MEMORY_PATH),
			// The owner's MCP servers by name and address, run again before every
			// turn, so the agent knows them without the owner naming one. Nothing a
			// server says about itself is in it, and it reads no owner data.
			Maps.of(
				"op", tau.connections.McpServersAdapter.LIST_OP,
				"trusted", CVMBool.FALSE,
				"label", "The MCP servers the owner has connected for you")),
		// Read-only workspace access (covia read/list) on top of the tools
		// above, so it can look into its own namespace out of the box.
		Part.WORKSPACE.key, CVMBool.TRUE,
		Part.TOOL_TIME.key, CVMLong.create(ChatSession.TOOL_CALL_TIMEOUT_MS),
		// The owner's agents take requests as tasks: a token's caller asking
		// the assistant, a schedule running one, another agent handing work on.
		Part.TASKS.key, CVMBool.TRUE);

	private static final AMap<AString, ACell> HASHES = hashes();

	/** Every other list of tools Tau gave its agents before it kept a record, by operation. */
	private static final List<List<String>> EARLIER_TOOLS = List.of(
		List.of("v/ops/memory"),
		List.of("v/ops/memory", "v/ops/brightside/report-skill-feedback"),
		List.of("v/ops/memory", "v/ops/brightside/report-skill-feedback", "compact"),
		List.of("v/ops/covia/inspect", "v/ops/memory", "v/ops/brightside/report-skill-feedback", "compact"),
		List.of("v/ops/covia/inspect", "v/ops/memory", "v/ops/tau/report-skill-feedback", "compact"));

	/** Every other list of skill libraries. */
	private static final List<List<String>> EARLIER_LIBRARIES = List.of(
		List.of("w/skills"),
		List.of("w/skills", "v/skills/root"),
		List.of("w/skills", OlderInstall.SKILLSET),
		List.of("w/skills", OlderInstall.SKILLSET, "v/skills/root"),
		List.of("w/skills", TauSkillsAdapter.SKILLSET, "v/skills/root"),
		List.of("w/skills", TauSkillsAdapter.ROOT));

	/** Every list of what is read in every turn, each entry by its operation and path: only its wording changed besides. */
	private static final List<List<String>> EARLIER_CONTEXT = List.of(
		List.of("v/ops/memory n/memory"),
		List.of("v/ops/memory-recall n/memory"),
		List.of("v/ops/memory-recall w/memory", "v/ops/memory-recall n/memory"),
		List.of("v/ops/memory-recall w/memory", "v/ops/memory-recall n/memory", "v/ops/mcp-servers/list"));

	private SetupDefaults() {
	}

	/** Tau's default for every part, with the record that it gave them. */
	static AMap<AString, ACell> all() {
		return DEFAULTS.assoc(GIVEN, HASHES);
	}

	/** Tau's default for {@code part}. */
	public static ACell of(Part part) {
		return DEFAULTS.get(part.key);
	}

	/** Tau's default for {@code part} as the agent's page lists it: a line for each thing in it. */
	public static List<String> words(Part part) {
		ACell value = of(part);
		if (value instanceof AVector<?> list) {
			List<String> lines = new ArrayList<>();
			for (long i = 0; i < list.count(); i++) {
				ACell label = RT.getIn((ACell) list.get(i), "label");
				lines.add(String.valueOf((label != null) ? label : list.get(i)));
			}
			return lines.isEmpty() ? List.of("None") : lines;
		}
		if (part == Part.TOOL_TIME) return List.of(ChatSession.TOOL_CALL_TIMEOUT_MS / 60_000 + " minutes");
		return List.of(CVMBool.TRUE.equals(value) ? "On" : "Off");
	}

	/** What a tool Tau gives its agents is for, in plain words for the page, or null for any other tool. */
	public static String plainTool(String tool) {
		if (tool == null) return null;
		return switch (tool) {
			case ChatSession.INSPECT_OP -> "Look closely at something in your workspace";
			case ChatSession.MEMORY_OP -> "Read and update its memory";
			case ChatSession.SKILL_FEEDBACK_OP, "v/ops/brightside/report-skill-feedback" -> "Note when a skill falls short";
			case ChatSession.COMPACT_TOOL -> "Shorten a long chat to its main points";
			default -> null;
		};
	}

	/**
	 * What {@code entry} of an agent's context gives it, in plain words for the
	 * page, or null for one that isn't Tau's. The words kept in the entry are
	 * the agent's to read, and stay as they are.
	 */
	public static String plainContext(ACell entry) {
		ACell op = RT.getIn(entry, K_OP);
		if (op == null) return null;
		if (op.toString().equals(tau.connections.McpServersAdapter.LIST_OP)) return "The tool servers you have connected";
		if (!op.toString().equals(ChatSession.MEMORY_RECALL_OP)) return null;
		return switch (String.valueOf(RT.getIn(entry, K_INPUT, K_PATH))) {
			case ChatSession.SHARED_MEMORY_PATH -> "What your agents have learned about you, shared between them";
			case ChatSession.MEMORY_PATH -> "Its own memory";
			default -> null;
		};
	}

	/** What the load kept as {@code key} gives an agent, in plain words for the page, or null for one that isn't Tau's. */
	public static String plainLoad(String key) {
		return (ChatSession.CONTEXT_LOAD_KEY.equals(key) || OlderInstall.CONTEXT_LOAD_KEY.toString().equals(key))
			? "Its name and model, who you are, and today's date" : null;
	}

	/** The parts of the agent configured as {@code held} that were changed from what Tau gave it. */
	public static List<Part> changed(ACell held) {
		List<Part> changed = new ArrayList<>();
		for (Part part : Part.values()) {
			ACell now = RT.getIn(held, part.key);
			if (of(part).equals(now)) continue;
			ACell given = RT.getIn(held, GIVEN, part.key);
			if (given != null ? !given.equals(hash(now)) : !earlier(part, now)) changed.add(part);
		}
		return changed;
	}

	/**
	 * {@code update}, a configuration with Tau's defaults, without the parts
	 * the agent configured as {@code held} no longer has from Tau: an update
	 * merges, so those stay as they are.
	 */
	public static AMap<AString, ACell> keeping(AMap<AString, ACell> update, ACell held) {
		for (Part part : changed(held)) update = update.dissoc(part.key);
		return update;
	}

	/** {@code config} with the record that the app would set {@code prompt} as the agent's instructions. */
	static AMap<AString, ACell> prompted(AMap<AString, ACell> config, String prompt) {
		AMap<AString, ACell> given = RT.ensureMap(config.get(GIVEN));
		return (prompt == null) ? config : config.assoc(GIVEN, given.assoc(PROMPT, Strings.create(tau.model.Persona.mark(prompt))));
	}

	/**
	 * The name the instructions of the agent configured as {@code held} are
	 * under, when they are a default the app wrote and nobody has touched, or
	 * null: the agent may have had another name then.
	 */
	public static String nameGiven(ACell held) {
		AString prompt = RT.ensureString(RT.getIn(held, PROMPT)), given = RT.ensureString(RT.getIn(held, GIVEN, PROMPT));
		return (prompt != null && given != null && given.toString().equals(tau.model.Persona.mark(prompt.toString())))
			? tau.model.Persona.nameIn(prompt.toString()) : null;
	}

	/**
	 * What {@code agent:update} writes to give an agent the owner's
	 * {@code instructions} in place of {@code configured}, those the app
	 * would set (null when it sets none): from then on these are the later choice.
	 */
	public static AMap<AString, ACell> instructing(String instructions, String configured) {
		AMap<AString, ACell> update = Maps.of(PROMPT, Strings.create(instructions));
		return (configured == null) ? update : prompted(update.assoc(GIVEN, Maps.empty()), configured);
	}

	/**
	 * {@code update} as it leaves the agent configured as {@code held}: with
	 * the pins and the record it has besides, which an update merges with.
	 */
	public static AMap<AString, ACell> merged(AMap<AString, ACell> update, ACell held) {
		for (AString key : List.of(Fields.LOADS, GIVEN)) {
			AMap<AString, ACell> now = RT.ensureMap(RT.getIn(held, key)), next = RT.ensureMap(update.get(key));
			if (now != null && next != null) update = update.assoc(key, now.merge(next));
		}
		return update;
	}

	/**
	 * {@code change}, the owner's own to the agent configured as {@code held},
	 * with a record of Tau's default for each part it changes that has none:
	 * without one, a choice that was once Tau's default would be taken for it.
	 */
	public static AMap<AString, ACell> choosing(AMap<AString, ACell> change, ACell held) {
		AMap<AString, ACell> given = Maps.empty();
		for (Part part : Part.values()) {
			if (change.containsKey(part.key) && RT.getIn(held, GIVEN, part.key) == null) given = given.assoc(part.key, HASHES.get(part.key));
		}
		return given.isEmpty() ? change : change.assoc(GIVEN, given);
	}

	/** Whether what {@code change} replaces in the agent now configured as {@code held} is still as it was in {@code from}. */
	public static boolean fits(AMap<AString, ACell> change, ACell from, ACell held) {
		for (AString key : change.getKeys()) {
			// By their JSON: a page reads its configuration from that.
			ACell before = RT.getIn(from, key), now = RT.getIn(held, key);
			if (!String.valueOf(convex.core.util.JSON.toString(before)).equals(String.valueOf(convex.core.util.JSON.toString(now)))) return false;
		}
		return true;
	}

	/** What {@code agent:update} writes to give {@code part} back Tau's default, which it then follows again. */
	public static AMap<AString, ACell> restoring(Part part) {
		return Maps.of(part.key, of(part), GIVEN, Maps.of(part.key, HASHES.get(part.key)));
	}

	/** Whether {@code value} is a default an earlier Tau gave for {@code part}, or nothing, as before it had one. */
	private static boolean earlier(Part part, ACell value) {
		if (value == null) return true;
		return switch (part) {
			case TOOLS -> EARLIER_TOOLS.contains(entries(value));
			case LIBRARIES -> EARLIER_LIBRARIES.contains(entries(value));
			case CONTEXT -> EARLIER_CONTEXT.contains(entries(value));
			// These have only ever had the default they have now.
			case SKILLS, WORKSPACE, TOOL_TIME, TASKS -> false;
		};
	}

	/** A list's entries: each string as it is, and each operation with the path it is given. */
	private static List<String> entries(ACell value) {
		if (!(value instanceof AVector<?> list)) return null;
		List<String> out = new ArrayList<>();
		for (long i = 0; i < list.count(); i++) {
			ACell entry = (ACell) list.get(i);
			ACell op = RT.getIn(entry, K_OP), path = RT.getIn(entry, K_INPUT, K_PATH);
			out.add(op == null ? String.valueOf(entry) : (path == null) ? op.toString() : op + " " + path);
		}
		return out;
	}

	private static AMap<AString, ACell> hashes() {
		AMap<AString, ACell> hashes = Maps.empty();
		for (Part part : Part.values()) hashes = hashes.assoc(part.key, hash(of(part)));
		return hashes;
	}

	/** What the record keeps of a value: enough to tell it from any other. */
	private static AString hash(ACell value) {
		return Strings.create((value == null) ? "none" : value.getHash().toHexString());
	}

	private static AVector<ACell> strings(String... all) {
		AVector<ACell> out = Vectors.empty();
		for (String s : all) out = out.conj(Strings.create(s));
		return out;
	}
}
