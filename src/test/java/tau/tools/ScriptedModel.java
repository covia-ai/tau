package tau.tools;

import java.util.concurrent.CompletableFuture;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.adapter.AAdapter;
import covia.venue.RequestContext;

/**
 * A scripted, test-only model for the screenshot harness's demo seed, at
 * {@code v/ops/demo/llm}: canned replies, no network and no key. Which script
 * runs is read from the system prompt: your main agent's turn asks the helper
 * agent named in {@link #HELPER} through {@code agent_chat} (loading the agents
 * skill first when the tool is not yet offered) and then passes on
 * what it said; the helper answers with a short plan. Every reply claims only
 * what its own steps did.
 */
public final class ScriptedModel extends AAdapter {

	public static final String NAME = "demo";
	public static final String OPERATION = "v/ops/demo/llm";
	/** The helper agent's id; its system prompt starts with {@link #HELPER_PROMPT}. */
	public static final String HELPER = "scout";
	public static final String HELPER_PROMPT = "You are Scout, a planning agent.";

	/** The first message of the demo chat. */
	public static final String ASK = "Help me plan next week. I need to finish the release notes, review two pull "
		+ "requests, and prepare Thursday's demo.";
	static final String TO_HELPER = "Sam needs to finish the release notes, review two pull requests, and prepare "
		+ "Thursday's demo next week. Suggest an order.";
	static final String PLAN = "- Monday: review the two pull requests while they are fresh.\n"
		+ "- Tuesday and Wednesday: finish the release notes, using what the reviews turn up.\n"
		+ "- Thursday morning: run through the demo once, then give it.";

	/** The id of the script's one tool call; the venue's own context steps carry ids of their own. */
	static final String CALL_ID = "demo-ask-helper";
	/** The ids of the script's two skill loads: collaboration reveals agents, which makes agent_chat available to the default agent. */
	static final String COLLABORATION_ID = "demo-load-collaboration";
	static final String LOAD_ID = "demo-load-agents";

	/** Tool names seen on the last call, for the harness's log. */
	public static volatile java.util.List<String> lastTools = java.util.List.of();
	/** The last tool result your main agent saw, for the harness's log. */
	public static volatile String lastToolResult;

	@Override
	public String getName() {
		return NAME;
	}

	@Override
	public String getDescription() {
		return "Scripted test-only model for the screenshot harness: canned replies, no key";
	}

	@Override
	protected void installAssets() {
		installAsset(NAME + "/llm", "/adapters/demo/llm.json");
	}

	@Override
	public CompletableFuture<ACell> invokeFuture(RequestContext ctx, AMap<AString, ACell> meta, ACell input) {
		try {
			return CompletableFuture.completedFuture(reply(input));
		} catch (RuntimeException e) {
			return CompletableFuture.failedFuture(e);
		}
	}

	static ACell reply(ACell input) {
		AVector<?> messages = (RT.getIn(input, "messages") instanceof AVector<?> v) ? v : Vectors.empty();
		lastTools = toolNames(input);
		if (system(messages).startsWith(HELPER_PROMPT)) return text(PLAN);
		// Your main agent: the result of its own call since the last user message, found by the call's id (the
		// venue adds tool steps of its own, such as pinned memory, which are not answers to this script's call).
		String lastUser = null;
		String toolResult = null;
		boolean loaded = false;
		boolean collaboration = false;
		for (long i = 0; i < messages.count(); i++) {
			ACell m = (ACell) messages.get(i);
			String role = str(RT.getIn(m, "role"));
			if ("user".equals(role)) {
				lastUser = str(RT.getIn(m, "content"));
				toolResult = null;
				loaded = false;
				collaboration = false;
			} else if ("tool".equals(role) && COLLABORATION_ID.equals(str(RT.getIn(m, "id")))) {
				collaboration = true;
			} else if ("tool".equals(role) && LOAD_ID.equals(str(RT.getIn(m, "id")))) {
				loaded = true;
			} else if ("tool".equals(role) && CALL_ID.equals(str(RT.getIn(m, "id")))) {
				toolResult = content(m);
			}
		}
		if (lastUser != null && lastUser.contains("plan next week")) {
			boolean direct = toolNames(input).contains("agent_chat");
			if (toolResult == null && !direct && !loaded && toolNames(input).contains("skill_load")) {
				if (!collaboration) return call(COLLABORATION_ID, "skill_load", "{\"name\":\"collaboration\"}");
				return call(LOAD_ID, "skill_load", "{\"name\":\"agents\"}");
			}
			if (toolResult == null) {
				String ask = "{\"agentId\":\"" + HELPER + "\",\"message\":\"" + TO_HELPER + "\"}";
				// agent_chat when it is offered by name; otherwise through invoke_tool, as the default agent calls it.
				return direct ? call(CALL_ID, "agent_chat", ask)
					: call(CALL_ID, "invoke_tool", "{\"name\":\"agent_chat\",\"input\":" + ask + "}");
			}
			lastToolResult = toolResult;
			String said = helperText(toolResult);
			if (said == null) return text("I asked Scout, your planning agent, for an order, and no plan came back.");
			return text("I asked Scout, your planning agent, for an order. It suggests:\n\n" + said
				+ "\n\nThe pull requests come first, so their changes can go into the notes.");
		}
		return text("I can help with that. Tell me a little more about what you need.");
	}

	private static AMap<AString, ACell> call(String id, String tool, String args) {
		return Maps.of("role", Strings.create("assistant"), "toolCalls", Vectors.of(Maps.of("id", Strings.create(id),
			"name", Strings.create(tool), "arguments", Strings.create(args))));
	}

	private static AMap<AString, ACell> text(String s) {
		return Maps.of("role", Strings.create("assistant"), "content", Strings.create(s));
	}

	private static String system(AVector<?> messages) {
		for (long i = 0; i < messages.count(); i++) {
			ACell m = (ACell) messages.get(i);
			if ("system".equals(str(RT.getIn(m, "role")))) {
				String c = str(RT.getIn(m, "content"));
				return (c == null) ? "" : c.strip();
			}
		}
		return "";
	}

	private static java.util.List<String> toolNames(ACell input) {
		java.util.List<String> out = new java.util.ArrayList<>();
		if (RT.getIn(input, "tools") instanceof AVector<?> tools) {
			for (long i = 0; i < tools.count(); i++) {
				ACell t = (ACell) tools.get(i);
				String n = str(RT.getIn(t, "name"));
				if (n == null) n = str(RT.getIn(t, "function", "name"));
				if (n != null) out.add(n);
			}
		}
		return out;
	}

	private static String content(ACell m) {
		String c = str(RT.getIn(m, "content"));
		if (c != null) return c;
		ACell s = RT.getIn(m, "structuredContent");
		return (s != null) ? JSON.print(s).toString() : "";
	}

	/** The helper's plan out of an agent_chat result, however it is wrapped; null when it is not there. */
	static String helperText(String result) {
		if (result.contains(PLAN) || result.replace("\\n", "\n").contains(PLAN)) return PLAN;
		return null;
	}

	private static String str(ACell c) {
		AString s = RT.ensureString(c);
		return (s == null) ? null : s.toString();
	}
}
