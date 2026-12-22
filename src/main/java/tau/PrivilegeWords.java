package tau;

import java.util.List;

import tau.Privilege.Who;

/**
 * Every phrase the owner reads about a {@link Privilege} and the choices for
 * it, on screen, on a card and in a refusal. They are kept apart from the names
 * the settings are stored under, so the wording can change here alone.
 */
public final class PrivilegeWords {

	private PrivilegeWords() {
	}

	/** Its name on screen. */
	public static String label(Privilege p) {
		return switch (p) {
			case CREATE_TOKENS -> "Create access tokens";
			case REVOKE_TOKENS -> "Revoke access tokens";
			case ENVOYS -> "Make and change envoys";
			case APPROVALS -> "Answer approval requests";
			case PERMISSIONS -> "Change these permissions";
		};
	}

	/** What it lets someone do, after "may": "create or renew access tokens". */
	public static String does(Privilege p) {
		return switch (p) {
			case CREATE_TOKENS -> "create or renew access tokens";
			case REVOKE_TOKENS -> "revoke access tokens";
			case ENVOYS -> "make envoys, or extend, cut off or end them";
			case APPROVALS -> "answer the owner's approval requests";
			case PERMISSIONS -> "change who may do privileged things";
		};
	}

	/** The choice {@code who} for {@code p}: the gods' names the ones who do it. */
	public static String choice(Privilege p, Who who) {
		return switch (who) {
			case OWNER -> "Only me, in Tau";
			case OWNER_APPROVES -> "Others can ask, I approve in Tau";
			case GODS -> either(p.gods()) + ", without asking me";
			case AGENTS -> "Any agent I've allowed, without asking me";
		};
	}

	/**
	 * What letting others do {@code p} without the owner opens up, for them to
	 * read before they choose it.
	 */
	public static String opens(Privilege p) {
		return switch (p) {
			case CREATE_TOKENS -> "They could let an outside tool in without asking you: Odin with a key that reads your "
				+ "workspace, and any other agent with one that does what it may do itself. A key that would do more still asks.";
			case REVOKE_TOKENS -> "They could cut off a tool you're using. You'd find a notice in your Inbox saying which and why.";
			case ENVOYS -> "They could give an outside agent a way to talk to your agents, without asking you.";
			case APPROVALS -> "They could say yes for you to what your agents ask: deleting or replacing your files, or giving an "
				+ "agent more permissions. None can answer a request it made or had a hand in, "
				+ "and what you've set to approve in Tau still comes only to you.";
			case PERMISSIONS -> "They could change every choice here, this one and who answers your approval requests included, so "
				+ "this in effect allows all of them. You'd find a notice in your Inbox for each change.";
		};
	}

	/** What {@code holders}, the ones granted it, may do as things stand, with {@code who} chosen. */
	public static String granted(Who who, List<String> holders) {
		if (holders.isEmpty()) return "No agent has been allowed this.";
		String names = String.join(", ", holders) + ".";
		return switch (who) {
			case OWNER -> "No agent can do this now. If you let others: " + names;
			case OWNER_APPROVES -> "Can ask: " + names;
			case GODS, AGENTS -> "Allowed: " + names;
		};
	}

	/** "Odin", "Thor or Hermod". */
	private static String either(List<God> gods) {
		List<String> names = gods.stream().map(God::id).toList();
		int last = names.size() - 1;
		return (last < 1) ? String.join("", names) : String.join(", ", names.subList(0, last)) + " or " + names.get(last);
	}

	/** One choice for one privilege, shown as {@link #choice}. */
	public record Choice(Privilege privilege, Who who) {
		@Override
		public String toString() {
			return choice(privilege, who);
		}
	}
}
