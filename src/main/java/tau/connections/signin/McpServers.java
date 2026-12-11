package tau.connections.signin;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

/**
 * The other half of the seam: what sign-in needs from the MCP servers tab
 * once it holds a token. The tab owns the registration and the assistant's
 * grants; sign-in owns the token. {@link #signInAndAdd} signs in and then
 * hands each server to {@link #add}, removing the sign-in again if no server
 * could be added, so nothing half-added stays.
 */
public interface McpServers {

	/**
	 * Registers the MCP server {@code name} at {@code url} with
	 * {@code auth: s/<bearerSecret>}, and gives the assistant {@code secret/use}
	 * on {@code bearerSecret} and outbound, both bound to {@code url}.
	 * Blocks. Returns null when done, else why not, in words to show.
	 */
	String add(String name, String url, String bearerSecret);

	/** One server to add once signed in. */
	record Server(String name, String url, String bearerSecret) {
	}

	/** A connection under way: the sign-in (to cancel or follow) and its outcome, the names of the servers added. */
	record Connecting(SignIn.Attempt attempt, CompletableFuture<List<String>> added) {
		public void cancel() {
			attempt.cancel();
		}
	}

	/**
	 * Signs in with {@code request}, then adds each of {@code each} through
	 * {@code servers}. When none could be added, signs out again and fails
	 * with the last reason.
	 */
	static Connecting signInAndAdd(SignIn signIn, McpServers servers, SignIn.Request request, List<Server> each,
		Consumer<SignIn.Progress> progress) {
		SignIn.Attempt a = signIn.start(request, progress);
		return new Connecting(a, a.result().thenApplyAsync(s -> {
			List<String> added = new ArrayList<>();
			String why = null;
			for (Server srv : each) {
				String problem = servers.add(srv.name(), srv.url(), srv.bearerSecret());
				if (problem == null) added.add(srv.name());
				else why = problem;
			}
			if (added.isEmpty()) {
				signIn.disconnect(request.id());
				throw new CompletionException(new IllegalStateException(why));
			}
			return added;
		}));
	}

	/** Signs in to {@code p} with one click, then adds its server. */
	static Connecting connect(SignIn signIn, McpServers servers, Providers.Provider p, Consumer<SignIn.Progress> progress) {
		return signInAndAdd(signIn, servers, p.request(), List.of(new Server(p.id(), p.url(), p.bearerSecret())), progress);
	}

	/** Signs in to Google once with the owner's client, then adds a server for each chosen service. */
	static Connecting google(SignIn signIn, McpServers servers, String clientId, String secret, Set<Google.Service> services,
		boolean allowChanges, Consumer<SignIn.Progress> progress) {
		return signInAndAdd(signIn, servers, Google.request(clientId, secret, services, allowChanges), Google.servers(services),
			progress);
	}
}
