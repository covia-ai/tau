package tau.connections.signin;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.Blob;
import convex.core.data.prim.CVMBool;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.grid.Job;
import covia.grid.Status;
import covia.grid.hitl.Hitl;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.OwnAsks;

/**
 * The Inbox notice for a connection that needs signing in again: one per
 * connection each time it moves into that state, raised in the owner's own
 * inbox as the owner, asking whether to sign in now. A yes calls
 * {@code onYes} with the connection's id (the app opens its card and starts
 * the sign-in there; signing in needs the owner at the browser, so the
 * notice never does it by itself). It names the provider and never a token.
 */
public final class Notices implements SignIn.Listener {

	private static final Logger log = LoggerFactory.getLogger(Notices.class);

	static final String OP_HITL_REQUEST = "v/ops/hitl/request";
	/** How long a notice stands unanswered: a week, then it expires and the card still says so. */
	static final long EXPIRES_SECONDS = 7L * 24 * 3600;
	/** What a notice records of its connection, in Tau's mark on the request. */
	static final String CONNECTION = "connection";
	/** The line a notice is closed with once its connection is signed in again. */
	static final String SIGNED_IN = "No longer needed: signed in again.";
	/** The line a notice from an earlier run is closed with when another notice asks the same. */
	static final String REPLACED = "No longer needed: a newer notice asks to sign in to this connection.";
	/** The line a notice from an earlier run is closed with when its connection no longer needs signing in. */
	static final String GONE = "No longer needed: this connection no longer needs signing in, or has been removed.";

	private final Engine engine;
	private final Supplier<String> owner;
	private final Consumer<String> onYes;
	/** Connections with a notice already raised for the current spell of needing a sign-in. */
	private final Set<String> raisedFor = ConcurrentHashMap.newKeySet();
	private final Map<String, Job> jobs = new ConcurrentHashMap<>();
	/** Notices from an earlier run already taken up or closed by {@link #adopt}. */
	private final Set<Blob> adopted = ConcurrentHashMap.newKeySet();
	private volatile CompletableFuture<Void> lastRaised = new CompletableFuture<>();

	public Notices(Engine engine, Supplier<String> owner, Consumer<String> onYes) {
		this.engine = engine;
		this.owner = owner;
		this.onYes = (onYes == null) ? id -> {
		} : onYes;
	}

	public Notices(Engine engine, Supplier<String> owner) {
		this(engine, owner, null);
	}

	/** The notice's title for {@code provider}. */
	static String title(String provider) {
		return "Sign in to " + provider + " again";
	}

	@Override
	public void changed(SignIn.Status s) {
		if (s.state() != SignIn.State.NEEDS_SIGN_IN) {
			raisedFor.remove(s.id());
			Job open = jobs.remove(s.id());
			if (open != null && !open.isFinished()) close(open, SIGNED_IN);
			return;
		}
		if (!raisedFor.add(s.id())) return;
		String did = owner.get();
		if (did == null) return;
		String provider = (s.provider() == null) ? "this connection" : s.provider();
		ACell request = Hitl.request(title(provider))
			.description(s.words() + " Your agent can't use " + provider + " until you do. Signing in opens your browser.")
			.ask(Hitl.approval("signin", "Open " + provider + " in Settings to sign in now?"))
			.timeout(EXPIRES_SECONDS)
			.build();
		request = OwnAsks.mark(request, OwnAsks.SIGNIN, CONNECTION, s.id());
		try {
			Job job = engine.jobs().invokeOperation(OP_HITL_REQUEST, request, RequestContext.of(Strings.create(did)));
			jobs.put(s.id(), job);
			adopted.add(job.getID()); // this run's own: a later adopt leaves it be
			CompletableFuture<Void> raised = lastRaised;
			job.subscribe(j -> {
				if (Status.INPUT_REQUIRED.equals(j.getStatus()) || j.isFinished()) raised.complete(null);
			});
			if (Status.INPUT_REQUIRED.equals(job.getStatus()) || job.isFinished()) raised.complete(null);
			listen(s.id(), job);
			log.info("Asked the owner to sign in to {} again", provider);
		} catch (RuntimeException e) {
			raisedFor.remove(s.id());
			log.warn("Couldn't raise the sign-in notice for {}: {}", provider, e.getClass().getSimpleName());
		}
	}

	/** A yes to {@code job}'s notice opens connection {@code id}'s sign-in. */
	private void listen(String id, Job job) {
		job.future().thenAccept(out -> {
			if (CVMBool.TRUE.equals(RT.getIn(out, "answers", "signin"))) onYes.accept(id);
		});
	}

	/**
	 * Takes up the notices an earlier run raised and left open (docs/INBOX.md,
	 * "After a restart"), from what each records: a connection that still
	 * needs signing in has its notice listened to again, so a yes opens its
	 * sign-in as before and signing in withdraws it; one that no longer does,
	 * or is gone, has its notice closed as no longer needed. Run when the
	 * owner's store opens, before the sign-ins resume; a notice already taken
	 * up is left alone. Returns how many were taken up.
	 */
	public int adopt(Function<String, SignIn.Status> status) {
		String did = owner.get();
		if (did == null) return 0;
		int n = 0;
		for (OwnAsks.Open o : OwnAsks.open(engine, Strings.create(did))) {
			if (!OwnAsks.SIGNIN.equals(o.kind()) || !adopted.add(o.id())) continue;
			Job job = engine.jobs().getJob(o.id());
			String id = connection(o, status);
			SignIn.Status s = (id == null) ? null : status.apply(id);
			if (s == null || s.state() != SignIn.State.NEEDS_SIGN_IN) {
				OwnAsks.close(engine, o.inbox(), o.id(), (s != null && s.state() == SignIn.State.CONNECTED) ? SIGNED_IN : GONE);
				continue;
			}
			if (job == null || job.isFinished() || jobs.containsKey(id)) {
				// Nothing to listen to, or another notice asks already: this one gives way to a live one.
				OwnAsks.close(engine, o.inbox(), o.id(), REPLACED);
				if (!jobs.containsKey(id)) {
					raisedFor.remove(id);
					changed(s);
				}
				continue;
			}
			raisedFor.add(id);
			jobs.put(id, job);
			listen(id, job);
			n++;
		}
		if (n > 0) log.info("Took up {} sign-in notice(s) from the last run", n);
		return n;
	}

	/**
	 * The connection a notice is for: the one it records, or for a notice from
	 * before it recorded one, the connection needing a sign-in whose provider
	 * its title names.
	 */
	private static String connection(OwnAsks.Open o, Function<String, SignIn.Status> status) {
		String id = o.marked(CONNECTION);
		if (id != null) return id;
		if (!(status instanceof Lookup all)) return null;
		for (SignIn.Status s : all.all()) {
			if (s.state() == SignIn.State.NEEDS_SIGN_IN && s.provider() != null && title(s.provider()).equals(o.title())) {
				return s.id();
			}
		}
		return null;
	}

	/** Where each connection stands, and every connection: what {@link #adopt} reads from the sign-in. */
	public interface Lookup extends Function<String, SignIn.Status> {
		List<SignIn.Status> all();

		static Lookup of(SignIn signIn) {
			return new Lookup() {
				@Override
				public SignIn.Status apply(String id) {
					return signIn.status(id);
				}

				@Override
				public List<SignIn.Status> all() {
					return signIn.all();
				}
			};
		}
	}

	private void close(Job job, String reason) {
		// The notice is in the owner's own inbox; while locked, the job alone is cancelled, which withdraws it.
		String did = owner.get();
		if (did == null) job.cancel(reason);
		else OwnAsks.close(engine, Strings.create(did), job.getID(), reason);
	}

	/** Completes once the latest notice is in the Inbox: for tests. */
	CompletableFuture<Void> raised() {
		return lastRaised;
	}
}
