package tau.ui.settings;

import static tau.Tau.APP_NAME;

import java.util.List;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.SwingWorker;

import tau.Tau;
import tau.ui.components.Buttons;
import tau.ui.components.Clipboard;
import tau.ui.components.Dialogs;
import tau.ui.components.Fields;
import tau.ui.components.EyeButton;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import tau.ui.components.Toast;
import tau.ui.components.Tone;
import net.miginfocom.swing.MigLayout;

/**
 * The <b>Secrets</b> settings page: the acting user's encrypted secret store on
 * the venue — the values operations resolve as {@code s/<name>} (the Moltbook
 * and Discord keys live here). Names are listed openly; a value is revealed
 * only behind passphrase re-authentication — the same gate as the primary seed
 * — and only for that sitting. A passphrase remembered in plaintext on this
 * computer passes the gate unasked: it proves nothing to ask for what any
 * reader of the file already has. Saving under an existing name replaces it.
 */
@SuppressWarnings("serial")
public final class SecretsPanel extends SettingsPage {

	/** What the page can do; reveal re-authenticates and throws when it cannot. */
	public interface Host {
		List<String> listSecrets();

		/** Stores it, asking the owner first when need be; null when done, else why not. Blocks. */
		String storeSecret(String name, String value);

		/** Whether it was there to delete. Blocks. */
		boolean deleteSecret(String name);

		String revealSecret(String name, char[] passphrase) throws Exception;

		/**
		 * The secret store, for the list to follow; null before the venue is up or the owner has one. Asked for
		 * on the watcher's thread, so it must only read.
		 */
		default convex.lattice.ALatticeComponent<?> secretStore() {
			return null;
		}

		/** The passphrase remembered in plaintext on this computer, a fresh copy (null: none); the page wipes it. */
		char[] rememberedPassphrase();
	}

	private static final String MASK = "••••••••••••";

	private final Host host;
	private final JPanel rows = new JPanel(new MigLayout(
		"insets 0, fillx, wrap 5, gapy 2", "[grow 30,fill]12[grow 70,fill]8[]2[]6[]", ""));
	private final JTextField nameField = new JTextField(16);
	private final JPasswordField valueField = Fields.secret(new JPasswordField(24));
	/** Bumped on every rebuild so a slow reveal never lands on replaced rows. */
	private long version;
	private final ShownSecrets shownValues = new ShownSecrets(this);
	/** Puts a value on the clipboard, for a minute; for tests to watch. */
	java.util.function.Consumer<String> toClipboard = Clipboard::copySecret;

	public SecretsPanel(Host host) {
		super("Save secret");
		this.host = host;
		build();
	}

	private void build() {
		rows.setOpaque(false);
		group(null);
		// Said before a key is replaced or forgotten here: it is not one agent's.
		addSpan(SelectableText.description("Kept for you, not for one agent. To change a model provider's key, "
			+ "use Settings → Models, which also updates the copy the built-in agents use.").small(), "w 10::");
		addSpan(rows);
		group(null);
		addField("Name",
			"Letters, digits, dots, dashes, and underscores. Operations and skills refer to the secret by this name (s/<name>).", nameField);
		// The action belongs beside the fields it acts on: adding the primary
		// button here re-parents it out of the bottom action bar, which then
		// carries only the status note.
		// The field gives way inside the row's width cap, so the button keeps its whole label.
		JPanel saveRow = new JPanel(new MigLayout("insets 0, fillx", "[grow,fill]8[]", ""));
		saveRow.setOpaque(false);
		valueField.getAccessibleContext().setAccessibleName("Value");
		saveRow.add(valueField, "growx, wmin 0");
		saveRow.add(primary, "wmin pref");
		addField("Value", "Stored encrypted; saving under an existing name replaces its value", saveRow);
		primary.setToolTipText("Encrypt and store the secret under this name");
		onPrimary(this::onSave);
	}

	/** The watch that keeps the list as the store has it. */
	private tau.ui.binding.Watcher.Watch<?> watch;

	/**
	 * Shows the list and follows the secret store while the page shows: a
	 * secret an agent or a tool saved or deleted appears without a visit away
	 * and back. A value replaced under a name already listed changes nothing
	 * here; one that is being shown stays as it was read until it is hidden.
	 * The names come from the host, which reads them as the owner may.
	 */
	public void bind() {
		if (watch != null) watch.close();
		// The store is asked for on each pass: there is none until the owner's first secret, and a venue that
		// restarts has another. A change that leaves the names as they are rebuilds nothing, so the page's own
		// save is not shown twice and a value the owner is looking at is not hidden by a change to another.
		watch = tau.ui.binding.Watcher.watch(rows, () -> {
			convex.lattice.ALatticeComponent<?> store = host.secretStore();
			return (store == null) ? null : tau.ui.binding.Watcher.valueOf(store);
		}, value -> {
			List<String> names = host.listSecrets();
			if (!names.equals(shown)) refresh(names);
		});
		refresh(host.listSecrets());
	}

	/** The names listed, in order: for tests. */
	List<String> shownNames() {
		return shown;
	}

	private List<String> shown = List.of();

	/** Re-reads the list; anything revealed goes back behind the mask. */
	public void refresh(List<String> names) {
		shown = List.copyOf(names);
		version++;
		shownValues.clear();
		rows.removeAll();
		if (names.isEmpty()) {
			rows.add(Labels.small("No secrets stored yet."), "span 5");
		} else {
			for (String name : names) addRow(name);
		}
		rows.revalidate();
		rows.repaint();
	}

	/** Drops everything shown or typed when the user logs out or switches. */
	public void clearSensitive() {
		// Nothing of the store is followed once its owner has gone: the next bind starts again.
		if (watch != null) watch.close();
		watch = null;
		session++;
		shown = List.of();
		version++;
		shownValues.clear();
		rows.removeAll();
		rows.revalidate();
		rows.repaint();
		nameField.setText("");
		valueField.setText("");
		clearNote();
	}

	private void addRow(String name) {
		// The key before its name marks the row as a stored secret, not one more line of text.
		JLabel label = Styles.classes(new JLabel(name, Lucide.icon("key-round", 14, Theme::muted), JLabel.LEADING),
			Styles.MONOSPACED);
		label.setIconTextGap(8);
		SelectableText value = new SelectableText(MASK).mono().muted();
		EyeButton eye = new EyeButton("Show the value (asks for your passphrase)", "Hide the value", 16);
		JButton copy = Buttons.icon(Lucide.icon("copy", 16, Theme::muted),
			"Copy the value (asks for your passphrase while it is hidden); the clipboard is cleared after "
			+ Clipboard.SECRET_SECONDS + " seconds");
		JButton forget = Buttons.danger("Forget");
		forget.setToolTipText("Remove this secret from the store");
		final String[] revealed = { null };

		Runnable mask = () -> {
			revealed[0] = null;
			value.setText(MASK);
			eye.setShown(false);
		};
		shownValues.add(() -> {
			if (revealed[0] == null) return;
			mask.run();
			clearNote(); // which says it is shown
		});

		eye.addActionListener(e -> {
			if (revealed[0] != null) {
				mask.run();
				return;
			}
			int visit = shownValues.visit();
			fetchGated(name, "reveal", eye, secret -> {
				if (visit != shownValues.visit()) {
					clearNote();
					return;
				}
				revealed[0] = secret;
				value.setText(secret);
				eye.setShown(true);
				setNote("Shown until you hide it or leave this page.", false);
			});
		});
		copy.addActionListener(e -> {
			if (revealed[0] != null) {
				toClipboard.accept(revealed[0]);
				Toast.copied(copy);
				return;
			}
			// Copy without showing: the same gate, but the value goes straight
			// to the clipboard and stays masked on screen.
			fetchGated(name, "copy", copy, secret -> {
				toClipboard.accept(secret);
				clearNote();
				Toast.show(copy, "Copied without revealing it", "check", Tone.SUCCESS);
			});
		});
		forget.addActionListener(e -> {
			if (!Dialogs.confirmDanger(this, "Delete secret",
				"Delete \"" + name + "\"? Anything that refers to it (s/" + name + ") stops working, and the value can't be recovered.")) return;
			forget.setEnabled(false);
			work(() -> host.deleteSecret(name) ? null : "Couldn't delete " + name + ".", "Deleted " + name + ".",
				() -> { }, () -> forget.setEnabled(true));
		});

		rows.add(label, "wmin 0");
		rows.add(value, "growx, wmin 0");
		rows.add(eye);
		rows.add(copy);
		if (Tau.DRIVES_KEY.equals(name)) rows.add(Labels.small("Opens your personal files, so it stays"));
		else rows.add(forget);
	}

	/**
	 * The passphrase gate shared by reveal and copy: prompts — unless the
	 * passphrase is remembered on this computer — re-authenticates and
	 * decrypts off the event thread, and hands the value to {@code use}, which
	 * decides whether it is shown or only copied. {@code trigger} is disabled
	 * while the check runs.
	 */
	private void fetchGated(String name, String verb, JButton trigger, java.util.function.Consumer<String> use) {
		char[] entered = host.rememberedPassphrase();
		if (entered == null) {
			JPasswordField pass = new JPasswordField(24);
			if (!Dialogs.confirmDanger(this,
				"Enter your " + APP_NAME + " passphrase to " + verb + " \"" + name + "\"", pass)) return;
			entered = pass.getPassword();
			pass.setText("");
			if (entered.length == 0) return;
		}
		char[] passphrase = entered;
		long v = version;
		trigger.setEnabled(false);
		setNote("Checking your passphrase…", false);
		new SwingWorker<String, Void>() {
			@Override
			protected String doInBackground() throws Exception {
				return host.revealSecret(name, passphrase);
			}

			@Override
			protected void done() {
				java.util.Arrays.fill(passphrase, '\0');
				trigger.setEnabled(true);
				if (version != v) {
					clearNote(); // the list was rebuilt meanwhile: nothing is being checked any more
					return;
				}
				try {
					use.accept(get());
				} catch (Exception ex) {
					setNote("Couldn't show the secret. Check your passphrase and try again.", true);
				}
			}
		}.execute();
	}

	private void onSave() {
		String name = nameField.getText().trim();
		char[] typed = valueField.getPassword();
		String value = new String(typed).trim();
		java.util.Arrays.fill(typed, '\0');
		if (name.isEmpty() || value.isEmpty()) {
			setNote("A name and a value are both needed.", true);
			if (value.isEmpty()) Fields.flag(valueField);
			if (name.isEmpty()) Fields.flag(nameField);
			return;
		}
		if (Tau.DRIVES_KEY.equals(name)) {
			setNote(name + " is kept for the key that opens your personal files. Choose another name.", true);
			Fields.flag(nameField);
			return;
		}
		primary.setEnabled(false);
		work(() -> host.storeSecret(name, value), "Stored " + name + ".", () -> {
			nameField.setText("");
			valueField.setText("");
		}, () -> primary.setEnabled(true));
	}

	/** Runs {@code change} off the event thread, since it may ask the owner or wait; then says how it went: what it returns, or {@code done}. */
	private void work(java.util.concurrent.Callable<String> change, String done, Runnable changed, Runnable after) {
		int at = session;
		new SwingWorker<String, Void>() {
			@Override
			protected String doInBackground() throws Exception {
				return change.call();
			}

			@Override
			protected void done() {
				after.run();
				if (session != at) return; // another owner's page by now
				String problem;
				try {
					problem = get();
				} catch (Exception ex) {
					problem = "That didn't work: " + ex.getMessage();
				}
				if (problem == null) {
					changed.run();
					refresh(host.listSecrets());
				}
				setNote((problem == null) ? done : problem, problem != null);
			}
		}.execute();
	}

	/** Bumped when the owner logs out, so work of theirs still going says nothing after. */
	private int session;
}
