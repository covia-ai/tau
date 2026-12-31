package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.ui.ReadsLook;
import tau.ui.components.SelectableText;

/** The Identity page as it switches between the owner and the venue operator. Headless. */
@ReadsLook
class ProfilePanelTest {

	private static final String VENUE = "did:key:z6MkTestVenue";

	@Test
	void theHintsShownUnderTheFieldsFollowWhoTheAppActsAs() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			ProfilePanel page = new ProfilePanel(new Idle());
			page.refresh("Sam", VENUE + ":u:sam", VENUE, "00", false, false, null);
			List<String> asOwner = shown(page);
			page.refresh("Sam", VENUE + ":u:sam", VENUE, "00", false, true, null);
			assertNotEquals(asOwner, shown(page), "the name's hint is the operator's while acting as it");
		});
	}

	private final List<String> asked = new ArrayList<>(), did = new ArrayList<>();
	private int answer;

	/** The page for Sam, with {@code typed} in the name field. */
	private ProfilePanel typing(String typed) {
		ProfilePanel page = new ProfilePanel(new ProfilePanel.Host() {
			@Override public void saveName(String name) { did.add("save " + name); }
			@Override public void saveNameOnLeaving(String name) { did.add("leave " + name); }
			@Override public String revealPrimarySeed(char[] passphrase) { return null; }
			@Override public void actAs(boolean operator) { did.add("act as " + (operator ? "operator" : "Sam")); }
		});
		page.ask = (title, text) -> {
			asked.add(title);
			return answer;
		};
		page.refresh("Sam", VENUE + ":u:sam", VENUE, "00", false, false, null);
		find(page, javax.swing.JTextField.class).setText(typed);
		return page;
	}

	@Test
	@tau.ui.OnEventThread
	void aNameNotSavedIsAskedAboutOnLeaving() {
		answer = 0;
		org.junit.jupiter.api.Assertions.assertTrue(typing("Samira").mayLeave());
		assertEquals(List.of("leave Samira"), did, "saved without changing the chat on screen");
		answer = 1;
		ProfilePanel page = typing("Samira");
		org.junit.jupiter.api.Assertions.assertTrue(page.mayLeave());
		assertEquals("Sam", find(page, javax.swing.JTextField.class).getText(), "discarded");
		answer = -1;
		page = typing("Samira");
		org.junit.jupiter.api.Assertions.assertFalse(page.mayLeave());
		assertEquals("Samira", find(page, javax.swing.JTextField.class).getText(), "a closed question leaves it as typed");
		assertEquals(3, asked.size());
		assertEquals(1, did.size());
		// Nothing to ask about: as it was, or empty.
		typing("Sam ").mayLeave();
		typing(" ").mayLeave();
		assertEquals(3, asked.size());
	}

	@Test
	@tau.ui.OnEventThread
	void aNameBeingTypedStaysWhenThePageIsReadAgain() {
		ProfilePanel page = typing("Samira");
		var field = find(page, javax.swing.JTextField.class);
		page.refresh("Sam", VENUE + ":u:sam", VENUE, "00", false, false, null);
		assertEquals("Samira", field.getText(), "the same person under the same name");
		page.refresh("Sammy", VENUE + ":u:sam", VENUE, "00", false, false, null);
		assertEquals("Sammy", field.getText(), "renamed meanwhile: the new name shows");
		field.setText("Samira");
		page.refresh("Sammy", VENUE + ":u:sam", VENUE, "00", false, true, null);
		assertEquals("Operator", field.getText(), "acting as the operator: its label shows");
		field.setText("Night shift");
		page.clearSensitive();
		assertEquals("", field.getText(), "nothing is left for whoever unlocks next");
		org.junit.jupiter.api.Assertions.assertTrue(page.mayLeave());
		assertEquals(List.of(), asked);
	}

	@Test
	@tau.ui.OnEventThread
	void switchingUserAsksAboutTheNameFirst() {
		answer = -1;
		ProfilePanel page = typing("Samira");
		var who = find(page, javax.swing.JComboBox.class);
		who.setSelectedIndex(1);
		assertEquals(List.of(), did, "they stay with the name they are typing");
		assertEquals(0, who.getSelectedIndex());
		answer = 0;
		who.setSelectedIndex(1);
		assertEquals(List.of("leave Samira", "act as operator"), did);
	}

	@Test
	@tau.ui.OnEventThread
	void onlyOneQuestionIsAskedAtATimeAndASavedNameIsNotAskedAboutAgain() {
		ProfilePanel page = typing("Samira");
		page.ask = (title, text) -> {
			asked.add(title);
			org.junit.jupiter.api.Assertions.assertFalse(page.mayLeave(), "something else tries to move meanwhile");
			return 0;
		};
		org.junit.jupiter.api.Assertions.assertTrue(page.mayLeave());
		org.junit.jupiter.api.Assertions.assertTrue(page.mayLeave());
		assertEquals(1, asked.size());
		assertEquals(List.of("leave Samira"), did);
	}

	@Test
	@tau.ui.OnEventThread
	void aNameThatWentWithALockIsNotSavedForWhoeverIsNext() {
		ProfilePanel page = typing("Samira");
		page.ask = (title, text) -> {
			page.clearSensitive();
			return 0;
		};
		org.junit.jupiter.api.Assertions.assertTrue(page.mayLeave());
		assertEquals(List.of(), did);
	}

	@Test
	@tau.ui.OnEventThread
	void aNameThatCannotBeSavedOnLeavingIsKept() {
		ProfilePanel page = new ProfilePanel(new Idle() {
			@Override public void saveNameOnLeaving(String name) { throw new IllegalStateException("no"); }
		});
		page.warn = (title, text) -> asked.add(title);
		page.ask = (title, text) -> 0;
		page.refresh("Sam", VENUE + ":u:sam", VENUE, "00", false, false, null);
		find(page, javax.swing.JTextField.class).setText("Samira");
		org.junit.jupiter.api.Assertions.assertFalse(page.mayLeave());
		assertEquals(List.of("Name not saved"), asked);
		assertEquals("Samira", find(page, javax.swing.JTextField.class).getText());
	}

	private static <T extends Component> T find(Container in, Class<T> type) {
		for (Component c : in.getComponents()) {
			if (type.isInstance(c)) return type.cast(c);
			if (c instanceof Container k && find(k, type) != null) return find(k, type);
		}
		return null;
	}

	/** Every hint spelled out on the page, in order. */
	private static List<String> shown(Component c) {
		List<String> out = new ArrayList<>();
		collect(c, out);
		return out;
	}

	private static void collect(Component c, List<String> out) {
		if (c instanceof SelectableText t && t.isVisible()) out.add(t.getText());
		if (c instanceof Container k) for (Component ch : k.getComponents()) collect(ch, out);
	}

	/** A host that does nothing. */
	private static class Idle implements ProfilePanel.Host {
		@Override
		public void saveName(String name) {
		}

		@Override
		public void saveNameOnLeaving(String name) {
		}

		@Override
		public String revealPrimarySeed(char[] passphrase) {
			return null;
		}

		@Override
		public void actAs(boolean operator) {
		}
	}
}
