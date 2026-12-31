package tau.ui.settings;

import static tau.Tau.APP_NAME;

import java.awt.Component;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SortedMap;
import java.util.concurrent.CompletableFuture;

import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JPanel;
import javax.swing.event.AncestorEvent;
import javax.swing.event.AncestorListener;

import tau.ClaudeCode;
import tau.FileRoots;
import tau.ui.components.Buttons;
import tau.ui.components.Dialogs;
import tau.ui.components.Labels;
import tau.ui.components.SelectableText;

/**
 * The <b>Claude Code</b> tab of Connections: everything a job the assistant
 * hands to Claude Code can use, said plainly, with a control wherever
 * {@value tau.Tau#APP_NAME} can give one and "can't limit this yet" where it
 * can't. Jobs stay off until the owner has read the same list in
 * {@link #review} and turned them on, except in projects their own
 * {@code config.json} declares; <i>Turn off</i> stops those too. The owner
 * also chooses here the folders jobs work in ({@link tau.ClaudeCodeFolders}).
 * Choices apply at once.
 */
@SuppressWarnings("serial")
public final class ClaudeCodePanel extends SettingsPage {

	/** What the panel reads and changes. */
	public interface Host {
		/** Whether Claude Code is set up for this venue at all. */
		boolean claudeCodeAvailable();

		ClaudeCode.Choices claudeCodeChoices();

		/** Whether config.json declares projects of the owner's own. */
		boolean claudeCodeDeclaresProjects();

		/** Keeps the choices and applies them to the next job. */
		void saveClaudeCodeChoices(ClaudeCode.Choices choices);

		/** The folder jobs on the app's own source work in; null when config.json declares it with a path that cannot be read. */
		Path claudeCodeFolder();

		/** Whether config.json declares the app's own project, so its folder is changed there, not here. */
		boolean claudeCodeFolderInConfig();

		/** The folders the owner chose here, by project name. */
		SortedMap<String, Path> claudeCodeFolders();

		/** Keeps the folder as that project's; adding refuses a name already in use. Why it was not kept, or null when it was. */
		String saveClaudeCodeFolder(String name, Path folder, boolean adding);

		/** Checks the chosen folders again, off the event thread: why jobs do not use one, by project name. */
		CompletableFuture<Map<String, String>> checkClaudeCodeFolders();

		/** Forgets that project's folder. Why it could not, or null when it did. */
		String removeClaudeCodeFolder(String name);
	}

	/** The spending limits offered, in US dollars; 0 is no limit. */
	private static final double[] CAPS = { 1, 2, 5, 10, 20, 0 };

	/** How wide a folder's row is, as the hints under the fields: a longer path wraps. */
	private static final int FIELD_WIDTH = 400;

	private final Host host;
	private final JPanel unavailable = new JPanel();
	private final JComponent status = Labels.text(" ");
	private final JButton turn = Buttons.secondary("Review and turn on…");
	private final JCheckBox github = new JCheckBox("Allow");
	private final JCheckBox internet = new JCheckBox("Allow");
	private final JCheckBox judged = new JCheckBox("Let Claude Code decide");
	private final JComboBox<String> cap = new JComboBox<>();
	private final SelectableText folder = folderLine(" ");
	private final JButton changeFolder = Buttons.small("Change…");
	private final JButton defaultFolder = Buttons.small("Use the default");
	private final JPanel moreFolders = new JPanel();
	/** Why jobs do not use a project's folder, by name, as last checked. */
	private Map<String, String> problems = Map.of();
	/** Counts the checks, so one of an earlier choice that ends late is not shown. */
	private int checks;
	private boolean syncing;
	/** Asks before a folder is taken off the list, by its name and place; for tests to answer. */
	java.util.function.BiPredicate<String, Path> confirmRemove = (name, path) -> Dialogs.confirmDanger(this, "Remove this folder",
		Dialogs.message("Stop coding jobs using \"" + name + "\"?", "Nothing in " + path + " is deleted. You can add the folder again."),
		"Remove");

	public ClaudeCodePanel(Host host) {
		super(null);
		this.host = host;

		unavailable.setOpaque(false);
		unavailable.setLayout(new BoxLayout(unavailable, BoxLayout.Y_AXIS));
		unavailable.add(Labels.muted("Claude Code isn't set up for " + APP_NAME + ", so coding jobs are off."));
		addSpan(unavailable);

		group("What a coding job handed to Claude Code can use");
		JPanel state = new JPanel();
		state.setOpaque(false);
		state.setLayout(new BoxLayout(state, BoxLayout.X_AXIS));
		state.add(status);
		state.add(javax.swing.Box.createHorizontalStrut(16));
		state.add(turn);
		state.add(javax.swing.Box.createHorizontalGlue());
		addField("Coding jobs",
			"The assistant can hand coding jobs to Claude Code only while this is on. Jobs start with the settings below; "
				+ "an agent that may run Claude Code can choose a different spending limit, commands, or internet use for one job.",
			state);
		turn.addActionListener(e -> {
			ClaudeCode.Choices c = host.claudeCodeChoices();
			if (running(c)) save(c.withJobs(false));
			else if (review(this, c, folders())) save(c.withJobs(true));
		});

		for (double usd : CAPS) cap.addItem(capLabel(usd));
		cap.addActionListener(e -> {
			if (syncing) return;
			ClaudeCode.Choices c = host.claudeCodeChoices();
			save(c.withBudgetUsd(CAPS[cap.getSelectedIndex()]));
		});
		addValueRow("Your Claude account",
			"Jobs use the account Claude Code is signed in with on this computer. With a Claude plan they count towards its usage limits; with an API key they are charged to that key.",
			Labels.text("The one Claude Code uses"));
		addField("Spending limit",
			"A job stops once it has used this much, as Claude Code estimates it in US dollars, unless it was given a limit of its own. On a Claude plan nothing extra is charged: it limits how much of your plan one job uses.",
			cap);
		addField("Folder",
			"Jobs on " + APP_NAME + "'s own source work in this folder. Unless Other commands is on or the job was given more, Claude Code's file tools open files only here. "
				+ "A command it runs, such as git or a build, can still reach others.",
			column(folder, line(changeFolder, defaultFolder)));
		changeFolder.addActionListener(e -> chooseFolder(ClaudeCode.PROJECT));
		defaultFolder.addActionListener(e -> removeFolder(ClaudeCode.PROJECT));
		moreFolders.setOpaque(false);
		moreFolders.setLayout(new BoxLayout(moreFolders, BoxLayout.Y_AXIS));
		addField("More folders",
			"Other folders jobs can work in, each under a name the assistant uses. Jobs there start with the same settings, "
				+ "each in its own folder. "
				+ "A folder holding " + APP_NAME + "'s own settings or data can't be chosen.",
			moreFolders);
		addValueRow("Commands", "Building, testing, editing files, and git in that folder run without asking.",
			Labels.text("Allowed"));
		judged.setOpaque(false);
		judged.addActionListener(e -> {
			if (syncing) return;
			save(host.claudeCodeChoices().withAuto(judged.isSelected()));
		});
		addField("Other commands",
			"Off: any other command, such as running a script with python or node, is refused unless the job was given it. On: Claude Code's own safety checks decide, and an allowed script can do anything you can.",
			judged);
		github.setOpaque(false);
		github.addActionListener(e -> {
			if (syncing) return;
			ClaudeCode.Choices c = host.claudeCodeChoices();
			save(c.withGithub(github.isSelected()));
		});
		addField("Your GitHub sign-in",
			"On: jobs can push and open pull requests as you. Off: your stored git and GitHub sign-ins are withheld.", github);
		internet.setOpaque(false);
		internet.addActionListener(e -> {
			if (syncing) return;
			ClaudeCode.Choices c = host.claudeCodeChoices();
			save(c.withInternet(internet.isSelected()));
		});
		addField("Internet", "Web search and package installs. Most builds need this to download what a project depends on.",
			internet);
		addValueRow("Your accounts in Claude Code",
			"Jobs aren't given Gmail, Slack, or any other account you've signed in to in Claude Code.", Labels.text("All off"));
		addValueRow("Environment variables",
			"Jobs see the environment " + APP_NAME + " started with, including any keys set in your shell.",
			Labels.muted("Can't limit this yet"));
		addValueRow("Claude Code's own settings",
			"Your Claude Code settings, hooks, and plugins load as usual, and hooks can run commands.",
			Labels.muted("Can't limit this yet"));
		endGroup();

		addAncestorListener(new AncestorListener() {
			public void ancestorAdded(AncestorEvent e) {
				refresh();
				checkFolders();
			}

			public void ancestorRemoved(AncestorEvent e) {
			}

			public void ancestorMoved(AncestorEvent e) {
			}
		});
	}

	/** Checks the folders as the page comes on view or they change, and shows what is wrong once known. */
	private void checkFolders() {
		int check = ++checks;
		host.checkClaudeCodeFolders().thenAccept(found -> javax.swing.SwingUtilities.invokeLater(() -> {
			if (check != checks || found.equals(problems)) return;
			problems = found;
			refresh();
		}));
	}

	/** Shows the stored choices. */
	public void refresh() {
		boolean available = host.claudeCodeAvailable();
		ClaudeCode.Choices c = host.claudeCodeChoices();
		syncing = true;
		try {
			unavailable.setVisible(!available);
			turn.setEnabled(available);
			turn.setText(running(c) ? "Turn off" : "Review and turn on…");
			((javax.swing.JLabel) status).setText(!available || !running(c) ? "Off"
				: c.reviewed() ? "On" : "On for the projects in config.json");
			github.setSelected(c.github());
			internet.setSelected(c.internet());
			judged.setSelected(c.auto());
			cap.setSelectedIndex(capIndex(c.budgetUsd()));
			Path dir = host.claudeCodeFolder();
			boolean inConfig = host.claudeCodeFolderInConfig();
			folder.setText(folderText(dir, inConfig, problems.get(ClaudeCode.PROJECT)));
			SortedMap<String, Path> chosen = host.claudeCodeFolders();
			changeFolder.setEnabled(available && !inConfig);
			defaultFolder.setVisible(!inConfig && chosen.containsKey(ClaudeCode.PROJECT));
			showMoreFolders(chosen, available);
		} finally {
			syncing = false;
		}
	}

	/**
	 * What the Folder row says: the folder, marked when config.json declares
	 * it, since it is changed there, or when jobs can't use it, with why.
	 */
	static String folderText(Path dir, boolean inConfig, String problem) {
		if (inConfig) return (dir == null) ? "Managed by config.json" : dir + " (managed by config.json)";
		return ((dir == null) ? " " : dir.toString()) + notUsed(problem);
	}

	private static String notUsed(String problem) {
		return (problem == null) ? "" : "\nJobs can't use this folder. " + problem;
	}

	/** One line for each folder chosen besides the app's own, then the way to add another. */
	private void showMoreFolders(SortedMap<String, Path> chosen, boolean available) {
		moreFolders.removeAll();
		chosen.forEach((name, path) -> {
			if (name.equals(ClaudeCode.PROJECT)) return;
			JButton change = Buttons.small("Change…");
			change.addActionListener(e -> chooseFolder(name));
			JButton remove = Buttons.small("Remove");
			remove.addActionListener(e -> {
				if (confirmRemove.test(name, path)) removeFolder(name);
			});
			moreFolders.add(column(
				folderLine(name + ": " + path + notUsed(problems.get(name))),
				line(change, remove)));
		});
		JButton add = Buttons.small("Add a folder…");
		add.setEnabled(available);
		add.addActionListener(e -> chooseFolder(null));
		moreFolders.add(line(add));
		moreFolders.revalidate();
		moreFolders.repaint();
	}

	/** Asks for a folder for the project {@code name}, or for a new project when {@code name} is null. */
	private void chooseFolder(String name) {
		JFileChooser chooser = new JFileChooser();
		chooser.setDialogTitle("Choose a folder for coding jobs");
		chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
		chooser.setAcceptAllFileFilterUsed(false);
		if (chooser.showDialog(this, "Choose") != JFileChooser.APPROVE_OPTION) return;
		Path chosen = chooser.getSelectedFile().toPath();
		String suggested = FileRoots.suggestName(chosen);
		while (true) {
			String project = (name != null) ? name
				: Dialogs.prompt(this, "Add a folder", "Name your assistant will use for " + chosen, suggested);
			if (project == null) return;
			String problem = host.saveClaudeCodeFolder(project.strip(), chosen, name == null);
			if (problem == null) break;
			Dialogs.warn(this, "Can't use that folder", problem);
			if (name != null) return;
			suggested = project.strip();
		}
		foldersChanged();
	}

	/** Forgets the folder; nothing in it is deleted. The app's own project goes back to its default. */
	private void removeFolder(String name) {
		String problem = host.removeClaudeCodeFolder(name);
		if (problem != null) Dialogs.warn(this, "Couldn't remove the folder", problem);
		foldersChanged();
	}

	/** Shows the folders as they are now, with nothing said of any until it is checked. */
	private void foldersChanged() {
		problems = Map.of();
		refresh();
		checkFolders();
	}

	/** Every folder a job can work in under this page's limits: the app's own first, then the others chosen here. */
	private List<Path> folders() {
		List<Path> all = new ArrayList<>();
		Path own = host.claudeCodeFolder();
		if (own != null) all.add(own);
		host.claudeCodeFolders().forEach((name, path) -> {
			if (!name.equals(ClaudeCode.PROJECT)) all.add(path);
		});
		return all;
	}

	/**
	 * A folder's text, as tall as it needs at {@link #FIELD_WIDTH} from the
	 * start: until it is laid out, a wrapping text's own least height is that
	 * of a column one letter wide, and the row would keep that room.
	 */
	private static SelectableText folderLine(String text) {
		SelectableText line = new SelectableText(text) {
			@Override
			public java.awt.Dimension getMinimumSize() {
				return getPreferredSize();
			}
		};
		return line.wrapAt(FIELD_WIDTH);
	}

	private static JPanel column(JComponent... parts) {
		return box(BoxLayout.Y_AXIS, parts);
	}

	private static JPanel line(JComponent... parts) {
		return box(BoxLayout.X_AXIS, parts);
	}

	private static JPanel box(int axis, JComponent... parts) {
		JPanel panel = new JPanel();
		panel.setOpaque(false);
		panel.setLayout(new BoxLayout(panel, axis));
		panel.setAlignmentX(Component.LEFT_ALIGNMENT);
		for (JComponent part : parts) {
			part.setAlignmentX(Component.LEFT_ALIGNMENT);
			panel.add(part);
			if (axis == BoxLayout.X_AXIS) panel.add(javax.swing.Box.createHorizontalStrut(8));
		}
		return panel;
	}

	private boolean running(ClaudeCode.Choices c) {
		return c.running(host.claudeCodeDeclaresProjects());
	}

	private void save(ClaudeCode.Choices choices) {
		host.saveClaudeCodeChoices(choices);
		refresh();
	}

	/**
	 * The notice the owner reads before any job runs: what a job starts with
	 * under {@code choices}, and what may differ for one job. True when they turn jobs on.
	 */
	public static boolean review(Component parent, ClaudeCode.Choices choices, List<Path> folders) {
		String where = folders.stream().map(Path::toString).collect(java.util.stream.Collectors.joining(", "));
		String message = String.join("\n",
			APP_NAME + "'s assistant can hand coding jobs to Claude Code. A job works on its own, without asking at each step.",
			"Here is what a job starts with:",
			"",
			"• Your Claude account: the one Claude Code is signed in with. Spending limit: " + capLabel(choices.budgetUsd()) + ".",
			"• " + (folders.size() == 1 ? "One folder: " : "These folders: ") + where + ".",
			"• Commands without asking: building, testing, editing files, and git.",
			"• Your GitHub sign-in: " + (choices.github() ? "on (it can push and open pull requests as you)." : "off."),
			"• Internet: " + (choices.internet() ? "on (web search and package installs)." : "off."),
			"• Your accounts in Claude Code (Gmail, Slack, and others): all off.",
			"• Your environment variables, including keys set in your shell: " + APP_NAME + " can't limit this yet.",
			"• Claude Code's own settings, hooks, and plugins: " + APP_NAME + " can't limit this yet.",
			"",
			"An agent that may run Claude Code can choose a different spending limit, commands, or internet use for one job.",
			"You can change these settings any time in Settings, Connections, Claude Code.");
		return Dialogs.choose(parent, "What Claude Code can use", message, "Turn on coding jobs", "Not now");
	}

	static String capLabel(double usd) {
		if (usd <= 0) return "No limit";
		return "Stop a job at " + (usd == Math.rint(usd) ? String.format(Locale.ROOT, "US$%d", (long) usd)
			: String.format(Locale.ROOT, "US$%.2f", usd));
	}

	private static int capIndex(double usd) {
		for (int i = 0; i < CAPS.length; i++) if (CAPS[i] == usd) return i;
		return 2; // the default
	}
}
