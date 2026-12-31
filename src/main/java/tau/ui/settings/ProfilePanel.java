package tau.ui.settings;

import static tau.Tau.APP_NAME;

import java.awt.BorderLayout;

import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.SwingWorker;

import tau.ui.components.Buttons;
import tau.ui.components.Dialogs;
import tau.ui.components.Documents;
import tau.ui.components.ElidedText;
import tau.ui.components.EyeButton;
import tau.ui.components.HintLabel;
import tau.ui.components.Labels;
import tau.ui.components.Panels;

/**
 * The <b>Identity</b> settings page: first, the user switcher — which principal
 * the app acts as (the named user, or the venue operator — advanced); then the
 * owner's editable name, stable Covia user DID, home venue identity and signing
 * key, plus the primary Ed25519 seed hidden behind passphrase re-authentication
 * and a privacy (eye) toggle. Each row explains itself through the ⓘ beside its
 * label; the values are one line each, elided in the middle, with a copy button
 * (or a right-click) taking the whole.
 */
@SuppressWarnings("serial")
public final class ProfilePanel extends SettingsPage {

	/** Actions the identity page offers. */
	public interface Host {
		void saveName(String name);

		/** As {@link #saveName}, from a page the owner has left: they stay where they went. */
		void saveNameOnLeaving(String name);

		String revealPrimarySeed(char[] passphrase) throws Exception;

		/** Switch to acting as the venue operator ({@code true}) or as the named user. */
		void actAs(boolean operator);
	}

	/**
	 * A principal the app can act as: the named user ({@code <venueDID>:u:<slug>})
	 * or the venue operator (the venue's own DID). {@code label} is what the
	 * switcher shows.
	 */
	public record Principal(String label, String did, boolean operator) {
		@Override
		public String toString() {
			return label;
		}
	}

	private static final String MASK = "•".repeat(64);
	private static final String NONE = "—";

	private static final String SWITCH_HINT = "Who " + APP_NAME + " acts as. Choose yourself for everyday use. Choose the operator only to look after "
		+ "your Home itself: its built-in agents (Odin, Thor, Njord, Eir, and Hermod) and its Inbox. "
		+ APP_NAME + " starts as you every time.";
	private static final String NAME_HINT = "What " + APP_NAME + " and other people call you. Changing it does not change "
		+ "your identity.";
	private static final String OPERATOR_NAME_HINT = "What " + APP_NAME + " calls the operator, the identity that runs your Home. "
		+ "Changing it only changes the label.";
	private static final String USER_DID_HINT = "Your Covia user DID: the stable identity peers use for you. Your home "
		+ "venue controls it; changing your name does not change it.";
	private static final String OPERATOR_DID_HINT = "The venue's own DID: the identity the operator acts under.";
	private static final String VENUE_DID_HINT = "Your home venue's DID: the venue that controls your identity.";
	private static final String KEY_HINT = "The Ed25519 public key your home venue signs with.";
	private static final String SEED_HINT = "The primary seed is the master secret for your venue identity: anyone "
		+ "who has it can act as you and decrypt a copied vault. Reveal it only for recovery or advanced tools, and "
		+ "never share it. Your recovery phrase reproduces the same seed.";

	static final String SEED_WARNING = "Anyone with this seed can act as you and open a copy of your vault. "
		+ "Enter your passphrase to show it.";

	private final Host host;
	private final JTextField nameField = new JTextField(18);
	private final ElidedText userDidV = ElidedText.mono(NONE).copyable();
	private final ElidedText venueDidV = ElidedText.mono(NONE).copyable();
	private final ElidedText pubV = ElidedText.mono(NONE).copyable();
	private final ElidedText seedV = ElidedText.mono(MASK).tooltip(false);
	private final ConvexIdenticon userDidIcon = new ConvexIdenticon();
	private final ConvexIdenticon venueDidIcon = new ConvexIdenticon();
	private final ConvexIdenticon publicKeyIcon = new ConvexIdenticon();
	private final ConvexIdenticon seedIcon = new ConvexIdenticon();
	private final EyeButton reveal = new EyeButton("Show the primary seed (asks for your passphrase)",
		"Hide the primary seed", 16);
	private final JButton copySeed = Buttons.copySecret("the primary seed", () -> this.seedHex);
	/** Switch user: the named user (everyday) or the venue operator (advanced). */
	private final JComboBox<Principal> principal = new JComboBox<>();
	private HintLabel nameLabel;
	private HintLabel userDidLabel;
	/** True while {@link #refresh} sets the selection, so the host is only told about a person's choice. */
	private boolean refreshing;
	/** Whether the rows show the venue operator rather than the named user; the name field then edits the operator's label. */
	private boolean actingAsOperator;
	private String seedHex;
	private String baselineName = "";
	private boolean seedAvailable;
	private boolean revealed;
	private long identityVersion;
	private String baselineDid;
	private boolean wasShowing;
	/** Asks a question by its title and text: 0 to save, 1 to discard, anything else to leave the name as typed. For tests to answer. */
	java.util.function.ToIntBiFunction<String, String> ask = (title, text) -> {
		// Save is last, where Enter lands: a name does no harm saved, and is what they typed.
		int chosen = Dialogs.choose(this, title, text, new String[] { "Discard", "Save" });
		return (chosen == 1) ? 0 : (chosen == 0) ? 1 : -1;
	};
	java.util.function.BiConsumer<String, String> warn = (title, text) -> Dialogs.warn(this, title, text);

	public ProfilePanel(Host host) {
		super("Save");
		this.host = host;
		build();
	}

	/**
	 * Refresh with the current identity and acting principal; hides the primary
	 * seed and re-baselines Save. The name and DID rows show the principal the
	 * app is acting as — the named user, or the venue operator (its display
	 * name, editable like the user's, and the venue DID). Selecting a principal here
	 * fires no host call.
	 */
	public void refresh(String name, String userDid, String venueDid, String publicKeyHex,
			boolean seedAvailable, boolean actingAsOperator, String operatorName) {
		identityVersion++;
		this.actingAsOperator = actingAsOperator;
		String operatorLabel = (operatorName != null && !operatorName.isBlank()) ? operatorName : "Operator";
		String stored = actingAsOperator ? operatorLabel : ((name != null) ? name : "");
		String storedDid = actingAsOperator ? venueDid : userDid;
		// A name being typed stays while it is still for the same person under the same name.
		boolean typing = nameChanged() && stored.equals(baselineName) && java.util.Objects.equals(storedDid, baselineDid);
		baselineName = stored;
		baselineDid = storedDid;
		if (!typing) nameField.setText(baselineName);
		nameLabel.setText(actingAsOperator ? "Operator name" : "Your name");
		nameLabel.setHint(actingAsOperator ? OPERATOR_NAME_HINT : NAME_HINT);
		userDidLabel.setText(actingAsOperator ? "Operator DID" : "Covia DID");
		userDidLabel.setHint(actingAsOperator ? OPERATOR_DID_HINT : USER_DID_HINT);
		refreshing = true;
		try {
			principal.removeAllItems();
			boolean canSwitch = name != null && userDid != null && venueDid != null;
			if (canSwitch) {
				Principal user = new Principal(name + " (" + suffix(userDid) + ")", userDid, false);
				Principal operator = new Principal(operatorLabel + " (venue operator)", venueDid, true);
				principal.addItem(user);
				principal.addItem(operator);
				principal.setSelectedItem(actingAsOperator ? operator : user);
			}
			principal.setEnabled(canSwitch);
		} finally {
			refreshing = false;
		}
		userDidV.setText(storedDid != null ? storedDid : NONE);
		venueDidV.setText(venueDid != null ? venueDid : NONE);
		pubV.setText(publicKeyHex != null ? publicKeyHex : NONE);
		userDidIcon.setPublicKeyHex(publicKeyHex);
		venueDidIcon.setPublicKeyHex(publicKeyHex);
		publicKeyIcon.setPublicKeyHex(publicKeyHex);
		seedIcon.setPublicKeyHex(publicKeyHex);
		this.seedAvailable = seedAvailable;
		this.seedHex = null;
		revealed = false;
		showEye(false);
		seedV.setText(seedAvailable ? MASK : "unavailable");
		reveal.setEnabled(seedAvailable);
		copySeed.setEnabled(false);
		clearNote();
		updateDirty();
		repaint();
	}

	private void build() {
		addHierarchyListener(e -> {
			if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) == 0) return;
			if (isShowing()) {
				wasShowing = true;
			} else if (wasShowing) {
				wasShowing = false;
				javax.swing.SwingUtilities.invokeLater(this::offerToSaveOnLeave);
			}
		});
		Documents.onChange(nameField, this::updateDirty);
		primary.setEnabled(false);
		primary.setToolTipText("Save your name");
		onPrimary(() -> {
			String n = nameField.getText().trim();
			if (!n.isEmpty()) host.saveName(n);
		});

		reveal.addActionListener(e -> toggle());
		copySeed.setEnabled(false);

		JPanel seedActions = Panels.row();
		seedActions.add(reveal);
		seedActions.add(Box.createHorizontalStrut(2));
		seedActions.add(copySeed);

		principal.setRenderer(Labels.plain(new javax.swing.DefaultListCellRenderer())); // it shows names
		principal.setToolTipText("Who " + APP_NAME + " acts as");
		principal.setEnabled(false);
		principal.addActionListener(e -> {
			Principal chosen = (Principal) principal.getSelectedItem();
			if (refreshing || chosen == null) return;
			if (chosen.operator() != actingAsOperator && !leaving()) {
				showActing(); // they stay with the name they are typing
				return;
			}
			host.actAs(chosen.operator());
		});

		group(null);
		addField("Switch user", SWITCH_HINT, principal);
		nameLabel = addField("Your name", NAME_HINT, nameField);
		group("Advanced");
		userDidLabel = addValueRow("Covia DID", USER_DID_HINT, valueRow(userDidIcon, userDidV, copy("the Covia DID", userDidV)));
		addValueRow("Home venue DID", VENUE_DID_HINT, valueRow(venueDidIcon, venueDidV, copy("the home venue DID", venueDidV)));
		addValueRow("Venue signing key", KEY_HINT, valueRow(publicKeyIcon, pubV, copy("the venue signing key", pubV)));
		addValueRow("Primary seed", SEED_HINT, valueRow(seedIcon, seedV, seedActions));
	}

	/** The principal's own suffix — {@code :u:mike} of {@code did:key:z6Mk…:u:mike} — or the whole DID if it has none. */
	private static String suffix(String did) {
		int at = did.indexOf(":u:");
		return (at >= 0) ? did.substring(at) : did;
	}

	/** An identicon, the value taking the width between, and the row's actions at the end. */
	private static JPanel valueRow(ConvexIdenticon identicon, ElidedText value, JPanel actions) {
		JPanel row = new JPanel(new BorderLayout(8, 0));
		row.setOpaque(false);
		row.add(identicon, BorderLayout.WEST);
		row.add(value, BorderLayout.CENTER);
		row.add(actions, BorderLayout.EAST);
		return row;
	}

	private static JPanel valueRow(ConvexIdenticon identicon, ElidedText value, JButton copy) {
		JPanel actions = Panels.row();
		actions.add(copy);
		return valueRow(identicon, value, actions);
	}

	/** The copy icon for a row's value, which takes nothing while the row shows none. */
	private static JButton copy(String subject, ElidedText value) {
		return Buttons.copy(subject, () -> NONE.equals(value.getText()) ? null : value.getText());
	}

	private void updateDirty() {
		primary.setEnabled(nameChanged());
	}

	private boolean nameChanged() {
		String n = nameField.getText().trim();
		return !n.equals(baselineName) && !n.isEmpty();
	}

	/** Puts the switch back on whoever the app acts as. */
	private void showActing() {
		refreshing = true;
		try {
			for (int i = 0; i < principal.getItemCount(); i++) {
				if (principal.getItemAt(i).operator() == actingAsOperator) principal.setSelectedIndex(i);
			}
		} finally {
			refreshing = false;
		}
	}

	/** The page has stopped showing: asks about a name not saved, as Models does about a key. */
	private void offerToSaveOnLeave() {
		// Only when the owner moved elsewhere in the window: not while it hides, locks or quits.
		java.awt.Window w = javax.swing.SwingUtilities.getWindowAncestor(this);
		if (w != null && w.isShowing() && !isShowing()) leaving();
	}

	/**
	 * Leaving with a name typed but not saved: asks whether to save it, since
	 * otherwise it goes and nothing says so.
	 *
	 * @return false when the owner answered neither, so the name stays as typed
	 */
	boolean leaving() {
		if (!nameChanged()) return true;
		String typed = nameField.getText().trim();
		switch (ask.applyAsInt("Save the new name?", (actingAsOperator ? "You changed the operator's name to \"" : "You changed your name to \"")
			+ typed + "\" in Settings → Identity but didn't save it.")) {
			case 0 -> {
				try {
					host.saveNameOnLeaving(typed);
				} catch (RuntimeException e) {
					warn.accept("Name not saved", "The new name couldn't be saved. It is still in Settings → Identity, to try again.");
					return false;
				}
			}
			case 1 -> nameField.setText(baselineName);
			default -> {
				return false;
			}
		}
		return true;
	}

	private void toggle() {
		if (revealed) {
			hidePrimarySeed();
			return;
		}
		if (!seedAvailable) return;

		// Always typed, even when the passphrase is remembered on this computer:
		// the seed is the master secret, so showing it takes a deliberate step
		// by someone who knows the passphrase, not one click at an open window.
		JPasswordField passphrase = new JPasswordField(24);
		if (!Dialogs.confirmDanger(this, "Show your primary seed", new Object[] { SEED_WARNING, passphrase })) return;
		char[] entered = passphrase.getPassword();
		passphrase.setText("");
		if (entered.length == 0) return;
		long version = identityVersion;

		reveal.setEnabled(false);
		copySeed.setEnabled(false);
		setNote("Checking your passphrase…", false);
		new SwingWorker<String, Void>() {
			@Override
			protected String doInBackground() throws Exception {
				return host.revealPrimarySeed(entered);
			}

			@Override
			protected void done() {
				java.util.Arrays.fill(entered, '\0');
				if (identityVersion != version || !seedAvailable) {
					hidePrimarySeed();
					reveal.setEnabled(seedAvailable);
					return;
				}
				reveal.setEnabled(seedAvailable);
				try {
					seedHex = get();
					revealed = true;
					showEye(true);
					seedV.setText(seedHex);
					copySeed.setEnabled(true);
					setNote("Primary seed shown. If you copy it, it is cleared from the clipboard after " + tau.ui.components.Clipboard.SECRET_SECONDS + " seconds.", false);
				} catch (Exception e) {
					hidePrimarySeed();
					setNote("That passphrase isn't the one for this identity.", true);
				}
				repaint();
			}
		}.execute();
	}

	private void hidePrimarySeed() {
		seedHex = null;
		revealed = false;
		showEye(false);
		seedV.setText(seedAvailable ? MASK : "unavailable");
		copySeed.setEnabled(false);
		repaint();
	}

	/** Drops any displayed or cached private material when the user logs out. */
	public void clearSensitive() {
		identityVersion++;
		actingAsOperator = false;
		baselineName = "";
		baselineDid = null;
		nameField.setText("");
		refreshing = true;
		try {
			principal.removeAllItems();
			principal.setEnabled(false);
		} finally {
			refreshing = false;
		}
		seedAvailable = false;
		hidePrimarySeed();
		userDidV.setText(NONE);
		venueDidV.setText(NONE);
		pubV.setText(NONE);
		userDidIcon.setPublicKeyHex(null);
		venueDidIcon.setPublicKeyHex(null);
		publicKeyIcon.setPublicKeyHex(null);
		seedIcon.setPublicKeyHex(null);
		clearNote();
		updateDirty();
	}

	private void showEye(boolean open) {
		reveal.setShown(open);
	}
}
