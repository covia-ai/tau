package tau.chat;

import static tau.Tau.APP_NAME;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

import tau.AppConfig;
import tau.OlderInstall;
import tau.TauSkillsAdapter;
import tau.model.AgentPermissions;
import tau.model.Providers;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import covia.adapter.agent.AbstractLLMAdapter;
import covia.api.Fields;

/**
 * The setup Tau gives every agent it makes for the owner — the main assistant
 * and those made from a template — in one place, so creating an agent and
 * bringing one up to date agree ({@link ChatSession}, {@code v/ops/tau/install-agent}).
 *
 * <p>An agent's configuration has two kinds of part. Tau's {@link #STANDARD}
 * parts — the operation, tools, memory pins, skill sources, the Tau context
 * load and taking tasks — are Tau's to keep current. The rest — prompt, model, name, caps and
 * the owner's own pins — is written when the agent is created, and afterwards
 * only when a caller passes it, so an agent the owner has shaped keeps its own.
 * The gods are not made here ({@code God}).
 */
public final class AgentSetup {

	/** The configuration keys that are Tau's standard parts, kept current on an existing agent. */
	public static final Set<AString> STANDARD = Set.of(
		Fields.OPERATION, Strings.intern("defaultTools"), Strings.intern("tools"), Strings.intern("toolCallTimeoutMs"),
		Strings.intern("context"), Fields.LOADS, Strings.intern("skills"), Strings.intern("skillsets"),
		Strings.intern("acceptTasks"));

	private static final AString K_INPUT = Strings.intern("input");
	private static final AString K_MODEL_OPERATION = Strings.intern("modelOperation");
	private static final AString K_USER_NAME = Strings.intern("userName");

	private AgentSetup() {
	}

	/**
	 * {@code config} waiting {@code seconds} for a model that sends nothing
	 * before its turn fails, or as it is for null: the venue's own limit then
	 * stands. Anything the model sends starts the count again.
	 */
	public static AMap<AString, ACell> waiting(AMap<AString, ACell> config, Integer seconds) {
		return (seconds == null) ? config
			: config.assoc(AbstractLLMAdapter.K_LLM_TIMEOUT_MS, CVMLong.create(seconds * 1000L));
	}

	/**
	 * Tau's whole configuration for an agent: what creating it writes, and what
	 * the main assistant has re-applied at each start, excluding existing caps.
	 *
	 * @param operation    the transition operation
	 * @param llmOperation the model, as a catalogue path
	 * @param systemPrompt its instructions
	 * @param userName     the owner's display name, told to the agent, or null
	 * @param agentName    the name it goes by ({@code config.name}), or null to leave the record's
	 * @param pinnedSkill  a skill pinned from the start, or null
	 * @param existing     the loads it already has, whose owner pins are kept, or null
	 */
	public static AMap<AString, ACell> config(String operation, String llmOperation, String systemPrompt,
			String userName, String agentName, String pinnedSkill, AMap<AString, ACell> existing) {
		Providers.Route route = Providers.route(llmOperation);
		AMap<AString, ACell> config = Maps.of(
			Fields.OPERATION, operation,
			"llmOperation", route.operation(),
			"model", route.model(),
			"systemPrompt", systemPrompt,
			// Read-only workspace access (covia read/list) on top of the tools
			// below — so it can look into its own namespace out of the box.
			"defaultTools", true,
			// The bounded inspect (the default pack stops at read and list), the
			// memory tool, a narrow append-only channel for concrete skill misses,
			// and the harness's compact control so a long conversation can be
			// summarised in place. None exposes general workspace mutation.
			// Further tools (writes, HTTP, files, agents, telegram/discord…)
			// are exposed by loading skills. This controls model context, not
			// authority: what the agent may do is its caps below.
			"tools", Vectors.of(Strings.create(ChatSession.INSPECT_OP), Strings.create(ChatSession.MEMORY_OP),
				Strings.create(ChatSession.SKILL_FEEDBACK_OP), Strings.create(ChatSession.COMPACT_TOOL)),
			"toolCallTimeoutMs", ChatSession.TOOL_CALL_TIMEOUT_MS,
			// The owner's agents take requests as tasks: a token's caller asking
			// the assistant, a schedule running one, another agent handing work on.
			"acceptTasks", CVMBool.TRUE,
			// Pin memory into every turn's context, through the read-only recall op;
			// the memory tool above is for edits. What the owner is like, shared by
			// all their assistants (w/memory), then this one's own (n/memory).
			"context", Vectors.of(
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
			// No Tau skill is pinned by default. The one app-owned load is a
			// read-only context operation; owner pins are preserved and shipped skills
			// are selected from their descriptions on demand.
			"loads", loads(existing, pinnedSkill, llmOperation, userName),
			// Personal skills stay first, even when a loaded parent opens another directory.
			"skills", Vectors.empty(),
			"skillsets", Vectors.of(Strings.create(ChatSession.USER_SKILLSET), Strings.create(TauSkillsAdapter.ROOT)),
			// The owner's own assistant gets the scoped assistant set: everything its
			// skills and tools use, in the owner's namespace, with overwrites and
			// deletes asking first (AgentPermissions.ASSISTANT). This is a creation
			// default, never a routine authority reset: an existing agent keeps its caps.
			"caps", AgentPermissions.ASSISTANT);
		if (agentName != null) config = config.assoc(Strings.create("name"), Strings.create(agentName));
		return tau.plan.IncludedModels.apply(config, llmOperation);
	}

	/** Owner pins plus the Tau context load, which tells the agent its model and the owner's name. */
	static AMap<AString, ACell> loads(AMap<AString, ACell> existing, String pinnedSkill, String modelOperation,
			String userName) {
		AMap<AString, ACell> loads = (existing != null) ? OlderInstall.withoutOldContext(existing) : Maps.empty();
		if (pinnedSkill != null && !loads.containsKey(Strings.create(pinnedSkill))) {
			loads = loads.assoc(Strings.create(pinnedSkill), Maps.of(
				"skill", CVMBool.TRUE,
				"budget", 8000L,
				"label", pinnedSkill.substring(pinnedSkill.lastIndexOf('/') + 1)));
		}
		AMap<AString, ACell> input = Maps.of(K_MODEL_OPERATION, modelOperation);
		if (userName != null && !userName.isBlank()) input = input.assoc(K_USER_NAME, Strings.create(userName));
		return loads.assoc(Strings.create(ChatSession.CONTEXT_LOAD_KEY), Maps.of(
			"op", ChatSession.CONTEXT_OP,
			"input", input,
			"label", APP_NAME + " application context",
			// Room for source-provenance guidance alongside identity and product context.
			"budget", 6000L,
			"volatile", CVMBool.FALSE));
	}

	/** {@code config}'s standard parts only: what bringing an existing agent up to date writes. */
	public static AMap<AString, ACell> standard(AMap<AString, ACell> config) {
		AMap<AString, ACell> parts = Maps.empty();
		for (Map.Entry<AString, ACell> e : config.entrySet()) {
			if (STANDARD.contains(e.getKey())) parts = parts.assoc(e.getKey(), e.getValue());
		}
		return parts;
	}

	/**
	 * What an existing agent's Tau context load was told — its model and the
	 * owner's name — so bringing it up to date keeps them: {@code [modelOperation, userName]},
	 * each null where the load is missing or does not say. An agent made before the
	 * rename holds it under its old key ({@link OlderInstall#CONTEXT_LOAD_KEY}).
	 */
	public static String[] contextInput(AMap<AString, ACell> loads) {
		ACell input = (loads != null) ? convex.core.lang.RT.getIn(loads, ChatSession.CONTEXT_LOAD_KEY, K_INPUT) : null;
		if (input == null && loads != null) input = convex.core.lang.RT.getIn(loads, OlderInstall.CONTEXT_LOAD_KEY, K_INPUT);
		ACell model = convex.core.lang.RT.getIn(input, K_MODEL_OPERATION);
		ACell user = convex.core.lang.RT.getIn(input, K_USER_NAME);
		return new String[] { (model != null) ? model.toString() : null, (user != null) ? user.toString() : null };
	}

	/**
	 * A fingerprint of what Tau would bring an agent up to date with: the
	 * standard parts and every shipped skill. A start that finds it changed has
	 * something new for the owner's agents ({@code Eir}).
	 */
	public static String fingerprint() {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			AMap<AString, ACell> sample = standard(config(AppConfig.DEFAULT_OPERATION, AppConfig.DEFAULT_LLM_OPERATION,
				"", null, null, null, null));
			digest.update(sample.getEncoding().getBytes());
			for (String path : TauSkillsAdapter.SHIPPED) {
				String resource = "/tau/skills/" + path.substring(path.lastIndexOf('/') + 1) + ".json";
				try (InputStream in = AgentSetup.class.getResourceAsStream(resource)) {
					if (in == null) throw new IllegalStateException("Shipped skill missing: " + resource);
					digest.update(in.readAllBytes());
				}
			}
			return HexFormat.of().formatHex(digest.digest());
		} catch (NoSuchAlgorithmException | IOException e) {
			throw new IllegalStateException("Could not fingerprint Tau's agent setup", e);
		}
	}
}
