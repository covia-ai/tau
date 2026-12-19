package tau.model;

import java.util.ArrayList;
import java.util.List;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import covia.venue.Config;

/**
 * What an agent Tau makes may do, by template (docs/IDENTITY.md, "What an
 * agent may do"): Covia caps over the owner's namespace, never Unrestricted
 * unless the owner chooses it. Every agent may call operations (each still
 * checks what it touches), read the workspace, the file roots and its jobs,
 * keep its own notes and the shared memory, and ask the owner through the
 * Inbox. Templates add what their work needs. A write or delete through a
 * template's caps is {@linkplain #GATE gated}: a new file goes ahead, while an
 * overwrite or a delete waits for the owner's approval.
 *
 * <p>Reaching the internet takes an {@code outbound} grant as well as the
 * right to run the http operations. The templates hold none; the owner's
 * assistant gets one per connected platform, bound to that platform's
 * address, and one per connected account Tau completes, bound to its
 * provider's ({@link tau.connections.Grants}). The venue's address policy
 * keeps every agent off this computer and the local network regardless.</p>
 *
 * <p>Public web pages and searches need no outbound grant: they go through
 * Tau's own operations, {@code v/ops/tau/fetch} and {@code v/ops/tau/search}
 * ({@link tau.WebGateway}), which Tau runs with no keys and which ask the
 * owner first once a chat has used their private data. Running operations
 * covers them for every template; the private agent's narrower set does
 * not, and the gateway refuses it and the gods besides.</p>
 */
public final class AgentPermissions {

	/** The gate that decides each write and delete: an approval for an overwrite or a delete. */
	public static final String GATE = "v/ops/tau/confirm-change";

	/** How the caps view says an agent may do everything its owner can. */
	public static final String UNRESTRICTED_WORDS = "Everything you can do (Unrestricted)";

	private AgentPermissions() {
	}

	/** What every agent Tau makes may do. */
	static final AVector<ACell> BASE = Vectors.of(
		cap("v/ops/", "invoke"),
		cap("w/", "crud/read"),
		cap("file://", "crud/read"),
		cap("j/", "job/read"),
		cap("n/", "crud/read"),
		cap("n/", "crud/write"),
		cap("w/memory", "crud/write"),
		cap("h/", "hitl/request"),
		cap("", "skill/load"),
		cap("", "tool/load"),
		cap("", "asset/read"));

	/** The caps an agent made from {@code template} starts with. */
	public static AVector<ACell> caps(AgentTemplate template) {
		return switch (template) {
			case GENERAL -> BASE.concat(Vectors.of(
				gated("w/", "crud/write"), gated("w/", "crud/delete"),
				gated("file://", "crud/write"), gated("file://", "crud/delete"),
				cap("g/", "agent/request")));
			case RESEARCH -> BASE.concat(Vectors.of(
				gated("w/", "crud/write")));
			case SOFTWARE -> BASE.concat(Vectors.of(
				gated("file://", "crud/write"), gated("file://", "crud/delete"),
				gated("w/", "crud/write")));
			case WRITING -> BASE.concat(Vectors.of(
				gated("w/", "crud/write"), gated("w/", "crud/delete")));
			case BLANK -> BASE;
			case PRIVATE -> PrivateAgent.CAPS;
		};
	}

	/**
	 * The main assistant's set, for a new install (docs/IDENTITY.md, "What an
	 * agent may do"): broad, so every shipped skill and tool still works, but
	 * scoped to the owner's namespace, and its writes and deletes are gated
	 * the same way a template's are. Derived from what the standard agent's
	 * skills, tools, and loads call (AssistantScopeTest runs each):
	 * <ul>
	 *   <li>the base: operations, reads, its jobs, its notes, the shared
	 *       memory, the Inbox, and skill and tool loads;</li>
	 *   <li>workspace, file roots and drives (the vault among them): gated
	 *       writes and deletes;</li>
	 *   <li>no internet of its own: each platform the owner connects adds
	 *       outbound to that platform's address and the use of its key there,
	 *       and each connected account Tau completes the use of its
	 *       token at its provider's addresses, and nowhere else ({@link tau.connections.Grants});
	 *       public pages and searches through Tau's web reading ({@link tau.WebGateway}),
	 *       never a general outbound grant;</li>
	 *   <li>the owner's secrets: storing a key the owner gives it;</li>
	 *   <li>the owner's other agents: creating, asking and messaging them,
	 *       and keeping its own sessions;</li>
	 *   <li>rooms: reading, posting and creating;</li>
	 *   <li>Claude Code, in the owner's projects.</li>
	 * </ul>
	 * The gods are asked through Tau's bridges, which carry their own grant,
	 * and a relaunch is Odin's to run, so neither needs more here.
	 */
	public static final AVector<ACell> ASSISTANT = BASE.concat(Vectors.of(
		gated("w/", "crud/write"), gated("w/", "crud/delete"),
		gated("file://", "crud/write"), gated("file://", "crud/delete"),
		cap("dlfs/", "crud/read"), gated("dlfs/", "crud/write"), gated("dlfs/", "crud/delete"),
		// No blanket use of stored keys or connected accounts: each connection adds its
		// own, bound to its address (tau.connections.Grants). The Moltbook key comes with
		// the set, bound to Moltbook, where Tau's own adapter sends it.
		tau.connections.Grants.moltbookUse(),
		cap("s/", "crud/read"), gated("s/", "secret/write"),
		cap("x/oauth/", "crud/read"),
		cap("x/token", "crud/read"), gated("x/token", "mcp/token"), gated("x/token", "admin/token"),
		cap("a/", "asset/store"),
		cap("g/", "crud/read"), gated("g/", "agent/create"), cap("g/", "agent/request"), cap("g/", "agent/message"),
		gated("g/", "agent/write"),
		cap("h/", "crud/read"),
		cap("x/schedule/", "schedule/manage"),
		cap("x/room/", "crud/read"), cap("x/room/", "room/post"), cap("x/room/", "room/create"),
		cap("claudecode/", "claudecode/run")));

	/**
	 * The scoped assistant set with every connection grant {@code current}
	 * holds (a cap bound with {@code nb.url}), so a switch to the scoped set
	 * keeps the owner's connections. {@code current} may be null or Unrestricted.
	 */
	public static AVector<ACell> withConnections(ACell current) {
		AVector<ACell> held = RT.ensureVector(current);
		if (held == null) return ASSISTANT;
		List<ACell> bound = new ArrayList<>();
		for (ACell c : held) {
			if (RT.getIn(c, "nb", "url") != null && !ASSISTANT.contains(c)) bound.add(c);
		}
		return ASSISTANT.concat(Vectors.create(bound));
	}

	/**
	 * What the assistant's set does not cover, in plain words for its page:
	 * each needs a grant the owner adds, or is the gods' to do. Found by
	 * running every tool of the shipped skills under the set
	 * (AssistantScopeTest).
	 */
	public static final List<String> NEEDS_MORE = List.of(
		"Copy an agent with everything it has",
		"Delete a stored key",
		"Use a stored key or connected account it was not given: a connected platform's key comes with its connection "
			+ "and works only at that platform, as a connected account's does at its provider; Moltbook's key works only at Moltbook",
		"Sign with a stored seed or set up a Discord or Telegram bot (Njord signs; bots are yours to set up)",
		"See a stored key's value (no agent ever can)",
		"Add or remove tool servers",
		"Reach the internet directly: public pages and searches go through Tau, and a connected platform's address comes with its connection",
		"Disconnect a connected account",
		"Hand out access to others",
		"Read the venue's settings",
		"Run the venue: people, adapters, restarts, and relaunches (Odin does these when asked)");

	/** What the assistant's set lets happen without asking, in plain words for its page. */
	public static final List<String> DOES_NOT_ASK = List.of(
		"Making something new: a file, a note, a key, a drive",
		"Its own notes and the shared memory",
		"Cancelling or running one of your schedules",
		"Reading public web pages and searching, through Tau with no keys, until a chat has used your private data; "
			+ "then it asks before a site that chat has not used, a long or encoded address, or a search",
		"Claude Code's own edits inside the project it works in");

	/** The caps for {@code template}, or Unrestricted when the owner chose it (never for the private agent). */
	public static ACell caps(AgentTemplate template, boolean unrestricted) {
		return (unrestricted && template != AgentTemplate.PRIVATE) ? Config.UNRESTRICTED : caps(template);
	}

	/**
	 * {@code caps} in plain words for the caps view: each grant, saying when it
	 * asks the owner first; Unrestricted when there are no caps to list.
	 */
	public static List<String> words(ACell caps) {
		if (caps == null || Config.UNRESTRICTED.equals(caps) || "unrestricted".equals(String.valueOf(caps))) {
			return List.of(UNRESTRICTED_WORDS);
		}
		AVector<ACell> list = RT.ensureVector(caps);
		if (list == null) return List.of(String.valueOf(caps));
		List<String> out = new ArrayList<>();
		for (long i = 0; i < list.count(); i++) {
			ACell c = list.get(i);
			String can = String.valueOf(RT.getIn(c, "can"));
			String with = String.valueOf(RT.getIn(c, "with"));
			boolean asks = RT.getIn(c, "nb", "gate") != null;
			ACell url = RT.getIn(c, "nb", "url");
			if (always(c, list)) {
				String what = alwaysWords(c);
				out.add(Character.toUpperCase(what.charAt(0)) + what.substring(1) + " without asking you");
				continue;
			}
			if (url != null) {
				out.add(bound(can, with, url.toString()));
				continue;
			}
			out.add(describe(can, with) + (asks ? " (" + asksWhen(can) + ")" : ""));
		}
		return out;
	}

	/** The two abilities an owner may say need not ask, over a place an agent holds them for under the gate. */
	public static final String WRITE = "crud/write", DELETE = "crud/delete";

	/** The drive Covia keeps the vault in, unless the venue is configured with another. */
	public static final String VAULT_DRIVE = "vault";

	/**
	 * The rights in {@code caps} the owner gave with <em>Always allow</em>: to
	 * write or delete in one place without asking, beside the gated right that
	 * still asks everywhere else. Covia takes a right with no condition first,
	 * so the gate is not run where one of these covers.
	 */
	public static List<ACell> always(ACell caps) {
		AVector<ACell> list = RT.ensureVector(caps);
		List<ACell> out = new ArrayList<>();
		if (list == null) return out;
		for (ACell c : list) if (always(c, list)) out.add(c);
		return out;
	}

	/** Whether {@code grant} lets its holder do, without asking, part of what a gated right in {@code caps} covers. */
	static boolean always(ACell grant, AVector<ACell> caps) {
		if (RT.getIn(grant, "nb") != null || BASE.contains(grant)) return false;
		String can = String.valueOf(RT.getIn(grant, "can"));
		return (WRITE.equals(can) || DELETE.equals(can)) && asks(caps, String.valueOf(RT.getIn(grant, "with")), can);
	}

	/** Whether {@code caps} hold {@code can} on {@code with} under the gate. */
	public static boolean asks(ACell caps, String with, String can) {
		AVector<ACell> list = RT.ensureVector(caps);
		if (list == null) return false;
		for (ACell c : list) {
			if (!GATE.equals(String.valueOf(RT.getIn(c, "nb", "gate")))) continue;
			if (covia.lattice.Cap.of(RT.ensureMap(c)).covers(Strings.create(with), Strings.create(can))) return true;
		}
		return false;
	}

	/**
	 * {@code caps} with {@code grant}, a right to write or delete somewhere, added for good. Nothing
	 * changes unless the gated right it comes from is still held, so a yes
	 * never gives back what the owner has since taken away.
	 */
	public static ACell allowAlways(ACell caps, ACell grant) {
		AVector<ACell> list = RT.ensureVector(caps);
		return (list == null || list.contains(grant) || !always(grant, list)) ? caps : list.conj(grant);
	}

	/** {@code caps} without {@code grant}, one of {@link #always(ACell)}, so its gated right asks there again. */
	public static ACell askFirst(ACell caps, ACell grant) {
		AVector<ACell> list = RT.ensureVector(caps);
		if (list == null || !always(caps).contains(grant)) return caps;
		List<ACell> kept = new ArrayList<>();
		for (ACell c : list) if (!c.equals(grant)) kept.add(c);
		return Vectors.create(kept);
	}

	/** {@code caps} without any {@link #always(ACell) always allowed} right: what the agent holds before them. */
	public static ACell withoutAlways(ACell caps) {
		ACell out = caps;
		for (ACell grant : always(caps)) out = askFirst(out, grant);
		return out;
	}

	/** What an {@link #always(ACell) always allowed} right covers, in plain words: "replace anything in the vault". */
	public static String alwaysWords(ACell grant) {
		String verb = DELETE.equals(String.valueOf(RT.getIn(grant, "can"))) ? "delete " : "replace ";
		String with = String.valueOf(RT.getIn(grant, "with"));
		String scheme = with.startsWith("file://") ? "file://" : with.startsWith("dlfs/") ? "dlfs/" : "";
		String path = with.substring(scheme.length());
		int slash = path.indexOf('/');
		String holder = (slash < 0) ? path : path.substring(0, slash);
		String item = (slash < 0) ? "" : path.substring(slash + 1);
		String where = switch (scheme) {
			case "file://" -> "your file folder " + holder;
			case "dlfs/" -> VAULT_DRIVE.equals(holder) ? "the vault" : "your drive " + holder;
			default -> "w".equals(holder) ? "your workspace" : holder;
		};
		return item.isEmpty() ? verb + "anything in " + where : verb + item + " in " + where + ", and anything inside it";
	}


	/** Whether {@code caps} let an agent do everything its owner can. */
	public static boolean unrestricted(ACell caps) {
		return words(caps).equals(List.of(UNRESTRICTED_WORDS));
	}

	/** A grant bound to one address, as a connection gives: what it covers, and only there. */
	private static String bound(String can, String with, String url) {
		String host = url.replaceFirst("^https?://", "").replaceFirst("/.*$", "");
		if ("outbound".equals(with)) return "Reach " + host + " (a connection), nowhere else";
		if ("secret/use".equals(can)) {
			String name = with.startsWith("s/") ? with.substring(2) : with;
			return "Use the key " + name + " without seeing it, only with " + host;
		}
		if ("oauth/use".equals(can) && with.startsWith("x/oauth/")) {
			return "Use your connected " + with.substring("x/oauth/".length()) + " account without seeing its token, only with " + host;
		}
		return describe(can, with) + ", only with " + host;
	}

	private static String asksWhen(String can) {
		return switch (can) {
			case "agent/create" -> "asks you first when it gives one permissions";
			case "agent/write" -> "asks you first before changing what one may do, or deleting";
			case "secret/write" -> "asks you first before replacing one, or storing one that connects a platform";
			case "mcp/token", "admin/token" -> "asks you first";
			default -> "asks you first before overwriting or deleting";
		};
	}

	private static String describe(String can, String with) {
		String where = switch (with) {
			case "" -> "anything";
			case "w/" -> "your workspace";
			case "w/memory" -> "the shared memory";
			case "n/" -> "its own notes";
			case "j/" -> "its jobs";
			case "h/" -> "your Inbox";
			case "g/" -> "your other agents";
			case "v/ops/" -> "operations";
			case "file://" -> "your file folders";
			case "dlfs/" -> "your drives";
			case "s/" -> "your stored keys";
			case "oauth/", "x/oauth/" -> "your connected accounts";
			case "x/token" -> "your access tokens";
			case "a/" -> "assets";
			case "x/schedule/" -> "your schedules";
			case "x/room/" -> "rooms";
			case "claudecode/" -> "your Claude Code projects";
			case "outbound" -> "the internet";
			default -> with;
		};
		return switch (can) {
			case "invoke" -> "v/ops/".equals(with) ? "Run operations" : PrivateAgent.runWords(with);
			case "crud/read" -> "Read " + where;
			case "crud/write" -> "Write to " + where;
			case "crud/delete" -> "Delete from " + where;
			case "job/read" -> "Follow " + where;
			case "hitl/request" -> "Ask you through " + where;
			case "skill/load" -> "Load skills";
			case "tool/load" -> "Load tools";
			case "asset/read" -> "Read assets";
			case "agent/request" -> "Hand work to " + where;
			case "agent/message" -> "Message " + where;
			case "agent/create" -> "Make new agents";
			case "agent/write" -> "Change " + where + " and their conversations";
			case "secret/use" -> "Use " + where + " without seeing them";
			case "oauth/use" -> "Use " + where;
			case "secret/write" -> "Store " + where;
			case "asset/store" -> "Store assets";
			case "mcp/token", "admin/token" -> "Manage " + where;
			case "schedule/manage" -> "Run and cancel " + where;
			case "room/post" -> "Post in " + where;
			case "room/create" -> "Create " + where;
			case "claudecode/run" -> "Run Claude Code in " + where;
			case "outbound/http/get" -> "Fetch from " + where;
			case "outbound/http/post" -> "Send to " + where;
			default -> can + " on " + where;
		};
	}

	/** The right to do {@code can} on {@code with}, with no condition. */
	public static AMap<AString, ACell> cap(String with, String can) {
		return Maps.of("with", with, "can", can);
	}

	static AMap<AString, ACell> gated(String with, String can) {
		return Maps.of(Strings.create("with"), Strings.create(with), Strings.create("can"), Strings.create(can),
			Strings.create("nb"), Maps.of("gate", GATE));
	}
}
