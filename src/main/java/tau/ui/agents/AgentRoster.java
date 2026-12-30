package tau.ui.agents;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.grid.Principals;
import covia.venue.Agent;
import tau.AgentInfo;
import tau.model.AgentRef;
import tau.model.LinkedAgent;
import tau.ui.agents.AgentsScreen.Kind;
import tau.ui.agents.AgentsScreen.RoomRef;
import tau.ui.agents.AgentsScreen.Row;
import tau.ui.settings.AccessPanel;

/**
 * The Agents table's rows, worked out from lattice values: a principal's
 * agents as its {@code Agents} component holds them, and the access tokens
 * that let outside tools in. Pure functions, with no Swing and no venue in
 * them, so the table is a view of whatever value it is handed
 * (docs/proposals/LATTICE_VIEWS.md).
 */
public final class AgentRoster {

	private AgentRoster() {
	}

	/**
	 * A principal's agents as rows: the standard agent first, then by id, so
	 * neither activity nor a change of name reorders them. A deleted agent,
	 * whose record stays with status {@code TERMINATED}, is left out. The
	 * standard agent is listed before the venue holds a record for it (the
	 * record is made on the first message), asleep, as a new record starts.
	 *
	 * @param agents     the value of the principal's {@code Agents} component: each agent's record by id; null for none
	 * @param owner      the principal's DID, from which each agent's own identity comes
	 * @param defaultId  the principal's standard agent
	 * @param standardId the owner's standard assistant, named as the app when it has no name of its own; null for none
	 * @param operator   whether the principal is the venue's operator, whose agents are the built-in ones with a role
	 */
	public static List<Row> agents(AMap<AString, ACell> agents, String owner, String defaultId, String standardId,
			boolean operator) {
		List<Row> rows = new ArrayList<>();
		boolean standardListed = false;
		if (agents != null) {
			for (Map.Entry<AString, ACell> e : agents.entrySet()) {
				AMap<AString, ACell> record = RT.ensureMap(e.getValue());
				if (record == null) continue;
				AString status = Agent.status(record);
				if (Agent.TERMINATED.equals(status)) continue;
				String id = e.getKey().toString();
				standardListed |= id.equals(defaultId);
				rows.add(row(id, record, (status == null) ? null : status.toString(), owner, standardId, operator));
			}
		}
		// A standard agent that was deleted keeps its record, and so the name it was given.
		if (!standardListed && defaultId != null) rows.add(row(defaultId, record(agents, defaultId), null, owner, standardId, operator));
		rows.sort(Comparator.comparing((Row r) -> !r.id().equals(defaultId)).thenComparing(Row::id));
		return List.copyOf(rows);
	}

	/**
	 * A principal's agents by id and name, in the rows' order, for the sidebar
	 * and everything that names agents as it does. {@code currentId}, the agent
	 * whose chat is open, is listed even when the venue holds no record for it,
	 * so the chat on screen is never missing from the list; null for none.
	 */
	public static List<AgentRef> refs(AMap<AString, ACell> agents, String defaultId, String standardId, String currentId) {
		List<AgentRef> refs = new ArrayList<>();
		boolean currentListed = (currentId == null);
		for (Row r : agents(agents, null, defaultId, standardId, false)) {
			currentListed |= r.id().equals(currentId);
			refs.add(new AgentRef(r.id(), r.name()));
		}
		if (!currentListed) refs.add(new AgentRef(currentId, AgentRef.displayName(record(agents, currentId), currentId, standardId)));
		refs.sort(Comparator.comparing((AgentRef a) -> !a.id().equals(defaultId)).thenComparing(AgentRef::id));
		return List.copyOf(refs);
	}

	/** Agent {@code id}'s record in {@code agents}, deleted or not; null when there is none. */
	private static AMap<AString, ACell> record(AMap<AString, ACell> agents, String id) {
		return (agents == null) ? null : RT.ensureMap(agents.get(Strings.create(id)));
	}

	/**
	 * One agent as its row. An agent the venue reaches over A2A
	 * ({@link LinkedAgent}) is a linked one: it lives where its endpoint is,
	 * and its Access says who may message it.
	 *
	 * @param record the agent's record; null when the venue holds none yet
	 * @param status its status as the record names it; null for none
	 */
	public static Row row(String id, ACell record, String status, String owner, String standardId, boolean operator) {
		String role = operator ? AgentInfo.godRole(id) : null;
		String run = AgentInfo.rosterStatus(status, true);
		String did = (owner == null) ? null : Principals.agentDID(Strings.create(owner), Strings.create(id)).toString();
		LinkedAgent linked = (role == null) ? LinkedAgent.of(record) : null;
		if (linked != null) {
			return new Row(id, AgentRef.displayName(record, id, standardId), Kind.LINKED,
				linked.livesOn(), AgentInfo.state(run), linked.accepts().label, null, did, run);
		}
		return new Row(id, AgentRef.displayName(record, id, standardId), (role != null) ? Kind.VENUE : Kind.YOURS,
			"This computer", AgentInfo.state(run), (role != null) ? "Looks after this computer" : "Acts for you", role, did, run);
	}

	/** Match the current keys first. A replacement token can have the same name. */
	public static Map<String, List<RoomRef>> postedIn(List<AccessPanel.Row> tokens, List<RoomRef> rooms, ACell view) {
		Map<String, String> names = new java.util.HashMap<>();
		for (var token : tokens) if (token.fingerprint() != null) names.put(token.fingerprint(), token.name());
		Map<String, List<RoomRef>> result = new java.util.HashMap<>();
		if (names.isEmpty()) return result;
		for (var room : rooms) {
			var found = new java.util.HashSet<String>();
			var posts = tau.rooms.Rooms.posts(view, room.id());
			for (long i = 0; i < posts.count() && found.size() < names.size(); i++) {
				var fingerprint = RT.getIn(posts.entryAt(i).getValue(), Fields.FINGERPRINT);
				if (fingerprint == null) continue;
				String name = names.get(fingerprint.toString());
				if (name != null && found.add(name)) result.computeIfAbsent(name, k -> new ArrayList<>()).add(room);
			}
		}
		return result;
	}

	/**
	 * The connected tools as rows, one for each access token: whether the token
	 * still works at {@code now}, what it may do, and the rooms it has posted in.
	 *
	 * @param roomsByToken for each token by name, the rooms it has posted in
	 */
	public static List<Row> tools(List<AccessPanel.Row> tokens, Map<String, List<RoomRef>> roomsByToken, long now) {
		List<Row> rows = new ArrayList<>();
		for (AccessPanel.Row t : tokens) {
			List<String> posted = roomsByToken.getOrDefault(t.name(), List.of()).stream().map(RoomRef::name).toList();
			String grant = (t.unrestricted() ? "Unrestricted" : t.scope())
				+ (posted.isEmpty() ? "" : " · Posts in rooms: " + String.join(", ", posted));
			rows.add(new Row(t.name(), t.name(), Kind.OUTSIDE_MCP, "Unknown", t.expired(now) ? "Token expired" : "Token active",
				grant, null));
		}
		return List.copyOf(rows);
	}
}
