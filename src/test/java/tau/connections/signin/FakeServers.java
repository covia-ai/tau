package tau.connections.signin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * The MCP servers tab as sign-in sees it, in memory: each server's name and
 * the secret its token is in, with every add answered by {@link #answer}
 * (null for added, else the reason) and recorded.
 */
final class FakeServers implements SignedInServers {

	final Map<String, String> secrets = new ConcurrentHashMap<>();
	final List<String[]> added = new java.util.concurrent.CopyOnWriteArrayList<>();
	final List<String> forgotten = new java.util.concurrent.CopyOnWriteArrayList<>();
	volatile Function<String, String> answer = name -> null;
	volatile String refusal;

	@Override
	public String add(String name, String label, String url, String bearerSecret) {
		String why = answer.apply(name);
		if (why != null) return why;
		secrets.put(name, bearerSecret);
		added.add(new String[] { name, url, bearerSecret, label });
		return null;
	}

	@Override
	public boolean exists(String name) {
		return secrets.containsKey(name);
	}

	@Override
	public String secretOf(String name) {
		String s = secrets.get(name);
		return (s == null || s.isEmpty()) ? null : s;
	}

	@Override
	public List<String> namesUsing(String secret) {
		List<String> out = new ArrayList<>();
		secrets.forEach((n, s) -> {
			if (s.equals(secret)) out.add(n);
		});
		return out;
	}

	@Override
	public void forget(String name) {
		secrets.remove(name);
		forgotten.add(name);
	}

	@Override
	public String refusal() {
		return refusal;
	}
}
