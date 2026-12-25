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
		public boolean storeSecret(String name, String value) { return true; }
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

	private static int forgetButtons(java.awt.Container in) {
		int n = 0;
		for (java.awt.Component c : in.getComponents()) {
			if (c instanceof javax.swing.JButton b && "Forget".equals(b.getText())) n++;
			else if (c instanceof java.awt.Container inner) n += forgetButtons(inner);
		}
		return n;
	}
}
