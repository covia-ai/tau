package tau.rooms;

import convex.core.data.AString;
import convex.core.data.Strings;
import covia.grid.Principals;
import tau.Ids;

/**
 * Who made a post, read from the post's record and never from its text: you
 * in person, one of your agents, an outside agent (a post through an access
 * token, named by the token), someone else in your Home, or a visitor who is
 * not in your Home (a post through a room's public posting).
 */
public record Who(Kind kind, String name, String key) {

	public enum Kind {
		YOU("You"), AGENT("your agent"), OUTSIDE("outside agent"), HOME("in your Home"), VISITOR("not in your Home");

		/** How the kind reads beside a name. */
		public final String words;

		Kind(String words) {
			this.words = words;
		}
	}

	/**
	 * @param you   the acting principal's DID
	 * @param venue the venue's DID, whose users are in your Home
	 */
	public static Who of(Rooms.Post p, String you, String venue) {
		String from = (p.from() == null) ? "" : p.from();
		if (p.via() != null) return new Who(Kind.OUTSIDE, p.via(), from + "|via|" + (p.fingerprint() == null ? p.via() : p.fingerprint()));
		if (from.equals(you)) return new Who(Kind.YOU, "You", from);
		String mine = Ids.agentOf(you, from);
		if (mine != null) return new Who(Kind.AGENT, mine, from);
		if (venue != null && from.startsWith(venue + ":")) {
			String rest = from.substring(venue.length() + 1);
			String name = rest.startsWith("u:") ? rest.substring(2) : rest;
			AString agent = Principals.agentIdOf(Strings.create(from));
			if (agent != null) name = agent.toString();
			return new Who(Kind.HOME, name, from);
		}
		return new Who(Kind.VISITOR, "visitor", from);
	}
}
