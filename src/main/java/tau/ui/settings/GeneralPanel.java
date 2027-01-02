package tau.ui.settings;

import static tau.Tau.APP_NAME;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.IntStream;

import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;

import tau.Sizes;
import tau.StoreSpace;
import tau.ui.components.Buttons;
import tau.ui.components.FlowRow;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.SelectableText;
import tau.ui.inbox.Alerts.About;

/**
 * The everyday application actions, account controls and desktop
 * preferences, a card for each thing the owner might come here about. A choice
 * says what it does under it, and a button in its tooltip. Nothing to save, so
 * no action bar.
 */
@SuppressWarnings("serial")
public final class GeneralPanel extends SettingsPage {

	/** Actions supplied by the application window/controller. */
	public interface Host {
		void refreshConversations();

		void changeName();

		void logout();

		void setKeepInTray(boolean value);

		void setMinimiseToTray(boolean value);

		void setTakeOverWithoutAsking(boolean value);

		void setUnlockWithoutAsking(boolean value);

		/** Start at Windows sign-in, or not; only with a passphrase stored. */
		void setStartAtSignIn(boolean value);

		/** Read each reply aloud, or not; turning it on may ask to download the voice first. */
		void setReadRepliesAloud(boolean value);

		/** How long a pause after speaking sends the message, in seconds; 0 for only "Go" or Enter. */
		void setSendAfterPause(int seconds);

		/** How long your agents wait for a model that sends nothing, in seconds. */
		void setModelSilence(int seconds);

		/** Alert the owner about this, on the desktop or in the window, or leave it to wait in the Inbox. */
		void setAlertsOn(About about, boolean value);

		/** Look once a day for a new version, and say in the Inbox when there is one, or don't. */
		void setTellOfUpdates(boolean value);

		/** Compact the data store the next time Tau starts, or not. */
		void setCompactAtNextStart(boolean value);

		/** Delete the originals earlier repairs kept, once the owner confirms. */
		void removeKeptOriginals();

		/** Backs up the data store now and says where; the snapshot's words, or why it couldn't. */
		default String backUpNow() {
			return null;
		}

		/** Deletes every backup once the owner confirms; nothing when they don't. */
		default void deleteBackups() {
		}

		/** Opens the folder backups are kept in, in the system's file manager. */
		default void openBackupsFolder() {
		}

		/** Whether there is any backup to delete. */
		default boolean anyBackups() {
			return true;
		}

		/** Where backups are kept, and how many are kept. */
		default String backupsWhere() {
			return null;
		}

		void hideToTray();

		void openDashboard();

		void openConfigFile();

		void openLogsFolder();

		void showAbout();

		void quit();
	}

	private final Host host;
	private final JButton refresh;
	private final JButton changeName;
	private final JButton logout;
	private final JCheckBox keepInTray = new JCheckBox("Keep running in the tray when I close the window");
	private final JCheckBox minimiseToTray = new JCheckBox("Send " + APP_NAME + " to the tray when minimised");
	private final JLabel trayNote = Labels.small(" ");
	private final JCheckBox takeOver = new JCheckBox("Take over a " + APP_NAME + " that is already running, without asking");
	private final JCheckBox unlock = new JCheckBox("Open " + APP_NAME + " with my stored passphrase, without asking");
	private final JLabel unlockNote = Labels.small("Store your passphrase on the Welcome back screen to use this.");
	private final JCheckBox atSignIn = new JCheckBox("Start " + APP_NAME + " when I sign in to Windows");
	private final Choice atSignInChoice;
	private final SelectableText atSignInNote = SelectableText.description("").small().unfocusable();
	/** The pauses offered, in seconds, before "never". */
	private static final int[] PAUSES = { 2, 3, 5, 8 };
	private final JComboBox<Pause> pause = new JComboBox<>();
	/** The waits for a silent model offered, in seconds. */
	private static final int[] SILENCES = { 60, 120, 300, 600, 1800, 3600 };
	private final JComboBox<Silence> silence = new JComboBox<>();
	private final JCheckBox readAloud = new JCheckBox("Read replies aloud");
	private final Map<About, JCheckBox> alerts = new EnumMap<>(About.class);
	private final JCheckBox updates = new JCheckBox("Tell me when there's a new version of " + APP_NAME);
	private final Choice updatesChoice;
	private final JLabel storeSize = new JLabel(" ");
	private final JCheckBox compact = new JCheckBox("Compact it the next time " + APP_NAME + " starts");
	private final SelectableText backupWhere = SelectableText.description("").small();
	private JButton backupButton;
	private JButton deleteBackups;

	private void backUpNow() {
		backupButton.setEnabled(false);
		backupWhere.setText("Backing up…");
		new javax.swing.SwingWorker<String, Void>() {
			@Override
			protected String doInBackground() {
				return host.backUpNow();
			}

			@Override
			protected void done() {
				backupButton.setEnabled(true);
				try {
					String said = get();
					backupWhere.setText(said == null ? "Nothing to back up yet." : said);
				} catch (Exception e) {
					backupWhere.setText(tau.ui.Problems.describe(e).line());
				}
				canDeleteBackups();
			}
		}.execute();
	}

	/** Says where backups are and how many, and whether there are any to delete; nothing while one is being made. */
	public void showBackupsWhere() {
		if (!backupButton.isEnabled()) return;
		String where = host.backupsWhere();
		if (where != null) backupWhere.setText(where);
		canDeleteBackups();
	}

	private void canDeleteBackups() {
		boolean any = host.anyBackups();
		deleteBackups.setEnabled(any);
		deleteBackups.setToolTipText(any ? "Delete every snapshot; each still opens with the passphrase it was "
			+ "taken with, so delete them after setting a new one" : "There are no backups to delete");
	}

	private final JLabel keptNote = Labels.small(" ");
	private final JPanel keptRow;
	private final JButton hideToTray;
	private final JButton dashboard;
	private boolean syncing;
	private static final String STORE = "Your conversations, memory, skills, assistants, and personal drives. The store only grows: compacting drops what it no longer refers to.";

	public GeneralPanel(Host host) {
		super(null);
		this.host = host;

		silence.addActionListener(e -> {
			if (!syncing && silence.getSelectedItem() instanceof Silence s) host.setModelSilence(s.seconds());
		});
		group("Chats");
		addField("Give up on a silent model",
			"How long your agents wait while a model sends nothing at all. Anything it sends starts the count again, "
				+ "so a long reply is never cut off.",
			silence);
		JPanel chats = buttons();
		refresh = action(chats, "Refresh conversations", "refresh-cw",
			"Check the current agent's conversations for changes now", host::refreshConversations);

		pause.addActionListener(e -> {
			if (!syncing && pause.getSelectedItem() instanceof Pause p) host.setSendAfterPause(p.seconds());
		});
		readAloud.addActionListener(e -> {
			if (!syncing) host.setReadRepliesAloud(readAloud.isSelected());
		});
		group("Voice");
		addField("Send when I pause",
			"While the microphone is on, a pause this long after you speak sends what you said. Saying “Go” or pressing Enter always sends.",
			pause);
		addChoice(readAloud, "Reads each reply aloud: on this computer when its speech model is here, "
			+ "otherwise the reply's text goes to your speech provider. "
			+ "Off: right-click a reply and choose Read aloud to hear just that one. Esc stops it.");

		group("Alerts");
		alert(About.REQUESTS, "When an agent needs my answer", "On arrival, and once more before the request runs out");
		alert(About.FIXES, "When something has stopped until I fix it", "Such as a connected account that needs signing in again");
		alert(About.NEWS, "When there is news", "Such as a finished task or a reminder");
		alert(About.SECURITY, "When there is a security notice", "A security action taken for you, or a threat found");
		alert(About.ROOMS, "When a room has new posts", "On the desktop, while you are doing something else");
		alert(About.CHATS, "When a reply comes and I'm not looking at its chat", "To a message I sent here. On the desktop, only for one that took a while or failed");
		alert(About.SUMMARY, "What is waiting, each time I unlock " + APP_NAME, "One summary of what came while you were away, of the kinds turned on here");
		addSpan(SelectableText.description("Whatever you turn off still waits in the Inbox, its room or its chat. A question you don't answer in time still runs out.")
			.small().unfocusable());

		takeOver.addActionListener(e -> {
			if (!syncing) host.setTakeOverWithoutAsking(takeOver.isSelected());
		});
		unlock.addActionListener(e -> {
			if (!syncing) host.setUnlockWithoutAsking(unlock.isSelected());
		});
		atSignIn.addActionListener(e -> {
			if (!syncing) host.setStartAtSignIn(atSignIn.isSelected());
		});
		keepInTray.addActionListener(e -> {
			if (!syncing) host.setKeepInTray(keepInTray.isSelected());
		});
		minimiseToTray.addActionListener(e -> {
			if (!syncing) host.setMinimiseToTray(minimiseToTray.isSelected());
		});
		group("Starting and closing");
		addChoice(takeOver, "At launch, it hands over to this one; queued work survives the restart");
		addChoice(unlock, "Anyone signed in to this computer account can then open " + APP_NAME + ". Lock still asks for the passphrase.");
		unlockNote.setVisible(false); // until refreshStartup says nothing is stored
		addSpan(unlockNote);
		atSignInChoice = addChoice(atSignIn, "It starts in the tray, opened with your stored passphrase, so anyone signed in to"
			+ " this Windows account can use it. Task Manager lists it under Startup apps.");
		atSignInChoice.setVisible(false); // until refreshSignIn says this is Windows
		atSignInNote.setVisible(false);
		addSpan(atSignInNote);
		addChoice(keepInTray, null);
		addChoice(minimiseToTray, null);
		trayNote.setVisible(false); // until refresh says the tray is missing
		addSpan(trayNote);
		JPanel tray = buttons();
		hideToTray = action(tray, "Hide to tray", null, "Hide this window and keep " + APP_NAME + " running", host::hideToTray);

		group("Account");
		JPanel account = buttons();
		changeName = action(account, "Change name…", "pen-line", "Change how " + APP_NAME + " addresses you; your identity stays the same",
			host::changeName);
		logout = action(account, "Lock", "lock", "Lock " + APP_NAME + " and ask for the passphrase again; it keeps running meanwhile",
			host::logout);
		action(account, Buttons.danger("Quit " + APP_NAME), "Save everything and stop " + APP_NAME + " completely", host::quit);

		compact.addActionListener(e -> {
			if (!syncing) host.setCompactAtNextStart(compact.isSelected());
		});
		group("Your data");
		addValueRow("On disk", null, storeSize);
		addSpan(SelectableText.description(STORE).small().unfocusable());
		addChoice(compact, "Starting takes a little longer that once; nothing in use is lost");
		addSpan(keptNote);
		keptRow = buttons();
		action(keptRow, Buttons.danger("Remove kept files…"), "Delete the files kept from earlier repairs; this can't be undone",
			host::removeKeptOriginals);
		keptNote.setVisible(false); // until refreshStore finds any
		keptRow.setVisible(false);
		JPanel backupRow = buttons();
		backupButton = action(backupRow, "Back up now", null, "Copy the data store and what opening it needs into a "
			+ "snapshot; your passphrase and access tokens are never copied", this::backUpNow);
		action(backupRow, "Open backups folder", "folder", "Each backup is a folder of its own, named by when it was made",
			host::openBackupsFolder);
		deleteBackups = action(backupRow, Buttons.danger("Delete backups…"), null, () -> {
			host.deleteBackups();
			showBackupsWhere();
		});
		addSpan(backupWhere);
		addSpan(SelectableText.description("A backup copies the data store and what opening it needs; your passphrase and access tokens are never copied.")
			.small().unfocusable());
		showBackupsWhere();

		group("Updates and help");
		updates.addActionListener(e -> {
			if (!syncing) host.setTellOfUpdates(updates.isSelected());
		});
		updatesChoice = addChoice(updates, null);
		JPanel help = buttons();
		action(help, "About", "info", "Version, local address, and technical identity", host::showAbout);
		dashboard = action(help, "Open dashboard", "globe", APP_NAME + "'s web dashboard, in your browser", host::openDashboard);
		action(help, "Open settings file", "file-text", APP_NAME + "'s config.json, in its associated editor", host::openConfigFile);
		action(help, "Open logs folder", "folder", "The local log files, for diagnostics", host::openLogsFolder);
	}

	/** Refreshes enablement and preferences whenever Settings becomes visible. */
	public void refresh(boolean trayAvailable, boolean keepOpen, boolean minimise,
			boolean loggedIn, boolean venueReady) {
		syncing = true;
		keepInTray.setSelected(keepOpen);
		minimiseToTray.setSelected(minimise);
		syncing = false;

		refresh.setEnabled(loggedIn);
		changeName.setEnabled(loggedIn);
		logout.setEnabled(loggedIn);
		dashboard.setEnabled(venueReady);
		keepInTray.setEnabled(trayAvailable);
		minimiseToTray.setEnabled(trayAvailable);
		hideToTray.setEnabled(trayAvailable);
		// Says why the tray controls are disabled; nothing to say when they work.
		trayNote.setText("The system tray isn't available on this desktop.");
		trayNote.setVisible(!trayAvailable);
	}

	/**
	 * Refreshes the startup preferences. Unlocking without asking needs a
	 * passphrase stored on this computer; without one it is off and says why.
	 */
	public void refreshStartup(boolean takeOverWithoutAsking, boolean unlockWithoutAsking, boolean passphraseStored) {
		syncing = true;
		takeOver.setSelected(takeOverWithoutAsking);
		unlock.setSelected(passphraseStored && unlockWithoutAsking);
		syncing = false;
		unlock.setEnabled(passphraseStored);
		unlockNote.setVisible(!passphraseStored);
	}

	/**
	 * Refreshes starting at Windows sign-in: shown on Windows only, and off and
	 * saying why without a stored passphrase or a jar to start.
	 */
	public void refreshSignIn(boolean offered, boolean on, boolean passphraseStored, String unavailable) {
		atSignInChoice.setVisible(offered);
		syncing = true;
		atSignIn.setSelected(on);
		syncing = false;
		String why = (unavailable != null) ? unavailable
			: passphraseStored ? null : "Store your passphrase on the Welcome back screen to use this.";
		atSignIn.setEnabled(why == null || on);
		atSignInNote.setText(why != null ? why : "");
		atSignInNote.setVisible(offered && why != null);
	}

	/**
	 * Refreshes the voice preferences. A pause set by hand to one not offered is
	 * shown among them, in its place.
	 */
	public void refreshVoice(boolean readRepliesAloud, int sendAfterPause) {
		syncing = true;
		readAloud.setSelected(readRepliesAloud);
		DefaultComboBoxModel<Pause> pauses = new DefaultComboBoxModel<>();
		IntStream.concat(IntStream.of(PAUSES), IntStream.of(sendAfterPause)).filter(s -> s > 0).distinct().sorted()
			.forEach(s -> pauses.addElement(new Pause(s)));
		pauses.addElement(new Pause(0));
		pauses.setSelectedItem(new Pause(sendAfterPause));
		pause.setModel(pauses);
		syncing = false;
	}

	/** One kind of alert, on or off. */
	private void alert(About about, String words, String tip) {
		JCheckBox box = new JCheckBox(words);
		box.addActionListener(e -> {
			if (!syncing) host.setAlertsOn(about, box.isSelected());
		});
		alerts.put(about, box);
		addChoice(box, tip);
	}

	/** The box for one kind of alert. */
	JCheckBox alertBox(About about) {
		return alerts.get(about);
	}

	/** Refreshes which alerts the owner wants. */
	public void refreshAlerts(Predicate<About> on) {
		syncing = true;
		alerts.forEach((about, box) -> box.setSelected(on.test(about)));
		syncing = false;
	}

	/** Refreshes whether the owner is told of a new version; a build that doesn't check ({@code applies}) says so. */
	public void refreshUpdates(boolean on, boolean applies) {
		syncing = true;
		updates.setSelected(on);
		syncing = false;
		updatesChoice.setHint(applies
			? "Asks GitHub once a day which version is the latest. It sends nothing about you and downloads nothing. "
				+ "The answer comes to your Inbox, with a link. GitHub sees your network address, as any site you visit does."
			: "This is a development build, which never checks. Your choice counts once you install a release.");
	}

	/** Refreshes the wait for a silent model; one not offered is shown among them, in its place. */
	public void refreshModelSilence(int seconds) {
		syncing = true;
		DefaultComboBoxModel<Silence> waits = new DefaultComboBoxModel<>();
		IntStream.concat(IntStream.of(SILENCES), IntStream.of(seconds)).distinct().sorted()
			.forEach(s -> waits.addElement(new Silence(s)));
		waits.setSelectedItem(new Silence(seconds));
		silence.setModel(waits);
		syncing = false;
	}

	/**
	 * Refreshes the data store's size and whether compaction is asked for, and
	 * offers to remove the originals repairs kept when there are any. Null when
	 * the store is not a file, as in a test venue.
	 */
	public void refreshStore(StoreSpace.Report report) {
		syncing = true;
		compact.setSelected(report != null && report.compactAtNextStart());
		syncing = false;
		compact.setEnabled(report != null);
		storeSize.setText((report != null) ? Sizes.of(report.storeBytes()) : "Not kept on disk");
		int kept = (report != null) ? report.keptOriginals().size() : 0;
		if (kept > 0) {
			keptNote.setText(((kept == 1) ? "A file kept from an earlier repair takes "
				: kept + " files kept from earlier repairs take ") + Sizes.of(report.keptBytes()) + ".");
		}
		keptNote.setVisible(kept > 0);
		keptRow.setVisible(kept > 0);
	}

	/** A choice of how long a pause after speaking sends the message; 0 never does. */
	private record Pause(int seconds) {
		@Override
		public String toString() {
			if (seconds == 0) return "Never: I'll say “Go”";
			return "After " + seconds + ((seconds == 1) ? " second" : " seconds");
		}
	}

	/** A choice of how long to wait for a model that sends nothing. */
	private record Silence(int seconds) {
		@Override
		public String toString() {
			if (seconds % 60 != 0) return "After " + seconds + " seconds";
			int minutes = seconds / 60;
			return "After " + minutes + ((minutes == 1) ? " minute" : " minutes");
		}
	}

	/** The row the current section's buttons go in. */
	private JPanel buttons() {
		JPanel row = new FlowRow(8);
		addSpan(row);
		return row;
	}

	/** {@code icon}: a {@link Lucide} icon before the words, or null. */
	private static JButton action(JPanel row, String text, String icon, String tooltip, Runnable action) {
		JButton button = Buttons.action(text);
		if (icon == null) return action(row, button, tooltip, action);
		Buttons.withIcon(button, icon, action);
		button.setToolTipText(tooltip);
		row.add(button);
		return button;
	}

	private static JButton action(JPanel row, JButton button, String tooltip, Runnable action) {
		button.setToolTipText(tooltip);
		button.addActionListener(e -> action.run());
		row.add(button);
		return button;
	}
}
