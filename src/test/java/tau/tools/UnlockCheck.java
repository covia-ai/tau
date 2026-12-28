package tau.tools;

import java.awt.Window;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import javax.swing.AbstractButton;
import javax.swing.JButton;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.text.JTextComponent;

import tau.RememberedPassphrase;
import tau.Tau;
import tau.tools.ScreenShots.Screens;
import tau.ui.MainWindow;
import tau.ui.WelcomePanel;
import tau.ui.onboarding.OnboardingWizard;
import tau.ui.onboarding.RecoveryDialog;
import tau.ui.onboarding.UnlockDialog;
import tau.ui.settings.VaultPanel;
import tau.vault.Vault;

/**
 * Gets in and out of a real Tau through its own windows, on the platform it
 * runs on: a first start that fails and is tried again, unlocking, changing
 * the passphrase, opening with a stored one, right or wrong, taking over from
 * another that is running, recovery with a damaged vault file, and setup over
 * data already there. Each step is a launch of its own on one throwaway data
 * folder, so what one leaves on the disk is what the next opens. The
 * Platforms workflow runs it; it needs a display.
 *
 * <p>Usage: {@code UnlockCheck}, which exits with an error at the first step
 * that goes wrong.</p>
 */
public final class UnlockCheck {

	private static final String PHRASE = "abandon ".repeat(11) + "about";
	private static final String FIRST = "the first passphrase", SECOND = "the second passphrase", THIRD = "the third passphrase",
		FOURTH = "the fourth passphrase", FIFTH = "the fifth passphrase";
	private static final long WAIT = TimeUnit.SECONDS.toMillis(90);
	private static final List<String> STEPS = List.of("setupFails", "unlockAndChange", "openAhead", "lockAhead", "takeOver", "storedIsWrong",
		"startFails", "recover", "setupAgain", "reopen");

	private final Path home;
	/** The one to take over from, in {@link #takeOver}. */
	private final Process running;
	private final MainWindow window;
	private final Screens screens;
	private final Tau app;

	/** Opens Tau on {@code home}, on the port of the one running there if there is one. */
	private UnlockCheck(Path home, Process running) throws Exception {
		this.home = home;
		this.running = running;
		Path config = home.resolve("config.json");
		if (running == null) {
			int port;
			try (ServerSocket s = new ServerSocket(0)) {
				port = s.getLocalPort();
			}
			Files.writeString(config, "{\"venue\": {\"name\": \"Tau\", \"port\": %d, \"store\": \"%s\"}, \"chat\": {\"llmOperation\": \"v/test/ops/llm\"}}"
				.formatted(port, store().toString().replace('\\', '/')));
		}
		Tau.main(new String[] { config.toString() });
		window = ScreenShots.waitFor(UnlockCheck::mainWindow, WAIT); // hidden until unlocked
		screens = new Screens(window);
		app = screens.app();
	}

	public static void main(String[] args) throws Exception {
		if (args.length == 0) {
			everyStep();
			return;
		}
		Process running = null;
		try {
			Path folder = Path.of(args[1]);
			if (args[0].endsWith("Ahead")) unlockWithoutAsking(folder, THIRD);
			if (args[0].equals("takeOver")) {
				unlockWithoutAsking(folder, THIRD);
				tau.Prefs.load(folder).setBool("startup.takeOver", true);
				running = new ProcessBuilder(launch("beTakenOver", folder)).inheritIO().start();
				ScreenShots.waitFor(() -> Files.exists(folder.resolve(UP)) ? true : null, 2 * WAIT); // its window, then its chat
			}
			if (args[0].equals("storedIsWrong")) unlockWithoutAsking(folder, FIRST);
			if (args[0].equals("startFails")) {
				unlockWithoutAsking(folder, THIRD);
				Files.move(folder.resolve("data"), folder.resolve("aside"));
				Files.writeString(folder.resolve("data"), "in the way of the store's folder");
			}
			UnlockCheck check = new UnlockCheck(folder, running);
			UnlockCheck.class.getDeclaredMethod(args[0]).invoke(check);
			System.out.println("PASSED " + args[0]);
			check.app.exit(); // returns at once, closes the store, then ends this process
			Thread.sleep(WAIT);
			System.out.println("Tau did not quit");
		} catch (Throwable t) {
			t.printStackTrace();
		}
		if (running != null) running.destroyForcibly();
		Runtime.getRuntime().halt(1);
	}

	/** The command that runs {@code step} in a process of its own, for this one's account folder. */
	private static List<String> launch(String step, Path home) {
		return List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Duser.home=" + System.getProperty("user.home"),
			"-cp", System.getProperty("java.class.path"), UnlockCheck.class.getName(), step, home.toString());
	}

	private static void everyStep() throws Exception {
		Path home = Files.createTempDirectory("tau-unlock-check");
		System.setProperty("user.home", Files.createTempDirectory("tau-unlock-check-account").toString()); // nothing of the real one is looked at
		for (String step : STEPS) {
			Path log = home.resolveSibling(home.getFileName() + "-" + step + ".log");
			Process p = new ProcessBuilder(launch(step, home)).redirectErrorStream(true).redirectOutput(log.toFile()).start();
			boolean ended = p.waitFor(8, TimeUnit.MINUTES);
			if (!ended) p.destroyForcibly().waitFor();
			String said = Files.readString(log);
			if (!ended || p.exitValue() != 0 || !said.contains("PASSED " + step)) {
				System.out.println(said);
				System.out.println("FAILED " + step);
				System.exit(1);
			}
			noPassphraseIn(home, said);
			System.out.println("PASSED " + step);
			if (step.equals("recover")) Files.delete(home.resolve(Vault.IDENTITY_FILE)); // for the next to find gone
		}
	}

	/** Nothing typed may reach any file of the data folder, its logs included, or the console. */
	private static void noPassphraseIn(Path home, String said) throws Exception {
		try (var files = Files.walk(home)) {
			for (Path f : files.filter(Files::isRegularFile).toList()) {
				String held = Files.readString(f, java.nio.charset.StandardCharsets.ISO_8859_1);
				for (String secret : List.of(FIRST, SECOND, THIRD, FOURTH, FIFTH, PHRASE)) {
					if (held.contains(secret) || said.contains(secret)) throw new IllegalStateException("A passphrase or phrase is in " + f);
				}
			}
		}
	}

	// The steps, in order

	/** The first start fails, as with a disk or port that is not there; so does a second try, with another passphrase. */
	void setupFails() throws Exception {
		Files.writeString(store().getParent(), "in the way of the store's folder");
		OnboardingWizard wizard = showing(OnboardingWizard.class);
		Object create = Screens.field(wizard, "createNew");
		check(Boolean.TRUE.equals(create), "setup offers a new identity first");
		importPhrase(wizard, FIRST);
		finishAndFail(wizard);
		check(opens(FIRST), "the first passphrase is saved");

		while (!"PASSPHRASE".equals(String.valueOf(Screens.field(wizard, "step")))) press(wizard, "back");
		type(wizard, "pass1", SECOND);
		type(wizard, "pass2", SECOND);
		for (int i = 0; i < 3; i++) press(wizard, "next");
		finishAndFail(wizard);
		check(opens(SECOND) && !opens(FIRST), "the passphrase chosen last is the one that works");
	}

	/** Tau is opened later, asks for the name that was never saved, and its passphrase is changed. */
	void unlockAndChange() throws Exception {
		Files.deleteIfExists(store().getParent());
		Files.createDirectories(store().getParent());
		unlock(FIRST, false);
		unlock(SECOND, true);
		WelcomePanel asks = showing(WelcomePanel.class);
		JTextField name = Screens.all(asks, JTextField.class).get(0);
		onEdt(() -> {
			name.setText("Ada");
			name.postActionEvent();
		});
		chatReady();

		RememberedPassphrase.store(home, SECOND.toCharArray()); // as if ticked at the unlock
		screens.settings("VAULT");
		VaultPanel page = showing(VaultPanel.class);
		change(page, FIRST, THIRD);
		check(opens(SECOND), "a wrong current passphrase changes nothing");
		change(page, SECOND, THIRD);
		check(opens(THIRD) && !opens(SECOND), "the new passphrase opens the vault, the old one does not");
		check(!RememberedPassphrase.exists(home), "the stored one is forgotten");

		onEdt(app::logout);
		unlock(SECOND, false);
		unlock(THIRD, true);
		chatReady();
		app.setKeepToolToken(true); // for recovery to withdraw
	}

	/** With the passphrase stored the window is there at once, and what is asked of it then is done once Tau has started. */
	void openAhead() throws Exception {
		check(window.isShowing(), "the window is up");
		tau.ui.chat.ChatPanel chat = (tau.ui.chat.ChatPanel) Screens.field(window, "chatPanel");
		JTextComponent box = (JTextComponent) Screens.field(chat, "input");
		String place = screens.place();
		onEdt(() -> {
			check(!screens.chatReady(), "the venue is still starting");
			box.setText("Said while Tau was starting");
			((JButton) Screens.field(chat, "send")).doClick();
			window.go(tau.ui.shell.Destination.VAULT);
			check(place.equals(screens.place()), "there is no Vault to show yet");
			check(!box.getText().isEmpty(), "the message waits in its box");
		});
		chatReady();
		ScreenShots.waitFor(() -> !place.equals(screens.place()) ? true : null, WAIT);
		ScreenShots.waitFor(() -> box.getText().isEmpty() ? true : null, WAIT);
		ScreenShots.waitFor(() -> String.valueOf(app.agentRecord(app.mainAgentId())).contains("Said while Tau was starting") ? true : null, WAIT);
		noDialog();
		app.forgetRememberedPassphrase();
	}

	/** Lock pressed while Tau is starting is done as soon as it has, whatever is asked for next, and the passphrase opens it again. */
	void lockAhead() throws Exception {
		onEdt(() -> {
			check(!screens.chatReady(), "the venue is still starting");
			((tau.ui.shell.Commands) Screens.field(window, "commands")).get("lock").action().run();
			window.go(tau.ui.shell.Destination.VAULT);
		});
		window(UnlockDialog.class);
		check(!window.isShowing(), "the window is put away");
		unlock(THIRD, true);
		chatReady();
		check(window.isShowing(), "the window is back");
	}

	/** What the Tau of {@link #beTakenOver} leaves in the data folder: it is up, with its window there; and that has gone. */
	private static final String UP = "check.up", AWAY = "check.away";

	/** Not a step: the Tau that {@link #takeOver} finds running, until that has it stop. */
	void beTakenOver() throws Exception {
		chatReady();
		onEdt(() -> {
			// Within the smallest screen this runs on, 1024 wide: macOS moves a new window that hangs over the edge.
			window.setBounds(10, 50, 1010, 640);
			window.addHierarchyListener(e -> {
				if (window.isShowing()) return;
				try {
					Files.writeString(home.resolve(AWAY), "");
				} catch (java.io.IOException x) {
					throw new java.io.UncheckedIOException(x);
				}
			});
		});
		Thread.sleep(500); // for the system to move it, if it will
		Path up = home.resolve(UP + ".part");
		onEdt(() -> Files.writeString(up, window.getBounds().toString()));
		Files.move(up, home.resolve(UP));
		Thread.sleep(WAIT);
		throw new IllegalStateException("Nothing took over");
	}

	/** Another Tau is running: this one's window takes the place of that one's, never beside it, and its venue follows. */
	void takeOver() throws Exception {
		ScreenShots.waitFor(() -> window.isShowing() ? true : null, WAIT);
		check(Files.exists(home.resolve(AWAY)), "the other one's window went first");
		String place = Files.readString(home.resolve(UP));
		onEdt(() -> check(place.equals(window.getBounds().toString()), "it opens where that one was, " + place + ", not at " + window.getBounds()));
		chatReady();
		check(!running.isAlive(), "the other one has ended");
		for (Window w : Window.getWindows()) check(w == window || !w.isShowing(), "only the window is up");
		Files.delete(home.resolve(UP));
		Files.delete(home.resolve(AWAY));
		app.forgetRememberedPassphrase();
	}

	/** A stored passphrase that no longer works gives way to the unlock window, which takes the right one. */
	void storedIsWrong() throws Exception {
		unlock(THIRD, true);
		chatReady();
		check(window.isShowing(), "the window is back");
		app.forgetRememberedPassphrase();
	}

	/** The venue can't start behind the window: the unlock window takes its place, ready to try again. */
	void startFails() throws Exception {
		UnlockDialog dialog = window(UnlockDialog.class);
		JButton again = (JButton) Screens.field(Screens.field(dialog, "panel"), "unlock");
		ScreenShots.waitFor(() -> again.isEnabled() ? true : null, WAIT);
		check(!window.isShowing(), "the window is put away");
		Files.delete(home.resolve("data"));
		Files.move(home.resolve("aside"), home.resolve("data"));
		onEdt(again::doClick);
		chatReady();
		check(window.isShowing() && !dialog.isShowing(), "the window is back");
		app.forgetRememberedPassphrase();
	}

	/** The salt is damaged: no passphrase opens Tau, and the recovery phrase does. */
	void recover() throws Exception {
		Path salt = home.resolve(Vault.SALT_FILE);
		Files.write(salt, new byte[] { 1, 2, 3 });
		unlock(THIRD, false);
		check(Files.size(salt) == 3, "unlocking makes no new salt");

		UnlockDialog dialog = window(UnlockDialog.class);
		press(dialog, "Forgot passphrase?", true);
		RecoveryDialog recovery = window(RecoveryDialog.class);
		onEdt(() -> {
			((JTextComponent) Screens.field(recovery, "phrase")).setText(PHRASE);
			((JPasswordField) Screens.field(recovery, "pass1")).setText(FOURTH);
			((JPasswordField) Screens.field(recovery, "pass2")).setText(FOURTH);
		});
		press(recovery, "recover");
		chatReady();
		check(opens(FOURTH), "the new passphrase opens the vault");
		check("ada".equals(slug()), "the same person");
		check(!app.keepToolToken(), "the login for local tools is withdrawn");
	}

	/** The identity is gone: setup takes the phrase, and another name, for the owner already there. */
	void setupAgain() throws Exception {
		OnboardingWizard wizard = showing(OnboardingWizard.class);
		importPhrase(wizard, FIFTH);
		press(wizard, "next");
		chatReady();
		check("ada".equals(slug()), "the same person, whatever name is typed");
	}

	void reopen() throws Exception {
		unlock(FIFTH, true);
		chatReady();
		check("ada".equals(slug()), "the same person");
		Files.delete(home.resolve(Vault.IDENTITY_FILE));
		onEdt(app::logout);
		unlock(FIFTH, false);
	}

	// How they are taken

	/** As the owner's choice at an earlier unlock, and in Settings. */
	private static void unlockWithoutAsking(Path home, String passphrase) throws Exception {
		RememberedPassphrase.store(home, passphrase.toCharArray());
		tau.Prefs.load(home).setBool("startup.unlock", true);
	}

	private static void noDialog() {
		for (Window w : Window.getWindows()) check(!(w instanceof UnlockDialog), "nothing asked for a passphrase");
	}

	private Path store() {
		return home.resolve("data").resolve("venue.etch");
	}

	private String slug() throws Exception {
		return ((tau.Identity) Screens.field(window, "identity")).slug();
	}

	/** As far as Finish, which is left to press. */
	private void importPhrase(OnboardingWizard wizard, String passphrase) throws Exception {
		press(wizard, "next");
		type(wizard, "pass1", passphrase);
		type(wizard, "pass2", passphrase);
		press(wizard, "next");
		var create = OnboardingWizard.class.getDeclaredField("createNew");
		create.setAccessible(true);
		onEdt(() -> create.set(wizard, false));
		press(wizard, "next");
		onEdt(() -> {
			((JTextComponent) Screens.field(wizard, "importArea")).setText(PHRASE);
			((JTextField) Screens.field(wizard, "nameField")).setText("Somebody Else");
		});
		press(wizard, "next");
		check("NAME".equals(String.valueOf(Screens.field(wizard, "step"))), "setup is at its last step");
	}

	private void finishAndFail(OnboardingWizard wizard) throws Exception {
		press(wizard, "next");
		JButton finish = (JButton) Screens.field(wizard, "next");
		ScreenShots.waitFor(() -> finish.isEnabled() ? true : null, WAIT); // it says why, and can be tried again
		check(wizard.isShowing(), "setup is still there");
	}

	/** Types {@code passphrase} on the unlock window and presses the button, which must open Tau or, not {@code opening}, say why not. */
	private void unlock(String passphrase, boolean opening) throws Exception {
		UnlockDialog dialog = window(UnlockDialog.class);
		JPasswordField field = Screens.all(dialog, JPasswordField.class).get(0);
		onEdt(() -> {
			field.setText(passphrase);
			((JButton) Screens.field(Screens.field(dialog, "panel"), "unlock")).doClick();
		});
		ScreenShots.waitFor(() -> !dialog.isShowing() || field.isEnabled() ? true : null, WAIT);
		check(dialog.isShowing() != opening, opening ? "the passphrase opens Tau" : "it is refused");
	}

	private void change(VaultPanel page, String current, String next) throws Exception {
		JPasswordField first = (JPasswordField) Screens.field(page, "current");
		onEdt(() -> {
			first.setText(current);
			((JPasswordField) Screens.field(page, "chosen")).setText(next);
			((JPasswordField) Screens.field(page, "again")).setText(next);
			((JButton) Screens.field(page, "change")).doClick();
		});
		ScreenShots.waitFor(() -> first.isEnabled() ? true : null, WAIT);
	}

	private boolean opens(String passphrase) throws Exception {
		try {
			Vault.unlock(home, passphrase.toCharArray()).seedHex();
			return true;
		} catch (Vault.WrongPassphrase e) {
			return false;
		}
	}

	private void chatReady() throws Exception {
		ScreenShots.waitFor(() -> screens.chatReady() && Screens.field(window, "identity") != null ? true : null, WAIT);
	}

	private <T extends java.awt.Component> T showing(Class<T> type) throws Exception {
		return ScreenShots.waitFor(() -> Screens.all(window, type).stream().filter(java.awt.Component::isShowing).findFirst().orElse(null), WAIT);
	}

	/** The window once it is made, which behind the unlock window is a moment after that. */
	private static MainWindow mainWindow() throws Exception {
		MainWindow[] found = { null };
		onEdt(() -> {
			for (Window w : Window.getWindows()) if (w instanceof MainWindow m) found[0] = m;
		});
		return found[0];
	}

	private static <T extends Window> T window(Class<T> type) throws Exception {
		return ScreenShots.waitFor(() -> {
			for (Window w : Window.getWindows()) if (type.isInstance(w) && w.isShowing()) return type.cast(w);
			return null;
		}, WAIT);
	}

	private static void type(Object in, String field, String text) throws Exception {
		onEdt(() -> ((JTextComponent) Screens.field(in, field)).setText(text));
	}

	private static void press(Object in, String field) throws Exception {
		onEdt(() -> ((JButton) Screens.field(in, field)).doClick());
	}

	/** Presses the button that says {@code text}; {@code opensDialog} when it holds the event thread until that closes. */
	private static void press(java.awt.Container in, String text, boolean opensDialog) throws Exception {
		AbstractButton button = Screens.all(in, AbstractButton.class).stream().filter(b -> text.equals(b.getText())).findFirst().orElseThrow();
		if (opensDialog) javax.swing.SwingUtilities.invokeLater(button::doClick);
		else onEdt(button::doClick);
	}

	private interface Act {
		void run() throws Exception;
	}

	private static void onEdt(Act act) throws Exception {
		Screens.onEdt(() -> {
			act.run();
			return null;
		});
	}

	private static void check(boolean so, String what) {
		if (!so) throw new IllegalStateException("Not so: " + what);
	}
}
