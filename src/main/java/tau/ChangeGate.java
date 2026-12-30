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
import covia.adapter.HITLAdapter;
import covia.api.Abilities;
import covia.api.Fields;
import covia.exception.AuthException;
import covia.exception.ConflictException;
import covia.grid.Job;
import covia.grid.Principals;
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
 * <em>Always allow</em>. The answer is kept ({@link TauAdapter#allowedChanges}),
 * and the gate, which still rules on every call, finds it and lets that kind of
 * change through there. The agent's rights stay as they are.</p>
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
		CONNECT,
		/** A personal drive given another name: it always asks. */
		RENAME_DRIVE,
		/** An operation of the venue's whose effect can't be told here: it always asks, naming the operation. */
		UNKNOWN
	}

	/** How long an approval holds once given: long enough for the one call's checks, never days. */
	static volatile long approvedMillis = 60_000;
	/** How long the owner has to answer a card, in seconds, unless the call says otherwise: seven days. */
	static final long ASK_SECONDS = 7L * 24 * 3600;
	/** How long an answer nobody was waiting for stands for the same call made again. */
	static final long ANSWER_HOLDS = 24L * 3600 * 1000;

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
		/** When it was answered or closed, or 0 while it is open. */
		volatile long ended;
		/** Done once the answer has been acted on: true when it was Always allow, which is kept by then. */
		final CompletableFuture<Boolean> settled;
		volatile long waitedUntil;
		/** Who takes the answer: a check still waiting on it, or, once one gave up, the chat ({@link #answered}). */
		final java.util.concurrent.atomic.AtomicInteger turn = new java.util.concurrent.atomic.AtomicInteger(WAITING_TURN);
		/** Whether a call has gone ahead on this answer, for one that lets a single call through ({@link #approve}). */
		final java.util.concurrent.atomic.AtomicBoolean spent = new java.util.concurrent.atomic.AtomicBoolean();
		/** How many checks have come to this card ({@link #sharing}). */
		final java.util.concurrent.atomic.AtomicInteger checks = new java.util.concurrent.atomic.AtomicInteger();

		Pending(Job job, CompletableFuture<Boolean> settled) {
			this.job = job;
			this.settled = settled;
			job.future().whenComplete((out, e) -> ended = System.currentTimeMillis());
		}

		Job job() {
			return job;
		}

		/** Whether a call made now takes this card's answer: while it is open, and for a while once it is answered. */
		boolean stands(long now) {
			return ended == 0 || (now - ended <= ANSWER_HOLDS && !expired(job));
		}
	}

	private static final int WAITING_TURN = 0, TAKEN = 1, GAVE_UP = 2;

	/** The refusal while the owner has not answered: Tau carries the chat on with the answer. */
	/** How every wait for the owner's approval begins, so the chat can show the step as waiting. */
	public static final String WAITING_PREFIX = WebGateway.APPROVAL_PREFIX;
	public static final String WAITING = WAITING_PREFIX + " to %s. Nothing was changed. "
		+ WebGateway.CARRIED_ON;

	/** The refusal of an agent's config in a form no card could show the permissions of ({@link GivenCaps}). */
	static final String UNREADABLE = "Tau can't tell what permissions this would give the agent: " + GivenCaps.INLINE
		+ ". Nothing was changed.";
	/** The refusal when the owner had not answered by the time the card closed. */
	static final String EXPIRED = "The owner did not answer in time whether to %s. Nothing was changed. Ask again only if it is still needed.";
	/** The refusal of a second call like one the owner approved, made while that one waited. */
	static final String ALREADY = "The owner's approval to %s was for one call, which has gone ahead. Look at the result before asking again.";

	/** As {@link #RESUME_APPROVED}, when the yes was given somewhere that doesn't count ({@link Approvals#counts}). */
	static final String RESUME_ELSEWHERE = "This was approved, but not in Tau, so it doesn't count: %s. If it's still needed, make the same call again.";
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
		return CompletableFuture.supplyAsync(() -> decide(gateInput, ctx, false), r -> Thread.ofVirtual().start(r));
	}

	/**
	 * Rules on a change a god makes in a user's namespace through its bridge's
	 * sudo, {@code caller} naming it as {@code <user>:g:<god>}: the god is no
	 * agent of that user, so the card is raised as the user, and its approval
	 * is kept apart from any agent of the user's that shares the god's name.
	 * Only a bridge that has checked its caller is the god may call this: no
	 * operation reaches it, so {@code caller} is never a caller's own claim.
	 */
	CompletableFuture<ACell> checkForGod(ACell gateInput, RequestContext ctx) {
		return CompletableFuture.supplyAsync(() -> decide(gateInput, ctx, true), r -> Thread.ofVirtual().start(r));
	}

	private ACell decide(ACell gateInput, RequestContext ctx, boolean god) {
		String named = str(RT.getIn(gateInput, Fields.OPERATION));
		String op = (named == null) ? null : TauAdapter.policyOperation(named);
		ACell input = RT.getIn(gateInput, Fields.INPUT);
		String caller = str(RT.getIn(gateInput, Fields.CALLER));
		if (caller == null) throw new AuthException("The change gate needs its caller");
		// Covia runs the gate as the principal it names; a call made by hand may speak only for itself.
		// A god's bridge names the god in the user's namespace, which the god's own call never is.
		if (!god && ctx != null && !caller.equals(str(ctx.getAuthorityDID()))) {
			throw new AuthException("The change gate answers only for the caller itself");
		}
		// What a call would do is told from the venue's own operation, by its full path. Another's, or a
		// call by its metadata, says nothing of what it does, so no card could.
		if (op == null || !op.startsWith(OPS)) {
			throw new AuthException(NOT_A_VENUE_OPERATION.formatted(op == null ? "A call that names no operation" : op));
		}
		String owner = owner(caller);
		Drive drive = drive(op, input, owner);
		String target = (drive == null) ? target(op, input) : words(drive, op, input, owner);
		Change change = change(op, input, owner, god);
		if (change == Change.NEW) {
			if (drive != null) askAgainAbout(owner, op, drive, input);
			return Maps.of("allowed", CVMBool.TRUE);
		}
		ACell caps = (change == Change.PERMISSIONS) ? GivenCaps.of(op, input).caps() : null;
		if (change == Change.PERMISSIONS) {
			String why = unaskable(caps);
			if (why != null) throw new AuthException("Refused: " + why + ". Nothing was changed.");
		}
		// What the user always allows is for their own agent of that name, never for a god who shares it.
		AllowedChange always = god ? null : always(caller, change, op, input);
		if (always != null && app().allows(Strings.create(owner), always)) return Maps.of("allowed", CVMBool.TRUE);
		// An approval of permissions is for exactly those caps, never others given under the same name, and
		// one of a change to a whole drive, or of an operation whose effect can't be told, is for exactly that call.
		ACell exactly = (change == Change.UNKNOWN || drive != null) ? input : caps;
		String key = (god ? "sudo|" : "") + caller + "|" + op + "|" + target
			+ (exactly == null ? "" : "|" + exactly.getHash().toHexString());
		String what = switch (change) {
			case DELETE -> "delete " + target;
			case PERMISSIONS -> "give " + target + " permissions";
			case CONNECT -> "store " + target;
			case RENAME_DRIVE -> "rename " + target;
			case UNKNOWN -> plainCall(op, target);
			default -> "change " + target;
		};
		Pending answered = settle(ctx, key, owner, what, always, waitMillis, () -> ask(ctx, caller, owner, change, op, target, input, always, god));
		if (answered != null) {
			// One approval covers this call's checks (an adapter may check twice), for a short while only. An
			// Always allow covers them itself, and once taken back leaves nothing approved.
			boolean kept = answered.settled.completeOnTimeout(false, SETTLE_MILLIS, TimeUnit.MILLISECONDS).join();
			if (!kept) approved.put(key, System.currentTimeMillis() + approvedMillis);
		}
		if (drive != null) askAgainAbout(owner, op, drive, input);
		return Maps.of("allowed", CVMBool.TRUE, "approved", CVMBool.TRUE);
	}

	/**
	 * Has agents ask again in the owner's drives that a call makes, renames or
	 * deletes, as it goes ahead: what is always allowed is kept by a drive's
	 * name, and must not pass to another drive given it. Nothing is taken back
	 * for another user's drive, or for a call that would change nothing because
	 * a name is taken or its drive is gone.
	 */
	private void askAgainAbout(String owner, String op, Drive drive, ACell input) {
		if (!owner.equals(drive.owner())) return;
		AString did = Strings.create(owner);
		boolean rename = op.equals(RENAME_DRIVE);
		String to = rename ? str(RT.getIn(input, "to")) : drive.name();
		if (!op.equals(DELETE_DRIVE)) {
			java.util.List<String> live = liveDrives(did);
			if (live.contains(to) || (rename && !live.isEmpty() && !live.contains(drive.name()))) return;
		}
		app().askAgainInDrive(did, drive.name());
		if (rename) app().askAgainInDrive(did, to);
	}

	/** The names of {@code owner}'s drives; none when they can't be read, so that agents ask again. */
	private java.util.List<String> liveDrives(AString owner) {
		java.util.List<String> out = new java.util.ArrayList<>();
		try {
			convex.core.data.AVector<ACell> names = RT.ensureVector(RT.getIn(
				engine.findAdapter(covia.adapter.DLFSAdapter.class).listDrives(RequestContext.of(owner)), "drives"));
			if (names != null) for (ACell n : names) out.add(str(n));
		} catch (java.io.IOException e) {
			log.warn("Could not list the drives of {}: {}", owner, e.toString());
		}
		return out;
	}

	/** A drive a call makes, renames or deletes as a whole, and the DID of the user whose it is. */
	private record Drive(String owner, String name) {
	}

	/**
	 * The drive {@code op} acts on as a whole, read as Covia reads it, or null
	 * when it is no such operation: {@code drive}, or where it is not text the
	 * {@code name} that making and deleting one also take; a bare name of the
	 * owner's own, or one after a user's DID. Refused when it can't be told, as
	 * no card could name it.
	 */
	private Drive drive(String op, ACell input, String owner) {
		boolean rename = op.equals(RENAME_DRIVE);
		if (!rename && !op.equals(CREATE_DRIVE) && !op.equals(DELETE_DRIVE)) return null;
		if (rename && !(RT.getIn(input, "to") instanceof AString to && driveName(to.toString()))) throw new AuthException(NO_DRIVE);
		AString named = RT.ensureString(RT.getIn(input, "drive"));
		if (named == null && !rename) named = RT.ensureString(RT.getIn(input, "name"));
		if (named == null) throw new AuthException(NO_DRIVE);
		named = engine.expandPath(named);
		String name = named.toString();
		if (!name.startsWith("did:")) {
			if (!driveName(name)) throw new AuthException(NO_DRIVE);
			return new Drive(owner, name);
		}
		String path;
		try {
			path = convex.auth.did.DIDURL.create(name).getPath();
		} catch (IllegalArgumentException e) {
			throw new AuthException(NO_DRIVE);
		}
		String last = (path != null && path.startsWith("/")) ? path.substring(1) : path;
		if (!driveName(last)) throw new AuthException(NO_DRIVE);
		return new Drive(str(Engine.ownerOf(named)), last);
	}

	/** Whether {@code name} can name a drive, by the rule Covia holds them to. */
	private static boolean driveName(String name) {
		return name != null && !name.isEmpty() && convex.dlfs.DLFSDriveManager.isValidDriveName(name);
	}

	/**
	 * Asks the owner to approve one call of a privileged operation of Tau's
	 * ({@link Privileges}), and returns once they have; refused as any other
	 * change is when they decline or haven't answered yet. An approval is for
	 * exactly {@code input}. An agent's call gives up soon, so its chat can go
	 * on, and Tau tells it there once they answer; a god has no chat to be told
	 * in, so its call goes on waiting for as long as the card stands.
	 *
	 * @param seconds how long the owner has to answer
	 * @param name   who asks, as the owner knows them
	 * @param caller the principal asking, which the approval is kept under
	 * @param god    whether that is a god acting through its bridge ({@link #checkForGod})
	 * @param what   what the call does, after "wants to"
	 * @param detail what else to judge it by, in whole sentences; may be empty
	 * @param inTau  whether only the owner's own yes counts, given in Tau's window
	 */
	void approve(RequestContext ctx, String name, String caller, boolean god, String op, ACell input, String what, String detail,
			long seconds, boolean inTau) {
		String owner = owner(caller);
		String key = (god ? "sudo|" : "") + name + "|" + caller + "|" + op
			+ "|" + (input == null ? "" : input.getHash().toHexString());
		Pending answered = settle(ctx, key, owner, what, null, god ? seconds * 1000 : waitMillis, () -> {
			log.info("{} asks to {}: waiting for the owner", name, what);
			return raise(ctx, OwnAsks.mark(
				Hitl.request(Character.toUpperCase(what.charAt(0)) + what.substring(1) + "?")
					.description(name + " wants to " + what + "." + (detail.isEmpty() ? "" : " " + detail)
						+ " Nothing changes until you approve.\n\nDetails: " + op)
					.ask(Hitl.approval("ok", "Allow it?")).timeout(seconds).build(), OwnAsks.CHANGE, inTau), asker(caller, owner, god));
		});
		// Calls made alike while it waited share its card, and one of them goes ahead.
		if (!answered.spent.compareAndSet(false, true)) throw new ConflictException(ALREADY.formatted(what));
	}

	/**
	 * Returns once the owner has approved what {@code key} stands for: null at
	 * once for a moment after they did ({@link #approved}), else the request
	 * they approved, when they answer the card {@code ask}
	 * raises, which later calls for the same key share. Refused when they
	 * decline, and as waiting when they haven't answered within {@code wait} milliseconds.
	 */
	private Pending settle(RequestContext ctx, String key, String owner, String what, AllowedChange always,
			long wait, java.util.function.Supplier<Job> ask) {
		long now = System.currentTimeMillis();
		Long until = approved.get(key);
		if (until != null && until > now) return null;
		approved.remove(key);
		Long no = declined.get(key);
		if (no != null && no > now) throw new AuthException("The owner declined to " + what + ". Nothing was changed.");
		declined.remove(key);
		boolean[] raised = { false };
		Pending pending = asked.compute(key, (k, p) -> {
			if (p != null && p.stands(now)) return p;
			raised[0] = true;
			Job job = ask.get();
			return new Pending(job, settled(job, key, owner, always));
		});
		pending.checks.incrementAndGet();
		if (raised[0] && ctx != null) {
			WebGateway web = engine.findAdapter(WebGateway.class);
			WebGateway.Caller chat = (web == null) ? null : web.attendedChat(ctx);
			if (chat != null) pending.job().future().whenComplete((out, e) -> answered(web, chat, pending, what));
		}
		pending.turn.compareAndSet(GAVE_UP, WAITING_TURN);
		// A call checks more than once: only the first check waits; the next refuses at once if still unanswered.
		boolean waitedJustNow = System.currentTimeMillis() - pending.waitedUntil < REWAIT_MILLIS;
		Boolean answer = answer(pending.job(), waitedJustNow ? 0 : ownerWaitMillis.getOrDefault(owner, wait));
		pending.waitedUntil = System.currentTimeMillis();
		if (answer == null && !pending.turn.compareAndSet(WAITING_TURN, GAVE_UP)) {
			answer = answer(pending.job(), PUBLISH_MILLIS); // answered just as this gave up: it goes on with it
		}
		if (answer == null) {
			throw new AuthException(WAITING.formatted(what));
		}
		asked.remove(key);
		if (!answer && expired(pending.job())) throw new AuthException(EXPIRED.formatted(what));
		if (answer && !counts(owner, pending)) throw new AuthException(Approvals.ELSEWHERE.formatted(what));
		if (!answer) {
			// The same call checks again: it hears the same no, and no new card is raised for it.
			declined.put(key, System.currentTimeMillis() + approvedMillis);
			throw new AuthException("The owner declined to " + what + ". Nothing was changed.");
		}
		return pending;
	}

	/** Whether the yes {@code pending}'s card got is one the owner's settings count. */
	private boolean counts(String owner, Pending pending) {
		return app().approvals().counts(owner, pending.job());
	}

	/** How long the owner has to answer a card whose yes acts on their desktop, in seconds: a day, as it is for what they are doing now. */
	private static final long DESKTOP_SECONDS = 24L * 3600;
	/** The refusal of a second such request while the agent's first waits. */
	static final String STILL_ASKING = "The owner hasn't answered your last request for this, which is in their Inbox. Nothing "
		+ "has been done. Ask again once they have answered it.";
	/** Each agent's latest card for each operation done on approval: one at a time, so none can fill the Inbox with them. */
	private final Map<String, OnApproval> onApproval = new ConcurrentHashMap<>();

	/** How long an agent waits to ask again after a card that got no yes, so it can't ask over and over. */
	private static final long PAUSE_MILLIS = 60_000;
	/** The refusal within that time. */
	static final String TOO_SOON = "The owner didn't approve your last request for this. Nothing was done. "
		+ "Ask again only if they want it, in a minute or more.";

	/** A card, and whether the owner approved it and it was tried, once its answer has been acted on. */
	private record OnApproval(Job card, CompletableFuture<Boolean> done, java.util.concurrent.atomic.AtomicLong ended) {
	}

	/**
	 * Raises {@code card} for something an agent asks Tau to do on the owner's
	 * desktop, and does it the moment they approve. The call doesn't wait, and
	 * no yes is kept for a later one: the owner's own press is what acts.
	 * Only a yes in Tau's window counts, since that is where it happens, and
	 * the card's one question is {@link OwnAsks#EXACT}. An agent has one such
	 * card open at a time for each operation. When {@code act} throws, the
	 * owner gets a notice titled {@code failed}.
	 */
	Job onApproval(RequestContext ctx, String op, Hitl.RequestBuilder card, Runnable act, String failed) {
		String caller = str(ctx.getAuthorityDID());
		String owner = owner(caller);
		return onApproval.compute(caller + "|" + op, (k, last) -> {
			if (last != null && !last.done().isDone()) throw new ConflictException(STILL_ASKING);
			if (last != null && !last.done().join() && System.currentTimeMillis() - last.ended().get() < PAUSE_MILLIS) {
				throw new ConflictException(TOO_SOON);
			}
			Job job = raise(ctx, OwnAsks.mark(card.timeout(DESKTOP_SECONDS).build(), OwnAsks.CHANGE, true), asker(caller, owner, false));
			log.info("{} asks for {}: waiting for the owner", caller, op);
			java.util.concurrent.atomic.AtomicLong ended = new java.util.concurrent.atomic.AtomicLong();
			return new OnApproval(job, job.future().handleAsync((out, e) -> {
				ended.set(System.currentTimeMillis());
				if (e != null || !CVMBool.TRUE.equals(RT.getIn(out, "answers", OwnAsks.EXACT)) || !app().approvals().counts(owner, job)) return false;
				try {
					act.run();
				} catch (RuntimeException failure) {
					log.warn("The owner approved {} for {}, but it failed: {}", op, caller, failure.toString());
					Notifications.raise(engine, owner, new Notifications.Raise(Notifications.Kind.NEWS, op + ":" + caller, failed,
						"You approved it, but Tau couldn't do it. What was asked for is in the request, which is still in your Inbox."));
				}
				return true;
			}, r -> Thread.ofVirtual().start(r)).exceptionally(e -> {
				log.warn("Couldn't act on the answer to {} for {}: {}", op, caller, e.toString());
				return false;
			}), ended);
		}).card();
	}

	/** Whether card {@code id} was approved and what it asked for tried, once its answer has been acted on: for tests, which wait on it rather than pause. */
	CompletableFuture<Boolean> done(String id) {
		return onApproval.values().stream().filter(a -> Ids.text(a.card().getID()).equals(id)).findFirst().orElseThrow().done();
	}

	/**
	 * Who raises a card for {@code caller}: an agent of the owner's that may
	 * ask them things asks in its own name; any other card is raised as the
	 * owner, and names who asks: narrow caps are no reason to leave the owner
	 * unasked.
	 */
	private RequestContext asker(String caller, String owner, boolean god) {
		RequestContext agent = (god || agentId(caller) == null) ? null
			: engine.context(Strings.create(owner), Strings.create(caller));
		return (agent != null && engine.authorityMayCover(agent, Strings.create("h/"), Abilities.HITL_REQUEST))
			? agent : engine.context(Strings.create(owner));
	}

	/** The longest an approved call waits for an Always allow to be kept: within Covia's limit on a gate. */
	private static final long SETTLE_MILLIS = 5_000;

	/**
	 * Keeps {@code always} when {@code job}'s card is answered with Always
	 * allow, whoever is waiting on it and however late. Its card is then done
	 * with: what was kept stands in for the answer, so taking it back leaves
	 * nothing approved.
	 */
	private CompletableFuture<Boolean> settled(Job job, String key, String owner, AllowedChange always) {
		if (always == null) return CompletableFuture.completedFuture(false);
		return job.future().handleAsync((out, e) -> {
			if (e != null || !approves(out) || !CVMBool.TRUE.equals(RT.getIn(out, "answers", OwnAsks.ALWAYS))
				|| !app().approvals().counts(owner, job)) return false;
			try {
				app().allow(Strings.create(owner), always);
			} catch (RuntimeException failed) {
				log.warn("Could not keep that {} may always {}: {}", always.agent(), always.words(), failed.toString());
				return false;
			}
			asked.computeIfPresent(key, (k, p) -> (p.job == job) ? null : p);
			log.info("{} may always {}", always.agent(), always.words());
			return true;
		}, r -> Thread.ofVirtual().start(r));
	}

	/** Done once the answer to request {@code id} has been acted on, or null when nothing waits on one: for tests, which wait on it rather than pause. */
	CompletableFuture<Boolean> settled(String id) {
		return asked.values().stream().filter(p -> Ids.text(p.job.getID()).equals(id)).findFirst().map(p -> p.settled).orElse(null);
	}

	/** How many checks have come to request {@code id}, and so take its answer, while it is pending: for tests, which wait on it rather than pause. */
	int sharing(String id) {
		return asked.values().stream().filter(p -> Ids.text(p.job.getID()).equals(id)).findFirst().map(p -> p.checks.get()).orElse(0);
	}

	private TauAdapter app() {
		return engine.findAdapter(TauAdapter.class);
	}

	/**
	 * What an Always allow of this call would allow, or null when none can:
	 * only for an owner's agent, and only for a delete or an overwrite in a
	 * place that can be named.
	 */
	private AllowedChange always(String caller, Change change, String op, ACell input) {
		if (op == null || agentId(caller) == null || (change != Change.DELETE && change != Change.OVERWRITE)) return null;
		String place = area(op, input);
		return (place == null) ? null
			: new AllowedChange(agentId(caller), change == Change.DELETE, place, System.currentTimeMillis());
	}

	/**
	 * The place an Always allow covers: the whole file folder or drive, or
	 * the item or folder at the top of the workspace with everything inside
	 * it. Only a write or delete of something in it has one, so dropping a
	 * drive always asks. Null when it can't be told exactly.
	 */
	private String area(String op, ACell input) {
		int slash = op.lastIndexOf('/');
		String verb = op.substring(slash + 1);
		boolean workspace = op.startsWith("v/ops/covia/");
		if (!verb.equals("write") && !verb.equals("delete") && !(workspace && verb.equals("copy"))) return null;
		if (!(place(op, input) instanceof AString at)) return null;
		String[] steps = at.toString().split("/", -1);
		for (String s : steps) if (s.isEmpty() || s.equals(".") || s.equals("..") || s.indexOf('%') >= 0) return null;
		return switch (op.substring(0, slash + 1)) {
			case "v/ops/covia/" -> (steps.length > 1 && steps[0].equals("w")) ? "w/" + steps[1] : null;
			case "v/ops/file/" -> (RT.getIn(input, "root") != null) ? named("file://", str(RT.getIn(input, "root")))
				: (steps.length > 2 && steps[0].equals("dlfs")) ? named("dlfs/", steps[1]) : null;
			case "v/ops/dlfs/" -> named("dlfs/", str(RT.getIn(input, "drive")));
			case "v/ops/vault/" -> named("dlfs/", "vault");
			default -> null;
		};
	}

	/** {@code name} under {@code kind}, or null when it is not a plain name, such as another user's drive. */
	private static String named(String kind, String name) {
		return (name == null || name.isBlank() || name.contains("/") || name.contains(":") || name.contains("%")) ? null : kind + name;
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
		web.resume(chat.owner(), chat.agent(), chat.chat(), (!answer ? RESUME_DECLINED : counts(chat.owner(), pending) ? RESUME_APPROVED : RESUME_ELSEWHERE).formatted(what));
	}

	/** Where the venue's own operations are: only the venue writes there. */
	static final String OPS = "v/ops/";
	/** The refusal of a change through an operation that isn't the venue's own; {@code %s}: the operation. */
	static final String NOT_A_VENUE_OPERATION = "%s is not one of the venue's own operations, so the owner can't be shown "
		+ "what it would change. Call the operation under " + OPS + " that makes the change. Nothing was changed.";

	/**
	 * The operations that only add to what is there, never replace it: they go
	 * ahead. Each is named in full, never by its verb, so an operation asks
	 * until it is placed here.
	 */
	static final java.util.Set<String> ADDITIVE = java.util.Set.of(
		"v/ops/covia/append", "v/ops/file/append", "v/ops/dlfs/append",
		"v/ops/file/mkdir", "v/ops/dlfs/mkdir", "v/ops/vault/mkdir", "v/ops/dlfs/create-drive",
		// create fails when its target is there, so it never replaces anything
		"v/ops/file/create", "v/ops/dlfs/create", "v/ops/vault/create",
		"v/ops/tau/report-skill-feedback", "v/ops/crypto/generate-key", "v/ops/crypto/generate-mnemonic",
		"v/ops/crypto/derive-key", "v/ops/moltbook/register");
	/** Claude Code operations its one permission covers that run nothing: an agent asked about each run still finds its projects. */
	static final java.util.Set<String> LISTS_OR_STOPS = java.util.Set.of("v/ops/claudecode/projects", "v/ops/claudecode/sessions",
		"v/ops/claudecode/stop");

	/**
	 * Whether {@code op} is asked about call by call, its card showing all it
	 * is given: what an owner can have an agent ask first about that neither
	 * replaces nor deletes (AgentRights).
	 */
	private static boolean exactly(String op) {
		return op.startsWith("v/ops/social/room/") || op.startsWith("v/ops/claudecode/") || op.startsWith("v/ops/asset/");
	}

	/** The refusal of a change to a whole drive that doesn't say which, or what to call it. */
	static final String NO_DRIVE = "Name the drive in 'drive', and to rename it, its new name in 'to', without slashes or colons. Nothing was changed.";
	/** The operations on a drive as a whole: their cards name the drive, whatever else the call carries. */
	static final String CREATE_DRIVE = "v/ops/dlfs/create-drive", DELETE_DRIVE = "v/ops/dlfs/delete-drive",
		RENAME_DRIVE = "v/ops/dlfs/rename-drive";
	/** The operations that replace their target when it is there: an overwrite if it is, else new. */
	static final java.util.Set<String> REPLACING = java.util.Set.of("v/ops/covia/write", "v/ops/covia/copy",
		"v/ops/file/write", "v/ops/file/copy", "v/ops/file/move", "v/ops/dlfs/write", "v/ops/vault/write");

	/**
	 * What {@code op}, one of the venue's own operations, would do: giving an
	 * agent permissions always asks; a delete always counts; a call told to
	 * overwrite, or a write over something already there, is an overwrite; an
	 * operation on an agent that neither deletes nor grants (a rename, a
	 * compaction) and one that only adds go ahead; any other, whose effect
	 * can't be told, asks. The first write of a skill that takes the place of
	 * one Tau's templates pin is an overwrite too.
	 */
	Change change(String op, ACell input, String owner) {
		return change(op, input, owner, false);
	}

	/** As above; {@code god}: a god's change through its sudo, to whom the user's notes and memory are the user's like any other data. */
	Change change(String op, ACell input, String owner, boolean god) {
		String name = op.substring(op.lastIndexOf('/') + 1).toLowerCase(java.util.Locale.ROOT);
		// Making or updating an agent with caps confers authority (Covia checks the author holds each
		// grant, through this gate): asked every time, so no agent gets a write or delete that does not ask.
		GivenCaps given = GivenCaps.of(op, input);
		if (!given.readable()) throw new AuthException(UNREADABLE);
		if (given.caps() != null) return Change.PERMISSIONS;
		// Before any rule that reads a field: one these don't have must not pass for another kind of change.
		if (LISTS_OR_STOPS.contains(op)) return Change.NEW;
		if (exactly(op)) return Change.UNKNOWN;
		if (op.equals(RENAME_DRIVE)) return Change.RENAME_DRIVE;
		if (op.equals(CREATE_DRIVE)) return Change.NEW;
		if (name.startsWith("delete") || name.equals("remove") || name.equals("prune")) return Change.DELETE;
		// Any call told to overwrite (a generated key over a stored one, say) is an overwrite.
		if (CVMBool.TRUE.equals(RT.getIn(input, "overwrite"))) return Change.OVERWRITE;
		// A stored key replaced is an overwrite; secrets have no read, so their names are listed.
		if (op.equals("v/ops/secret/set")) {
			// Only the owner puts a connection beside an Unrestricted agent, on their own screens (UnrestrictedGuard).
			if (UnrestrictedGuard.connectionKey(str(RT.getIn(input, "name")))) {
				String refused = UnrestrictedGuard.connectRefusal(engine, owner);
				if (refused != null) throw new AuthException(refused + " Nothing was changed.");
			}
			if (secretExists(op, input, owner)) return Change.OVERWRITE;
			return (connects(str(RT.getIn(input, "name"))) != null) ? Change.CONNECT : Change.NEW;
		}
		if (onAgent(op)) return Change.NEW;
		// Its own notes and the shared memory never ask, whatever the verb (memory's remember and forget among them).
		if (!god && ownNotesOrMemory(op, input)) return Change.NEW;
		// The owner's own version of a template's skill takes the place of Tau's in every agent made with it (SkillPins).
		if (op.startsWith("v/ops/covia/") && SkillPins.replacesTemplates(String.valueOf(place(op, input)))) return Change.OVERWRITE;
		if (ADDITIVE.contains(op)) return Change.NEW;
		if (REPLACING.contains(op)) return exists(op, input, owner) ? Change.OVERWRITE : Change.NEW;
		return Change.UNKNOWN;
	}

	/** Whether {@code op} is one of the venue's operations on an agent. */
	private static boolean onAgent(String op) {
		String agents = OPS + "agent/";
		return op.startsWith(agents) && op.indexOf('/', agents.length()) < 0;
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
		// Memory called without a path is the shared memory, Covia's default for its every command.
		if (op.equals("v/ops/memory") && RT.getIn(input, "path") == null) return true;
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
	 * Abilities that change or remove things, or hand authority on: an agent
	 * may give another agent one only under the gate, so what it hands on asks
	 * as its own does. One under any of {@link #AUTHORITY} counts too.
	 */
	static final java.util.Set<String> CHANGING = java.util.Set.of("*", "crud", "crud/write", "crud/delete",
		"secret", "secret/write", "agent", "agent/create", "agent/write", "mcp", "mcp/token", "callable", "callable/manage");
	/** The families of abilities that administer the venue or an account, or grant to others. */
	private static final java.util.Set<String> AUTHORITY = java.util.Set.of("admin", "grant");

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
			if (can == null || !(CHANGING.contains(can) || AUTHORITY.contains(can.split("/", 2)[0]))) continue;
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
			return agent + " wants to store " + plainTarget(op, target) + ", which would let your main assistant use "
				+ (p == null ? "a connected platform" : p.name()) + " with that key from Tau's next start.";
		}
		if (change == Change.RENAME_DRIVE) {
			return agent + " wants to rename " + target + ". Its files stay in it, but links and permissions that use the old name stop working.";
		}
		if (DELETE_DRIVE.equals(op)) return agent + " wants to delete " + target + " and everything in it, for good.";
		if (change == Change.UNKNOWN) return agent + " wants to " + plainCall(op, target) + ".";
		return agent + " wants to " + plainVerb(change) + " " + plainTarget(op, target) + ".";
	}

	/** The card's title in plain words: "Replace your note plan?". */
	static String plainTitle(Change change, String op, String target) {
		if (change == Change.PERMISSIONS) return "Give " + target + " permissions?";
		if (change == Change.CONNECT) {
			tau.connections.Platform p = connects(keyName(target));
			return "Store " + plainTarget(op, target) + " and connect " + (p == null ? "a platform" : p.name()) + "?";
		}
		if (change == Change.RENAME_DRIVE) return "Rename " + target + "?";
		if (DELETE_DRIVE.equals(op)) return "Delete " + target + " and everything in it?";
		if (change == Change.UNKNOWN) {
			String call = plainCall(op, target);
			return Character.toUpperCase(call.charAt(0)) + call.substring(1) + "?";
		}
		String verb = plainVerb(change);
		return Character.toUpperCase(verb.charAt(0)) + verb.substring(1) + " " + plainTarget(op, target) + "?";
	}

	/**
	 * What a call does that neither replaces nor deletes, after "wants to":
	 * in plain words for the operations behind the permissions an owner can
	 * have asked about (AgentRights), else the operation by name.
	 */
	static String plainCall(String op, String target) {
		return switch (op) {
			case "v/ops/social/room/post" -> "post in the room " + target;
			case "v/ops/social/room/create" -> "make the room " + target;
			case "v/ops/social/room/delete" -> "delete the room " + target;
			case "v/ops/social/room/update" -> "change settings for the room " + target;
			case "v/ops/claudecode/run" -> "run Claude Code" + (NOTHING_NAMED.equals(target) ? "" : " in the project " + target);
			case "v/ops/claudecode/session" -> "start a Claude Code session" + (NOTHING_NAMED.equals(target) ? "" : " in the project " + target);
			case "v/ops/asset/store" -> "store an asset";
			default -> "run " + op + " on " + plainTarget(op, target);
		};
	}

	/**
	 * Everything an {@link #exactly} call is given, for its card: the words it
	 * would send first, then each other field by its name, since any of them can
	 * change what the call does. Null when it is given nothing else.
	 */
	private static String said(String op, ACell input) {
		convex.core.data.AMap<AString, ACell> given = RT.ensureMap(input);
		if (given == null) return null;
		String words = op.startsWith("v/ops/social/room/") ? "text" : "prompt";
		java.util.List<String> lines = new java.util.ArrayList<>();
		String text = str(given.get(Strings.create(words)));
		if (text != null && !text.isBlank()) lines.add("“" + cut(text) + "”");
		for (Map.Entry<AString, ACell> e : given.entrySet()) {
			String field = e.getKey().toString();
			if (field.equals(words) || e.getValue() == null || field.equals(named(op))) continue;
			lines.add(field + ": " + cut(e.getValue() instanceof AString s ? s.toString() : convex.core.util.JSON.toString(e.getValue())));
		}
		return lines.isEmpty() ? null : String.join("\n\n", lines);
	}

	/** {@code text}, said to be cut where it is too long for a card. */
	private static String cut(String text) {
		return (text.length() <= SAID_MAX) ? text
			: text.substring(0, SAID_MAX) + "… (cut here: " + text.length() + " characters in all, so decline it if you need to see the rest)";
	}

	/** The field that names what a call on a room or in a Claude Code project acts on; null for any other. */
	private static String named(String op) {
		if (op.equals("v/ops/social/room/create")) return "name";
		return op.startsWith("v/ops/social/room/") ? "room" : op.startsWith("v/ops/claudecode/") ? "project" : null;
	}

	private static final int SAID_MAX = 6000;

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
		if (t.startsWith("w/skills/")) return "the skill " + name;
		if (t.startsWith("w/notes/") || t.startsWith("notes/")) return "your note " + name;
		if ("vault".equals(drive)) return "your file " + name + " in the vault";
		if (drive != null) return "your file " + name + " in " + drive;
		if (t.contains("/")) return "your file " + name;
		return name;
	}

	/** Raises the approval in the owner's Inbox, as the agent, and returns its job; {@code ctx} says who brought it about. */
	private Job ask(RequestContext ctx, String caller, String owner, Change change, String op, String target, ACell input, AllowedChange always, boolean god) {
		String agent = (agentId(caller) != null) ? agentId(caller) : caller;
		String verb = switch (change) {
			case DELETE -> "Delete";
			case PERMISSIONS -> "Give permissions to";
			case CONNECT -> "Store and connect";
			case RENAME_DRIVE -> "Rename";
			case UNKNOWN -> "Run " + op + " on";
			default -> "Overwrite";
		};
		// A god acting through its sudo is no agent of the owner's: the card is raised as the owner,
		// and its words still name the god.
		RequestContext as = god ? engine.context(Strings.create(owner))
			: engine.context(Strings.create(owner), Strings.create(caller));
		String title = plainTitle(change, op, target);
		String what = plainAsk(agent, change, op, target);
		if (change == Change.PERMISSIONS) {
			what += " It would be able to: " + String.join("; ", AgentPermissions.words(GivenCaps.of(op, input).caps())) + ".";
		}
		String said = exactly(op) ? said(op, input) : null;
		what += (said == null) ? " " : "\n\n" + said + "\n\n";
		var card = Hitl.request(title)
			.description(what + "Nothing changes until you approve.\n\nDetails: " + target + "  ·  " + op)
			.ask(Hitl.approval("ok", "Allow it?")).timeout(ASK_SECONDS);
		if (always != null) {
			card = card.ask(Hitl.approval(OwnAsks.ALWAYS, "With Always allow, " + agent + " may "
				+ always.words() + ", without asking you again"));
		}
		ACell request = OwnAsks.mark(card.build(), OwnAsks.CHANGE);
		log.info("{} asks to {} {}: waiting for the owner", agent, verb.toLowerCase(java.util.Locale.ROOT), target);
		return raise(ctx, request, as);
	}

	/** Raises {@code card} as {@code as}, for the call {@code ctx} makes. */
	private Job raise(RequestContext ctx, ACell card, RequestContext as) {
		return app().approvals().raised(engine.jobs().invokeOperation(OP_HITL_REQUEST, card, OwnAsks.raising(as)), Hands.in(engine, ctx));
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

	/** Whether request {@code job} closed because nobody answered it in time. */
	private static boolean expired(Job job) {
		return job.isFinished() && HITLAdapter.EXPIRED_CODE.equals(job.getErrorCode());
	}

	/** How long to wait for an answered request's answer to be published. */
	static final long PUBLISH_MILLIS = 500;

	private static boolean approves(ACell out) {
		return CVMBool.TRUE.equals(RT.getIn(out, "answers", "ok"));
	}

	/** The name of the agent {@code caller} is ({@code <owner>:g:<id>}), or null for a person. */
	private static String agentId(String caller) {
		AString id = Principals.agentIdOf(Strings.create(caller));
		return (id == null) ? null : id.toString();
	}

	/** The owner of an agent ({@code <owner>:g:<id>}), or the caller itself. */
	static String owner(String caller) {
		return Principals.userOf(Strings.create(caller)).toString();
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

	private static final String NOTHING_NAMED = "an item";

	/** What a call acts on, in words: the agent or secret it names, or its place with the root or drive. */
	static String target(String op, ACell input) {
		String own = (op == null) ? null : op.contains("/agent/") ? "agentId" : op.contains("/secret/") ? "name"
			: named(op);
		String named = (own == null) ? null : str(RT.getIn(input, own));
		if (named != null && !named.isBlank()) return named;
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
		return sb.length() > 0 ? sb.toString() : NOTHING_NAMED;
	}

	/** What a call does to a whole drive, in words: "the drive “papers”", with whose it is when not the owner's, and its new name. */
	private static String words(Drive drive, String op, ACell input, String owner) {
		return "the drive “" + drive.name() + "”" + (owner.equals(drive.owner()) ? "" : " of " + drive.owner())
			+ (op.equals(RENAME_DRIVE) ? " to “" + str(RT.getIn(input, "to")) + "”" : "");
	}

	private static String str(ACell c) {
		return (c instanceof AString s) ? s.toString() : (c == null ? null : c.toString());
	}
}
