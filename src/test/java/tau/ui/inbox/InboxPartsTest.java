package tau.ui.inbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.Set;

import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.text.JTextComponent;

import org.junit.jupiter.api.Test;

import tau.Inbox;
import tau.Notifications.Kind;
import tau.Notifications.Notice;
import tau.Notifications.Sender;
import tau.Notifications.Snapshot;
import tau.Notifications.Told;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** Every part of the Inbox is still somewhere on it: opening one request at a time folds things away and removes none. Headless. */
@ReadsLook
@OnEventThread
class InboxPartsTest {

	private static final String OWNER = "did:key:z6MkParts";
	private static final long NOW = System.currentTimeMillis();

	private final InboxScreen screen = new InboxScreen(new InboxScreen.Listener() {
		@Override
		public void onAnswer(Inbox.Request r, Inbox.Answer a) {
		}

		@Override
		public void onReject(Inbox.Request r, String reason) {
		}

		@Override
		public void onRead(List<Told> told) {
		}
	});

	private static Inbox.Ask ask(String id, String type) {
		return new Inbox.Ask(id, type, "Prompt " + type, true, true, List.of(new Inbox.Option("one", "First choice", List.of())),
			List.of(new Inbox.Grant("w/notes", "crud/read", null)), List.of());
	}

	private static Inbox.Request request(String id, String status, Inbox.Ask... asks) {
		return new Inbox.Request(id, "did:key:z6MkAsker", "scout", "Title " + id, "About " + id, List.of(asks), status, NOW,
			NOW + 3_600_000, null, OWNER);
	}

	private static Notice notice(String id, Kind kind) {
		return new Notice(id, OWNER, Sender.TAU, "tau", kind, "Notice " + id, "Text of " + id, "Reason for " + id, "home", null, null, null, NOW, false);
	}

	private String said() {
		StringBuilder said = new StringBuilder();
		said(screen, said);
		return said.toString();
	}

	private static void said(Container in, StringBuilder said) {
		for (Component c : in.getComponents()) {
			if (c instanceof JLabel l) said.append(l.getText()).append('\n');
			if (c instanceof AbstractButton b) said.append(b.getText()).append('\n');
			if (c instanceof JTextComponent t) said.append(t.getText()).append('\n');
			if (c instanceof JComponent j && j.getToolTipText() != null) said.append(j.getToolTipText()).append('\n');
			if (c instanceof Container k) said(k, said);
		}
	}

	private void has(String... parts) {
		String said = said();
		for (String part : parts) assertTrue(said.contains(part), part + " is missing from:\n" + said);
	}

	@Test
	void aRequestKeepsEveryPart() {
		for (String type : List.of("approval", "text", "choice", "checkboxes", "token")) {
			screen.setRequests(List.of(request(type, "open", ask("q", type))));
			screen.renderNow();
			has("Waiting on you", "Title " + type, "About " + type, "Asked by", "expires in", "Prompt " + type, "Comment (optional)", "Add a comment", "Reject…",
				"Show or hide this request", "Requests waiting for your decision", "Next expires in");
			assertTrue(screen.cardsShown().get(0).route() != null, "the line from the asker");
		}
		screen.setRequests(List.of(request("choice", "open", ask("q", "choice"))));
		screen.renderNow();
		has("First choice", "Answer");
		screen.setRequests(List.of(request("grant", "open", ask("q", "approval"))));
		screen.renderNow();
		has("Also grant crud/read on w/notes");
		screen.setRequests(List.of(request("yes", "open", ask("q", "approval"), new Inbox.Ask(tau.OwnAsks.ALWAYS, "approval", "Always?", false, false,
			List.of(), List.of(), List.of()))));
		screen.renderNow();
		has("Approve", "Decline", "Always allow", "Decline answers no. Reject turns the request down without answering it.");
	}

	@Test
	void anEarlierRequestKeepsItsOutcome() {
		String[][] outcomes = { { "answered", "Answered" }, { "rejected", "Rejected" }, { "expired", "Expired unanswered" },
			{ "cancelled", "Withdrawn by the requester" } };
		for (String[] o : outcomes) {
			screen.setRequests(List.of(request("a", o[0], ask("q", "approval"))));
			screen.renderNow();
			has("Earlier", "Title a", "Asked by", o[1]);
		}
	}

	@Test
	void aNoticeKeepsEveryPart() {
		screen.setInbox(List.of(), new Snapshot(List.of(notice("s1", Kind.SECURITY), notice("s2", Kind.SECURITY), notice("f", Kind.FIX),
			notice("n", Kind.NEWS)), Set.of(), List.of()));
		screen.renderNow();
		has("Security", "Mark all as seen", "Seen", "Notices", "Needs fixing", "New", "Notice s1", "Text of f", "Reason for n", "From Tau");
	}

	@Test
	void tabLeavesEveryTextBox() {
		screen.setRequests(List.of(request("approval", "open", ask("a", "approval")), request("text", "open", ask("t", "text"))));
		screen.renderNow();
		var manager = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager();
		int boxes = 0;
		for (RequestCard card : screen.cardsShown()) {
			for (Component c : boxes(card.form())) {
				boxes++;
				for (int way : List.of(java.awt.KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, java.awt.KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS)) {
					assertEquals(manager.getDefaultFocusTraversalKeys(way), c.getFocusTraversalKeys(way));
				}
			}
		}
		assertEquals(3, boxes, "a comment on each, and the answer to the question");
	}

	private static List<Component> boxes(Container in) {
		List<Component> boxes = new java.util.ArrayList<>();
		for (Component c : in.getComponents()) {
			if (c instanceof javax.swing.JTextArea t && t.isEditable()) boxes.add(t);
			if (c instanceof Container k) boxes.addAll(boxes(k));
		}
		return boxes;
	}

	@Test
	void theFiltersKeepTheirRowWhenNothingExpires() {
		InboxBar bar = new InboxBar(() -> {
		});
		bar.count(f -> 3);
		for (String soonest : new String[] { "Next expires in 5 min", null }) {
			bar.expires(soonest);
			bar.setSize(1000, 120);
			bar.doLayout();
			Container row = bar.button(InboxFilter.ALL).getParent();
			assertTrue(row.getY() >= bar.search().getY() + bar.search().getHeight(), "under the search box, with the time " + soonest);
		}
	}

	@Test
	void anEmptyInboxSaysSo() {
		screen.renderNow();
		has("Nothing is waiting for you", "When one of your agents needs a decision only you can make");
	}
}
