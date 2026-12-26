package tau.ui.settings;

import static tau.Tau.APP_NAME;

import java.awt.event.HierarchyEvent;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.SwingWorker;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tau.Tau;
import tau.ui.components.Buttons;
import tau.ui.components.Documents;
import tau.ui.components.Fields;
import tau.ui.components.Labels;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.onboarding.OnboardingUI;
import tau.vault.NewPassphrase;
import tau.vault.Vault;
import net.miginfocom.swing.MigLayout;

/**
 * The <b>Vault</b> settings page: the passphrase that opens Tau. Changes it,
 * always asking for the current one, and shows whether it is remembered on
 * this computer; unticking that and pressing <b>Save</b> forgets it.
 * (Re-enable it from the unlock screen's "Store my passphrase in plaintext on
 * this computer".) What is typed here is dropped when the page is left or Tau
 * is locked.
 */
@SuppressWarnings("serial")
public final class VaultPanel extends SettingsPage {

	private static final Logger log = LoggerFactory.getLogger(VaultPanel.class);

	/** Actions the vault page offers. */
	public interface Host {
		/** Deletes the remembered passphrase; false when it is still there. */
		boolean forgetRemembered();

		/** Changes the passphrase and wipes both arrays; {@link Vault.WrongPassphrase} when {@code current} is wrong. Off the event thread. */
		Tau.PassphraseChange changePassphrase(char[] current, char[] next) throws Exception;
	}

	private final Host host;
	private final JCheckBox remember = new JCheckBox("Store my passphrase in plaintext on this computer");
	private final JLabel hint = Labels.small(" ");
	private boolean baseline;

	final JPasswordField current = Fields.secret(new JPasswordField(24));
	final JPasswordField chosen = Fields.secret(new JPasswordField(24));
	final JPasswordField again = Fields.secret(new JPasswordField(24));
	final JButton change = Buttons.secondary("Change passphrase");
	private final OnboardingUI.Strength strength = new OnboardingUI.Strength();
	private final SelectableText outcome = SelectableText.description(" ");
	private boolean changing;
	/** An outcome that came while the page was hidden, as after Lock: kept until it has been on show. */
	private boolean unseen;

	public VaultPanel(Host host) {
		super("Save");
		this.host = host;
		build();
	}

	/** Refresh with whether a passphrase is currently remembered on this computer. */
	public void refresh(boolean isRemembered) {
		showRemembered(isRemembered);
		clearNote();
		if (!changing && !unseen) say(null, Styles.MUTED);
	}

	private void showRemembered(boolean isRemembered) {
		baseline = isRemembered;
		remember.setSelected(isRemembered);
		remember.setEnabled(isRemembered); // can only be turned OFF here
		hint.setText("To remember it, tick \"Store my passphrase in plaintext on this computer\" on the Welcome back screen.");
		hint.setVisible(!isRemembered);
		primary.setEnabled(false);
	}

	/** Drops whatever was typed, and the last outcome once seen, when the owner locks Tau. */
	public void clearSensitive() {
		clearTyped();
		if (!changing && !unseen) say(null, Styles.MUTED);
	}

	private void build() {
		remember.setOpaque(false);
		remember.setToolTipText("Anyone who can use your computer account can open " + APP_NAME + " without the passphrase");
		remember.addActionListener(e -> primary.setEnabled(remember.isSelected() != baseline));

		primary.setEnabled(false);
		primary.setToolTipText("Apply the change");
		onPrimary(this::onSave);

		group("Change passphrase");
		addField("Current passphrase", current);
		JPanel choosing = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 8, hidemode 3", "[grow]", ""));
		choosing.setOpaque(false);
		choosing.add(chosen, "growx");
		choosing.add(strength);
		addField("New passphrase", choosing);
		addField("New passphrase again", again);
		addSpan(SelectableText.description("A passphrase stored on this computer is forgotten. Your recovery phrase, access tokens and "
			+ "logins stay as they are, and each backup still opens with the passphrase it was made under. If someone else "
			+ "has used your passphrase, revoke tokens in Access too.").small());
		addSpanLeft(change);
		addSpan(outcome);

		group("On this computer");
		addSpan(remember);
		addSpan(hint);

		strength.setVisible(false);
		say(null, Styles.MUTED);
		Documents.onChange(chosen, this::showStrength);
		change.addActionListener(e -> onChange());
		for (JPasswordField f : new JPasswordField[] { current, chosen, again }) f.addActionListener(e -> onChange());
		addHierarchyListener(e -> {
			if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) return;
			if (isShowing()) unseen = false;
			else if (!changing) clearTyped();
		});
	}

	private void showStrength() {
		char[] typed = chosen.getPassword();
		strength.set(OnboardingUI.scorePassphrase(typed));
		strength.setVisible(typed.length > 0);
		Arrays.fill(typed, '\0');
	}

	private void clearTyped() {
		for (JPasswordField f : new JPasswordField[] { current, chosen, again }) f.setText("");
	}

	/** Says {@code text} under the button in {@code tone}, or nothing for null. */
	private void say(String text, String tone) {
		Styles.classes(outcome, tone);
		outcome.setText(text == null ? "" : text);
		outcome.setVisible(text != null);
	}

	/** What the page last said about a change, for tests; empty when nothing. */
	String said() {
		return outcome.getText();
	}

	/** Whether the page shows a passphrase as stored, for tests. */
	boolean showsRemembered() {
		return remember.isSelected();
	}

	private void onChange() {
		if (changing) return;
		char[] old = current.getPassword();
		char[] next = chosen.getPassword();
		char[] repeat = again.getPassword();
		JPasswordField fault = null;
		String problem = null;
		if (old.length == 0) {
			fault = current;
			problem = "Enter your current passphrase.";
		} else if ((problem = NewPassphrase.problem(next, repeat)) != null) {
			fault = (next.length < NewPassphrase.MIN_LENGTH) ? chosen : again;
		} else if (Arrays.equals(old, next)) {
			fault = chosen;
			problem = "That is already your passphrase. Choose a different one.";
		}
		Arrays.fill(repeat, '\0');
		if (problem != null) {
			Arrays.fill(old, '\0');
			Arrays.fill(next, '\0');
			Fields.flag(fault);
			say(problem, Styles.ERROR);
			return;
		}
		busy(true);
		say("Changing your passphrase…", Styles.MUTED);
		new SwingWorker<Tau.PassphraseChange, Void>() {
			@Override
			protected Tau.PassphraseChange doInBackground() throws Exception {
				return host.changePassphrase(old, next);
			}

			@Override
			protected void done() {
				busy(false);
				unseen = !isShowing();
				if (unseen) clearTyped();
				try {
					changed(get());
				} catch (ExecutionException e) {
					failed(e.getCause());
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
		}.execute();
	}

	private void busy(boolean on) {
		changing = on;
		for (JPasswordField f : new JPasswordField[] { current, chosen, again }) f.setEnabled(!on);
		change.setEnabled(!on);
		remember.setEnabled(!on && baseline);
	}

	private void changed(Tau.PassphraseChange result) {
		clearTyped();
		showRemembered(result.stillStored());
		clearNote();
		StringBuilder text = new StringBuilder("Passphrase changed. Use the new one from now on.");
		if (result.forgotStored()) {
			text.append(" The old one is no longer stored on this computer, so ").append(APP_NAME).append(" asks for the new one when it next opens.");
		}
		if (result.stillStored()) {
			text.append(" The old one couldn't be deleted from this computer: untick it below and press Save to try again.");
		}
		if (result.backups() > 0) {
			boolean one = result.backups() == 1;
			text.append(one ? " Your one backup still opens with the passphrase it was" : " Your " + result.backups()
				+ " backups each still open with the passphrase they were").append(" made under. If someone else may know that, delete ")
				.append(one ? "it" : "them").append(" in Settings → General.");
		}
		for (java.nio.file.Path older : result.olderFolders()) {
			text.append(" The folder kept from your older install, ").append(older).append(", still opens with the passphrase it had, "
				+ "which may be stored in it. Delete that folder once you no longer need it.");
		}
		say(text.toString(), result.stillStored() ? Styles.WARNING : Styles.SUCCESS);
	}

	private void failed(Throwable e) {
		if (e instanceof Vault.WrongPassphrase) {
			Fields.flag(current);
			say("That isn't your current passphrase. Nothing was changed.", Styles.ERROR);
			return;
		}
		if (e instanceof Vault.KeysStillInside) {
			say("Your passphrase wasn't changed: keys from an older version are still being moved. Quit " + APP_NAME
				+ ", open it again, then try again.", Styles.ERROR);
			return;
		}
		if (e instanceof Vault.FilesUnusable) {
			say("Your passphrase can't be changed: part of the vault in the data folder is missing, damaged or changed since it was unlocked. Before you quit " + APP_NAME
				+ ", put identity.enc and vault.salt back from the same backup: they open with the passphrase it was made under. "
				+ "With no backup, lock " + APP_NAME + " (Settings → General → Account), "
				+ "then choose Forgot passphrase? and use your recovery phrase.", Styles.ERROR);
			return;
		}
		log.warn("Could not change the vault passphrase", e);
		say("Your passphrase wasn't changed. Check that the disk isn't full and no other program has the data folder's files open, then try again. "
			+ "The log has the details.", Styles.ERROR);
	}

	private void onSave() {
		if (baseline && !remember.isSelected()) {
			if (!host.forgetRemembered()) {
				showRemembered(true);
				setNote("Couldn't delete it: your passphrase is still stored here.", true);
				return;
			}
			baseline = false;
			remember.setEnabled(false);
			setNote("Forgotten. Your passphrase is no longer stored here.", false);
		}
		primary.setEnabled(false);
	}
}
