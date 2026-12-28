package tau;

import java.net.URI;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.grid.Job;
import covia.grid.Venue;
import tau.model.AgentRef;
import tau.model.LinkedAgent;

/**
 * Making a linked agent (docs/REMOTE_AGENTS.md, "Linked agents") out of
 * Covia's own operations, run in order as the owner: the key is kept as a
 * secret, {@code v/ops/a2a/import-agent} reads the agent's card and writes
 * its import, and {@code v/ops/agent/create} makes the external agent from
 * it. Tau adds no operation and stores nothing of its own.
 *
 * <p>This class is a stopgap. Linking in one step is the A2A adapter's to
 * offer, and once Covia has it this class is that one call.
 */
public final class LinkedAgents {

	static final String IMPORT_OP = "v/ops/a2a/import-agent";
	static final String CREATE_OP = "v/ops/agent/create";
	static final String CARD_OP = "v/ops/a2a/raw/agent-card";
	static final String UPDATE_OP = "v/ops/agent/update";
	static final String READ_OP = "v/ops/covia/read";
	static final String FORGET_OP = "v/ops/covia/delete";
	/** Where Covia keeps what {@code a2a:import-agent} writes, under the owner's workspace. */
	static final String IMPORTS = "w/a2a/agents/";

	private LinkedAgents() {
	}

	/**
	 * What the owner asks for.
	 *
	 * @param name    what the agent is called here
	 * @param address the agent's A2A address, or its card's
	 * @param key     the key it gave the owner; blank when it asks for none
	 * @param accepts who may message it: the owner alone, the owner and their agents, or anyone
	 */
	public record Link(String name, String address, String key, LinkedAgent.Accepts accepts) {

		/** Without the key, so that it reaches no log. */
		@Override
		public String toString() {
			return "Link[" + name + ", " + address + ", " + accepts + "]";
		}
	}

	/** The owner's secrets, as far as linking needs them. */
	public interface Secrets {
		/** Keeps {@code value} under {@code name} only if no secret has that name; false when one has. */
		boolean storeIfAbsent(String name, String value) throws Exception;

		/** Forgets {@code name}. */
		void delete(String name);
	}

	/**
	 * A choice the owner makes while a link is made: the agent's card says its
	 * messages go to a host other than the one the address names.
	 */
	public interface Ask {
		/** Whether to send messages, and the key with them, to {@code host} though the address given names {@code typed}. */
		boolean sendTo(String host, String typed);
	}

	/** A link that was not made, in words for the owner. */
	public static final class Refused extends Exception {
		private static final long serialVersionUID = 1L;

		Refused(String words) {
			super(words);
		}
	}

	/** What is wrong with a request, in words for the form, or null when it can be tried. */
	public static String problem(Link link) {
		if (link == null || link.name() == null || link.name().isBlank()) return "Give the agent a name.";
		if (base(link.address()) == null) return "Give the agent's address, starting with https:// or http://.";
		if (link.accepts() == LinkedAgent.Accepts.NAMED) return "Choose who may message it.";
		return null;
	}

	/**
	 * The address as Covia is given it, or null when it is not a web address
	 * that can be linked: one with a name and password, a query or a fragment
	 * is refused, since each would be kept where a key should not be.
	 */
	public static String base(String address) {
		if (address == null) return null;
		String a = address.trim();
		while (a.endsWith("/")) a = a.substring(0, a.length() - 1);
		URI uri = uri(a);
		if (uri == null || uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
			|| uri.getRawFragment() != null) return null;
		return a;
	}

	private static URI uri(String address) {
		try {
			URI uri = URI.create(address);
			String scheme = (uri.getScheme() == null) ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
			return (scheme.equals("https") || scheme.equals("http")) ? uri : null;
		} catch (RuntimeException e) {
			return null;
		}
	}

	/** Whether a key sent to {@code address} travels unprotected: the address is not https. */
	public static boolean unprotected(String address) {
		URI uri = (address == null) ? null : uri(address.trim());
		return uri != null && !"https".equalsIgnoreCase(uri.getScheme());
	}

	/**
	 * The id a new linked agent takes: the name as Covia's import allows it,
	 * lower case with {@code -} for anything else, and numbered while
	 * {@code taken} says an agent or an import has it. Short enough that the
	 * name of its key's secret ({@link #secretName}) fits with a number.
	 */
	public static String newId(String name, Predicate<String> taken) {
		String plain = AgentRef.newId(name, id -> false).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
			.replaceAll("^-+|-+$", "");
		if (plain.isEmpty()) plain = "agent";
		if (plain.length() > 40) plain = plain.substring(0, 40).replaceAll("-+$", "");
		String free = plain;
		for (int n = 2; taken.test(free); n++) free = plain + "-" + n;
		return free;
	}

	/** The name the key of the agent {@code id} is kept under; {@code n} above 1 numbers it. */
	public static String secretName(String id, int n) {
		String stem = "A2A_" + id.toUpperCase(Locale.ROOT).replace('-', '_') + "_KEY";
		return (n < 2) ? stem : stem + "_" + n;
	}

	/**
	 * Links an agent, as the owner {@code client} speaks for (worker thread
	 * only). What an earlier step made is taken back when a later one fails:
	 * the key was kept under a name nothing had, and the import under a name
	 * nothing had, so neither is anyone else's. Covia also keeps the card it
	 * read as an asset, which holds no key and stays.
	 *
	 * <p>The key is sent where the card says messages go, so the card is read
	 * first ({@code v/ops/a2a/raw/agent-card}). Should it lead to another host
	 * than the address names, {@code ask} decides, and the import is told the
	 * origin agreed ({@code auth.origin}); should it lead to an address that
	 * is not https when the one given was, the link is refused. An import
	 * that then names another place than was agreed is taken back.
	 *
	 * @param agentTaken whether an agent of the owner's has an id
	 * @return the new agent's id
	 * @throws Refused when the link was not made for a reason in words
	 */
	public static String link(Venue client, Link link, Predicate<String> agentTaken, Secrets secrets, Ask ask)
			throws Exception {
		String problem = problem(link);
		if (problem != null) throw new Refused(problem);
		String address = base(link.address());
		String id = newId(link.name(), candidate -> agentTaken.test(candidate) || imported(client, candidate));
		String key = (link.key() == null) ? "" : link.key().trim();
		String secret = null;
		AMap<AString, ACell> importing = Maps.of("name", id, "url", address);
		if (!key.isEmpty()) {
			secret = keep(secrets, id, key);
			importing = importing.assoc(Strings.create("auth"), Maps.of("kind", "bearer", "secret", "s/" + secret));
		}
		boolean made = false;
		try {
			String agreed = null;
			if (secret != null) {
				// Settled before anything is imported: read the card, and ask where it leads elsewhere.
				agreed = endpointOf(run(client, CARD_OP, Maps.of("url", address, "bearerSecret", "s/" + secret)));
				agreeDestination(address, agreed, ask);
				if (!originUrl(uri(agreed)).equals(originUrl(uri(address)))) {
					AMap<AString, ACell> auth = Maps.of("kind", "bearer", "secret", "s/" + secret, "origin", originUrl(uri(agreed)));
					importing = importing.assoc(Strings.create("auth"), auth);
				}
			}
			run(client, IMPORT_OP, importing);
			String endpoint = endpoint(client, id);
			if (secret != null && (endpoint == null || uri(endpoint) == null || !originUrl(uri(endpoint)).equals(originUrl(uri(agreed))))) {
				// The card changed between the reading and the import: the key goes only where it was agreed.
				throw new Refused("The agent's card changed while it was being linked, so nothing was linked. Try again.");
			}
			AMap<AString, ACell> config = Maps.of("name", link.name().trim());
			String accepts = accepts(link.accepts());
			if (accepts != null) config = config.assoc(Strings.create("accepts"), Strings.create(accepts));
			try {
				run(client, CREATE_OP, Maps.of("agentId", id, "definition", IMPORTS + id, "config", config));
			} catch (TimeoutException e) {
				// The answer was lost, not the agent: one that is there now is the link, and keeps its key.
				if (!agentTaken.test(id)) throw e;
			}
			made = true;
			return id;
		} finally {
			if (!made) {
				// The import's name was free when this began, so whatever holds it now is this attempt's.
				quietly(() -> run(client, FORGET_OP, Maps.of("path", IMPORTS + id)));
				if (secret != null) secrets.delete(secret);
			}
		}
	}

	/** Keeps the key under the first name for {@code id} that no secret has, and returns that name. */
	private static String keep(Secrets secrets, String id, String key) throws Exception {
		try {
			for (int n = 1; n <= 50; n++) {
				String name = secretName(id, n);
				if (secrets.storeIfAbsent(name, key)) return name;
			}
		} catch (Exception e) {
			throw new Refused("The key could not be kept in your Secrets, so nothing was linked.");
		}
		throw new Refused("The key could not be kept in your Secrets: too many are named for " + id + ".");
	}

	/** Where the import says the agent's messages go; null when it names nowhere. */
	static String endpoint(Venue client, String id) throws Exception {
		ACell binding = RT.getIn(run(client, READ_OP, Maps.of("path", IMPORTS + id)), "value");
		AString direct = RT.ensureString(RT.getIn(binding, "agent", "endpoint"));
		return (direct == null) ? null : direct.toString();
	}

	/**
	 * Settles that the key may go where the card says. An endpoint that
	 * cannot be read is refused: the key would go somewhere unknown.
	 */
	static void agreeDestination(String address, String endpoint, Ask ask) throws Refused {
		URI typed = uri(address);
		URI named = (endpoint == null) ? null : uri(endpoint);
		if (named == null || named.getHost() == null) {
			throw new Refused("The agent's card doesn't say where its messages go, so nothing was linked.");
		}
		if ("https".equalsIgnoreCase(typed.getScheme()) && !"https".equalsIgnoreCase(named.getScheme())) {
			throw new Refused("The agent's card sends messages to " + LinkedAgent.host(endpoint)
				+ " without https, which would send your key unprotected. Nothing was linked.");
		}
		String there = LinkedAgent.host(endpoint);
		String here = LinkedAgent.host(address);
		// The same host reached over https where the address was not is no other place.
		boolean same = origin(named).equals(origin(typed)) || ("https".equalsIgnoreCase(named.getScheme())
			&& named.getPort() < 0 && typed.getPort() < 0 && named.getHost().equalsIgnoreCase(typed.getHost()));
		if (!same && (ask == null || !ask.sendTo(there, here))) {
			throw new Refused("The agent's card sends messages to " + there + ", not " + here + ". Nothing was linked.");
		}
	}

	/**
	 * Where a card says the agent's messages go, chosen as Covia's import
	 * chooses: its JSON-RPC interface, the current protocol version first,
	 * else the one address an older card gives. Null when it names none.
	 */
	static String endpointOf(ACell card) {
		String usable = null;
		if (RT.getIn(card, "supportedInterfaces") instanceof convex.core.data.AVector<?> interfaces) {
			for (long i = 0; i < interfaces.count(); i++) {
				ACell entry = interfaces.get(i);
				AString url = RT.ensureString(RT.getIn(entry, "url"));
				if (url == null) continue;
				AString binding = RT.ensureString(RT.getIn(entry, "protocolBinding"));
				if (binding != null && !"JSONRPC".equalsIgnoreCase(binding.toString())) continue;
				AString version = RT.ensureString(RT.getIn(entry, "protocolVersion"));
				if (version != null && "1.0".equals(version.toString())) return url.toString();
				if (usable == null) usable = url.toString();
			}
		}
		if (usable != null) return usable;
		AString legacy = RT.ensureString(RT.getIn(card, "url"));
		return (legacy == null) ? null : legacy.toString();
	}

	/** The scheme, host and port of an address, as an address. */
	private static String originUrl(URI uri) {
		return uri.getScheme().toLowerCase(Locale.ROOT) + "://" + origin(uri);
	}

	/** The host and port an address reaches, the scheme's own port filled in where it names none. */
	private static String origin(URI uri) {
		int port = (uri.getPort() >= 0) ? uri.getPort() : ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
		return uri.getHost().toLowerCase(Locale.ROOT) + ":" + port;
	}

	/** Sets who may message a linked agent: {@code accepts} on its record, through Covia's {@code agent:update}. */
	public static void setAccepts(Venue client, String agentId, LinkedAgent.Accepts who) throws Exception {
		if (who == LinkedAgent.Accepts.NAMED) throw new Refused("Choose who may message it.");
		String accepts = accepts(who);
		AMap<AString, ACell> config = Maps.of(Strings.create("accepts"), (accepts == null) ? null : Strings.create(accepts));
		run(client, UPDATE_OP, Maps.of("agentId", agentId, "config", config));
	}

	/** What {@code config.accepts} holds for a choice; null for the owner and their agents, which is Covia's default. */
	static String accepts(LinkedAgent.Accepts who) {
		return switch (who == null ? LinkedAgent.Accepts.AGENTS : who) {
			case OWNER -> "owner";
			case ANYONE -> "anyone";
			default -> null;
		};
	}

	/** Whether an import of this name is already in the owner's workspace. */
	static boolean imported(Venue client, String name) {
		try {
			return !Boolean.FALSE.equals(RT.jvm(RT.getIn(run(client, READ_OP, Maps.of("path", IMPORTS + name)), "exists")));
		} catch (Exception e) {
			// Without an answer no name is known to be free, and an import in use must not be replaced.
			throw new IllegalStateException("Your Home could not say which agents are already linked.", e);
		}
	}

	private static final String ALLOWED_HOSTS = "adapters.http.allowedHosts";
	/** What is said when the venue refuses an address on this computer or a private network. */
	static final String LOCAL_ADDRESS = "That address is on this computer or a private network, which your Home does not "
		+ "reach unless its host has been allowed. Nothing was linked. (The setting is venue." + ALLOWED_HOSTS
		+ " in config.json; restart after changing it.)";

	/**
	 * Why a link failed, in the venue's own words or this class's: the
	 * failure's message without its wrappers. Covia's A2A messages name the
	 * address and never quote what the other side sent.
	 */
	public static String reason(Throwable failure) {
		Throwable t = failure;
		while ((t instanceof ExecutionException || t instanceof java.util.concurrent.CompletionException) && t.getCause() != null) {
			t = t.getCause();
		}
		if (t instanceof TimeoutException) return "The agent took too long to answer.";
		String words = t.getMessage();
		if (words == null || words.isBlank()) return "Your Home gave no reason.";
		// The venue's host policy, in words for the owner; the setting's name comes last, for whoever looks after it.
		if (words.contains(ALLOWED_HOSTS)) return LOCAL_ADDRESS;
		return words;
	}

	private static ACell run(Venue client, String operation, AMap<AString, ACell> input) throws Exception {
		Job job = client.invoke(operation, input).get(30, TimeUnit.SECONDS);
		try {
			return job.future().get(60, TimeUnit.SECONDS);
		} catch (TimeoutException e) {
			// Left running, it could write after what it made was taken back.
			quietly(job::cancel);
			throw e;
		}
	}

	private interface Step {
		void run() throws Exception;
	}

	private static void quietly(Step step) {
		try {
			step.run();
		} catch (Exception e) {
			// Taking back is best effort: the failure that led here is the one reported.
		}
	}
}
