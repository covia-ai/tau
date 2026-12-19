package tau;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.exception.AuthException;
import covia.grid.Job;
import covia.grid.hitl.Hitl;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.model.AgentPermissions;

/**
 * The gate on an agent's writes and deletes ({@code v/ops/tau/confirm-change},
 * docs/SKILLS.md, "Deletes and overwrites wait for you"): enforced by Covia on
 * every call through a gated grant, so no prompt can talk past it. A write
 * that makes something new goes ahead. An overwrite or a delete raises an
 * approval in the owner's Inbox and waits a short while; approved, the call
 * goes ahead; declined, it is refused; unanswered, it is refused with "waiting
 * for your approval", and the same call goes ahead once the owner approves.
 * Nothing changes until then. Scheduled runs, with nobody at the window, wait
 * in the Inbox the same way.
 *
 * <p>Where a change is in a place that can be named, the card also offers
 * <em>Always allow</em>. That gives the agent the same right there with no
 * gate, beside the gated one it holds, so Covia lets such a change through
 * without asking this gate at all ({@link AgentPermissions#always(ACell)}).</p>
 */
final class ChangeGate {

	private static final Logger log = LoggerFactory.getLogger(ChangeGate.class);

	/** How long a call waits for an answer before it is refused as waiting; Covia allows a gate 30 seconds. */
	static volatile long waitMillis = 20_000;
	/**
	 * Owners whose calls wait this long instead, by owner DID: a test that
	 * lets its requests go unanswered gives up at once for owners of its own,
	 * leaving {@link #waitMillis} as it is for every other owner on the venue.
	 */
	static final Map<String, Long> ownerWaitMillis = new ConcurrentHashMap<>();

	static final String OP_HITL_REQUEST = "v/ops/hitl/request";

	/** What a call would do to what is there. */
	enum Change {
		NEW, OVERWRITE, DELETE,
		/** Giving an agent permissions (an agent made or updated with caps): it always asks. */
		PERMISSIONS,
		/**
		 * A new key stored under a platform's name, which Tau binds to the
		 * assistant at the next launch, so it gives the agent that platform:
		 * it always asks.
		 */
		CONNECT
	}

	/** How long an approval holds once given: long enough for the one call's checks, never days. */
	static volatile long approvedMillis = 60_000;
	/** How long an unanswered request stands before a new call asks afresh. */
	static final long ASK_EXPIRES = 24L * 3600 * 1000;

	private final Engine engine;
	/** The approval asked for each pending change (the agent, the operation, and its target), and when. */
	private final Map<String, Pending> asked = new ConcurrentHashMap<>();
	/** Changes the owner approved, until when the approval holds. */
	private final Map<String, Long> approved = new ConcurrentHashMap<>();
	/** Changes the owner declined, until when the answer stands for the same call's other checks. */
	private final Map<String, Long> declined = new ConcurrentHashMap<>();

	/** An approval asked, when, and until when a check last waited on it. */
	private static final class Pending {
		final Job job;
		final long since;
		/** Done once the answer has been acted on: an Always allow is in the agent's rights by then. */
		final CompletableFuture<Void> settled;
		volatile long waitedUntil;
		/** Who takes the answer: a check still waiting on it, or, once one gave up, the chat ({@link #answered}). */
		final java.util.concurrent.atomic.AtomicInteger turn = new java.util.concurrent.atomic.AtomicInteger(WAITING_TURN);

		Pending(Job job, long since, CompletableFuture<Void> settled) {
			this.job = job;
			this.since = since;
			this.settled = settled;
		}

		Job job() {
			return job;
		}

		long since() {
			return since;
		}
	}

	private static final int WAITING_TURN = 0, TAKEN = 1, GAVE_UP = 2;

	/** The refusal while the owner has not answered: Tau carries the chat on with the answer. */
	/** How every wait for the owner's approval begins, so the chat can show the step as waiting. */
	public static final String WAITING_PREFIX = WebGateway.APPROVAL_PREFIX;
	public static final String WAITING = WAITING_PREFIX + " to %s. Nothing was changed. "
		+ WebGateway.CARRIED_ON;

	/** The line Tau adds to the chat when the owner approves in the Inbox; {@code %s}: what was asked, "delete notes.md". */
	static final String RESUME_APPROVED = "You approved this in the Inbox: %s. If it's still needed, make the same call again.";
	/** As {@link #RESUME_APPROVED}, when the owner declines. */
	static final String RESUME_DECLINED = "You declined this in the Inbox: %s. Don't try it again.";

	/** A check within this long of the last wait on the same request refuses at once rather than waiting again. */
	static final long REWAIT_MILLIS = 5_000;

	ChangeGate(Engine engine) {
		this.engine = engine;
	}

	/** Rules on one invocation, {@code {operation, input, caller}} as Covia hands a gate. */
	CompletableFuture<ACell> check(ACell gateInput) {
		return check(gateInput, null);
	}

	/** As above; {@code ctx}: the gate's call, which tells the chat to carry on when the owner answers late (null: none). */
	CompletableFuture<ACell> check(ACell gateInput, RequestContext ctx) {
		return CompletableFuture.supplyAsync(() -> decide(gateInput, ctx), r -> Thread.ofVirtual().start(r));
	}

	private ACell decide(ACell gateInput, RequestContext ctx) {
		String op = str(RT.getIn(gateInput, Fields.OPERATION));
		ACell input = RT.getIn(gateInput, Fields.INPUT);
		String caller = str(RT.getIn(gateInput, Fields.CALLER));
		if (caller == null) throw new AuthException("The change gate needs its caller");
		// Covia runs the gate as the principal it names; a call made by hand may speak only for itself.
		if (ctx != null && !caller.equals(str(ctx.getAuthorityDID()))) {
			throw new AuthException("The change gate answers only for the caller itself");
		}
		String owner = owner(caller);
		String target = target(op, input);
		// No operation named (a call by its metadata): what it does can't be told, so ask.
		Change change = (op == null) ? Change.OVERWRITE : change(op, input, owner);
		if (change == Change.NEW) return Maps.of("allowed", CVMBool.TRUE);
		ACell caps = (change == Change.PERMISSIONS) ? RT.getIn(input, "config", "caps") : null;
		if (change == Change.PERMISSIONS) {
			String why = unaskable(caps);
			if (why != null) throw new AuthException("Refused: " + why + ". Nothing was changed.");
		}
		// An approval of permissions is for exactly those caps, never others given under the same name.
		String key = caller + "|" + op + "|" + target
			+ (caps == null ? "" : "|" + caps.getHash().toHexString());
		long now = System.currentTimeMillis();
		Long until = approved.get(key);
		if (until != null && until > now) return Maps.of("allowed", CVMBool.TRUE, "approved", CVMBool.TRUE);
		approved.remove(key);
		String what = switch (change) {
			case DELETE -> "delete " + target;
			case PERMISSIONS -> "give " + target + " permissions";
			case CONNECT -> "store " + target;
			default -> "change " + target;
		};
		Long no = declined.get(key);
		if (no != null && no > now) throw new AuthException("The owner declined to " + what + ". Nothing was changed.");
		declined.remove(key);
		boolean[] raised = { false };
		Pending pending = asked.compute(key, (k, p) -> {
			if (p != null && now - p.since() <= ASK_EXPIRES) return p;
			raised[0] = true;
			// One right, shown on the card and given by its answer: never worked out again from a later call.
			ACell always = always(caller, owner, change, op, input);
			Job job = ask(caller, owner, change, op == null ? "an operation" : op, target, caps, always);
			return new Pending(job, now, settled(job, key, caller, owner, always));
		});
		if (raised[0] && ctx != null) {
			WebGateway web = engine.findAdapter(WebGateway.class);
			WebGateway.Caller chat = (web == null) ? null : web.attendedChat(ctx);
			if (chat != null) pending.job().future().whenComplete((out, e) -> answered(web, chat, pending, what));
		}
		pending.turn.compareAndSet(GAVE_UP, WAITING_TURN);
		// A call checks more than once: only the first check waits; the next refuses at once if still unanswered.
		boolean waitedJustNow = System.currentTimeMillis() - pending.waitedUntil < REWAIT_MILLIS;
		Boolean answer = answer(pending.job(), waitedJustNow ? 0 : ownerWaitMillis.getOrDefault(owner, waitMillis));
		pending.waitedUntil = System.currentTimeMillis();
		if (answer == null && !pending.turn.compareAndSet(WAITING_TURN, GAVE_UP)) {
			answer = answer(pending.job(), PUBLISH_MILLIS); // answered just as this gave up: it goes on with it
		}
		if (answer == null) {
			throw new AuthException(WAITING.formatted(what));
		}
		asked.remove(key);
		if (!answer) {
			// The same call checks again: it hears the same no, and no new card is raised for it.
			declined.put(key, System.currentTimeMillis() + approvedMillis);
			throw new AuthException("The owner declined to " + what + ". Nothing was changed.");
		}
		pending.settled.completeOnTimeout(null, SETTLE_MILLIS, TimeUnit.MILLISECONDS).join();
		// One approval covers this call's checks (an adapter may check twice), for a short while only.
		approved.put(key, System.currentTimeMillis() + approvedMillis);
		return Maps.of("allowed", CVMBool.TRUE, "approved", CVMBool.TRUE);
	}

	/** The longest an approved call waits for an Always allow to be written: within Covia's limit on a gate. */
	private static final long SETTLE_MILLIS = 5_000;

	/**
	 * Gives the agent {@code always} when {@code job}'s card is answered with
	 * Always allow, whoever is waiting on it and however late. Its card is then
	 * done with: the right stands in for the answer, and taking the right back
	 * leaves nothing approved. Completes once the answer has been acted on,
	 * whatever it was.
	 */
	private CompletableFuture<Void> settled(Job job, String key, String caller, String owner, ACell always) {
		if (always == null) return CompletableFuture.completedFuture(null);
		return job.future().handleAsync((out, e) -> {
			if (e != null || !approves(out) || !CVMBool.TRUE.equals(RT.getIn(out, "answers", OwnAsks.ALWAYS))) return null;
			boolean done = AgentCaps.change(engine, owner, agentId(caller), caps -> AgentPermissions.allowAlways(caps, always));
			if (done) asked.computeIfPresent(key, (k, p) -> (p.job == job) ? null : p);
			log.info("{} {} without asking", caller, (done ? "may now " : "could not be let ") + AgentPermissions.alwaysWords(always));
			return null;
		}, r -> Thread.ofVirtual().start(r));
	}

	/** Done once the answer to request {@code id} has been acted on: for tests, which wait on it rather than pause. */
	CompletableFuture<Void> settled(String id) {
		return asked.values().stream().filter(p -> tau.Ids.text(p.job.getID()).equals(id)).findFirst().orElseThrow().settled;
	}

	/**
	 * The right that would let {@code caller} make this kind of change here
	 * without asking, or null when the card may not offer it: only for an
	 * owner's agent, only for a delete or an overwrite of something in the
	 * workspace, a file folder or a drive, and only under a gated right the
	 * agent holds.
	 */
	private ACell always(String caller, String owner, Change change, String op, ACell input) {
		if (op == null || agentId(caller) == null) return null;
		String can = switch (change) {
			case DELETE -> AgentPermissions.DELETE;
			case OVERWRITE -> AgentPermissions.WRITE;
			default -> null;
		};
		String with = (can == null) ? null : area(op, input, owner, change == Change.DELETE);
		if (with == null) return null;
		ACell caps = RT.getIn(EmbeddedVenue.agentRecord(engine, owner, agentId(caller)), "config", "caps");
		return AgentPermissions.asks(caps, with, can) ? AgentPermissions.cap(with, can) : null;
	}

	/**
	 * The area an Always allow covers, as Covia names it when it checks a
	 * right: the item or folder at the top of the workspace, file folder or
	 * drive that the change is in, with everything inside it. Overwrites in a
	 * file folder or a drive are allowed in the whole of it; deletes never
	 * are, since a right over a whole drive also covers dropping the drive.
	 * Null when it can't be told exactly.
	 */
	private String area(String op, ACell input, String owner, boolean delete) {
		int slash = op.lastIndexOf('/');
		String verb = op.substring(slash + 1);
		boolean workspace = op.startsWith("v/ops/covia/");
		if (!verb.equals("write") && !verb.equals("delete") && !(workspace && verb.equals("copy"))) return null;
		if (!(place(op, input) instanceof AString at)) return null;
		String[] steps = at.toString().split("/", -1);
		for (String s : steps) {
			if (s.isEmpty() || s.equals(".") || s.equals("..") || s.indexOf('%') >= 0 || s.indexOf('\\') >= 0) return null;
		}
		String top = delete ? steps[0] : "";
		switch (op.substring(0, slash + 1)) {
			case "v/ops/covia/":
				return (steps.length > 1 && steps[0].equals("w")) ? "w/" + steps[1] : null;
			case "v/ops/file/": {
				String root = str(RT.getIn(input, "root"));
				if (root != null) return hostRoot(root, owner) ? "file://" + root + "/" + top : null;
				return (steps.length > 2 && steps[0].equals("dlfs")) ? drive(steps[1], delete ? steps[2] : "") : null;
			}
			case "v/ops/dlfs/":
				return drive(str(RT.getIn(input, "drive")), top);
			case "v/ops/vault/": {
				covia.adapter.VaultAdapter vault = engine.findAdapter(covia.adapter.VaultAdapter.class);
				String named = (vault == null) ? null : str(RT.getIn(vault.publicConfig(), "drive"));
				return drive(named == null ? AgentPermissions.VAULT_DRIVE : named, top);
			}
			default:
				return null;
		}
	}

	/** {@code top} in a drive of the owner's own (empty: all of it) as a right names it, or null when {@code name} is not a plain name. */
	private static String drive(String name, String top) {
		return (name == null || name.isBlank() || name.contains("/") || name.contains(":") || name.contains("%"))
			? null : "dlfs/" + name + "/" + top;
	}

	/** Whether {@code root} is a folder on the computer; one kept in a drive is checked under the drive's name. */
	private boolean hostRoot(String root, String owner) {
		try {
			ACell got = engine.jobs().invokeInternal("v/ops/file/roots", Maps.empty(), RequestContext.of(Strings.create(owner)))
				.get(5, TimeUnit.SECONDS);
			convex.core.data.AVector<ACell> roots = RT.ensureVector(RT.getIn(got, "roots"));
			if (roots != null) for (ACell r : roots) {
				if (root.equals(str(RT.getIn(r, "name")))) return !"dlfs".equals(str(RT.getIn(r, "kind")));
			}
		} catch (Exception e) {
			log.debug("Could not read the file folders: {}", e.toString());
		}
		return false;
	}

	/**
	 * The owner answered a card no check was still waiting on: the chat is
	 * carried on with a line in Tau's own words. The approval itself is
	 * still taken by the same call made again, once, as before; a card
	 * closed unanswered carries nothing on.
	 */
	private void answered(WebGateway web, WebGateway.Caller chat, Pending pending, String what) {
		Boolean answer;
		try {
			answer = answer(pending.job(), 0);
		} catch (RuntimeException e) {
			answer = null;
		}
		if (answer == null || !pending.turn.compareAndSet(GAVE_UP, TAKEN)) return;
		// A closed card (withdrawn, expired) reads as no: only a real decline is said as one.
		if (!answer && !pending.job().isComplete()) return;
		web.resume(chat.owner(), chat.agent(), chat.chat(), (answer ? RESUME_APPROVED : RESUME_DECLINED).formatted(what));
	}

	/** Verbs that only add to what is there, never replace it: they go ahead. */
	static final java.util.Set<String> ADDITIVE = java.util.Set.of("append", "mkdir", "create-drive",
		// create fails when its target is there (file, dlfs and vault alike), so it never replaces anything
		"create",
		"report-skill-feedback", "generate-key", "generate-mnemonic", "derive-key", "register");
	/** Verbs that replace their target when it is there: an overwrite if it is, else new. */
	static final java.util.Set<String> REPLACING = java.util.Set.of("write", "copy", "move", "rename", "put",
		"assoc");

	/**
	 * What {@code op} would do: giving an agent permissions always asks; a
	 * delete always counts; a call told to overwrite, or a write over
	 * something already there, is an overwrite; an operation on an agent
	 * that neither deletes nor grants (a rename, a compaction) and a verb that
	 * only adds go ahead; any other verb, whose effect can't be told, asks.
	 */
	Change change(String op, ACell input, String owner) {
		String name = op.substring(op.lastIndexOf('/') + 1).toLowerCase(java.util.Locale.ROOT);
		// Making or updating an agent with caps confers authority (Covia checks the author holds each
		// grant, through this gate): asked every time, so no agent gets a write or delete that does not ask.
		if (op.contains("/agent/") && RT.getIn(input, "config", "caps") != null) return Change.PERMISSIONS;
		if (name.startsWith("delete") || name.equals("remove") || name.equals("prune")) return Change.DELETE;
		// Any call told to overwrite (a generated key over a stored one, say) is an overwrite.
		if (CVMBool.TRUE.equals(RT.getIn(input, "overwrite"))) return Change.OVERWRITE;
		// A stored key replaced is an overwrite; secrets have no read, so their names are listed.
		if (op.contains("/secret/") && name.equals("set")) {
			// Connections and an Unrestricted agent never coexist, whoever stores the key (UnrestrictedGuard).
			if (UnrestrictedGuard.connectionKey(str(RT.getIn(input, "name")))) {
				String refused = UnrestrictedGuard.connectRefusal(engine, owner);
				if (refused != null) throw new AuthException(refused + " Nothing was changed.");
			}
			if (secretExists(op, input, owner)) return Change.OVERWRITE;
			return (connects(str(RT.getIn(input, "name"))) != null) ? Change.CONNECT : Change.NEW;
		}
		if (op.contains("/agent/")) return Change.NEW;
		// Its own notes and the shared memory never ask, whatever the verb (memory's remember and forget among them).
		if (ownNotesOrMemory(op, input)) return Change.NEW;
		if (ADDITIVE.contains(name)) return Change.NEW;
		if (REPLACING.contains(name)) return exists(op, input, owner) ? Change.OVERWRITE : Change.NEW;
		return Change.OVERWRITE;
	}

	/** The platform a key of this name would connect at the next launch, or null. */
	static tau.connections.Platform connects(String secretName) {
		if (secretName == null) return null;
		tau.connections.Platform p = tau.connections.Catalogue.get().bySecret(secretName);
		return (p != null && p.bindsAtLaunch()) ? p : null;
	}

	/**
	 * Whether a call writes the shared memory or an agent's own notes, which
	 * never ask: workspace paths only, so a file root, a drive or the vault
	 * holding a folder of that name is the owner's like any other, and never
	 * a path with a {@code .} or {@code ..} step, which could climb out of them.
	 */
	static boolean ownNotesOrMemory(String op, ACell input) {
		// The workspace's own operations and memory's: never a file root, a drive or the vault.
		if (!op.startsWith("v/ops/covia/") && !op.equals("v/ops/memory") && !op.startsWith("v/ops/memory-")) return false;
		if (RT.getIn(input, "root") != null || RT.getIn(input, "drive") != null) return false;
		return ownNotesOrMemory(str(place(op, input)));
	}

	/** Whether {@code path}, a workspace path, is the shared memory or an agent's own notes. */
	static boolean ownNotesOrMemory(String path) {
		if (path == null) return false;
		for (String step : path.split("/", -1)) {
			if (step.equals(".") || step.equals("..")) return false;
		}
		return path.equals("w/memory") || path.startsWith("w/memory/") || path.startsWith("n/");
	}

	/**
	 * Abilities that change or remove things: an agent may give another agent
	 * one only under the gate, so what it hands on asks as its own does.
	 */
	static final java.util.Set<String> CHANGING = java.util.Set.of("*", "crud", "crud/write", "crud/delete",
		"secret", "secret/write", "agent", "agent/create", "agent/write", "mcp/token");

	/**
	 * Why the caps a call confers may not be given at all, or null when the
	 * owner may be asked: every grant that changes or removes things must
	 * carry this gate, apart from an agent's own notes and the shared memory.
	 */
	static String unaskable(ACell caps) {
		convex.core.data.AVector<ACell> list = RT.ensureVector(caps);
		if (list == null) return "caps that are not a list (Unrestricted, say) can only be given by the owner";
		for (ACell c : list) {
			String can = str(RT.getIn(c, "can"));
			String with = str(RT.getIn(c, "with"));
			if (can == null || !CHANGING.contains(can)) continue;
			if ("crud/write".equals(can) && ("n/".equals(with) || "w/memory".equals(with))) continue;
			if (!AgentPermissions.GATE.equals(str(RT.getIn(c, "nb", "gate")))) {
				return "an agent may not give another (or itself) " + can + " on " + (with == null || with.isEmpty() ? "anything" : with)
					+ " without the owner's approval of each change; only the owner can";
			}
		}
		return null;
	}

	/**
	 * Whether the target of a write is already there, read as the owner
	 * through the same adapter, with only the fields that say where. When it
	 * can't be told (no read answers, or one fails for another reason than the
	 * target missing), it counts as there: the owner is asked rather than a
	 * change slipping through.
	 */
	boolean exists(String op, ACell input, String owner) {
		String base = op.substring(0, op.lastIndexOf('/') + 1);
		convex.core.data.AMap<AString, ACell> probe = Maps.empty();
		for (String k : new String[] { "root", "drive" }) {
			ACell v = RT.getIn(input, k);
			if (v != null) probe = probe.assoc(Strings.create(k), v);
		}
		ACell where = place(op, input);
		if (where == null) return true;
		probe = probe.assoc(Strings.create("path"), where);
		RequestContext me = RequestContext.of(Strings.create(owner));
		boolean missing = false;
		for (String read : new String[] { "stat", "read" }) {
			try {
				ACell got = engine.jobs().invokeInternal(base + read, probe, me).get(5, TimeUnit.SECONDS);
				if (got == null) continue;
				if (CVMBool.FALSE.equals(RT.getIn(got, "exists"))) return false;
				if (got instanceof convex.core.data.AMap<?, ?> m && m.containsKey(Strings.create("value"))) {
					return RT.getIn(got, "value") != null;
				}
				return true;
			} catch (Exception e) {
				if (isMissing(e)) missing = true;
			}
		}
		return !missing;
	}

	/** Whether the secret {@code set} names is already stored; when it can't be told, it counts as there. */
	boolean secretExists(String op, ACell input, String owner) {
		String name = str(RT.getIn(input, "name"));
		if (name == null) return true;
		String list = op.substring(0, op.lastIndexOf('/') + 1) + "list";
		try {
			ACell got = engine.jobs().invokeInternal(list, Maps.of("prefix", name), RequestContext.of(Strings.create(owner)))
				.get(5, TimeUnit.SECONDS);
			convex.core.data.AVector<ACell> names = RT.ensureVector(RT.getIn(got, "names"));
			if (names == null) return true;
			for (ACell n : names) if (name.equals(str(n))) return true;
			return false;
		} catch (Exception e) {
			return true;
		}
	}

	/** Whether a read failed because nothing is there, rather than for some other reason. */
	private static boolean isMissing(Throwable e) {
		for (Throwable c = e; c != null; c = (c.getCause() == c) ? null : c.getCause()) {
			if (c instanceof covia.exception.NotFoundException || c instanceof java.nio.file.NoSuchFileException) return true;
			String m = String.valueOf(c.getMessage()).toLowerCase(java.util.Locale.ROOT);
			if (m.contains("not found") || m.contains("no such") || m.contains("does not exist") || m.contains("not exist")) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The card's first line in plain words: "Tau wants to replace your note
	 * plan", "Tau wants to delete your file report.md". The exact path and
	 * operation follow under Details.
	 */
	static String plainAsk(String agent, Change change, String op, String target) {
		if (change == Change.PERMISSIONS) return agent + " wants to give " + target + " permissions.";
		if (change == Change.CONNECT) {
			tau.connections.Platform p = connects(keyName(target));
			return agent + " wants to store " + plainTarget(op, target) + ", which would let it use "
				+ (p == null ? "a connected platform" : p.name()) + " with that key from Tau's next start.";
		}
		return agent + " wants to " + plainVerb(change) + " " + plainTarget(op, target) + ".";
	}

	/** The card's title in plain words: "Replace your note plan?". */
	static String plainTitle(Change change, String op, String target) {
		if (change == Change.PERMISSIONS) return "Give " + target + " permissions?";
		if (change == Change.CONNECT) {
			tau.connections.Platform p = connects(keyName(target));
			return "Store " + plainTarget(op, target) + " and connect " + (p == null ? "a platform" : p.name()) + "?";
		}
		String verb = plainVerb(change);
		return Character.toUpperCase(verb.charAt(0)) + verb.substring(1) + " " + plainTarget(op, target) + "?";
	}

	/** The last step of a target, as a secret's name is named. */
	private static String keyName(String target) {
		if (target == null) return null;
		String t = target.contains(":") && !target.startsWith("did:") ? target.substring(target.indexOf(':') + 1) : target;
		return t.contains("/") ? t.substring(t.lastIndexOf('/') + 1) : t;
	}

	private static String plainVerb(Change change) {
		return (change == Change.DELETE) ? "delete" : "replace";
	}

	/** What a change acts on, as the owner knows it: "your note plan", "your file report.md in the vault". */
	static String plainTarget(String op, String target) {
		String t = (target == null) ? "" : target;
		String drive = null;
		int colon = t.indexOf(':');
		if (colon > 0 && !t.startsWith("did:")) {
			drive = t.substring(0, colon);
			t = t.substring(colon + 1);
		}
		String name = t.contains("/") ? t.substring(t.lastIndexOf('/') + 1) : t;
		if (name.isEmpty()) name = t;
		String o = (op == null) ? "" : op;
		if (o.contains("secret")) return "your stored key " + name;
		if (o.contains("/agent/")) return "your agent " + name;
		if (t.startsWith("w/notes/") || t.startsWith("notes/")) return "your note " + name;
		if ("vault".equals(drive)) return "your file " + name + " in the vault";
		if (drive != null) return "your file " + name + " in " + drive;
		if (t.contains("/")) return "your file " + name;
		return name;
	}

	/** Raises the approval in the owner's Inbox, as the agent, and returns its job. */
	private Job ask(String caller, String owner, Change change, String op, String target, ACell caps, ACell always) {
		String agent = (agentId(caller) != null) ? agentId(caller) : caller;
		String verb = switch (change) {
			case DELETE -> "Delete";
			case PERMISSIONS -> "Give permissions to";
			case CONNECT -> "Store and connect";
			default -> "Overwrite";
		};
		RequestContext as = engine.context(Strings.create(owner), Strings.create(caller));
		String title = plainTitle(change, op, target);
		String what = plainAsk(agent, change, op, target);
		if (caps != null) {
			what += " It would be able to: " + String.join("; ", AgentPermissions.words(caps)) + ".";
		}
		var card = Hitl.request(title)
			.description(what + " Nothing changes until you approve.\n\nDetails: " + target + "  ·  " + op)
			.ask(Hitl.approval("ok", "Allow it?"));
		if (always != null) {
			card = card.ask(Hitl.approval(OwnAsks.ALWAYS, "Always allow " + agent + " to "
				+ AgentPermissions.alwaysWords(always) + ", without asking"));
		}
		ACell request = OwnAsks.mark(card.build(), OwnAsks.CHANGE);
		log.info("{} asks to {} {}: waiting for the owner", agent, verb.toLowerCase(java.util.Locale.ROOT), target);
		return engine.jobs().invokeOperation(OP_HITL_REQUEST, request, as);
	}

	/** True approved, false declined (or withdrawn, expired, refused), null not answered within {@code millis}. */
	static Boolean answer(Job job, long millis) {
		try {
			if (millis <= 0 && !job.isFinished() && !job.future().isDone()) return null;
			return approves(job.awaitResult(Math.max(1, millis)));
		} catch (Exception e) {
			if (!job.isFinished()) {
				log.debug("No answer yet to approval {}: {}", job.getID(), e.toString());
				return null;
			}
			// Declined, rejected, withdrawn or expired: the request's job has ended without a yes.
			if (!job.isComplete()) return false;
			// Its record can say complete a moment before the answer is published: read the
			// answer, and if it still can't be read, treat it as not yet answered, never as a no.
			try {
				return approves(job.future().get(PUBLISH_MILLIS, TimeUnit.MILLISECONDS));
			} catch (Exception late) {
				ACell out = job.getData().get(Fields.OUTPUT);
				if (out != null) return approves(out);
				log.info("Approval {} is answered but its answer could not be read yet: {}", job.getID(), late.toString());
				return null;
			}
		}
	}

	/** How long to wait for an answered request's answer to be published. */
	static final long PUBLISH_MILLIS = 500;

	private static boolean approves(ACell out) {
		return CVMBool.TRUE.equals(RT.getIn(out, "answers", "ok"));
	}

	/** The name of the agent {@code caller} is ({@code <owner>:g:<id>}), or null for a person. */
	private static String agentId(String caller) {
		int g = caller.indexOf(":g:");
		return (g > 0) ? caller.substring(g + 3) : null;
	}

	/** The owner of an agent ({@code <owner>:g:<id>}), or the caller itself. */
	static String owner(String caller) {
		int g = caller.indexOf(":g:");
		return (g > 0) ? caller.substring(0, g) : caller;
	}

	/** Verbs that act on what {@code to} names; every other verb acts on its {@code path}. */
	private static final java.util.Set<String> TO_A_PLACE = java.util.Set.of("copy", "move", "rename");

	/**
	 * Where {@code op} makes its change: a copy's or a move's destination,
	 * any other call's path. A field the operation would ignore never stands
	 * in for the one it acts on. Null when the call names neither.
	 */
	static ACell place(String op, ACell input) {
		boolean to = op != null && TO_A_PLACE.contains(op.substring(op.lastIndexOf('/') + 1).toLowerCase(java.util.Locale.ROOT));
		ACell first = RT.getIn(input, to ? "to" : "path");
		return (first != null) ? first : RT.getIn(input, to ? "path" : "to");
	}

	/** What a call acts on, in words: the agent or secret it names, or its place with the root or drive. */
	static String target(String op, ACell input) {
		String own = (op == null) ? null : op.contains("/agent/") ? "agentId" : op.contains("/secret/") ? "name" : null;
		String named = (own == null) ? null : str(RT.getIn(input, own));
		if (named != null) return named;
		StringBuilder sb = new StringBuilder();
		for (String k : new String[] { "root", "drive" }) {
			String v = str(RT.getIn(input, k));
			if (v != null) sb.append(v).append(':');
		}
		String place = str(place(op, input));
		if (place != null) return sb.append(place).toString();
		for (String k : new String[] { "file", "agentId", "name", "id" }) {
			String v = str(RT.getIn(input, k));
			if (v != null) return sb.append(v).toString();
		}
		return sb.length() > 0 ? sb.toString() : "an item";
	}

	private static String str(ACell c) {
		return (c instanceof AString s) ? s.toString() : (c == null ? null : c.toString());
	}
}
