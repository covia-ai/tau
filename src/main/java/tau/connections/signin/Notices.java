package tau.connections.signin;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.Strings;
import covia.venue.Engine;
import tau.Notifications;
import tau.OwnAsks;

/**
 * The Inbox notice for a connection that needs signing in again: one per
 * connection each time it moves into that state, and gone once it is signed
 * in again. Its button opens the connection's card and starts the sign-in
 * there, since signing in needs the owner at the browser. It names the
 * provider and never a token.
 */
public final class Notices implements SignIn.Listener {

	private static final Logger log = LoggerFactory.getLogger(Notices.class);

	/** What a request from before Tau had notices records of its connection, in Tau's mark on it. */
	static final String CONNECTION = "connection";
	/** The line such a request is closed with, whether or not a notice takes its place. */
	static final String REPLACED = "No longer needed: Tau now tells you about sign-ins without asking a question.";

	private final Engine engine;
	private final Supplier<String> owner;
	/** Connections told of in the current spell of needing a sign-in, with the inbox each notice is in. */
	private final Map<String, String> raised = new ConcurrentHashMap<>();

	public Notices(Engine engine, Supplier<String> owner) {
		this.engine = engine;
		this.owner = owner;
	}

	/** The notice's title for {@code provider}. */
	static String title(String provider) {
		return "Sign in to " + provider + " again";
	}

	private static String key(String id) {
		return "signin:" + id;
	}

	@Override
	public void changed(SignIn.Status s) {
		if (s.state() != SignIn.State.NEEDS_SIGN_IN) {
			// The inbox it was put in: Tau may be locked by now, and the notice goes all the same.
			String told = raised.remove(s.id());
			if (told != null) withdraw(told, s.id());
			return;
		}
		String did = owner.get();
		if (did == null || raised.putIfAbsent(s.id(), did) != null) return;
		String provider = (s.provider() == null) ? "this connection" : s.provider();
		try {
			boolean told = Notifications.raise(engine, did, new Notifications.Raise(Notifications.Kind.FIX, key(s.id()), title(provider),
				s.words() + " Your agent can't use " + provider + " until you do. Signing in opens your browser.")
				.with(Notifications.CONNECTION, s.id()).with(Notifications.ACTION, "Sign in…"));
			if (told) log.info("Told the owner to sign in to {} again", provider);
			else raised.remove(s.id());
		} catch (RuntimeException e) {
			raised.remove(s.id());
			log.warn("Couldn't raise the sign-in notice for {}: {}", provider, e.getClass().getSimpleName());
		}
	}

	private void withdraw(String did, String id) {
		try {
			Notifications.withdraw(engine, did, key(id));
		} catch (RuntimeException e) {
			log.warn("Couldn't take back the sign-in notice for {}: {}", id, e.getClass().getSimpleName());
		}
	}

	/**
	 * Takes up the notices an earlier run raised (docs/INBOX.md, "After a
	 * restart"): one whose connection still needs signing in stands, and no
	 * second is raised for it; one whose connection no longer does, or is gone,
	 * is taken back. A request from before Tau had notices is closed, with a
	 * notice in its place where one is still needed. Run when the owner's store
	 * opens, before the sign-ins resume. Returns how many stand.
	 */
	public int adopt(Lookup connections) {
		String did = owner.get();
		if (did == null) return 0;
		int standing = 0;
		for (Notifications.Notice n : new Notifications.Source(engine, did, did).project().notices()) {
			String id = n.connection();
			if (id == null) continue;
			if (needed(connections.apply(id))) {
				raised.putIfAbsent(id, did);
				standing++;
			} else {
				raised.remove(id);
				withdraw(did, id);
			}
		}
		Set<String> asked = new HashSet<>();
		for (OwnAsks.Open o : OwnAsks.open(engine, Strings.create(did))) {
			if (!OwnAsks.SIGNIN.equals(o.kind())) continue;
			String id = connection(o, connections);
			if (id != null) asked.add(id);
			OwnAsks.close(engine, o.inbox(), o.id(), REPLACED);
		}
		for (String id : asked) {
			SignIn.Status s = connections.apply(id);
			if (needed(s)) changed(s);
		}
		return standing;
	}

	private static boolean needed(SignIn.Status s) {
		return s != null && s.state() == SignIn.State.NEEDS_SIGN_IN;
	}

	/**
	 * The connection an old request is for: the one it records, or for one from
	 * before it recorded any, the connection needing a sign-in whose provider
	 * its title names.
	 */
	private static String connection(OwnAsks.Open o, Lookup connections) {
		String id = o.marked(CONNECTION);
		if (id != null) return id;
		for (SignIn.Status s : connections.all()) {
			if (needed(s) && s.provider() != null && title(s.provider()).equals(o.title())) return s.id();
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
}
