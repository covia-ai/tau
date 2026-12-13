package tau.ui.settings.signin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.net.URI;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.AbstractButton;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.text.JTextComponent;

import org.junit.jupiter.api.Test;

import tau.connections.signin.Google;
import tau.connections.signin.SignIn;
import tau.connections.signin.SignInException;
import tau.ui.ReadsLook;

/**
 * The sign-in views: the Google setup hands on only a choice that checks out
 * and empties its fields once taken, the card's button follows the state and
 * runs the right action, and the waiting view offers the address to copy only
 * when the browser didn't open.
 */
@ReadsLook
class SignInViewsTest {

	static final String CLIENT = "123456789012-abcdefghijklmnopqrstuvwxyz012345" + ".apps." + "googleusercontent.com" /* built so scanners see no client id */;
	static final String SECRET = "GOCSPX" + "-abcdefghijklmnopqrstuvwxyz01"; // built so scanners see no secret

	private static <T> List<T> all(Container c, Class<T> type) {
		List<T> out = new ArrayList<>();
		for (Component x : c.getComponents()) {
			if (type.isInstance(x)) out.add(type.cast(x));
			if (x instanceof Container k) out.addAll(all(k, type));
		}
		return out;
	}

	private static AbstractButton button(Container c, String accessibleName) {
		return all(c, AbstractButton.class).stream()
			.filter(b -> accessibleName.equals(b.getAccessibleContext().getAccessibleName())).findFirst().orElse(null);
	}

	@Test
	void googleSetupHandsOnOnlyAChoiceThatChecksOut() {
		List<GoogleSetupPanel.Choice> taken = new ArrayList<>();
		List<String> opened = new ArrayList<>();
		GoogleSetupPanel p = new GoogleSetupPanel(taken::add, opened::add);

		p.fill(SECRET, CLIENT, false);
		p.submit(taken::add);
		assertTrue(taken.isEmpty());
		assertNotNull(p.problemText());

		p.fill(CLIENT, SECRET, false);
		p.submit(taken::add);
		assertEquals(1, taken.size());
		assertNull(p.problemText());
		GoogleSetupPanel.Choice c = taken.get(0);
		assertEquals(CLIENT, c.clientId());
		assertEquals(EnumSet.allOf(Google.Service.class), c.services());
		assertFalse(c.allowChanges(), "read only to start with");
		assertFalse(c.toString().contains("GOCSPX"), "the secret stays out of the choice's text");
		for (JTextField f : all(p, JTextField.class)) assertEquals("", f.getText(), "emptied once taken");
		for (JPasswordField f : all(p, JPasswordField.class)) assertEquals(0, f.getPassword().length);

		for (Google.Service s : Google.Service.values()) p.serviceBox(s).doClick(0);
		assertFalse(button(p, "Sign in with Google").isEnabled(), "nothing chosen, nothing to sign in to");
		p.serviceBox(Google.Service.DRIVE).doClick(0);
		p.fill(CLIENT, SECRET, true);
		p.submit(taken::add);
		assertEquals(EnumSet.of(Google.Service.DRIVE), taken.get(1).services());
		assertTrue(taken.get(1).allowChanges());

		button(p, "Open Google Cloud (opens your browser)").doClick(0);
		assertEquals(List.of(Google.QUICK_SETUP), opened);
	}

	@Test
	void theCardsButtonFollowsTheState() {
		AtomicInteger in = new AtomicInteger(), out = new AtomicInteger();
		SignInCard.Actions a = new SignInCard.Actions() {
			public void signIn() {
				in.incrementAndGet();
			}

			public void signOut() {
				out.incrementAndGet();
			}
		};
		SignIn.Status on = new SignIn.Status("google", "Google", SignIn.State.CONNECTED, System.currentTimeMillis() + 60_000, null,
			List.of("MCP_GMAIL"), null, 0);
		SignInCard connected = new SignInCard("Gmail", "inbox", "Read your email", on, a);
		assertNull(connected.primary(), "nothing to do while signed in");
		assertNotNull(connected.chipText());
		button(connected, "Sign out of Gmail").doClick(0);
		assertEquals(1, out.get());

		SignIn.Status off = new SignIn.Status("notion", "Notion", SignIn.State.NEEDS_SIGN_IN, null,
			SignInException.Failure.SIGNED_OUT, List.of("MCP_NOTION"), null, 0);
		SignInCard again = new SignInCard("Notion", "book-open", "Read your pages", off, a);
		assertNotNull(again.chipText());
		assertNotEquals(connected.chipText(), again.chipText(), "the chip tells the two apart");
		again.primary().doClick(0);
		assertEquals(1, in.get());
		assertTrue(all(again, JTextComponent.class).stream().anyMatch(t -> t.getText().equals(off.words())), "says why");

		SignInCard none = new SignInCard("Linear", "list-checks", "Read your issues",
			new SignIn.Status("linear", "Linear", SignIn.State.NOT_CONNECTED, null, null, List.of(), null, 0), a);
		assertNull(none.chipText());
		assertNull(button(none, "Sign out of Linear"));
	}

	@Test
	void theAddressToCopyIsOfferedOnlyWhenTheBrowserDidNotOpen() {
		URI page = URI.create("https://auth.test/authorize?client_id=x&state=y");
		AtomicInteger cancelled = new AtomicInteger();
		SigningInPanel opened = new SigningInPanel("Notion", new SignIn.Progress(SignIn.Phase.IN_BROWSER, page, true),
			cancelled::incrementAndGet);
		assertNull(button(opened, "Copy the Notion sign-in address"));
		opened.cancelButton().doClick(0);
		assertEquals(1, cancelled.get());

		SigningInPanel copy = new SigningInPanel("Notion", new SignIn.Progress(SignIn.Phase.IN_BROWSER, page, false), () -> {});
		assertNotNull(button(copy, "Copy the Notion sign-in address"));
		assertTrue(all(copy, JTextComponent.class).stream().anyMatch(t -> t.getText().equals(page.toString())));
	}
}
