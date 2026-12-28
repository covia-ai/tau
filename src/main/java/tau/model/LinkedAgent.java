package tau.model;

import java.net.URI;
import java.util.Locale;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.lang.RT;
import covia.venue.Admission;

/**
 * A linked agent (docs/REMOTE_AGENTS.md, "Linked agents"): an agent outside
 * this Tau that the owner's venue reaches over A2A. Covia keeps it among the
 * owner's agents as an external agent, whose record names the A2A adapter,
 * the agent's endpoint and the secret that holds its key. This is that
 * record read for the screen: nothing here is stored by Tau, and who may
 * message the agent is Covia's {@code accepts}.
 *
 * @param endpoint where the venue sends its messages, as the record holds it
 * @param host     the endpoint's host, with its port when it names one; null when the endpoint is not an address
 * @param accepts  who may message it
 */
public record LinkedAgent(String endpoint, String host, Accepts accepts) {

	/** The adapter an agent's record names when the venue reaches it over A2A. */
	public static final String ADAPTER = "a2a";

	/** Who may message a linked agent, as the agent's {@code accepts} says. */
	public enum Accepts {
		/** {@code "owner"}: the owner in person, and none of their agents. */
		OWNER("Only you"),
		/** Absent: the owner, and those of their agents whose permissions cover asking other agents. */
		AGENTS("You and your agents"),
		/** The principals the agent's policy names, beside the owner and their agents. */
		NAMED("You, your agents and those it names"),
		/** {@code "anyone"}: every caller the venue lets in. */
		ANYONE("Anyone");

		/** The words on screen. */
		public final String label;

		Accepts(String label) {
			this.label = label;
		}

		/**
		 * The policy an agent's configuration holds, as Covia reads it
		 * ({@link Admission#policy}). Covia admits nobody on a value it
		 * cannot read, which leaves the owner and their agents, so that is
		 * what such a value is shown as.
		 */
		public static Accepts of(AMap<AString, ACell> config) {
			ACell accepts = Admission.policy(config);
			if (accepts == null || Admission.problem(accepts) != null) return AGENTS;
			if (accepts instanceof AVector<?> named) return named.isEmpty() ? AGENTS : NAMED;
			if (Admission.OWNER.equals(accepts)) return OWNER;
			if (Admission.ANYONE.equals(accepts)) return ANYONE;
			return NAMED;
		}
	}

	/**
	 * The name of the owner's secret that holds the key of the linked agent
	 * {@code record} describes ({@code s/NAME} in its definition), or null
	 * when it sends none.
	 */
	public static String keyName(ACell record) {
		String secret = keyReference(record);
		return (secret != null && secret.matches("s/[A-Za-z0-9_.-]+")) ? secret.substring(2) : null;
	}

	/** The reference to its key as the record holds it, in whatever form; null when it sends none. */
	public static String keyReference(ACell record) {
		String secret = text(RT.getIn(record, "agent", "auth", "secret"));
		return (secret == null || secret.isBlank()) ? null : secret;
	}

	/**
	 * What the chat says once when a linked agent called {@code name} is slow
	 * to answer. It runs elsewhere, so a reply can take minutes; but the venue
	 * cannot always tell a slow agent from one it can no longer reach or one
	 * that waits for the owner to sign in somewhere, so the line says so. A
	 * question it asks back arrives as its reply.
	 */
	public static String slowReplyNote(String name) {
		return name + " hasn't answered yet. It runs somewhere else, so a reply can take a while, but it may also be "
			+ "out of reach or need you to sign in with it. You can keep waiting, or stop this reply and send again.";
	}

	/** Where a linked agent lives, in words: its host, or that it is not known. */
	public String livesOn() {
		return (host == null) ? "Unknown" : host;
	}

	/** The linked agent an agent's record describes, or null when the record is not of one. */
	public static LinkedAgent of(ACell record) {
		AString adapter = RT.ensureString(RT.getIn(record, "agent", "adapter"));
		if (adapter == null || !ADAPTER.equals(adapter.toString())) return null;
		String endpoint = text(RT.getIn(record, "agent", "endpoint"));
		return new LinkedAgent(endpoint, host(endpoint), Accepts.of(RT.ensureMap(RT.getIn(record, "config"))));
	}

	/** The host of {@code address}, with its port when it names one; null when it is not an address with a host. */
	public static String host(String address) {
		if (address == null) return null;
		try {
			URI uri = URI.create(address.trim());
			String host = uri.getHost();
			if (host == null) return null;
			host = host.toLowerCase(Locale.ROOT);
			return (uri.getPort() < 0) ? host : host + ":" + uri.getPort();
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	private static String text(ACell cell) {
		AString s = RT.ensureString(cell);
		return (s == null || s.toString().isBlank()) ? null : s.toString();
	}
}
