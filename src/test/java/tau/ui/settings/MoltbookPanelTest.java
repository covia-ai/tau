package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JButton;

import org.junit.jupiter.api.Test;

import tau.Moltbook;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** Forgetting the Moltbook account asks first. Headless. */
@ReadsLook
@OnEventThread
class MoltbookPanelTest {

	private final List<String> calls = new ArrayList<>();

	@Test
	void forgettingTheAccountAsksFirst() {
		MoltbookPanel page = new MoltbookPanel(new MoltbookPanel.Host() {
			@Override public void registerMoltbook(String name, String description) { calls.add("register"); }
			@Override public void connectMoltbook(String apiKey) { calls.add("connect"); }
			@Override public void forgetMoltbook() { calls.add("forget"); }
			@Override public void refreshMoltbookStatus() { calls.add("refresh"); }
		});
		page.showStatus(new Moltbook.Account("sam-agent", "claimed", null, null, 0, 0, 0, null), null);
		JButton forget = button(page, "Forget");
		page.confirmForget = () -> false;
		forget.doClick(0);
		assertEquals(List.of(), calls);
		assertEquals(true, forget.isEnabled(), "nothing has begun");
		page.confirmForget = () -> true;
		forget.doClick(0);
		assertEquals(List.of("forget"), calls);
	}

	private static JButton button(Container in, String text) {
		for (Component c : in.getComponents()) {
			if (c instanceof JButton b && text.equals(b.getText())) return b;
			if (c instanceof Container inner && button(inner, text) != null) return button(inner, text);
		}
		return null;
	}
}
