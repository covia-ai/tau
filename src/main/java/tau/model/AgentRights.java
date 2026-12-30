package tau.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import convex.auth.ucan.Capability;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Vectors;
import convex.core.lang.RT;

/**
 * The permissions an owner sets one by one on an agent's page: each allowed,
 * asked about first, or off (docs/IDENTITY.md, "What an
 * agent may do"). They are the grants Tau's own sets are made of
 * ({@link AgentPermissions}), so any mix of them is a list of Covia caps like
 * those. What else an agent holds, such as a connection's key at its site, is
 * left as it is. Pure: caps in, caps out.
 */
public final class AgentRights {

	/** What the owner chose for one permission. */
	public enum Choice {
		ALLOWED("Allowed"), ASKS("Ask me first"), OFF("Off");

		public final String label;

		Choice(String label) {
			this.label = label;
		}
	}

	/**
	 * One permission: Covia's {@code can} on {@code with}, under the heading
	 * {@code group}, and the choices there are for it. Asking first is offered
	 * where {@code v/ops/tau/confirm-change} really asks. {@code Allowed} is
	 * not, where it would let an agent reach past its own permissions: by
	 * changing another agent, or by storing a key that connects a platform.
	 */
	public record Right(String group, String with, String can, List<Choice> choices) {

		/** What it lets the agent do, in the words its page uses. */
		public String words() {
			return AgentPermissions.describe(can, with);
		}

		private ACell cap(Choice choice) {
			return (choice == Choice.ASKS) ? AgentPermissions.gated(with, can) : AgentPermissions.cap(with, can);
		}
	}

	private static final List<Choice> ANY = List.of(Choice.values()), YES_OR_NO = List.of(Choice.ALLOWED, Choice.OFF),
		ONLY_ASKING = List.of(Choice.ASKS, Choice.OFF);

	/** Every permission, in the order they are shown. */
	public static final List<Right> ALL = List.of(
		new Right("Your workspace", "w/", "crud/read", YES_OR_NO),
		new Right("Your workspace", "w/", "crud/write", ANY),
		new Right("Your workspace", "w/", "crud/delete", ANY),
		new Right("Your workspace", "w/memory", "crud/write", YES_OR_NO),
		new Right("Your files and drives", "file://", "crud/read", YES_OR_NO),
		new Right("Your files and drives", "file://", "crud/write", ANY),
		new Right("Your files and drives", "file://", "crud/delete", ANY),
		new Right("Your files and drives", "dlfs/", "crud/read", YES_OR_NO),
		new Right("Your files and drives", "dlfs/", "crud/write", ANY),
		new Right("Your files and drives", "dlfs/", "crud/delete", ANY),
		new Right("Your other agents", "g/", "crud/read", YES_OR_NO),
		new Right("Your other agents", "g/", "agent/request", YES_OR_NO),
		new Right("Your other agents", "g/", "agent/message", YES_OR_NO),
		new Right("Your other agents", "g/", "agent/create", ONLY_ASKING),
		new Right("Your other agents", "g/", "agent/write", ONLY_ASKING),
		new Right("Your other agents", "x/tau/envoy", "tau/envoy/manage", YES_OR_NO),
		new Right("Rooms, schedules and Claude Code", "x/social/room", "crud/read", YES_OR_NO),
		new Right("Rooms, schedules and Claude Code", "x/social/room", "social/room/post", ANY),
		new Right("Rooms, schedules and Claude Code", "x/social/room", "social/room/create", ANY),
		new Right("Rooms, schedules and Claude Code", "x/schedule/", "schedule/manage", YES_OR_NO),
		new Right("Rooms, schedules and Claude Code", "claudecode/", "claudecode/run", ANY),
		new Right("Your keys and accounts", "s/", "crud/read", YES_OR_NO),
		new Right("Your keys and accounts", "s/", "secret/write", ONLY_ASKING),
		new Right("Your keys and accounts", "x/oauth/", "crud/read", YES_OR_NO),
		new Right("Your keys and accounts", "x/token", "crud/read", YES_OR_NO),
		new Right("What it works with", "v/ops/", "invoke", YES_OR_NO),
		new Right("What it works with", "", "skill/load", YES_OR_NO),
		new Right("What it works with", "", "tool/load", YES_OR_NO),
		new Right("What it works with", "n/", "crud/read", YES_OR_NO),
		new Right("What it works with", "n/", "crud/write", YES_OR_NO),
		new Right("What it works with", "j/", "job/read", YES_OR_NO),
		new Right("What it works with", "h/", "hitl/request", YES_OR_NO),
		new Right("What it works with", "h/", "crud/read", YES_OR_NO),
		new Right("What it works with", "", "asset/read", YES_OR_NO),
		new Right("What it works with", "a/", "asset/store", ANY));

	private AgentRights() {
	}

	/**
	 * What an Unrestricted agent's permissions start from when its owner
	 * chooses them: the scoped assistant set for the main assistant, the
	 * private template's for one made from that, else a personal assistant's.
	 */
	public static AVector<ACell> start(boolean standard, boolean isPrivate) {
		return isPrivate ? PrivateAgent.CAPS : standard ? AgentPermissions.ASSISTANT : AgentPermissions.caps(AgentTemplate.GENERAL);
	}

	/** The heading over grants an agent holds that {@link #ALL} has no line for. */
	static final String OTHERS = "Also given to it";

	/**
	 * Every permission to choose for an agent that holds {@code caps}:
	 * {@link #ALL}, then any grant of its own besides, which can be kept or
	 * taken away. Not one bound to an address: those follow a connection or a model.
	 */
	public static List<Right> all(ACell caps) {
		List<Right> out = new ArrayList<>(ALL);
		for (ACell cap : list(caps)) {
			if (bound(cap) || out.stream().anyMatch(r -> is(cap, r))) continue;
			out.add(new Right(OTHERS, text(cap, "with"), text(cap, "can"), List.of(Choice.OFF)));
		}
		return out;
	}

	/** What {@code caps}, a list of grants, have for each permission. */
	public static Map<Right, Choice> of(ACell caps) {
		Map<Right, Choice> out = new LinkedHashMap<>();
		for (Right right : all(caps)) {
			Choice choice = Choice.OFF;
			for (ACell cap : list(caps)) {
				if (!is(cap, right)) continue;
				// Of two grants of the same thing, the one that asks nothing is enough for Covia.
				if (RT.getIn(cap, "nb", "gate") == null) choice = Choice.ALLOWED;
				else if (choice == Choice.OFF) choice = Choice.ASKS;
			}
			out.put(right, choice);
		}
		return out;
	}

	/**
	 * A choice made by a wider grant, whatever the permission's own says:
	 * {@code by}, that grant in words, and the {@code choice} it comes to.
	 */
	public record Decided(String by, Choice choice) {
	}

	/**
	 * What decides {@code right} whatever is chosen for it, or null when
	 * nothing does. A wider grant that asks first decides nothing for one
	 * allowed outright, which is enough for Covia. The shared memory is in the
	 * workspace, and writing to that never asks about it (docs/SKILLS.md).
	 */
	public static Decided decided(ACell caps, Right right) {
		Decided found = null;
		for (ACell cap : list(caps)) {
			if (is(cap, right) || bound(cap) || !covers(cap, right)) continue;
			boolean asks = RT.getIn(cap, "nb", "gate") != null && !"w/memory".equals(right.with());
			if (found == null || !asks) {
				found = new Decided(AgentPermissions.describe(text(cap, "can"), text(cap, "with")), asks ? Choice.ASKS : Choice.ALLOWED);
			}
		}
		return (found != null && found.choice() == Choice.ASKS && of(caps).get(right) == Choice.ALLOWED) ? null : found;
	}

	/**
	 * The choices for {@code right} on an agent whose choice now is
	 * {@code now}, which is always among them. One kept on this computer
	 * ({@link PrivateAgent}) can only be given less. Null for what its kind never
	 * has: making agents is the main assistant's, since those think on its
	 * grants for its model ({@link ModelUse}), which no other agent holds.
	 */
	public static List<Choice> offered(Right right, Choice now, boolean isPrivate, boolean standard) {
		if (!standard && now == Choice.OFF && right.can().equals("agent/create")) return null;
		if (!isPrivate) {
			return right.choices().contains(now) ? right.choices()
				: List.of(Choice.values()).stream().filter(c -> c == now || right.choices().contains(c)).toList();
		}
		Choice most = of(PrivateAgent.CAPS).getOrDefault(right, Choice.OFF);
		return (most == Choice.OFF && now == Choice.OFF) ? null
			: List.of(Choice.values()).stream().filter(c -> c == now || c == most || c == Choice.OFF).toList();
	}

	/** {@code caps} with each of {@code choices} that differs from what they have. The rest, and their order, stay. */
	public static AVector<ACell> choose(ACell caps, Map<Right, Choice> choices) {
		Map<Right, Choice> now = of(caps);
		List<ACell> out = new ArrayList<>(list(caps));
		choices.forEach((right, choice) -> {
			if (choice == now.get(right)) return;
			int at = -1;
			for (int i = out.size() - 1; i >= 0; i--) if (is(out.get(i), right)) out.remove(at = i);
			if (choice != Choice.OFF) out.add((at < 0) ? out.size() : at, right.cap(choice));
		});
		return Vectors.create(out);
	}

	/** Whether {@code cap} is {@code right}'s own grant, asked about or not. */
	private static boolean is(ACell cap, Right right) {
		return !bound(cap) && right.with().equals(text(cap, "with")) && right.can().equals(text(cap, "can"));
	}

	/** Whether {@code cap} holds only on some condition besides being asked about, such as at one address. */
	private static boolean bound(ACell cap) {
		AMap<AString, ACell> on = RT.ensureMap(RT.getIn(cap, "nb"));
		if (on == null) return false;
		for (AString key : on.getKeys()) if (!"gate".equals(key.toString())) return true;
		return false;
	}

	private static boolean covers(ACell cap, Right right) {
		return Capability.covers(text(cap, "with"), text(cap, "can"), right.with(), right.can());
	}

	private static String text(ACell cap, String key) {
		ACell value = RT.getIn(cap, key);
		return (value == null) ? "" : value.toString();
	}

	private static List<ACell> list(ACell caps) {
		List<ACell> out = new ArrayList<>();
		AVector<ACell> list = RT.ensureVector(caps);
		if (list != null) for (long i = 0; i < list.count(); i++) out.add(list.get(i));
		return out;
	}
}
