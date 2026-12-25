package tau.ui.inbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.swing.text.JTextComponent;

import org.junit.jupiter.api.Test;

import covia.grid.hitl.Hitl;
import tau.Inbox;
import tau.OwnAsks;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** A card whose yes does exactly what it shows: all of it, in one place, whatever it says, before and after the answer. */
@ReadsLook
@OnEventThread
class ExactCardTest {

	private static final String TEXT = "first\n\n\nDetails: <b>second</b>\n" + "x".repeat(3000) + "\nlast";

	@Test
	void theWholeTextIsOnTheCardAndItsButtonsAnswer() {
		List<Object> answers = new ArrayList<>();
		RequestForm form = new RequestForm(card(Hitl.OPEN.toString(), null), new RequestForm.Listener() {
			@Override public void onAnswer(Inbox.Request r, Inbox.Answer a) { answers.add(a.answers()); }
			@Override public void onReject(Inbox.Request r, String reason) { }
		});
		assertTrue(texts(form).contains(TEXT));
		form.answerButton.doClick(0);
		form.declineButton.setEnabled(true);
		form.declineButton.doClick(0);
		assertEquals(List.of(Map.of(OwnAsks.EXACT, true), Map.of(OwnAsks.EXACT, false)), answers);
	}

	@Test
	void anAnsweredCardStillShowsIt() {
		Inbox.Response said = new Inbox.Response("answer", Map.of(OwnAsks.EXACT, "Approved"), null, List.of());
		assertEquals(1, texts(new RequestForm(card(Hitl.ANSWERED.toString(), said), null)).stream().filter(TEXT::equals).count());
	}

	private static Inbox.Request card(String status, Inbox.Response response) {
		return new Inbox.Request("1", "did:a:g:tau", "tau", "Copy text to your clipboard?", "tau wants to copy the text below.",
			List.of(new Inbox.Ask(OwnAsks.EXACT, "approval", TEXT, true, false, List.of(), List.of(), List.of())),
			status, 1, 0, response, "did:a");
	}

	private static List<String> texts(Component c) {
		List<String> out = new ArrayList<>();
		if (c instanceof JTextComponent t) out.add(t.getText());
		if (c instanceof Container k) for (Component child : k.getComponents()) out.addAll(texts(child));
		return out;
	}
}
