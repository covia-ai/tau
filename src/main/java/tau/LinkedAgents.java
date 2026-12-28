package tau;

import java.net.URI;
import java.util.Collection;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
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
	static final String DELETE_OP = "v/ops/agent/delete";
	static final String READ_OP = "v/ops/covia/read";
	static final String FORGET_OP = "v/ops/covia/delete";
	/** Where Covia keeps what {@code a2a:import-agent} writes, under the owner's workspace. */
	static final String IMPORTS = "w/a2a/agents/";
	private static final String CARD = "/.well-known/agent-card.json";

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
	}

	/** The owner's secrets, as far as linking needs them. */
	public interface Secrets {
		/** The names in use. */
		Collection<String> names();

		/** Keeps {@code value} as {@code name}; false when it could not be kept. */
		boolean store(String name, String value);

		/** Forgets {@code name}. */
		void delete(String name);
	}

	/** What is wrong with a request, in words for the form, or null when it can be tried. */
	public static String problem(Link link) {
		if (link == null || link.name() == null || link.name().isBlank()) return "Give the agent a name.";
		if (base(link.address()) == null) return "Give the agent's address, starting with https:// or http://.";
		if (link.accepts() == LinkedAgent.Accepts.NAMED) return "Choose who may message it.";
		return null;
	}

	/**
	 * The address Covia reads the card from: {@code address} without the
	 * card's own path, should the owner have pasted that. Null when it is not a
	 * web address.
	 */
	public static String base(String address) {
		if (address == null) return null;
		String a = address.trim();
		if (a.endsWith(CARD)) a = a.substring(0, a.length() - CARD.length());
		while (a.endsWith("/")) a = a.substring(0, a.length() - 1);
		try {
			URI uri = URI.create(a);
			String scheme = (uri.getScheme() == null) ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
			if (!scheme.equals("https") && !scheme.equals("http")) return null;
			return (uri.getHost() == null || uri.getUserInfo() != null) ? null : a;
		} catch (RuntimeException e) {
			return null;
		}
	}

	/**
	 * The id a new linked agent takes: the name as Covia's import allows it,
	 * lower case with {@code -} for anything else, and numbered while
	 * {@code taken} says an agent or an import has it.
	 */
	public static String newId(String name, Predicate<String> taken) {
		String plain = AgentRef.newId(name, id -> false).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
			.replaceAll("^-+|-+$", "");
		if (plain.isEmpty()) plain = "agent";
		if (plain.length() > 56) plain = plain.substring(0, 56).replaceAll("-+$", "");
		String free = plain;
		for (int n = 2; taken.test(free); n++) free = plain + "-" + n;
		return free;
	}

	/** A name no secret has yet for the key of the agent {@code id}. */
	public static String secretName(String id, Collection<String> names) {
		String stem = "A2A_" + id.toUpperCase(Locale.ROOT).replace('-', '_') + "_KEY";
		String free = stem;
		for (int n = 2; names.contains(free); n++) free = stem + "_" + n;
		return free;
	}

	/**
	 * Links an agent, as the owner {@code client} speaks for (worker thread
	 * only). What an earlier step made is taken back when a later one fails:
	 * the key was kept under a name of its own, and the import under a name
	 * nothing had, so neither is anyone else's.
	 *
	 * @param agentTaken whether an agent of the owner's has an id
	 * @return the new agent's id
	 */
	public static String link(Venue client, Link link, Predicate<String> agentTaken, Secrets secrets) throws Exception {
		String problem = problem(link);
		if (problem != null) throw new IllegalArgumentException(problem);
		String id = newId(link.name(), candidate -> agentTaken.test(candidate) || imported(client, candidate));
		String key = (link.key() == null) ? "" : link.key().trim();
		String secret = null;
		AMap<AString, ACell> importing = Maps.of("name", id, "url", base(link.address()));
		if (!key.isEmpty()) {
			secret = secretName(id, secrets.names());
			if (!secrets.store(secret, key)) throw new IllegalStateException("The key could not be kept in your Secrets.");
			importing = importing.assoc(Strings.create("auth"), Maps.of("kind", "bearer", "secret", "s/" + secret));
		}
		boolean wrote = false;
		try {
			run(client, IMPORT_OP, importing);
			wrote = true;
			AMap<AString, ACell> config = Maps.of("name", link.name().trim());
			String accepts = accepts(link.accepts());
			if (accepts != null) config = config.assoc(Strings.create("accepts"), Strings.create(accepts));
			run(client, CREATE_OP, Maps.of("agentId", id, "definition", IMPORTS + id, "config", config));
			return id;
		} catch (Exception e) {
			if (wrote) quietly(() -> run(client, FORGET_OP, Maps.of("path", IMPORTS + id)));
			if (secret != null) secrets.delete(secret);
			throw e;
		}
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

	private static ACell run(Venue client, String operation, AMap<AString, ACell> input) throws Exception {
		Job job = client.invoke(operation, input).get(30, TimeUnit.SECONDS);
		return job.future().get(60, TimeUnit.SECONDS);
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
