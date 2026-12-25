package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import org.junit.jupiter.api.Test;

import tau.Tau;
import tau.ui.EventThread;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** The change passphrase form asks its host only for a change that could be made, and keeps nothing typed. Headless. */
@ReadsLook
class VaultPanelTest {

	private final List<String> asked = new ArrayList<>();

	private VaultPanel panel() {
		return new VaultPanel(new VaultPanel.Host() {
			public boolean forgetRemembered() { return true; }

			public Tau.PassphraseChange changePassphrase(char[] current, char[] next) {
				asked.add(new String(current) + " to " + new String(next));
				return new Tau.PassphraseChange(true, false, 2, List.of());
			}
		});
	}

	private static void type(VaultPanel p, String current, String next, String again) {
		p.current.setText(current);
		p.chosen.setText(next);
		p.again.setText(again);
	}

	private static boolean empty(VaultPanel p) {
		return p.current.getPassword().length + p.chosen.getPassword().length + p.again.getPassword().length == 0;
	}

	@Test
	@OnEventThread
	void whatCannotBeAPassphraseIsNeverSent() {
		VaultPanel p = panel();
		String[][] refused = { { "", "long enough", "long enough" }, { "the old one", "short", "short" },
			{ "the old one", "long enough", "not the same" }, { "the old one", "the old one", "the old one" } };
		for (String[] r : refused) {
			type(p, r[0], r[1], r[2]);
			p.change.doClick();
			assertFalse(p.said().isEmpty(), "it says why");
			assertTrue(p.change.isEnabled(), "and can be tried again");
		}
		assertEquals(List.of(), asked);
	}

	@Test
	@OnEventThread
	void lockingDropsWhatWasTyped() {
		VaultPanel p = panel();
		type(p, "the old one", "the new one", "the new one");
		p.clearSensitive();
		assertTrue(empty(p));
		assertEquals("", p.said());
	}

	@Test
	void aChangeClearsTheFieldsAndUnticksTheStoredPassphrase() throws Exception {
		VaultPanel p = EventThread.get(() -> {
			VaultPanel made = panel();
			made.refresh(true);
			type(made, "the old one", "the new one", "the new one");
			made.change.doClick();
			assertFalse(made.change.isEnabled(), "one change at a time");
			return made;
		});
		long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (!EventThread.get(p.change::isEnabled) && System.nanoTime() < until) LockSupport.parkNanos(1_000_000);

		assertEquals(List.of("the old one to the new one"), asked);
		assertTrue(EventThread.get(() -> empty(p)));
		assertFalse(EventThread.get(p::showsRemembered));
		// The page was not on show, as when Tau is locked meanwhile: the outcome waits to be read.
		String outcome = EventThread.get(p::said);
		EventThread.get(() -> {
			p.clearSensitive();
			p.refresh(false);
			return null;
		});
		assertEquals(outcome, EventThread.get(p::said));
	}
}
