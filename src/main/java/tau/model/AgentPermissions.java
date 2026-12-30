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

	/** The grants for its own model ({@link ModelUse}) in words. */
	static final String MODEL_WORDS = "Let agents it makes use the model you chose for it, without seeing the key";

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
	 * Making and changing envoys through Tau's own operations, which ask as the
	 * owner's setting for it says (docs/PERMISSIONS.md), so the grant itself
	 * carries no gate.
	 */
	private static final AMap<AString, ACell> ENVOYS = cap("x/tau/envoy", "tau/envoy/manage");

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
	 *   <li>envoys for remote agents: making and changing them, as the owner's
	 *       setting for it says; no other access token is its to make or
	 *       revoke, which Odin and Thor do when asked;</li>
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
		cap("x/token", "crud/read"),
		ENVOYS,
		cap("a/", "asset/store"),
		cap("g/", "crud/read"), gated("g/", "agent/create"), cap("g/", "agent/request"), cap("g/", "agent/message"),
		gated("g/", "agent/write"),
		cap("h/", "crud/read"),
		cap("x/schedule/", "schedule/manage"),
		cap("x/social/room", "crud/read"), cap("x/social/room", "social/room/post"), cap("x/social/room", "social/room/create"),
		cap("claudecode/", "claudecode/run")));

	/**
	 * The rights over access tokens {@link #ASSISTANT} held until creating one
	 * became the owner's alone by default, in Settings.
	 */
	private static final AVector<ACell> FORMER_TOKEN_RIGHTS = Vectors.of(
		gated("x/token", "mcp/token"), gated("x/token", "admin/token"));

	/**
	 * {@code caps} without {@link #FORMER_TOKEN_RIGHTS} where that set had
	 * them, straight after reading the tokens. One anywhere else is a grant the
	 * owner gave since, and stays. Unrestricted stays as it is.
	 */
	public static ACell withoutFormerTokenRights(ACell caps) {
		AVector<ACell> list = RT.ensureVector(caps);
		if (list == null) return caps;
		ACell reads = cap("x/token", "crud/read");
		AVector<ACell> kept = Vectors.empty();
		boolean inSet = false;
		for (ACell c : list) {
			inSet = c.equals(reads) || (inSet && FORMER_TOKEN_RIGHTS.contains(c));
			if (!inSet || c.equals(reads)) kept = kept.conj(c);
		}
		return kept;
	}

	/**
	 * {@code caps} with the grant to make envoys, for an assistant on the
	 * standard set from before that had it. Any other caps, one the owner has
	 * shaped among them, stay as they are.
	 */
	public static ACell withEnvoys(ACell caps) {
		AVector<ACell> list = RT.ensureVector(caps);
		if (list == null || list.contains(ENVOYS)) return caps;
		for (ACell c : ASSISTANT) if (!c.equals(ENVOYS) && !list.contains(c)) return caps;
		return list.conj(ENVOYS);
	}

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
			if (RT.getIn(c, "nb", "url") != null && !ASSISTANT.contains(c) && !ModelUse.grants(c)) bound.add(c);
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
		"Create, renew or revoke an access token: Odin makes one and Thor revokes one when asked, as you allow in Settings, "
			+ "under Access; no agent is shown a token's key",
		"Follow or read notifications: it can leave you one and take back its own",
		"Read the venue's settings",
		"Run the venue: people, adapters, restarts, and relaunches (Odin does these when asked)");

	/** What the assistant's set lets happen without asking, in plain words for its page. */
	public static final List<String> DOES_NOT_ASK = List.of(
		"Making something new: a file, a note, a key, a drive",
		"Its own notes and the shared memory",
		"Cancelling or running one of your schedules",
		"Reading public web pages and searching, through Tau with no keys, until a chat has used your private data; "
			+ "then it asks before a site that chat has not used, or a long or encoded address",
		"Claude Code's own edits inside the project it works in");

	/** The caps for {@code template}, or Unrestricted when the owner chose it (never for the private agent). */
	public static ACell caps(AgentTemplate template, boolean unrestricted) {
		return (unrestricted && template != AgentTemplate.PRIVATE) ? Config.UNRESTRICTED : caps(template);
	}

	/**
	 * One grant as a view shows it: {@code words}, what it lets the agent do,
	 * and {@code asksFirst}, when the agent asks the owner first, or null
	 * where it may do it outright. Read from the grant itself, so a view
	 * never has to take the sentence apart again.
	 */
	public record Grant(String words, String asksFirst) {

		/** The grant in one sentence: its words, with when it asks first in brackets. */
		public String sentence() {
			return (asksFirst == null) ? words : words + " (" + asksFirst + ")";
		}
	}

	/**
	 * {@code caps} in plain words for the caps view: each grant, saying when it
	 * asks the owner first; Unrestricted when there are no caps to list.
	 */
	public static List<String> words(ACell caps) {
		return grants(caps).stream().map(Grant::sentence).toList();
	}

	/** {@code caps} as the grants a view lists, in their order; Unrestricted alone when there are no caps to list. */
	public static List<Grant> grants(ACell caps) {
		if (caps == null || Config.UNRESTRICTED.equals(caps) || "unrestricted".equals(String.valueOf(caps))) {
			return List.of(new Grant(UNRESTRICTED_WORDS, null));
		}
		AVector<ACell> list = RT.ensureVector(caps);
		if (list == null) return List.of(new Grant(String.valueOf(caps), null));
		List<Grant> out = new ArrayList<>();
		Grant model = new Grant(MODEL_WORDS, null);
		for (long i = 0; i < list.count(); i++) {
			ACell c = list.get(i);
			String can = String.valueOf(RT.getIn(c, "can"));
			String with = String.valueOf(RT.getIn(c, "with"));
			boolean asks = RT.getIn(c, "nb", "gate") != null;
			ACell url = RT.getIn(c, "nb", "url");
			if (ModelUse.grants(c)) {
				// Two grants, one thing to know: the key (none for a model on this computer) and the way there.
				if (!out.contains(model)) out.add(model);
				continue;
			}
			if (url != null) {
				out.add(new Grant(bound(can, with, url.toString()), null));
				continue;
			}
			out.add(new Grant(describe(can, with), asks ? asksWhen(can) : null));
		}
		return out;
	}

	/** Whether {@code words} read as the assistant's set, with or without the grants for its model. */
	public static boolean assistantWords(List<String> words) {
		List<String> rest = new ArrayList<>(words);
		rest.remove(MODEL_WORDS);
		return rest.equals(words(ASSISTANT));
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
			case "mcp/token", "admin/token", "social/room/post", "social/room/create", "claudecode/run", "asset/store" -> "asks you first";
			default -> "asks you first before overwriting or deleting";
		};
	}

	static String describe(String can, String with) {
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
			case "x/social/room" -> "rooms";
			case "claudecode/" -> "your Claude Code projects";
			case "outbound" -> "the internet";
			default -> with;
		};
		return switch (can) {
			case "invoke" -> "v/ops/".equals(with) ? "Run operations" : PrivateAgent.runWords(with);
			case "crud/read" -> switch (with) {
				// None of these reads gives a value away: no agent sees a key.
				case "s/" -> "See which keys you have stored, never their values";
				case "x/token" -> "See which access tokens you have, never their keys";
				default -> "Read " + where;
			};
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
			case "secret/write" -> "s/".equals(with) ? "Store keys for you" : "Store " + where;
			case "asset/store" -> "Store assets";
			case "mcp/token", "admin/token" -> "Manage " + where;
			case "tau/token" -> "Create, renew and revoke access tokens, as your setting for each allows";
			case "tau/token/create" -> "Create and renew access tokens, as your setting for it allows";
			case "tau/token/revoke" -> "Revoke access tokens, as your setting for it allows";
			case "tau/envoy", "tau/envoy/manage" -> "Make and change envoys, as your setting for it allows";
			case "tau/approval", "tau/approval/answer" -> "Answer your approval requests for you, as your setting for it allows";
			case "tau/permission", "tau/permission/manage" -> "Change who may do privileged things, as your setting for it allows";
			case "schedule/manage" -> "Run and cancel " + where;
			case "social/room/post" -> "Post in " + where;
			case "social/room/create" -> "Create " + where;
			case "claudecode/run" -> "Run Claude Code in " + where;
			case "outbound/http/get" -> "Fetch from " + where;
			case "outbound/http/post" -> "Send to " + where;
			default -> can + " on " + where;
		};
	}

	static AMap<AString, ACell> cap(String with, String can) {
		return Maps.of("with", with, "can", can);
	}

	static AMap<AString, ACell> gated(String with, String can) {
		return Maps.of(Strings.create("with"), Strings.create(with), Strings.create("can"), Strings.create(can),
			Strings.create("nb"), Maps.of("gate", GATE));
	}
}
