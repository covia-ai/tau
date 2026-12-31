package tau.ui.inbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import javax.swing.AbstractButton;
import javax.swing.JComponent;

import org.junit.jupiter.api.Test;

import com.formdev.flatlaf.FlatClientProperties;

import tau.Inbox;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/**
 * The Inbox's decision cards: one filled primary in the whole view, verb
 * buttons for a single approval, the self-approval reason in plain words,
 * and the summary of what is waiting. Headless.
 */
@ReadsLook
@OnEventThread
class DecisionCardsTest {

	private static final long NOW = System.currentTimeMillis();
	private final List<String> answered = new ArrayList<>();
	private final InboxScreen screen = new InboxScreen(new InboxScreen.Listener() {
		@Override
		public void onAnswer(Inbox.Request r, Inbox.Answer a) {
			answered.add(r.id() + " " + a.answers());
		}

		@Override
		public void onReject(Inbox.Request r, String reason) {
			answered.add(r.id() + " rejected");
		}
	});

	private static Inbox.Request approval(String id, String from, long expires) {
		Inbox.Ask ask = new Inbox.Ask("ok", "approval", "Send the weekly summary?", true, true, List.of(), List.of(),
			List.of());
		return new Inbox.Request(id, from, "Release notes", "Send email to 2 recipients", "Ready to send.",
			List.of(ask), covia.grid.hitl.Hitl.OPEN.toString(), NOW, expires, null, null);
	}

	@Test
	void onlyOneFilledPrimaryInTheWholeInbox() {
		screen.setRequests(List.of(approval("r1", "did:a", 0), approval("r2", "did:a", 0), approval("r3", "did:a", 0)));
		screen.renderNow();
		assertEquals(1, filledPrimaries(screen), "one filled primary across every open card");
		// Working in another card moves it there.
		RequestCard second = screen.cardsShown().get(1);
		second.form().setPrimaryActive(true);
		screen.cardsShown().get(0).form().setPrimaryActive(false);
		assertEquals(1, filledPrimaries(screen));
	}

	@Test
	void theFilledPrimarySurvivesANewSetOfRequests() {
		screen.setRequests(List.of(approval("r1", "did:a", 0)));
		screen.renderNow();
		screen.setRequests(List.of(approval("r1", "did:a", NOW + 60_000), approval("r2", "did:a", NOW + 60_000)));
		screen.renderNow();
		assertEquals(1, filledPrimaries(screen));
	}

	@Test
	void aSingleApprovalGetsVerbButtons() {
		screen.setRequests(List.of(approval("r1", "did:a", 0)));
		screen.renderNow();
		RequestForm form = screen.cardsShown().get(0).form();
		assertEquals("Approve", form.answerButton.getText());
		assertEquals("Decline", form.declineButton.getText());
		assertTrue(!form.single().yes.isVisible() && !form.single().no.isVisible(), "the verb buttons answer it");
		form.declineButton.doClick(0);
		assertEquals(List.of("r1 {ok=false}"), answered);
	}

	/** One card offering a grant with its yes, as the form that answers it; {@link #grants} holds what each answer sent. */
	private RequestForm offeringAGrant() {
		Inbox.Ask ask = new Inbox.Ask("ok", "approval", "Read the notes?", true, false, List.of(),
			List.of(new Inbox.Grant("w/notes", "crud/read", null)), List.of());
		return new RequestForm(new Inbox.Request("r1", "did:a", "Scout", "Read your notes?", "Ready.", List.of(ask),
			covia.grid.hitl.Hitl.OPEN.toString(), NOW, 0, null, null), new InboxScreen.Listener() {
				@Override
				public void onAnswer(Inbox.Request r, Inbox.Answer a) {
					grants.add(a.answers() + " " + a.echoes().size());
				}

				@Override
				public void onReject(Inbox.Request r, String reason) {
					grants.add("rejected: " + reason);
				}
			});
	}

	private final List<String> grants = new ArrayList<>();

	private static javax.swing.JCheckBox grantBox(java.awt.Container c) {
		for (Component k : c.getComponents()) {
			if (k instanceof javax.swing.JCheckBox b && b.getText().startsWith("Also grant")) return b;
			if (k instanceof Container kc && grantBox(kc) != null) return grantBox(kc);
		}
		return null;
	}

	@Test
	void aGrantBesideApproveCanBeTickedAndGoesOnlyWithAYes() {
		RequestForm form = offeringAGrant();
		var box = grantBox(form);
		assertTrue(box.isEnabled(), "it can be ticked before Approve is pressed");
		assertFalse(box.isSelected(), "and is never ticked for you");
		form.answerButton.doClick(0);
		form.setBusy(false); // not sent after all
		assertTrue(box.isEnabled(), "still there to tick");
		box.doClick(0);
		form.declineButton.doClick(0);
		form.setBusy(false);
		form.answerButton.doClick(0);
		assertEquals(List.of("{ok=true} 0", "{ok=false} 0", "{ok=true} 1"), grants);
	}

	@Test
	void aCommentIsCarriedIntoTheReasonForRejecting() {
		RequestForm form = offeringAGrant();
		grantBox(form).doClick(0);
		form.comment.setText("Not this week.\nAsk again on Monday. ");
		List<String> began = new ArrayList<>();
		form.askReason = start -> {
			began.add(start);
			return null;
		};
		form.rejectButton.doClick(0);
		assertEquals(List.of("Not this week. Ask again on Monday."), began, "the reason starts from the comment");
		assertEquals(List.of(), grants, "and nothing is sent when they think again");
		assertEquals("Not this week.\nAsk again on Monday. ", form.comment.getText(), "the comment stays as written");
		form.askReason = start -> start;
		form.rejectButton.doClick(0);
		assertEquals(List.of("rejected: Not this week. Ask again on Monday."), grants);
	}

	@Test
	void aQuestionTauCannotAnswerOffersOnlyReject() {
		Inbox.Ask yes = new Inbox.Ask("ok", "approval", "Go ahead?", true, false, List.of(), List.of(), List.of());
		for (boolean required : new boolean[] { true, false }) {
			Inbox.Ask token = new Inbox.Ask("key", "token", "Sign a token", required, false, List.of(), List.of(), List.of());
			RequestForm form = new RequestForm(new Inbox.Request("r1", "did:a", "Scout", "Sign this?", "Ready.",
				List.of(yes, token), covia.grid.hitl.Hitl.OPEN.toString(), NOW, 0, null, null), null);
			assertEquals(!required, form.isAncestorOf(form.answerButton), "Answer, with the token required: " + required);
			assertTrue(form.isAncestorOf(form.rejectButton));
		}
	}

	private RequestForm offeringAlways() {
		Inbox.Ask ok = new Inbox.Ask("ok", "approval", "Allow it?", false, false, List.of(), List.of(), List.of());
		Inbox.Ask always = new Inbox.Ask(tau.OwnAsks.ALWAYS, "approval", "Always allow Tau to replace anything in notes",
			false, false, List.of(), List.of(), List.of());
		screen.setRequests(List.of(new Inbox.Request("r1", "did:a", "Tau", "Replace your note plan?", "Ready.",
			List.of(ok, always), covia.grid.hitl.Hitl.OPEN.toString(), NOW, 0, null, null)));
		screen.renderNow();
		answered.clear();
		return screen.cardsShown().get(0).form();
	}

	@Test
	void aCardThatOffersAlwaysAllowAnswersEachButtonInOneGo() {
		RequestForm form = offeringAlways();
		assertTrue(form.isAncestorOf(form.alwaysButton), "offered beside Approve");
		assertTrue(texts(form).stream().anyMatch(t -> t.contains("anything in notes")), "the card says what always covers");
		form.alwaysButton.doClick(0);
		assertEquals(List.of("r1 {ok=true, always=true}"), answered);
		// Not sent after all: the next button's answer carries nothing over from the last.
		answered.clear();
		form.setBusy(false);
		form.answerButton.doClick(0);
		form.setBusy(false);
		form.declineButton.doClick(0);
		assertEquals(List.of("r1 {ok=true}", "r1 {ok=false}"), answered);
	}

	@Test
	void aCardWithOneQuestionOffersNoAlwaysAllow() {
		screen.setRequests(List.of(approval("r1", "did:a", 0)));
		screen.renderNow();
		RequestForm form = screen.cardsShown().get(0).form();
		assertFalse(form.isAncestorOf(form.alwaysButton));
	}

	@Test
	void anAnsweredCardKeepsItsAnswerAndDropsItsChoices() {
		Inbox.Ask ask = new Inbox.Ask("ok", "approval", "Allow it?", true, true, List.of(), List.of(), List.of());
		Inbox.Response said = new Inbox.Response("answered", java.util.Map.of("ok", "true"), null, List.of());
		Inbox.Request done = new Inbox.Request("r9", "did:a", "Tau", "Overwrite w/notes/plan?",
			"Tau wants to replace your note plan. Nothing changes until you approve.\n\nDetails: w/notes/plan  ·  v/ops/covia/write",
			List.of(ask), "answered", NOW, 0, said, null);
		RequestForm form = new RequestForm(done, null);
		List<String> texts = texts(form);
		assertTrue(texts.stream().anyMatch(t -> t.contains("Allow it?") && t.contains("Approved")), texts.toString());
		assertFalse(form.input("ok").isShowing() || form.isAncestorOf(form.input("ok")), "no choices on an answered card");
		assertEquals("Tau wants to replace your note plan. Nothing changes until you approve.",
			RequestForm.splitDetails(done.description())[0]);
		assertEquals("w/notes/plan  ·  v/ops/covia/write", RequestForm.splitDetails(done.description())[1]);
	}

	private static List<String> texts(java.awt.Container c) {
		List<String> out = new ArrayList<>();
		for (java.awt.Component k : c.getComponents()) {
			if (k instanceof javax.swing.text.JTextComponent t) out.add(t.getText());
			else if (k instanceof javax.swing.JLabel l) out.add(l.getText());
			if (k instanceof java.awt.Container sub) out.addAll(texts(sub));
		}
		return out;
	}

	@Test
	void aRenderWhileAnAnswerIsSendingLeavesItsButtonsOff() {
		screen.setRequests(List.of(approval("r1", "did:a", 0)));
		screen.renderNow();
		RequestForm form = screen.cardsShown().get(0).form();
		form.setBusy(true);
		screen.setRequests(List.of(approval("r1", "did:a", 0), approval("r2", "did:a", 0)));
		screen.renderNow();
		assertFalse(form.answerButton.isEnabled(), "still sending");
		form.setBusy(false);
		assertTrue(form.answerButton.isEnabled());
	}

	@Test
	void theSummarySaysTheSoonestExpiry() {
		assertEquals("Next expires in 28 min", InboxScreen.summary(
			List.of(approval("a", "x", NOW + 28 * 60_000L - 1000), approval("b", "x", NOW + 90 * 60_000L)), NOW));
		assertEquals(null, InboxScreen.summary(List.of(approval("a", "x", 0)), NOW));
	}

	/** An open question from {@code agent} with {@code asks}, each taking a comment of its own. */
	private static Inbox.Request question(Inbox.Ask... asks) {
		return new Inbox.Request("q1", "did:a", "scout", "Which day?", "Scout needs a day for the review.",
			List.of(asks), covia.grid.hitl.Hitl.OPEN.toString(), NOW, 0, null, null);
	}

	private static Inbox.Ask choice(String id) {
		return new Inbox.Ask(id, "choice", "Which day suits you?", true, true,
			List.of(new Inbox.Option("tue", "Tuesday", List.of()), new Inbox.Option("wed", "Wednesday", List.of())),
			List.of(), List.of());
	}

	/** QA V-22: a question card offers one comment box, the labelled one under the choices, and it carries the comment. */
	@Test
	void aQuestionCardHasOneCommentBox() {
		RequestForm form = new RequestForm(question(choice("day")), null);
		List<javax.swing.text.JTextComponent> boxes = commentBoxes(form);
		assertEquals(1, boxes.size(), "one comment box");
		assertTrue(boxes.get(0) == form.comment, "the card's own, labelled one");
		((RequestForm.ChoiceInput) form.input("day")).buttons.get("tue").setSelected(true);
		form.comment.setText("Morning, please.");
		Inbox.Answer a = form.collect();
		assertEquals("tue", a.answers().get("day"));
		assertEquals("Morning, please.", a.comment());
		assertTrue(a.comments().isEmpty(), "no second comment rides along");
	}

	@Test
	void aCardWithSeveralQuestionsStillHasOneCommentBox() {
		RequestForm form = new RequestForm(question(choice("day"), choice("backup")), null);
		List<javax.swing.text.JTextComponent> boxes = commentBoxes(form);
		assertEquals(1, boxes.size(), "one comment box");
		assertTrue(boxes.get(0) == form.comment, "the card's own, labelled one");
	}

	/** The text boxes the owner can type in, as far as the tree shows them. */
	private static List<javax.swing.text.JTextComponent> commentBoxes(Container c) {
		List<javax.swing.text.JTextComponent> out = new ArrayList<>();
		for (Component k : c.getComponents()) {
			if (k instanceof javax.swing.text.JTextComponent t && t.isEditable() && visibleInTree(t)) out.add(t);
			if (k instanceof Container sub) out.addAll(commentBoxes(sub));
		}
		return out;
	}

	private static int filledPrimaries(Component c) {
		int n = 0;
		if (c instanceof AbstractButton b && c instanceof JComponent j
				&& "primary".equals(j.getClientProperty(FlatClientProperties.STYLE_CLASS)) && visibleInTree(b)) {
			n++;
		}
		if (c instanceof Container k) for (Component child : k.getComponents()) n += filledPrimaries(child);
		return n;
	}

	/** Visible as far as the tree goes (no window when headless): every ancestor visible, folded bodies excluded. */
	private static boolean visibleInTree(Component c) {
		for (Component p = c; p != null; p = p.getParent()) if (!p.isVisible()) return false;
		return true;
	}
}
