package tau.chat;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tau.SessionHistory;

/**
 * Whether a reply says it did something no step of its turn backs up:
 * "I've sent it", "the meeting has been booked", with no tool call in that
 * turn that succeeded. The chat then marks the reply as unverified, so
 * the owner checks before relying on it. Only what the venue recorded counts:
 * a successful tool step anywhere in the turn backs the reply, since the
 * check cannot tell which tool would have done the act. The venue's own
 * context deliveries ({@link #CONTEXT_DELIVERIES}) are recorded as tool steps
 * on most turns but never act, so they back nothing. No Swing here.
 */
public final class ClaimCheck {

	/**
	 * Acts that change something outside the conversation, as a reply would
	 * claim them. Verbs a reply also uses for work done in its own text
	 * ("I've created a summary below", "I removed the duplicates") are left
	 * out, so such a reply is not marked.
	 */
	private static final String ACTS = "sent|emailed|messaged|posted|scheduled|saved|booked"
		+ "|uploaded|published|forwarded|replied|cancelled|canceled|paid|transferred";

	/** "I sent", "I've sent", "I have sent", "I just sent", "I've now sent". */
	private static final Pattern FIRST_PERSON = Pattern.compile(
		"(?i)\\bI(?:'ve|’ve| have)?(?: just| now| already)?\\s+(" + ACTS + ")\\b");
	/** "It has been sent", "they've been posted". */
	private static final Pattern PASSIVE = Pattern.compile(
		"(?i)\\b(?:has|have|'ve|’ve) been (?:successfully )?(" + ACTS + ")\\b");

	/**
	 * Steps the venue records for delivering context to the model, not for
	 * anything the agent did: an agent with pinned context has one on every
	 * turn, so counting them would back every claim.
	 */
	static final java.util.Set<String> CONTEXT_DELIVERIES = java.util.Set.of("pinned_context", "loaded_context");

	private ClaimCheck() {
	}

	/**
	 * The act {@code reply} claims, in lower case, when no successful tool step
	 * in {@code turn} backs it, else null: also null when it claims nothing.
	 *
	 * @param turn the turn's items before the reply, back to the owner's message
	 */
	public static String unbacked(String reply, List<SessionHistory.Item> turn) {
		String act = claimed(reply);
		if (act == null) return null;
		for (SessionHistory.Item it : turn) {
			if (it instanceof SessionHistory.Activity a) {
				for (SessionHistory.Step s : a.steps()) {
					if (s.tool() && !s.error() && !CONTEXT_DELIVERIES.contains(s.title())) return null;
				}
			}
		}
		return act;
	}

	/** The first act {@code reply} claims to have done, in lower case, or null. */
	static String claimed(String reply) {
		if (reply == null || reply.isBlank()) return null;
		for (Pattern p : new Pattern[] { FIRST_PERSON, PASSIVE }) {
			Matcher m = p.matcher(reply);
			if (m.find()) return m.group(1).toLowerCase(Locale.ROOT);
		}
		return null;
	}
}
