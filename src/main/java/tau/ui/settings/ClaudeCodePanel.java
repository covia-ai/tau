package tau.ui.settings;

import static tau.Tau.APP_NAME;

import java.awt.Component;
import java.nio.file.Path;
import java.util.Locale;

import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.event.AncestorEvent;
import javax.swing.event.AncestorListener;

import tau.ClaudeCode;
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
 * {@code config.json} declares; <i>Turn off</i> stops those too. Choices apply
 * at once.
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

		/** The folder jobs work in. */
		Path claudeCodeFolder();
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
	private final SelectableText folder = new SelectableText(" ");
	private boolean syncing;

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
		addField("Coding jobs", "The assistant can hand coding jobs to Claude Code only while this is on.", state);
		turn.addActionListener(e -> {
			ClaudeCode.Choices c = host.claudeCodeChoices();
			if (running(c)) save(c.withJobs(false));
			else if (review(this, c, host.claudeCodeFolder())) save(c.withJobs(true));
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
		addField("Folder", "Jobs work in this folder. Anything outside it is refused unless Other commands is on.", folder);
		addValueRow("Commands", "Building, testing, editing files, and git in that folder run without asking.",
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
				: c.reviewed() ? "On" : "On for the projects in config.json");
			github.setSelected(c.github());
			internet.setSelected(c.internet());
			judged.setSelected(c.auto());
			cap.setSelectedIndex(capIndex(c.budgetUsd()));
			Path dir = host.claudeCodeFolder();
			folder.setText(dir == null ? " " : dir.toString());
		} finally {
			syncing = false;
		}
	}

	private boolean running(ClaudeCode.Choices c) {
		return c.running(host.claudeCodeDeclaresProjects());
	}

	private void save(ClaudeCode.Choices choices) {
		host.saveClaudeCodeChoices(choices);
		refresh();
	}

	/**
	 * The notice the owner reads before any job runs: everything Claude Code
	 * can use under {@code choices}. True when they turn jobs on.
	 */
	public static boolean review(Component parent, ClaudeCode.Choices choices, Path folder) {
		String message = String.join("\n",
			APP_NAME + "'s assistant can hand coding jobs to Claude Code. A job works on its own, without asking at each step.",
			"Here is everything it can use:",
			"",
			"• Your Claude account: the one Claude Code is signed in with. Spending limit: " + capLabel(choices.budgetUsd()) + ".",
			"• One folder: " + folder + ".",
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
