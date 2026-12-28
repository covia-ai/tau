package tau.model;

import java.net.URI;
import java.util.Locale;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.lang.RT;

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
 * @param keyName  the name of the owner's secret that holds its key ({@code s/NAME}); null when it has none
 */
public record LinkedAgent(String endpoint, String host, Accepts accepts, String keyName) {

	/** The adapter an agent's record names when the venue reaches it over A2A. */
	public static final String ADAPTER = "a2a";

	/** Who may message a linked agent, as the agent's {@code accepts} says. */
	public enum Accepts {
		/** {@code "owner"}: the owner in person, and none of their agents. */
		OWNER("Only you"),
		/** Absent: the owner, and those of their agents whose permissions cover asking other agents. */
		AGENTS("You and your agents"),
		/** Principals the owner named, beside the owner and their agents. */
		NAMED("You, your agents and others you named"),
		/** {@code "anyone"}: every caller the venue lets in. */
		ANYONE("Anyone");

		/** The words on screen. */
		public final String label;

		Accepts(String label) {
			this.label = label;
		}

		/**
		 * The policy an agent's {@code config.accepts} holds. Covia reads a
		 * value it does not know as admitting nobody, which leaves the owner
		 * and their agents, so that is what it is shown as.
		 */
		public static Accepts of(ACell accepts) {
			if (accepts instanceof AVector<?> named) return named.isEmpty() ? AGENTS : NAMED;
			AString word = RT.ensureString(accepts);
			if (word == null) return AGENTS;
			return switch (word.toString()) {
				case "owner" -> OWNER;
				case "anyone" -> ANYONE;
				case "venue" -> NAMED;
				default -> AGENTS;
			};
		}
	}

	/** The linked agent an agent's record describes, or null when the record is not of one. */
	public static LinkedAgent of(ACell record) {
		AString adapter = RT.ensureString(RT.getIn(record, "agent", "adapter"));
		if (adapter == null || !ADAPTER.equals(adapter.toString())) return null;
		String endpoint = text(RT.getIn(record, "agent", "endpoint"));
		String secret = text(RT.getIn(record, "agent", "auth", "secret"));
		return new LinkedAgent(endpoint, host(endpoint), Accepts.of(RT.getIn(record, "config", "accepts")),
			(secret != null && secret.startsWith("s/")) ? secret.substring(2) : null);
	}

	/** The host of {@code address}, with its port when it names one; null when it is not an address with a host. */
	static String host(String address) {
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
