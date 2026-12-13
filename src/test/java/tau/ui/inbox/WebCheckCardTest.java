package tau.ui.inbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.swing.AbstractButton;
import javax.swing.text.JTextComponent;

import org.junit.jupiter.api.Test;

import covia.grid.hitl.Hitl;
import tau.Inbox;
import tau.WebGateway;
import tau.ui.ReadsLook;

/**
 * Tau's check before a web request, as the Inbox shows it: the exact address
 * in full, a button per choice that answers in one go, and, once answered,
 * the choice in the button's words. Headless.
 */
@ReadsLook
class WebCheckCardTest {

	private static final String URL = "https://docs.example.org/guides/getting-started?lang=en";
	private final List<String> answered = new ArrayList<>();
	private final RequestForm.Listener listener = new RequestForm.Listener() {
		@Override
		public void onAnswer(Inbox.Request r, Inbox.Answer a) {
			answered.add(r.id() + " " + a.answers());
		}

		@Override
		public void onReject(Inbox.Request r, String reason) {
			answered.add(r.id() + " rejected");
		}
	};

	private static Inbox.Request check(String id, String exact, List<Inbox.Option> options, String status, Inbox.Response response) {
		Inbox.Ask ask = new Inbox.Ask(WebGateway.ASK, "choice", exact, true, false, options, List.of(), List.of());
		return new Inbox.Request(id, "did:a:g:Tau", "Tau", "Open a page on docs.example.org?", "Tau wants to open the address below.",
			List.of(ask), status, System.currentTimeMillis(), 0, response, null);
	}

	private static List<Inbox.Option> pageOptions() {
		return List.of(new Inbox.Option(WebGateway.ONCE, "Allow once", List.of()),
			new Inbox.Option(WebGateway.SITE, "Allow this site for this chat", List.of()),
			new Inbox.Option(WebGateway.BLOCK, "Block", List.of()));
	}

	@Test
	void eachChoiceIsAButtonThatAnswersInOneGo() {
		RequestForm form = new RequestForm(check("r1", URL, pageOptions(), Hitl.OPEN.toString(), null), listener);
		List<AbstractButton> buttons = buttons(form);
		assertEquals(List.of("Allow once", "Allow this site for this chat", "Block"),
			buttons.stream().map(AbstractButton::getText).toList(), "no radio buttons, no Reject: the three choices");
		assertTrue(texts(form).contains(URL), "the address in full");
		buttons.get(1).doClick(0);
		assertEquals(List.of("r1 {" + WebGateway.ASK + "=" + WebGateway.SITE + "}"), answered);
	}

	@Test
	void theNoteHasOneButton() {
		RequestForm form = new RequestForm(check("r2", URL, List.of(new Inbox.Option(WebGateway.SEEN, "Got it", List.of())),
			Hitl.OPEN.toString(), null), listener);
		List<AbstractButton> buttons = buttons(form);
		assertEquals(List.of("Got it"), buttons.stream().map(AbstractButton::getText).toList());
		buttons.get(0).doClick(0);
		assertEquals(List.of("r2 {" + WebGateway.ASK + "=" + WebGateway.SEEN + "}"), answered);
	}

	@Test
	void anAnsweredCheckSaysTheChoiceInWords() {
		Inbox.Response done = new Inbox.Response(Hitl.ANSWERED.toString(), Map.of(WebGateway.ASK, WebGateway.SITE), null, List.of());
		RequestForm form = new RequestForm(check("r3", URL, pageOptions(), Hitl.ANSWERED.toString(), done), listener);
		assertTrue(texts(form).contains("Allow this site for this chat"), texts(form).toString());
		assertTrue(buttons(form).isEmpty(), "nothing left to press");
	}

	private static List<AbstractButton> buttons(Container c) {
		List<AbstractButton> out = new ArrayList<>();
		for (Component k : c.getComponents()) {
			if (k instanceof AbstractButton b && b.isVisible() && !b.getText().isBlank()) out.add(b);
			else if (k instanceof Container inner) out.addAll(buttons(inner));
		}
		return out;
	}

	private static List<String> texts(Container c) {
		List<String> out = new ArrayList<>();
		for (Component k : c.getComponents()) {
			if (k instanceof JTextComponent t) out.add(t.getText());
			if (k instanceof Container inner) out.addAll(texts(inner));
		}
		return out;
	}
}
