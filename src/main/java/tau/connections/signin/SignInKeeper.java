package tau.connections.signin;

import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.AString;
import covia.venue.Engine;
import tau.EmbeddedVenue;
import tau.connections.McpServersAdapter;

/**
 * Sign-in as the running app holds it, one per venue launch
 * (docs/CONNECTIONS.md, "Signing in"): the {@link SignIn} over the owner's
 * sealed MCP tokens ({@link Secrets}), its Inbox {@link Notices}, and the 401 renewal for Tau's MCP
 * servers operations. {@link #resume} schedules every signed-in connection's
 * next refresh, and is called whenever the owner's store opens (launch and
 * unlock), after taking up the sign-in notices an earlier run left open
 * ({@link Notices#adopt}). {@link #close} stops all of it when the venue closes.
 */
public final class SignInKeeper implements AutoCloseable {

	private static final Logger log = LoggerFactory.getLogger(SignInKeeper.class);

	/** How long a call that saw a 401 waits for the renewal before failing as it was. */
	static final long RENEW_WAIT_SECONDS = 20;

	private final SignIn signIn;
	private final Notices notices;
	private final McpServersAdapter adapter;
	private final Supplier<String> owner;
	private final McpServersAdapter.Renewer renewer = this::renew;

	/**
	 * The keeper for {@code venue}, for the person {@code owner} names at each
	 * call (null while locked). {@code onYes} gets a connection's id when the
	 * owner answers its notice with yes; the app opens its card there.
	 */
	public static SignInKeeper start(EmbeddedVenue venue, Supplier<String> owner, Consumer<String> onYes) {
		return new SignInKeeper(new SignIn(Secrets.of(venue, owner), venue.engine()), venue.engine(), venue.mcpServers(), owner, onYes);
	}

	SignInKeeper(SignIn signIn, Engine engine, McpServersAdapter adapter, Supplier<String> owner, Consumer<String> onYes) {
		this.signIn = signIn;
		this.owner = owner;
		this.adapter = adapter;
		this.notices = new Notices(engine, owner, onYes);
		signIn.addListener(notices);
		if (adapter != null) adapter.renewWith(renewer);
	}

	/** The sign-in, for the MCP servers tab. */
	public SignIn signIn() {
		return signIn;
	}

	/** Schedules every signed-in connection's next refresh: at launch and at unlock, once the owner's store is open. */
	public void resume() {
		if (owner.get() == null) return;
		try {
			// The last run's notices first, so a lapse the resume finds raises no second one.
			notices.adopt(Notices.Lookup.of(signIn));
		} catch (RuntimeException e) {
			log.warn("Couldn't take up the last run's sign-in notices: {}", e.getClass().getSimpleName());
		}
		try {
			signIn.resume();
		} catch (RuntimeException e) {
			log.warn("Couldn't resume the signed-in connections: {}", e.getClass().getSimpleName());
		}
	}

	/** Whether the token in {@code secret} is one a browser sign-in keeps fresh. */
	public boolean signedIn(String secret) {
		return secret != null && owner.get() != null && signIn.connectionFor(secret) != null;
	}

	/** The renewal for a 401: only the owner's own secrets, only a signed-in one, waiting a bounded time. */
	boolean renew(AString who, String secret) {
		String did = owner.get();
		if (did == null || who == null || !did.equals(who.toString())) return false;
		String id = signIn.connectionFor(secret);
		if (id == null) return false;
		try {
			SignIn.Status s = signIn.unauthorised(id).get(RENEW_WAIT_SECONDS, TimeUnit.SECONDS);
			return s.state() == SignIn.State.CONNECTED;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		} catch (Exception e) {
			return false;
		}
	}

	/** Notices raised so far: for tests. */
	Notices notices() {
		return notices;
	}

	@Override
	public void close() {
		if (adapter != null) adapter.renewWith(null);
		signIn.removeListener(notices);
		signIn.close();
	}
}
