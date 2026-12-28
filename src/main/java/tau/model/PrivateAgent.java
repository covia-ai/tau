package tau.model;

import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;

/**
 * The private agent (docs/PRIVACY-ON-YOUR-MACHINE.md): an agent that works
 * on this computer only. Its caps name each operation it may run, rather
 * than every operation, so nothing that reaches off the machine is covered:
 * no web or API calls, no tool servers, no Claude Code, no remote agents or
 * venues, no messaging, no stored keys or connected accounts, and no way to
 * hand work to another agent (which may use a cloud model). It reads your
 * workspace and file folders, keeps its own notes, writes to your file
 * folders with your approval for overwrites and deletes, and asks you
 * through the Inbox. Its model is an Ollama model on this computer.
 *
 * <p>An agent made from the template carries {@link #MARKER} in its
 * configuration. Whether it is still private is read from its record each
 * time ({@link #state}): its caps must still be a subset of {@link #CAPS}
 * and its model still local, so widening either, by any route, ends it.</p>
 */
public final class PrivateAgent {

	/** The configuration key an agent made from the template carries. */
	public static final String MARKER = "privateAgent";

	/** The chip on its chat. */
	public static final String CHIP = "Stays on this computer";

	/** Ollama's default address, used unless {@code OLLAMA_BASE_URL} names another. */
	public static final String OLLAMA_DEFAULT_URL = "http://localhost:11434";

	/** Where to get Ollama, for the guidance in the new-agent dialog. */
	public static final String OLLAMA_DOWNLOAD = "https://ollama.com/download";

	/** A small model that runs on most laptops, suggested when none is installed. */
	public static final String RECOMMENDED_MODEL = "qwen3:8b";

	/**
	 * What a private agent may do. Each {@code invoke} names the operations
	 * it covers, which each still check what they touch; none of them sends
	 * anything off this computer.
	 */
	public static final AVector<ACell> CAPS = Vectors.of(
		AgentPermissions.cap("v/ops/covia/", "invoke"),
		AgentPermissions.cap("v/ops/memory", "invoke"),
		AgentPermissions.cap("v/ops/memory-recall", "invoke"),
		AgentPermissions.cap("v/ops/file/", "invoke"),
		AgentPermissions.cap("v/ops/hitl/", "invoke"),
		AgentPermissions.cap("v/ops/notify/send", "invoke"),
		AgentPermissions.cap("v/ops/notify/withdraw", "invoke"),
		AgentPermissions.cap("v/ops/tau/context", "invoke"),
		AgentPermissions.cap("v/ops/tau/confirm-change", "invoke"),
		AgentPermissions.cap("w/", "crud/read"),
		AgentPermissions.cap("file://", "crud/read"),
		AgentPermissions.cap("j/", "job/read"),
		AgentPermissions.cap("n/", "crud/read"),
		AgentPermissions.cap("n/", "crud/write"),
		AgentPermissions.cap("h/", "hitl/request"),
		AgentPermissions.cap("", "skill/load"),
		AgentPermissions.cap("", "tool/load"),
		AgentPermissions.cap("", "asset/read"),
		AgentPermissions.gated("file://", "crud/write"),
		AgentPermissions.gated("file://", "crud/delete"));

	/** Whether an agent made from the template is still private. */
	public enum State {
		/** Not made from the template. */
		NOT_PRIVATE,
		/** Made from it, with the caps and a local model it started with (or fewer caps). */
		PRIVATE,
		/** Made from it, but its permissions were widened or its model is no longer local. */
		NO_LONGER_PRIVATE
	}

	private PrivateAgent() {
	}

	/** The marker an agent made from the template is created with. */
	public static AMap<AString, ACell> marker(AMap<AString, ACell> config) {
		return config.assoc(Strings.create(MARKER), CVMBool.TRUE);
	}

	/**
	 * {@code config}'s privacy, an agent record's {@code config}: made from the
	 * template, and still within its caps and on a local model.
	 */
	public static State state(ACell config) {
		if (!CVMBool.TRUE.equals(RT.getIn(config, MARKER))) return State.NOT_PRIVATE;
		boolean caps = withinCaps(RT.getIn(config, "caps"));
		boolean local = localModel(str(RT.getIn(config, "llmOperation")));
		return (caps && local) ? State.PRIVATE : State.NO_LONGER_PRIVATE;
	}

	/** Whether every grant in {@code caps} is one of {@link #CAPS}: none missing is fine, none added is required. */
	public static boolean withinCaps(ACell caps) {
		AVector<ACell> list = RT.ensureVector(caps);
		if (list == null) return false; // none at all is Unrestricted
		Set<ACell> allowed = new HashSet<>();
		for (long i = 0; i < CAPS.count(); i++) allowed.add(CAPS.get(i));
		for (long i = 0; i < list.count(); i++) {
			if (!allowed.contains(list.get(i))) return false;
		}
		return true;
	}

	/**
	 * Whether a model operation runs on this computer: an Ollama model,
	 * through {@code v/models/ollama/…} or {@code v/ops/langchain/ollama},
	 * with Ollama itself at a loopback address ({@link #ollamaUrl}).
	 */
	public static boolean localModel(String modelOp) {
		if (modelOp == null) return false;
		boolean ollama = modelOp.startsWith("v/models/ollama/") || modelOp.equals("v/ops/langchain/ollama");
		return ollama && loopback(ollamaUrl());
	}

	/**
	 * Where the venue reaches Ollama: {@code OLLAMA_BASE_URL} when it is set,
	 * else Ollama's default on this computer. Tau does not set the venue's own
	 * {@code adapters.langchain.ollamaUrl}, so this is the address it uses.
	 */
	public static String ollamaUrl() {
		String set = configured;
		if (set != null) return set;
		String env = System.getenv("OLLAMA_BASE_URL");
		return (env != null && !env.isBlank()) ? env.trim() : OLLAMA_DEFAULT_URL;
	}

	/** The venue's own Ollama address, when it has one: config.json's venue.adapters.langchain.ollamaUrl, or what it reports. */
	private static volatile String configured;

	/**
	 * Uses {@code url} as Ollama's address from now on, as the venue does: set
	 * from the venue's config at launch and from its model report. Blank or
	 * null leaves the environment's, or the default, in place.
	 */
	public static void useOllamaUrl(String url) {
		configured = (url == null || url.isBlank()) ? null : url.trim();
	}

	/** Whether {@code url}'s host is this computer: localhost or a loopback address. */
	public static boolean loopback(String url) {
		String host = host(url);
		if (host == null) return false;
		if (host.equals("localhost") || host.endsWith(".localhost")) return true;
		if (host.matches("127(\\.\\d{1,3}){3}") || host.equals("::1") || host.equals("[::1]") || host.equals("0:0:0:0:0:0:0:1")) {
			return true;
		}
		return false;
	}

	/** {@code url}'s host, lower case, without user, port, path or query; null when it has none or cannot be read. */
	public static String host(String url) {
		if (url == null || url.isBlank()) return null;
		try {
			String host = URI.create(url.trim()).getHost();
			if (host == null || host.isBlank()) return null;
			return host.toLowerCase(java.util.Locale.ROOT);
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	/**
	 * What Ollama has on this computer, from the venue's
	 * {@code langchain:models} report: whether it answered, where, and the
	 * models pulled into it.
	 */
	public record Ollama(boolean ready, String url, List<String> models) {

		/** Nothing known yet, or no report. */
		public static final Ollama UNKNOWN = new Ollama(false, OLLAMA_DEFAULT_URL, List.of());

		/** Whether a private agent can be made: Ollama answers on this computer and has a model. */
		public boolean usable() {
			return ready && loopback(url) && !models.isEmpty();
		}

		/** The Ollama entry of a {@code langchain:models} report; {@link #UNKNOWN} when it has none. */
		public static Ollama of(ACell report) {
			if (!(RT.getIn(report, "providers") instanceof AVector<?> providers)) return UNKNOWN;
			for (long i = 0; i < providers.count(); i++) {
				ACell entry = (ACell) providers.get(i);
				if (!"ollama".equals(str(RT.getIn(entry, "provider")))) continue;
				String url = str(RT.getIn(entry, "url"));
				boolean ready = CVMBool.TRUE.equals(RT.getIn(entry, "ready"));
				List<String> models = new java.util.ArrayList<>();
				if (RT.getIn(entry, "installedModels") instanceof AVector<?> ids) {
					for (long j = 0; j < ids.count(); j++) {
						String id = str((ACell) ids.get(j));
						if (id != null) models.add(id);
					}
				}
				return new Ollama(ready, (url != null) ? url : OLLAMA_DEFAULT_URL, List.copyOf(models));
			}
			return UNKNOWN;
		}
	}

	/** An Ollama model id as the model operation an agent is given. */
	public static String modelOp(String modelId) {
		return Providers.modelOp("ollama", modelId);
	}

	/** A scoped {@code invoke} grant in plain words, for the caps view. */
	public static String runWords(String with) {
		return switch (with) {
			case "v/ops/covia/" -> "Run workspace operations (each still checks what it touches)";
			case "v/ops/memory" -> "Run the memory operation";
			case "v/ops/memory-recall" -> "Run memory recall";
			case "v/ops/file/" -> "Run file operations (each still checks what it touches)";
			case "v/ops/hitl/" -> "Run questions for you in the Inbox";
			case "v/ops/notify/send" -> "Leave notices for you in the Inbox";
			case "v/ops/notify/withdraw" -> "Take back a notice it left you";
			case "v/ops/tau/context" -> "Run " + tau.Tau.APP_NAME + "'s context load";
			case "v/ops/tau/confirm-change" -> "Run the approval check for overwrites and deletes";
			default -> "Run " + with;
		};
	}

	private static String str(ACell c) {
		AString s = RT.ensureString(c);
		return (s == null) ? null : s.toString();
	}
}
