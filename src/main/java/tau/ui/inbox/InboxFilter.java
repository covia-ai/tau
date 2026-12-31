package tau.ui.inbox;

import java.util.List;
import java.util.Locale;

import tau.Inbox;
import tau.Notifications.Kind;
import tau.Notifications.Notice;

/**
 * The kinds the Inbox can be narrowed to. Everything in it is of exactly one
 * of them besides {@link #ALL}, so the counts add up: an approval is a request
 * whose card has a button for each answer, and a question is any other.
 */
enum InboxFilter {
	ALL("All"), QUESTIONS("Questions"), APPROVALS("Approvals"), SECURITY("Security"), NOTICES("Notices");

	final String label;

	InboxFilter(String label) {
		this.label = label;
	}

	boolean admits(Inbox.Request r) {
		return this == ALL || this == (approval(r) ? APPROVALS : QUESTIONS);
	}

	boolean admits(Notice n) {
		return this == ALL || this == (n.kind() == Kind.SECURITY ? SECURITY : NOTICES);
	}

	/** Whether {@code r} is one yes or no, with or without the offer to always allow, or Tau's check before a web request. */
	static boolean approval(Inbox.Request r) {
		List<Inbox.Ask> asks = r.asks();
		if (asks.isEmpty()) return false;
		Inbox.Ask first = asks.get(0);
		if (asks.size() == 1 && tau.WebGateway.ASK.equals(first.id()) && "choice".equals(first.type())) return true;
		boolean always = asks.size() == 2 && "approval".equals(asks.get(1).type()) && tau.OwnAsks.ALWAYS.equals(asks.get(1).id());
		return "approval".equals(first.type()) && (asks.size() == 1 || always);
	}

	/** Whether every word of {@code query} is in what {@code r}'s card says: its title, who asked, the text, the questions, and their choices. */
	static boolean finds(String query, Inbox.Request r) {
		StringBuilder said = new StringBuilder();
		add(said, r.title(), RequestForm.meta(r), r.description());
		for (Inbox.Ask a : r.asks()) {
			add(said, a.prompt());
			for (Inbox.Option o : a.options()) add(said, o.label());
		}
		return finds(query, said);
	}

	/** Whether every word of {@code query} is in what {@code n}'s card says. */
	static boolean finds(String query, Notice n) {
		StringBuilder said = new StringBuilder();
		add(said, n.title(), NoticeCard.from(n), NoticeCard.times(n), n.text(), n.reason());
		return finds(query, said);
	}

	private static void add(StringBuilder said, String... parts) {
		for (String p : parts) if (p != null) said.append(p).append('\n');
	}

	private static boolean finds(String query, StringBuilder said) {
		String text = said.toString().toLowerCase(Locale.ROOT);
		for (String word : query.strip().toLowerCase(Locale.ROOT).split("\\s+")) if (!text.contains(word)) return false;
		return true;
	}
}
