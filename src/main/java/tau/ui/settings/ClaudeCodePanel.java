package tau.ui.settings;

import static tau.Tau.APP_NAME;

import java.awt.Component;
import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.function.BiPredicate;
import java.util.stream.Collectors;

import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSeparator;
import javax.swing.JTextField;
import javax.swing.event.AncestorEvent;
import javax.swing.event.AncestorListener;

import net.miginfocom.swing.MigLayout;
import tau.ClaudeCode;
import tau.ClaudeCodeProjects;
import tau.ClaudeCodeProjects.Change;
import tau.ClaudeCodeProjects.Project;
import tau.ui.components.Buttons;
import tau.ui.components.Dialogs;
import tau.ui.components.Labels;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;

/**
 * The <b>Claude Code</b> tab of Connections: the projects it may work in, which
 * the owner adds, moves and removes here, and everything a job the assistant
 * hands to it can use, said plainly, with a control wherever
 * {@value tau.Tau#APP_NAME} can give one and "can't limit this yet" where it
 * can't. Jobs stay off until the owner has read the same list in
 * {@link #review} and turned them on, except in projects declared with options
 * of their own; <i>Turn off</i> stops those too. Choices apply at once.
 */
@SuppressWarnings("serial")
public final class ClaudeCodePanel extends SettingsPage {

	/** What the panel reads and changes. */
	public interface Host {
		/** Whether Claude Code is set up for this venue at all. */
		boolean claudeCodeAvailable();

		ClaudeCode.Choices claudeCodeChoices();

		/** Keeps the choices and applies them to the next job. */
		void saveClaudeCodeChoices(ClaudeCode.Choices choices);

		/** The projects jobs work in, by name. */
		List<Project> claudeCodeProjects();

		Change addClaudeCodeProject(String name, String directory);

		Change setClaudeCodeDirectory(String name, String directory);

		Change removeClaudeCodeProject(String name);
	}

	/** A project as typed in the form. */
	record Typed(String name, String directory) {
	}

	/** Asks for a project, starting from {@code typed}. */
	interface ProjectForm {
		/**
		 * @param adding  whether the project is new, and so still to be named
		 * @param problem why the last answer was refused, or null
		 * @return what was typed, or null when cancelled
		 */
		Typed ask(Component parent, Typed typed, boolean adding, String problem);
	}

	/** The spending limits offered, in US dollars; 0 is no limit. */
	private static final double[] CAPS = { 1, 2, 5, 10, 20, 0 };

	private final Host host;
	private final JPanel unavailable = new JPanel();
	private final JComponent status = Labels.text(" ");
	private final JButton turn = Buttons.secondary("Review and turn on…");
	private final JCheckBox github = new JCheckBox("Allow");
	private final JCheckBox internet = new JCheckBox("Allow");
	private final JCheckBox judged = new JCheckBox("Let Claude Code decide");
	private final JComboBox<String> cap = new JComboBox<>();
	private final JPanel projects = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 8, hidemode 3", "[grow,fill]", ""));
	private final JLabel projectNote = Labels.small(" ");
	private boolean syncing;

	/** The form and the question before removing; a test answers instead of the dialogs. */
	ProjectForm projectForm = ClaudeCodePanel::projectDialog;
	BiPredicate<Component, Project> confirmRemove = ClaudeCodePanel::removeDialog;

	public ClaudeCodePanel(Host host) {
		super(null);
		this.host = host;

		unavailable.setOpaque(false);
		unavailable.setLayout(new BoxLayout(unavailable, BoxLayout.Y_AXIS));
		unavailable.add(Labels.muted("Claude Code isn't set up for " + APP_NAME + ", so coding jobs are off."));
		addSpan(unavailable);

		group("Projects");
		addSpan(SelectableText.description("The folders coding jobs work in. Changing or removing one stops a job running there.").small());
		projects.setOpaque(false);
		addSpan(projects);
		projectNote.setVisible(false);
		addSpan(projectNote);
		addSpanLeft(Buttons.action("Add project…", () -> openForm(new Typed("", ""), true)));
		endGroup();

		group("What a coding job handed to Claude Code can use");
		JPanel state = new JPanel();
		state.setOpaque(false);
		state.setLayout(new BoxLayout(state, BoxLayout.X_AXIS));
		state.add(status);
		state.add(javax.swing.Box.createHorizontalStrut(16));
		state.add(turn);
		state.add(javax.swing.Box.createHorizontalGlue());
		addField("Coding jobs", "The assistant can hand coding jobs to Claude Code only while this is on.", state);
		turn.addActionListener(e -> {
			ClaudeCode.Choices c = host.claudeCodeChoices();
			if (running(c)) save(c.withJobs(false));
			else if (review(this, c, host.claudeCodeProjects())) save(c.withJobs(true));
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
			"A job stops once it has used this much, as Claude Code estimates it in US dollars. On a Claude plan nothing extra is charged: it limits how much of your plan one job can use.",
			cap);
		addValueRow("Commands", "Building, testing, editing files, and git in a project's folder run without asking. "
			+ "Anything outside it is refused unless Other commands is on.",
			Labels.text("Allowed"));
		judged.setOpaque(false);
		judged.addActionListener(e -> {
			if (syncing) return;
			save(host.claudeCodeChoices().withAuto(judged.isSelected()));
		});
		addField("Other commands",
			"Off: any other command, such as running a script with python or node or reading a file outside the folder, is refused. On: Claude Code's own safety checks decide, and an allowed script can do anything you can.",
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
			"Jobs can't use Gmail, Slack, or any other account you've signed in to in Claude Code.", Labels.text("All off"));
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
			}

			public void ancestorRemoved(AncestorEvent e) {
			}

			public void ancestorMoved(AncestorEvent e) {
			}
		});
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
				: c.reviewed() ? "On" : "On for projects with permissions of their own");
			github.setSelected(c.github());
			internet.setSelected(c.internet());
			judged.setSelected(c.auto());
			cap.setSelectedIndex(capIndex(c.budgetUsd()));
			showProjects(host.claudeCodeProjects());
		} finally {
			syncing = false;
		}
	}

	private boolean running(ClaudeCode.Choices c) {
		return c.running(host.claudeCodeProjects().stream().anyMatch(p -> !p.standard()));
	}

	// ------------------------------------------------------------------
	// Projects
	// ------------------------------------------------------------------

	private void showProjects(List<Project> shown) {
		projects.removeAll();
		for (Project project : shown) {
			if (projects.getComponentCount() > 0) projects.add(new JSeparator());
			projects.add(projectRow(project), "wmin 0");
		}
		projects.revalidate();
		projects.repaint();
	}

	private JComponent projectRow(Project project) {
		JPanel row = new JPanel(new MigLayout("insets 0, fillx, gapy 2, hidemode 3", "[grow,fill]12[]8[]", ""));
		row.setOpaque(false);
		row.add(Labels.plain(Labels.text(project.name())), "wmin 0");
		JComponent change = Buttons.action("Change folder…", () -> openForm(new Typed(project.name(), project.directory()), false));
		change.getAccessibleContext().setAccessibleName("Change the folder of " + project.name());
		row.add(change, "spany 2, aligny top");
		JComponent remove = Buttons.danger("Remove", () -> openRemove(project));
		remove.getAccessibleContext().setAccessibleName("Remove " + project.name());
		row.add(remove, "spany 2, aligny top, wrap");
		row.add(new SelectableText(project.directory()), "wmin 0, w 10::, wrap");
		if (!project.standard()) row.add(Labels.small("Permissions of its own, set in config.json"), "span 3");
		return row;
	}

	/** Asks for a project until the answer is saved or the owner gives up. */
	void openForm(Typed start, boolean adding) {
		Typed typed = projectForm.ask(this, start, adding, null);
		while (typed != null) {
			Change change = adding ? host.addClaudeCodeProject(typed.name(), typed.directory())
				: host.setClaudeCodeDirectory(typed.name(), typed.directory());
			if (change.saved()) {
				changed(change);
				return;
			}
			typed = projectForm.ask(this, typed, adding, change.note());
		}
	}

	void openRemove(Project project) {
		if (confirmRemove.test(this, project)) changed(host.removeClaudeCodeProject(project.name()));
	}

	/** Shows the projects as they now are, and whatever {@code change} has to say. */
	private void changed(Change change) {
		projectNote.setVisible(change.note() != null);
		projectNote.setText(change.note());
		refresh();
	}

	/** The note under the projects, or null while there is none. */
	String projectNote() {
		return projectNote.isVisible() ? projectNote.getText() : null;
	}

	private static Typed projectDialog(Component parent, Typed typed, boolean adding, String problem) {
		JTextField name = Labels.plain(new JTextField(typed.name(), 24));
		JTextField directory = Labels.plain(new JTextField(typed.directory(), 32));
		JPanel form = new JPanel(new MigLayout("insets 0, fillx, wrap 2, gapy 6", "[grow,fill]8[]", ""));
		form.setOpaque(false);
		if (adding) {
			form.add(Labels.text("Name your assistant will use"), "span 2");
			form.add(name, "span 2");
		}
		form.add(Labels.text("Folder"), "span 2");
		form.add(directory);
		form.add(Buttons.action("Choose…", () -> chooseFolder(parent, name, directory)));
		if (problem != null) form.add(Labels.plain(Labels.small(problem, Styles.ERROR)), "span 2");
		boolean agreed = Dialogs.form(parent, adding ? "Add a project" : "Folder for " + typed.name(), form);
		return agreed ? new Typed(name.getText().strip(), directory.getText().strip()) : null;
	}

	/** Puts the folder the owner picks in {@code directory}, and a name for it in {@code name} while that is empty. */
	private static void chooseFolder(Component parent, JTextField name, JTextField directory) {
		String current = directory.getText().strip();
		JFileChooser chooser = new JFileChooser(current.isEmpty() ? null : new File(current).getParentFile());
		chooser.setDialogTitle("Choose the project's folder");
		chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
		chooser.setAcceptAllFileFilterUsed(false);
		if (chooser.showDialog(parent, "Choose") != JFileChooser.APPROVE_OPTION) return;
		File chosen = chooser.getSelectedFile();
		directory.setText(chosen.getPath());
		if (name.getText().isBlank()) name.setText(ClaudeCodeProjects.suggestName(chosen.toPath()));
	}

	private static boolean removeDialog(Component parent, Project project) {
		return Dialogs.confirmDanger(parent, "Remove " + project.name(), Dialogs.message("Remove the project " + project.name() + "?",
			"Coding jobs can no longer work there. The folder and its files stay."
				+ (project.standard() ? "" : " Its own permissions go from config.json.")), "Remove");
	}

	private void save(ClaudeCode.Choices choices) {
		host.saveClaudeCodeChoices(choices);
		refresh();
	}

	/**
	 * The notice the owner reads before any job runs: everything Claude Code
	 * can use under {@code choices}. True when they turn jobs on.
	 */
	private static boolean review(Component parent, ClaudeCode.Choices choices, List<Project> projects) {
		String folders = projects.stream().map(Project::directory).collect(Collectors.joining(", "));
		String message = String.join("\n",
			APP_NAME + "'s assistant can hand coding jobs to Claude Code. A job works on its own, without asking at each step.",
			"Here is everything it can use:",
			"",
			"• Your Claude account: the one Claude Code is signed in with. Spending limit: " + capLabel(choices.budgetUsd()) + ".",
			"• The folders of its projects: " + (folders.isEmpty() ? "none yet" : folders) + ".",
			"• Commands without asking: building, testing, editing files, and git.",
			"• Your GitHub sign-in: " + (choices.github() ? "on (it can push and open pull requests as you)." : "off."),
			"• Internet: " + (choices.internet() ? "on (web search and package installs)." : "off."),
			"• Your accounts in Claude Code (Gmail, Slack, and others): all off.",
			"• Your environment variables, including keys set in your shell: " + APP_NAME + " can't limit this yet.",
			"• Claude Code's own settings, hooks, and plugins: " + APP_NAME + " can't limit this yet.",
			"",
			"You can change these any time in Settings, Connections, Claude Code.");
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
