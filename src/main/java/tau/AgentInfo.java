package tau;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.MapEntry;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.api.Fields;
import covia.grid.Principals;
import covia.grid.Venue;

/**
 * What an agent <em>is</em>: the venue's {@code agent:info} summary (status,
 * configuration, unavailable tools) joined with its record's conversations,
 * structured for the agent info screen ({@link tau.ui.inspect.AgentInspector}).
 */
public final class AgentInfo {

	/** A built-in agent's role, by id within the venue operator's account. */
	public static String godRole(String id) {
		return switch (id) {
			case "Odin" -> "the administrator";
			case "Thor" -> "the guardian";
			case "Njord" -> "the treasurer";
			case "Eir" -> "the healer";
			case "Hermod" -> "the messenger";
			default -> null;
		};
	}

	private static final Logger log = LoggerFactory.getLogger(AgentInfo.class);
	private static final long TIMEOUT_SECONDS = 30;

	/** One pinned load: its key, label, kind ({@code skill}/{@code op}/{@code entry}) and byte budget. */
	public record Pin(String ref, String label, String kind, long budget) {
	}

	/**
	 * The whole picture. {@code standard} marks Tau's default agent; {@code lastActive}
	 * is epoch millis, 0 when it has never chatted; {@code rawJson} is the untouched summary.
	 * {@code permissions}: its grants as the venue holds them, each with when it asks first.
	 * {@code always}: the changes the owner always allows it ({@link AllowedChange}).
	 * {@code limit}: how many tool steps it may take in a turn, null where no such limit applies.
	 * {@code uses}: its model, where that comes from and whose key it is on, null where none was read.
	 * {@code toolNames}: what its always-on tools call themselves, by address, for those with a title.
	 * {@code searchesFreely}: whether it searches from private chats without asking, null where it can't search.
	 */
	public record Summary(String id, String name, String did, String ownerDID, String ownerName, boolean standard,
			String status, String error, long tasks, long timelineLength,
			String model, String operation, String systemPrompt,
			boolean defaultTools, List<String> tools, List<String> skillsets, List<Pin> pins, List<String> context,
			List<String> unavailable, int conversations, long lastActive, String rawJson,
				List<tau.model.AgentPermissions.Grant> permissions,
			tau.model.PrivateAgent.State privacy, List<AllowedChange> always, tau.model.TurnLimit limit,
			tau.model.AgentModel uses, Boolean searchesFreely, java.util.Map<String, String> toolNames) {

		/** As above, for an agent the owner always allows nothing, its limit not read. */
		public Summary(String id, String name, String did, String ownerDID, String ownerName, boolean standard,
				String status, String error, long tasks, long timelineLength,
				String model, String operation, String systemPrompt,
				boolean defaultTools, List<String> tools, List<String> skillsets, List<Pin> pins, List<String> context,
				List<String> unavailable, int conversations, long lastActive, String rawJson,
				List<tau.model.AgentPermissions.Grant> permissions,
				tau.model.PrivateAgent.State privacy) {
			this(id, name, did, ownerDID, ownerName, standard, status, error, tasks, timelineLength, model, operation,
				systemPrompt, defaultTools, tools, skillsets, pins, context, unavailable, conversations, lastActive,
				rawJson, permissions, privacy, List.of(), null, null, null, java.util.Map.of());
		}

		/** This, with the changes {@code all} of the owner's agents are always allowed cut down to its own. */
		public Summary allowing(List<AllowedChange> all) {
			return new Summary(id, name, did, ownerDID, ownerName, standard, status, error, tasks, timelineLength, model,
				operation, systemPrompt, defaultTools, tools, skillsets, pins, context, unavailable, conversations,
				lastActive, rawJson, permissions, privacy, all.stream().filter(a -> a.agent().equals(id)).toList(), limit, uses, searchesFreely, toolNames);
		}

		/** This, with how many tool steps it may take in a turn (null: no such limit applies). */
		public Summary limited(tau.model.TurnLimit limit) {
			return new Summary(id, name, did, ownerDID, ownerName, standard, status, error, tasks, timelineLength, model,
				operation, systemPrompt, defaultTools, tools, skillsets, pins, context, unavailable, conversations,
				lastActive, rawJson, permissions, privacy, always, limit, uses, searchesFreely, toolNames);
		}

		/** This, with the model it uses and where that comes from. */
		public Summary using(tau.model.AgentModel uses) {
			return new Summary(id, name, did, ownerDID, ownerName, standard, status, error, tasks, timelineLength, model,
				operation, systemPrompt, defaultTools, tools, skillsets, pins, context, unavailable, conversations,
				lastActive, rawJson, permissions, privacy, always, limit, uses, searchesFreely, toolNames);
		}

		/** This, with what the owner chose for its searches in private chats (null: it can't search). */
		public Summary searching(Boolean freely) {
			return new Summary(id, name, did, ownerDID, ownerName, standard, status, error, tasks, timelineLength, model,
				operation, systemPrompt, defaultTools, tools, skillsets, pins, context, unavailable, conversations,
				lastActive, rawJson, permissions, privacy, always, limit, uses, freely, toolNames);
		}

		/** This, with what its always-on tools are called, by their address: each one's own title, where it has one. */
		public Summary naming(java.util.Map<String, String> names) {
			return new Summary(id, name, did, ownerDID, ownerName, standard, status, error, tasks, timelineLength, model,
				operation, systemPrompt, defaultTools, tools, skillsets, pins, context, unavailable, conversations,
				lastActive, rawJson, permissions, privacy, always, limit, uses, searchesFreely, java.util.Map.copyOf(names));
		}

		/** As above, for an agent not made from the private template. */
		public Summary(String id, String name, String did, String ownerDID, String ownerName, boolean standard,
				String status, String error, long tasks, long timelineLength,
				String model, String operation, String systemPrompt,
				boolean defaultTools, List<String> tools, List<String> skillsets, List<Pin> pins, List<String> context,
				List<String> unavailable, int conversations, long lastActive, String rawJson,
				List<tau.model.AgentPermissions.Grant> permissions) {
			this(id, name, did, ownerDID, ownerName, standard, status, error, tasks, timelineLength, model, operation,
				systemPrompt, defaultTools, tools, skillsets, pins, context, unavailable, conversations, lastActive,
				rawJson, permissions, tau.model.PrivateAgent.State.NOT_PRIVATE);
		}
	}

	private AgentInfo() {
	}

	/** An agent's run state ({@code RUNNING}, {@code SLEEPING}, …) in words; "Unknown" for none. */
	public static String state(String status) {
		if (status == null || status.isBlank()) return "Unknown";
		return switch (status) {
			case "RUNNING" -> "Running";
			case "SLEEPING" -> "Asleep";
			case "SUSPENDED" -> "Suspended";
			case "TERMINATED" -> "Stopped";
			default -> status.substring(0, 1) + status.substring(1).toLowerCase(java.util.Locale.ROOT);
		};
	}

	/**
	 * A roster row's run state in words. Tau lists your main agent before
	 * Covia holds a record for it (the record is made on the first message),
	 * so a listed agent with no state is in the state a new record starts in:
	 * asleep until it has work. "Unknown" only when the states couldn't be read.
	 *
	 * @param status the agent's run state, or null when Covia holds no record for it
	 * @param read   whether the states were read at all
	 */
	public static String rosterState(String status, boolean read) {
		return state(rosterStatus(status, read));
	}

	/** A roster row's run state as the venue names it, by the rule of {@link #rosterState}; null when the states couldn't be read. */
	public static String rosterStatus(String status, boolean read) {
		if (!read) return null;
		return (status == null || status.isBlank()) ? "SLEEPING" : status;
	}

	/** Whether an agent configured as {@code config} is an envoy, by the skill each has in every turn, without the context load of Tau's other agents. */
	public static boolean envoy(ACell config) {
		return RT.getIn(config, Fields.LOADS, Envoys.SKILL) != null
			&& RT.getIn(config, Fields.LOADS, tau.chat.ChatSession.CONTEXT_LOAD_KEY) == null;
	}

	/**
	 * Reads {@code agentId}'s summary as the owner and joins it with the already-read
	 * {@code record} ({@link EmbeddedVenue#runningRecord}, may be null). Null if the agent does not exist.
	 */
	public static Summary load(Venue client, ACell record, String agentId, String ownerDID, String ownerName,
			boolean standard) {
		ACell info;
		try {
			// A read: the op is declared readOnly, so no job record is left behind.
			info = client.run("v/ops/agent/info", Maps.of("agentId", agentId)).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		} catch (Exception e) {
			log.warn("Could not read agent info for {}: {}", agentId, e.toString());
			return null;
		}
		if (!(info instanceof AMap)) return null;

		ACell config = RT.getIn(info, Fields.CONFIG);
		// The model it runs on is the record's to say: its own config may leave it to its maker's.
		ACell running = (record == null) ? config : RT.getIn(record, Fields.CONFIG);
		String name = str(RT.getIn(config, "name"));
		List<SessionHistory.Session> sessions = (record != null) ? SessionHistory.sessionsOf(record) : List.of();
		long lastActive = sessions.isEmpty() ? 0 : sessions.getFirst().lastTs();
		String did = Principals.agentDID(Strings.create(ownerDID), Strings.create(agentId)).toString();

		return new Summary(agentId, (name != null && !name.isBlank()) ? name : agentId, did, ownerDID, ownerName,
			standard, str(RT.getIn(info, Fields.STATUS)), render(RT.getIn(info, "error")),
			lng(RT.getIn(info, "tasks")), lng(RT.getIn(info, "timelineLength")),
			model(str(RT.getIn(running, "llmOperation")), str(RT.getIn(running, "model"))),
			str(RT.getIn(config, Fields.OPERATION)),
			str(RT.getIn(config, "systemPrompt")),
			CVMBool.TRUE.equals(RT.getIn(config, "defaultTools")),
			strings(RT.getIn(config, "tools")), strings(RT.getIn(config, "skillsets")),
			pins(RT.getIn(config, Fields.LOADS)), context(RT.getIn(config, "context")),
			rendered(RT.getIn(info, Fields.UNAVAILABLE_TOOLS)),
			sessions.size(), lastActive, JSON.toStringPretty(info),
			tau.model.AgentPermissions.grants(RT.getIn(config, Fields.CAPS)),
			// The record's own config, so the marker is read where it is written.
			tau.model.PrivateAgent.state(RT.getIn(record, Fields.CONFIG) != null ? RT.getIn(record, Fields.CONFIG) : config));
	}

	/** {@code config.loads}: a map of load key to its entry. */
	private static List<Pin> pins(ACell loads) {
		List<Pin> out = new ArrayList<>();
		if (loads instanceof AMap<?, ?> m) {
			for (long i = 0; i < m.count(); i++) {
				MapEntry<?, ?> e = m.entryAt(i);
				ACell entry = (ACell) e.getValue();
				if (entry == null) continue; // a pin taken away: an update merges, so its place stays
				String kind = CVMBool.TRUE.equals(RT.getIn(entry, "skill")) ? "skill"
					: (RT.getIn(entry, "op") != null) ? "op" : "entry";
				out.add(new Pin(e.getKey().toString(), str(RT.getIn(entry, "label")), kind, lng(RT.getIn(entry, "budget"))));
			}
		}
		return out;
	}

	/** {@code config.context}: each entry by its label, else its op. */
	private static List<String> context(ACell context) {
		List<String> out = new ArrayList<>();
		if (context instanceof AVector<?> v) {
			for (long i = 0; i < v.count(); i++) {
				ACell c = (ACell) v.get(i);
				String label = str(RT.getIn(c, "label"));
				out.add((label != null) ? label : render(RT.getIn(c, "op")));
			}
		}
		return out;
	}

	/** Between the model operation and the model it is told to use, in {@link Summary#model}. */
	public static final String MODEL_GAP = "  ·  ";

	/** The model operation, followed by the model it is told to use when the config overrides the operation's own. */
	private static String model(String operation, String model) {
		return (operation != null && model != null) ? operation + MODEL_GAP + model : operation;
	}

	private static List<String> strings(ACell cell) {
		List<String> out = new ArrayList<>();
		if (cell instanceof AVector<?> v) {
			for (long i = 0; i < v.count(); i++) {
				String s = str((ACell) v.get(i));
				if (s != null) out.add(s);
			}
		}
		return out;
	}

	private static List<String> rendered(ACell cell) {
		List<String> out = new ArrayList<>();
		if (cell instanceof AVector<?> v) {
			for (long i = 0; i < v.count(); i++) out.add(render((ACell) v.get(i)));
		}
		return out;
	}

	private static String str(ACell cell) {
		AString s = RT.ensureString(cell);
		return (s != null) ? s.toString() : null;
	}

	/** Null stays null, strings verbatim, anything else pretty-printed as JSON. */
	private static String render(ACell cell) {
		if (cell == null) return null;
		if (cell instanceof AString s) return s.toString();
		return JSON.toStringPretty(cell);
	}

	private static long lng(ACell cell) {
		return (cell instanceof CVMLong l) ? l.longValue() : 0;
	}
}
