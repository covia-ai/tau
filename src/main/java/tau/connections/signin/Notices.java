package tau.connections.signin;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.prim.CVMBool;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.grid.Job;
import covia.grid.Status;
import covia.grid.hitl.Hitl;
import covia.venue.Engine;
import covia.venue.RequestContext;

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

	private final Engine engine;
	private final Supplier<String> owner;
	private final Consumer<String> onYes;
	/** Connections with a notice already raised for the current spell of needing a sign-in. */
	private final Set<String> raisedFor = ConcurrentHashMap.newKeySet();
	private final Map<String, Job> jobs = new ConcurrentHashMap<>();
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
			if (open != null && !open.isFinished()) open.cancel("Signed in again");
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
		try {
			Job job = engine.jobs().invokeOperation(OP_HITL_REQUEST, request, RequestContext.of(Strings.create(did)));
			jobs.put(s.id(), job);
			CompletableFuture<Void> raised = lastRaised;
			job.subscribe(j -> {
				if (Status.INPUT_REQUIRED.equals(j.getStatus()) || j.isFinished()) raised.complete(null);
			});
			if (Status.INPUT_REQUIRED.equals(job.getStatus()) || job.isFinished()) raised.complete(null);
			job.future().thenAccept(out -> {
				if (CVMBool.TRUE.equals(RT.getIn(out, "answers", "signin"))) onYes.accept(s.id());
			});
			log.info("Asked the owner to sign in to {} again", provider);
		} catch (RuntimeException e) {
			raisedFor.remove(s.id());
			log.warn("Couldn't raise the sign-in notice for {}: {}", provider, e.getClass().getSimpleName());
		}
	}

	/** Completes once the latest notice is in the Inbox: for tests. */
	CompletableFuture<Void> raised() {
		return lastRaised;
	}
}
