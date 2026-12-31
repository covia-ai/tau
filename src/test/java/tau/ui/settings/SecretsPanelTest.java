package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** The Secrets page lists what its host names when it is bound, with or without a store to follow. Headless. */
@ReadsLook
@OnEventThread
class SecretsPanelTest {

	private List<String> names = List.of();

	private final SecretsPanel panel = new SecretsPanel(new SecretsPanel.Host() {
		public List<String> listSecrets() { return names; }
		public String storeSecret(String name, String value) { return null; }
		public boolean deleteSecret(String name) { return true; }
		public String revealSecret(String name, char[] passphrase) { return "value"; }
		public char[] rememberedPassphrase() { return null; }
	});

	@Test
	void bindingShowsTheNamesAsTheyStandEachTime() {
		panel.bind();
		assertEquals(List.of(), panel.shownNames(), "no store and no secrets: an empty list, not a failure");
		names = List.of("OPENAI_API_KEY", "smtp");
		panel.bind();
		assertEquals(names, panel.shownNames());
		panel.clearSensitive();
		assertEquals(List.of(), panel.shownNames(), "nothing is listed once the owner has logged out");
	}

	@Test
	void theKeyThatOpensThePersonalFilesCannotBeForgotten() {
		names = List.of(tau.Tau.DRIVES_KEY);
		panel.bind();
		assertEquals(0, forgetButtons(panel), "nothing offers to forget it");
		names = List.of(tau.Tau.DRIVES_KEY, "smtp");
		panel.bind();
		assertEquals(1, forgetButtons(panel), "any other secret still can be");
	}

	/** Presses the first button in {@code in} whose tip starts with {@code tip}. */
	static boolean press(java.awt.Container in, String tip) {
		for (java.awt.Component c : in.getComponents()) {
			if (c instanceof javax.swing.JButton b && b.getToolTipText() != null && b.getToolTipText().startsWith(tip)) {
				b.doClick(0);
				return true;
			}
			if (c instanceof java.awt.Container inner && press(inner, tip)) return true;
		}
		return false;
	}

	static String text(java.awt.Container in) {
		StringBuilder out = new StringBuilder();
		for (java.awt.Component c : in.getComponents()) {
			if (c instanceof javax.swing.text.JTextComponent t) out.append(t.getText()).append('\n');
			else if (c instanceof java.awt.Container inner) out.append(text(inner));
		}
		return out.toString();
	}

	/** The page goes from view, as another tab or screen takes its place. */
	static void leave(javax.swing.JComponent page) {
		var e = new java.awt.event.HierarchyEvent(page, java.awt.event.HierarchyEvent.HIERARCHY_CHANGED, page, null,
			java.awt.event.HierarchyEvent.SHOWING_CHANGED);
		for (var l : page.getHierarchyListeners()) l.hierarchyChanged(e);
	}

	/** Keeps the event thread going until {@code done}: a value is read off it and handed back on it. */
	private static void until(java.util.function.BooleanSupplier done) {
		var loop = java.awt.Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
		long end = System.nanoTime() + 20_000_000_000L;
		var t = new javax.swing.Timer(10, e -> { if (done.getAsBoolean() || System.nanoTime() > end) loop.exit(); });
		t.start();
		loop.enter();
		t.stop();
		org.junit.jupiter.api.Assertions.assertTrue(done.getAsBoolean(), "in time");
	}

	private java.util.concurrent.CountDownLatch slow = new java.util.concurrent.CountDownLatch(0);
	private volatile int read;

	/** A page with one secret, whose passphrase is remembered, so nothing is asked. */
	private SecretsPanel open() {
		SecretsPanel page = new SecretsPanel(new SecretsPanel.Host() {
			public List<String> listSecrets() { return List.of("smtp"); }
			public String storeSecret(String name, String value) { return null; }
			public boolean deleteSecret(String name) { return true; }
			public String revealSecret(String name, char[] passphrase) throws Exception {
				slow.await();
				read++;
				return "the-value";
			}
			public char[] rememberedPassphrase() { return "pass".toCharArray(); }
		});
		page.bind();
		return page;
	}

	@Test
	void aShownValueIsHiddenOnceThePageIsLeft() {
		SecretsPanel page = open();
		press(page, "Show the value");
		until(() -> text(page).contains("the-value"));
		leave(page);
		org.junit.jupiter.api.Assertions.assertFalse(text(page).contains("the-value"), "back behind its mask");
		// One still being read when the page is left stays hidden too.
		slow = new java.util.concurrent.CountDownLatch(1);
		int before = read;
		press(page, "Show the value");
		leave(page);
		slow.countDown();
		until(() -> read > before);
		boolean[] settled = { false };
		var later = new javax.swing.Timer(200, e -> settled[0] = true);
		later.setRepeats(false);
		later.start();
		until(() -> settled[0]);
		org.junit.jupiter.api.Assertions.assertFalse(text(page).contains("the-value"), "nothing shows once its owner has gone");
	}

	@Test
	void aCopiedValueGoesTheWayThatClearsTheClipboard() {
		SecretsPanel page = open();
		List<String> copied = new java.util.ArrayList<>();
		page.toClipboard = copied::add;
		press(page, "Copy the value");
		until(() -> !copied.isEmpty());
		press(page, "Show the value");
		until(() -> text(page).contains("the-value"));
		press(page, "Copy the value");
		assertEquals(List.of("the-value", "the-value"), copied, "hidden or shown");
		org.junit.jupiter.api.Assertions.assertTrue(
			press(page, "Copy the value (asks for your passphrase while it is hidden); the clipboard is cleared after 60 seconds"),
			"and the button says so");
	}

	private static int forgetButtons(java.awt.Container in) {
		int n = 0;
		for (java.awt.Component c : in.getComponents()) {
			if (c instanceof javax.swing.JButton b && "Forget".equals(b.getText())) n++;
			else if (c instanceof java.awt.Container inner) n += forgetButtons(inner);
		}
		return n;
	}
}
