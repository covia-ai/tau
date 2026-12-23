package tau;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
 * A test model that does as its message says: "step:NAME" makes the one tool
 * call given for NAME, then finishes. So a test runs real agents, in real
 * chats and tasks, doing exactly what it needs of them. Register it on a venue
 * of the test's own.
 */
final class SteppingModel extends AAdapter {

	static final String OPERATION = "v/ops/steps/llm";
	private static final Pattern STEP = Pattern.compile("step:([a-z0-9-]+)");

	private record Step(String tool, ACell input) {
	}

	private final Map<String, Step> steps = new ConcurrentHashMap<>();
	private final Map<String, String> results = new ConcurrentHashMap<>();

	/** The message that has a model call {@code tool} with {@code input}. */
	String step(String name, String tool, ACell input) {
		steps.put(name, new Step(tool, input));
		return "step:" + name;
	}

	/** What the call made for step {@code name} last gave back, or null before it has. */
	String result(String name) {
		return results.get(name);
	}

	@Override
	public String getName() {
		return "steps";
	}

	@Override
	public String getDescription() {
		return "Test-only model that makes the tool call its message names";
	}

	@Override
	protected void installAssets() {
		installAsset("steps/llm", "/adapters/steps/llm.json");
	}

	@Override
	public CompletableFuture<ACell> invokeFuture(RequestContext ctx, AMap<AString, ACell> meta, ACell input) {
		try {
			return CompletableFuture.completedFuture(reply(input));
		} catch (RuntimeException e) {
			return CompletableFuture.failedFuture(e);
		}
	}

	private ACell reply(ACell input) {
		AVector<ACell> messages = RT.ensureVector(RT.getIn(input, "messages"));
		String name = null, result = null;
		boolean done = false;
		for (ACell m : messages) {
			String content = String.valueOf(RT.getIn(m, "content"));
			if ("user".equals(String.valueOf(RT.getIn(m, "role")))) {
				Matcher step = STEP.matcher(content);
				while (step.find()) {
					name = step.group(1);
					result = null;
					done = false;
				}
			} else if (name != null && name.equals(String.valueOf(RT.getIn(m, "id")))) {
				ACell structured = RT.getIn(m, "structuredContent");
				result = structured == null ? content : JSON.toString(structured);
			} else if ("done".equals(String.valueOf(RT.getIn(m, "id")))) {
				done = true;
			}
		}
		if (name == null) return text("Nothing to do.");
		if (result == null) {
			Step step = steps.get(name);
			return call(name, step.tool(), JSON.toString(step.input()));
		}
		results.put(name, result);
		if (done) return text("Done.");
		for (ACell tool : RT.ensureVector(RT.getIn(input, "tools"))) {
			if ("complete_task".equals(String.valueOf(RT.getIn(tool, "name")))) return call("done", "complete_task", "{\"result\":\"Done.\"}");
		}
		return text("Done.");
	}

	private static ACell call(String id, String tool, String arguments) {
		return Maps.of("role", "assistant", "toolCalls", Vectors.of(Maps.of("id", id, "name", tool, "arguments", arguments)));
	}

	private static ACell text(String said) {
		return Maps.of("role", "assistant", "content", Strings.create(said));
	}
}
