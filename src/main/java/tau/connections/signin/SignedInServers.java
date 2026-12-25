package tau.connections.signin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

/**
 * The other half of the seam: what sign-in needs from the MCP servers tab
 * once it holds a token. A signed-in server is an ordinary Tau MCP server
 * (docs/CONNECTIONS.md, "MCP servers") whose bearer secret sign-in keeps
 * fresh: the tab records it, tests it and switches its tools as for any
 * other; sign-in owns the token. No agent is granted the bearer secret, its
 * address or the sealed record: agents reach the server only through Tau's
 * own operations, which take the token from the record as the owner.
 *
 * <p>{@link #signInAndAdd} checks first that nothing the owner already has
 * would be overwritten, signs in, then hands each server to {@link #add}. A
 * first sign-in where no server could be added is signed out again, so
 * nothing half-added stays; each server that couldn't be added keeps its own
 * reason. Signing in again with fewer servers (Google with fewer services)
 * removes the dropped ones.</p>
 */
public interface SignedInServers {

	/**
	 * Records (or, signing in again, refreshes) the MCP server {@code name}
	 * titled {@code label} at {@code url}, whose token is already in
	 * {@code bearerSecret}, after testing it with that token. Its tools start
	 * with the same switches as a server added with a pasted token, and keep
	 * the owner's own switches when it is there already. Blocks. Returns null
	 * when done, else why not, in words to show.
	 */
	String add(String name, String label, String url, String bearerSecret);

	/** Whether there is a server called {@code name}. */
	boolean exists(String name);

	/** The secret server {@code name}'s token is in, or null (no such server, or none). */
	String secretOf(String name);

	/** The servers whose token is in {@code secret}. */
	List<String> namesUsing(String secret);

	/** Forgets server {@code name}: its record and its switches, so no agent can use it. */
	void forget(String name);

	/** Why no sign-in may start now (the assistant is Unrestricted, say), or null. */
	default String refusal() {
		return null;
	}

	/** One server to add once signed in: its name, its title, its address and the secret its token goes in. */
	record Server(String name, String label, String url, String bearerSecret) {
	}

	/** What a sign-in added: the servers added, each that wasn't with its reason, and those removed as no longer chosen. */
	record Added(List<String> added, Map<String, String> failed, List<String> removed) {
	}

	/** No server could be added: each one's reason, in order. */
	final class NotAdded extends IllegalStateException {
		private static final long serialVersionUID = 1L;
		private final transient Map<String, String> failed;

		public NotAdded(Map<String, String> failed) {
			super(String.join(" ", failed.values()));
			this.failed = Map.copyOf(failed);
		}

		public Map<String, String> failed() {
			return failed;
		}
	}

	/** A connection under way: the sign-in (to cancel or follow; null when refused before it began) and its outcome. */
	record Connecting(SignIn.Attempt attempt, CompletableFuture<Added> added) {
		public void cancel() {
			if (attempt != null) attempt.cancel();
		}
	}

	/**
	 * Why signing in with {@code request} to add {@code each} would overwrite
	 * something the owner already has, or null. A server of the same name
	 * that this sign-in did not make (one added with a pasted token, say) is
	 * never replaced: its token would be overwritten before the add.
	 */
	static String problem(SignIn signIn, SignedInServers servers, SignIn.Request request, List<Server> each) {
		String refused = servers.refusal();
		if (refused != null) return refused;
		List<String> before = signIn.status(request.id()).bearerSecrets();
		for (Server srv : each) {
			if (!servers.exists(srv.name())) continue;
			boolean ours = before.contains(srv.bearerSecret()) && srv.bearerSecret().equals(servers.secretOf(srv.name()));
			if (!ours) {
				return "You already have a server called " + srv.name() + ". Remove it first to sign in to "
					+ request.provider() + " instead.";
			}
		}
		return null;
	}

	/**
	 * Signs in with {@code request}, then adds each of {@code each} through
	 * {@code servers}, and removes the servers an earlier sign-in for the same
	 * connection had and this one doesn't. When none could be added on a
	 * first sign-in, signs out again; either way it then fails with
	 * {@link NotAdded}, holding every reason.
	 */
	static Connecting signInAndAdd(SignIn signIn, SignedInServers servers, SignIn.Request request, List<Server> each,
		Consumer<SignIn.Progress> progress) {
		String problem = problem(signIn, servers, request, each);
		if (problem != null) return new Connecting(null, CompletableFuture.failedFuture(new IllegalStateException(problem)));
		SignIn.Status before = signIn.status(request.id());
		SignIn.Attempt a = signIn.start(request, progress);
		return new Connecting(a, a.result().thenApplyAsync(s -> {
			List<String> added = new ArrayList<>();
			Map<String, String> failed = new LinkedHashMap<>();
			for (Server srv : each) {
				String why;
				try {
					why = servers.add(srv.name(), srv.label(), srv.url(), srv.bearerSecret());
				} catch (RuntimeException e) {
					why = "Couldn't add it.";
				}
				if (why == null) added.add(srv.name());
				else failed.put(srv.label() == null ? srv.name() : srv.label(), why); // as the owner knows it
			}
			// A server the earlier sign-in kept and this one doesn't: sign-in has deleted its secret; forget its record.
			List<String> removed = new ArrayList<>();
			for (String b : before.bearerSecrets()) {
				if (request.bearerSecrets().contains(b)) continue;
				for (String n : servers.namesUsing(b)) {
					servers.forget(n);
					removed.add(n);
				}
			}
			if (added.isEmpty()) {
				if (before.state() == SignIn.State.NOT_CONNECTED) signIn.disconnect(request.id());
				throw new CompletionException(new NotAdded(failed));
			}
			return new Added(List.copyOf(added), Map.copyOf(failed), List.copyOf(removed));
		}, work -> Thread.ofVirtual().start(work)));
	}

	/** Signs in to {@code p} with one click, then adds its server. */
	static Connecting connect(SignIn signIn, SignedInServers servers, Providers.Provider p, Consumer<SignIn.Progress> progress) {
		return signInAndAdd(signIn, servers, p.request(), List.of(new Server(p.id(), p.name(), p.url(), p.bearerSecret())),
			progress);
	}

	/** Signs in to Google once with the owner's client, then adds a server for each chosen service and removes the rest. */
	static Connecting google(SignIn signIn, SignedInServers servers, String clientId, String secret, Set<Google.Service> services,
		boolean allowChanges, Consumer<SignIn.Progress> progress) {
		return signInAndAdd(signIn, servers, Google.request(clientId, secret, services, allowChanges), Google.servers(services),
			progress);
	}

	/**
	 * Signs in to connection {@code id} again as it was: a one-click provider
	 * afresh, Google with the owner's stored client, the same services and the
	 * same choice of read only or changes. Null when Tau can't (Google with
	 * no stored client, which the owner sets up again).
	 */
	static Connecting again(SignIn signIn, SignedInServers servers, String id, Consumer<SignIn.Progress> progress) {
		Providers.Provider p = Providers.byId(id);
		if (p != null && p.route() == Providers.Route.ONE_CLICK) return connect(signIn, servers, p, progress);
		if (!Google.ID.equals(id)) return null;
		SignIn.ClientConfig client = signIn.ownClient(id);
		Set<Google.Service> services = Google.services(signIn.status(id).bearerSecrets());
		if (client == null || client.secret() == null || services.isEmpty()) return null;
		boolean changes = Google.allowsChanges(signIn.scopes(id));
		return google(signIn, servers, client.id(), client.secret(), services, changes, progress);
	}

	/**
	 * Signs connection {@code id} out: forgets each server whose token it
	 * kept, then revokes and deletes what sign-in stored. True when there was
	 * a sign-in.
	 */
	static boolean signOut(SignIn signIn, SignedInServers servers, String id) {
		for (String b : signIn.status(id).bearerSecrets()) for (String n : servers.namesUsing(b)) servers.forget(n);
		return signIn.disconnect(id);
	}

	/** The seam over the MCP servers tab's own actions. */
	static SignedInServers over(tau.connections.McpServers m) {
		return new SignedInServers() {
			@Override
			public String add(String name, String label, String url, String bearerSecret) {
				tau.connections.McpServers.Outcome o = m.addSignedIn(name, label, url, bearerSecret);
				if (o.problem() != null) return o.problem();
				if (o.test() != null && !o.test().ok()) return o.test().headline() + ". " + o.test().words();
				return null;
			}

			@Override
			public boolean exists(String name) {
				return m.get(name) != null;
			}

			@Override
			public String secretOf(String name) {
				tau.connections.McpServer s = m.get(name);
				return (s == null) ? null : s.secret();
			}

			@Override
			public List<String> namesUsing(String secret) {
				return m.list().stream().filter(s -> secret.equals(s.secret())).map(tau.connections.McpServer::name).toList();
			}

			@Override
			public void forget(String name) {
				m.forget(name);
			}

			@Override
			public String refusal() {
				return m.signInRefusal();
			}
		};
	}
}
