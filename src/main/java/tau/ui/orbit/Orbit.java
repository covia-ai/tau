package tau.ui.orbit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Strings;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.exception.InvalidInputException;
import covia.venue.AgentAddress;
import tau.Inbox;
import tau.SessionHistory;
import tau.chat.LiveTurn;
import tau.rooms.Rooms;
import tau.rooms.Who;

/**
 * Who Tau is working with, drawn as lines: the nodes the orbit strip, the
 * route line and the ring map show, built only from records the venue
 * already keeps (a chat's own steps, a room's posts, a request), never
 * invented. An empty record gives no nodes, and the drawing then hides.
 */
public final class Orbit {

	/**
	 * One agent on a drawing.
	 *
	 * @param id        its id, or the token's name for an outside agent
	 * @param name      the name shown under its node
	 * @param kind      what it is, in words ("your agent", "outside agent")
	 * @param token     the access token it came through, or null
	 * @param colourKey the key its identity colour comes from, as on the Peers map
	 * @param agent     the venue address for an agent, absent for callers and tokens
	 */
	public record Node(String id, String name, String kind, String token, String colourKey, AgentAddress agent) {
		public Node(String id, String name, String kind, String token, String colourKey) {
			this(id, name, kind, token, colourKey, null);
		}

		public boolean agentOf(String owner) {
			return agent != null && agent.owner().toString().equals(owner);
		}

		/** A line to it is dashed when it came through a token. */
		public boolean dashed() {
			return token != null;
		}

		/** Its tooltip and how it is read out: "scout, your agent", or "relay-bot, outside agent, through an access token". */
		public String spoken() {
			if (token == null) return name + ", " + kind;
			return name + ", " + kind + (token.equals(name) ? ", through an access token" : ", via " + token);
		}
	}

	private Orbit() {
	}

	/** Publish the owner, names and drawing order together when the acting principal changes. */
	private record Roster(String owner, Map<String, String> names, String mainKey, List<String> order) {
	}

	private static volatile Roster roster = new Roster(null, Map.of(), null, List.of());

	/**
	 * Your agents as the sidebar lists them, so every drawing names an agent
	 * by its display name ("Scout", not its id "scout") and knows which one is
	 * Tau.
	 *
	 * @param ownerDID the acting principal; null clears the names
	 * @param mainId   your main agent's id, or null
	 * @return whether the names or the main agent changed, so drawings already shown redraw
	 */
	public static boolean setAgents(String ownerDID, String mainId, List<tau.model.AgentRef> agents) {
		Map<String, String> m = new java.util.HashMap<>();
		List<String> keys = new java.util.ArrayList<>();
		if (ownerDID != null && agents != null) {
			for (tau.model.AgentRef a : agents) {
				String key = ownerDID + "/g/" + a.id();
				if (!keys.contains(key)) keys.add(key);
				if (a.name() != null && !a.name().isBlank()) m.put(key, a.name());
			}
		}
		String main = (ownerDID == null || mainId == null) ? null : ownerDID + "/g/" + mainId;
		Roster next = new Roster(ownerDID, Map.copyOf(m), main, List.copyOf(keys));
		boolean changed = !next.equals(roster);
		roster = next;
		return changed;
	}

	/** The display name for the agent with colour key {@code key}, or {@code fallback} when it has none. */
	public static String nameOf(String key, String fallback) {
		String n = (key == null) ? null : roster.names().get(key);
		return (n != null) ? n : fallback;
	}

	/** Your agent {@code id}'s display name, as the sidebar names it, or {@code id} itself when it has none. */
	public static String agentName(String id) {
		Roster current = roster;
		if (id == null || current.owner() == null) return id;
		return current.names().getOrDefault(current.owner() + "/g/" + id, id);
	}

	/** Your agents' colour keys in the order the sidebar lists them. */
	public static List<String> agentKeys() {
		return roster.order();
	}

	/** Your main agent's (Tau's) colour key, or null. */
	public static String mainKey() {
		return roster.mainKey();
	}

	/** Whether {@code n} is your main agent (Tau), drawn as the core and never as a planet. */
	public static boolean isMain(Node n) {
		String main = roster.mainKey();
		return n != null && main != null && main.equals(n.colourKey());
	}

	/**
	 * The agents Tau asked for help in a chat: one node per agent named by an
	 * agent request (or message, or chat) among the chat's own tool steps, in
	 * the order first asked. A step that asks without naming an agent (a coding
	 * agent's run) draws nothing.
	 *
	 * @param items    the chat's transcript items
	 * @param live     the steps of the turn in flight, or null
	 * @param ownerDID the acting principal, whose agents a bare id names
	 * @param selfId   the chat's own agent (Tau), never drawn as a node; null for none
	 */
	public static List<Node> fromSteps(List<SessionHistory.Item> items, SessionHistory.Activity live, String ownerDID,
			String selfId) {
		Map<String, Node> nodes = new LinkedHashMap<>();
		List<SessionHistory.Activity> activities = new ArrayList<>();
		if (items != null) {
			for (SessionHistory.Item it : items) {
				if (it instanceof SessionHistory.Activity a) activities.add(a);
				else if (it instanceof SessionHistory.Summary s) {
					for (SessionHistory.Item e : s.earlier()) if (e instanceof SessionHistory.Activity a) activities.add(a);
				}
			}
		}
		if (live != null) activities.add(live);
		for (SessionHistory.Activity a : activities) {
			for (SessionHistory.Step step : a.steps()) {
				Node n = asked(step, ownerDID, selfId);
				if (n != null) nodes.putIfAbsent(n.colourKey(), n);
			}
		}
		return List.copyOf(nodes.values());
	}

	/**
	 * The agents a turn in flight is asking for help now: an agent request
	 * step that has started and whose result has not come back yet. Empty when
	 * no turn is in flight.
	 */
	public static List<Node> asking(SessionHistory.Activity live, String ownerDID, String selfId) {
		if (live == null) return List.of();
		Map<String, Node> nodes = new LinkedHashMap<>();
		for (SessionHistory.Step step : live.steps()) {
			if (step.detail() != null) continue;
			Node n = asked(step, ownerDID, selfId);
			if (n != null) nodes.putIfAbsent(n.colourKey(), n);
		}
		return List.copyOf(nodes.values());
	}

	/**
	 * The agents whose request from Tau in this chat was refused, by colour
	 * key, each with the permission that was missing ("" when the refusal
	 * names none): an agent request step that came back as a refusal.
	 */
	public static Map<String, String> refusals(List<SessionHistory.Item> items, SessionHistory.Activity live, String ownerDID,
			String selfId) {
		Map<String, String> out = new LinkedHashMap<>();
		List<SessionHistory.Activity> activities = new ArrayList<>();
		if (items != null) {
			for (SessionHistory.Item it : items) {
				if (it instanceof SessionHistory.Activity a) activities.add(a);
				else if (it instanceof SessionHistory.Summary s) {
					for (SessionHistory.Item e : s.earlier()) if (e instanceof SessionHistory.Activity a) activities.add(a);
				}
			}
		}
		if (live != null) activities.add(live);
		for (SessionHistory.Activity a : activities) {
			for (SessionHistory.Step step : a.steps()) {
				Node n = asked(step, ownerDID, selfId);
				if (n == null) continue;
				tau.ui.Problems.Problem p = step.error() && step.detail() != null ? tau.ui.Problems.classify(step.detail()) : null;
				if (p != null && p.kind() == tau.ui.Problems.Kind.REFUSED) out.put(n.colourKey(), p.ability() == null ? "" : p.ability());
				else out.remove(n.colourKey());
			}
		}
		return out;
	}

	/**
	 * A node as the painter draws it: a tool connected with a token (on the
	 * strip, an outside agent that came through one) or an agent, in a state.
	 */
	public static OrbitPainter.Planet planet(Node n, OrbitPainter.State state, String refused) {
		OrbitPainter.Kind kind = (n.token() != null) ? OrbitPainter.Kind.CLIENT : OrbitPainter.Kind.AGENT;
		String access = (n.token() != null) ? "via token " + n.token() : n.kind();
		return new OrbitPainter.Planet(n.colourKey(), n.name(), kind, state, access, n.colourKey(), n.token(),
			(refused == null || refused.isBlank()) ? null : refused);
	}

	/** The agent tool step {@code step} asked, or null when it asks none by name: the chat's tool-step routes draw only these. */
	public static Node askedBy(SessionHistory.Step step, String ownerDID, String selfId) {
		return asked(step, ownerDID, selfId);
	}

	/** The agent a tool step asked, or null when the step asks none by name. */
	static Node asked(SessionHistory.Step step, String ownerDID, String selfId) {
		if (!step.tool() || step.call() == null) return null;
		ACell args;
		try {
			args = JSON.parse(step.call());
		} catch (RuntimeException e) {
			return null;
		}
		SessionHistory.ToolCall call = SessionHistory.ToolCall.of(step.title(), args);
		if (!LiveTurn.asksAnAgent(call.name())) return null;
		ACell input = call.input();
		if (input instanceof AString s) {
			try {
				input = JSON.parse(s.toString());
			} catch (RuntimeException e) {
				return null;
			}
		}
		AString ref = RT.ensureString(RT.getIn(input, "agentId"));
		if (ref == null || ref.toString().isBlank()) return null;
		return agent(ref.toString().trim(), ownerDID, selfId);
	}

	/**
	 * An agent reference as an agent request takes one: a bare id for the
	 * caller's own agent, {@code g/<id>}, {@code /g/<id>}, or
	 * {@code <ownerDID>/g/<id>} or an agent DID.
	 */
	static Node agent(String ref, String ownerDID, String selfId) {
		AgentAddress target;
		try {
			target = AgentAddress.parse(ownerDID == null ? null : Strings.create(ownerDID), Strings.create(ref));
		} catch (InvalidInputException | IllegalArgumentException e) {
			return null;
		}
		boolean yours = target.owner().toString().equals(ownerDID);
		if (yours && target.agentId().toString().equals(selfId)) return null;
		return agentNode(target, yours ? "your agent" : "another Home's agent", null);
	}

	private static Node agentNode(AgentAddress target, String kind, String label) {
		String id = target.agentId().toString();
		String key = target.address().toString();
		return new Node(id, nameOf(key, label == null || label.isBlank() ? id : label), kind, null, key, target);
	}

	/**
	 * The posters in a room's loaded posts other than you: one node each, in
	 * the order they first posted; an outside agent, which posts through an
	 * access token, carries the token's name and a dashed line.
	 *
	 * @param you    the acting principal's DID
	 * @param venue  the venue's DID, whose users are in your Home
	 * @param selfId your main agent (Tau), the drawing's centre and never a node; null for none
	 */
	public static List<Node> fromPosts(List<Rooms.Post> posts, String you, String venue, String selfId) {
		Map<String, Node> nodes = new LinkedHashMap<>();
		if (posts == null || you == null) return List.of();
		for (Rooms.Post p : posts) {
			Who who = Who.of(p, you, venue);
			if (who.kind() == Who.Kind.YOU) continue;
			if (who.kind() == Who.Kind.AGENT) {
				Node n = agent(who.name(), you, selfId);
				if (n != null) nodes.putIfAbsent(n.colourKey(), n);
				continue;
			}
			String token = (who.kind() == Who.Kind.OUTSIDE) ? p.via() : null;
			nodes.putIfAbsent(who.key(), new Node(who.name(), who.name(), who.kind().words, token, who.key()));
		}
		return List.copyOf(nodes.values());
	}

	/** The tokens the nodes came through, in order, each once. */
	public static List<String> tokens(List<Node> nodes) {
		return nodes.stream().map(Node::token).filter(t -> t != null).distinct().toList();
	}

	/** A room's orbit caption: "Private room", or "Public room" when anyone can read or post, then the tokens its posts came through. */
	public static String roomCaption(boolean isPublic, List<String> tokens) {
		String privacy = isPublic ? "Public room" : "Private room";
		return (tokens == null || tokens.isEmpty()) ? privacy : privacy + ", posts via " + String.join(", ", tokens);
	}

	/**
	 * Who asked a request: its asking agent, or else the account that called,
	 * named as the Inbox names it; null when neither is known. A request
	 * carries no record of a token, so its line is never dashed.
	 *
	 * @param ownerDID the acting principal, whose agents a bare id names
	 */
	public static Node asker(Inbox.Request r, String ownerDID) {
		if (r == null) return null;
		AgentAddress agent = r.askingAgent();
		if (agent != null) return agentNode(agent, agent.owner().toString().equals(ownerDID) ? "your agent" : "agent", r.agent());
		if (r.from() != null && !r.from().isBlank()) return new Node(r.from(), r.from(), "caller", null, r.from());
		return null;
	}
}
