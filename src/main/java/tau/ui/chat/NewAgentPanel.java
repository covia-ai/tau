package tau.ui.chat;

import java.awt.Component;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import com.formdev.flatlaf.FlatClientProperties;

import tau.model.AgentTemplate;
import tau.model.PrivateAgent;
import tau.ui.components.Buttons;
import tau.ui.components.Dialogs;
import tau.ui.components.Labels;
import tau.ui.components.ModelSelector;
import tau.ui.components.Scrolls;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.components.TextArea;
import net.miginfocom.swing.MigLayout;

/**
 * Name, starting template, instructions and model for a new agent. The
 * instructions start as the template's prompt for the name typed and follow
 * the name and template until the owner edits them; from then on they are the
 * owner's and stay as written. The private template trades the model picker
 * for the models Ollama has on this computer, offers no Unrestricted, and
 * explains how to get Ollama when it is missing, with Create held until it
 * is there.
 */
@SuppressWarnings("serial")
public final class NewAgentPanel extends JPanel {

	/** The choices needed to create and configure an agent. */
	public record Options(String name, AgentTemplate template, String modelOp, String instructions, boolean unrestricted) {

		/** What the agent may do: its template's caps, or Unrestricted when the owner chose it. */
		public convex.core.data.ACell caps() {
			return tau.model.AgentPermissions.caps(template, unrestricted);
		}

		/** The instructions as given, or the template's prompt when they were left blank. */
		public String systemPrompt() {
			return (instructions == null || instructions.isBlank()) ? template.systemPrompt(name) : instructions;
		}

		/** Whether the agent is made from the private template. */
		public boolean isPrivate() {
			return template == AgentTemplate.PRIVATE;
		}
	}

	private final JTextField name = new JTextField(24);
	private final JComboBox<AgentTemplate> template = new JComboBox<>(AgentTemplate.values());
	private final SelectableText templateDescription = descriptionArea();
	private final ModelSelector model = new ModelSelector();
	private final TextArea instructions = new TextArea(6, 24);
	private final javax.swing.JCheckBox unrestricted = new javax.swing.JCheckBox("Unrestricted (not recommended)");
	/** What Unrestricted means, wrapping under the option so it is never cut off. */
	private final SelectableText unrestrictedHint = SelectableText.description(
		"Lets it do anything you can, without checking with you first.").small().unfocusable();
	/** Why Unrestricted isn't on offer now: what is connected, in amber. Hidden when nothing is. */
	private final SelectableText unrestrictedBlocked = SelectableText.description(" ").small().tone(Styles.WARNING).unfocusable();
	/** Closes the form and goes to Connections, under the reason Unrestricted is off; shown only with somewhere to go. */
	private final tau.ui.components.PressButton openConnections = Buttons.action("Open Connections", this::goToConnections);
	/** Where Open Connections goes; null: the button stays hidden. */
	private Runnable toConnections;
	/** Set when the form was closed to go to Connections. */
	private boolean wentToConnections;
	/** Closes the open form; set while it shows. */
	private Runnable close;
	/** What is connected that keeps Unrestricted off; empty when nothing is. */
	private List<String> blockers = List.of();
	private final SelectableText permissions = descriptionArea();
	private final SelectableText note = descriptionArea();
	/** The private template's model: one of those Ollama has on this computer. */
	private final JComboBox<String> localModel = new JComboBox<>();
	/** "Model", in the label column, over the local model or the guidance in its place. */
	private final javax.swing.JLabel localLabel = Labels.text("Model");
	/** What to do when Ollama is missing, in place of the local model. */
	private final SelectableText guide = SelectableText.description(" ").small().unfocusable();
	/** Get Ollama and Check again, under the guidance. */
	private final JPanel guidePanel = new JPanel(new MigLayout("insets 0", "[]16[]", "[]"));
	private final JButton checkAgain = Buttons.small("Check again");
	private final List<Consumer<Boolean>> canCreate = new ArrayList<>();
	private PrivateAgent.Ollama ollama;
	private Supplier<CompletableFuture<PrivateAgent.Ollama>> recheck;
	/** The text last filled from the template: while the area still holds it, the owner has not edited it. */
	private String filled = "";
	/** The model in force when the form opened, chosen again once the plan's models are offered. */
	private final String currentModelOp;

	/** {@code served}: the models the venue catalogues and serves for each provider, by provider id. */
	public NewAgentPanel(String currentModelOp, Map<String, List<String>> served) {
		this(currentModelOp, served, PrivateAgent.Ollama.UNKNOWN, null);
	}

	/**
	 * As above, with what Ollama has on this computer for the private template,
	 * and {@code recheck} to ask again after the owner installs it (null: no
	 * Check again).
	 */
	public NewAgentPanel(String currentModelOp, Map<String, List<String>> served, PrivateAgent.Ollama ollama,
			Supplier<CompletableFuture<PrivateAgent.Ollama>> recheck) {
		super(new MigLayout("insets 8, fillx, wrap 2", "[]14[grow,fill]", ""));
		setOpaque(false);
		this.ollama = (ollama != null) ? ollama : PrivateAgent.Ollama.UNKNOWN;
		this.recheck = recheck;
		this.currentModelOp = currentModelOp;
		name.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "e.g. Research partner");
		name.setToolTipText("The name shown in the agent list");
		template.setToolTipText("A starting role and working style; the agent can grow from here");
		template.addActionListener(e -> {
			updateTemplateDescription();
			refillInstructions();
			updatePrivate();
			updatePermissions();
		});
		instructions.setLineWrap(true);
		instructions.setWrapStyleWord(true);
		instructions.setToolTipText("Who the agent is and what it is for: they open every turn, scheduled runs included");
		name.getDocument().addDocumentListener(new DocumentListener() {
			public void insertUpdate(DocumentEvent e) { refillInstructions(); }
			public void removeUpdate(DocumentEvent e) { refillInstructions(); }
			public void changedUpdate(DocumentEvent e) { refillInstructions(); }
		});
		model.offer(served);
		model.selectModelOp(currentModelOp);
		model.addSelectionListener(this::updateNote);
		// The line on installing a model comes and goes with the choice: the open dialog fits it.
		model.guide().addComponentListener(new java.awt.event.ComponentAdapter() {
			@Override
			public void componentShown(java.awt.event.ComponentEvent e) {
				fitDialog();
			}

			@Override
			public void componentHidden(java.awt.event.ComponentEvent e) {
				fitDialog();
			}
		});

		localModel.setToolTipText("A model Ollama has on this computer");
		guidePanel.setOpaque(false);
		guide.setRows(2);
		guide.setColumns(20);
		guidePanel.add(Buttons.web("Get Ollama", PrivateAgent.OLLAMA_DOWNLOAD), "wmin pref");
		checkAgain.setToolTipText("Ask Ollama again for the models it has");
		checkAgain.addActionListener(e -> checkAgain());
		guidePanel.add(checkAgain, "wmin pref");

		add(Labels.text("Name"));
		add(name, "growx");
		add(Labels.text("Starting point"));
		add(template, "growx");
		add(templateDescription, "skip, growx, wmin 0, gapbottom 8");
		add(Labels.text("Instructions"), "aligny top");
		add(Scrolls.vertical(instructions), "growx, wmin 0, hmin 100, gapbottom 8");
		add(Labels.text("What it may do"), "aligny top");
		add(permissions, "growx, wmin 0");
		unrestricted.setOpaque(false);
		unrestricted.setToolTipText("Anyone or anything that can drive this agent then acts with your full authority");
		unrestricted.addActionListener(e -> updatePermissions());
		add(unrestricted, "skip, hidemode 3");
		add(unrestrictedHint, "skip, growx, wmin 0, gapleft 24, hidemode 3");
		unrestrictedBlocked.setVisible(false);
		add(unrestrictedBlocked, "skip, growx, wmin 0, gapleft 24, gaptop 4, hidemode 3");
		openConnections.setVisible(false);
		add(openConnections, "skip, gapleft 24, gaptop 4, growx 0, hidemode 3");
		JPanel gap = new JPanel(); // the room the option had under it
		gap.setOpaque(false);
		add(gap, "skip, h 8!, hidemode 3");
		add(model, "span 2, growx, wmin 0, hidemode 3");
		add(localLabel, "hidemode 3");
		add(localModel, "growx, wmin 180, hidemode 3");
		// In the form's own grid, so the guidance wraps at the field column's width.
		add(guide, "growx, wmin 0, hidemode 3");
		add(guidePanel, "skip, gaptop 4, hidemode 3");
		add(note, "span 2, growx, wmin 0, gaptop 8");
		updateTemplateDescription();
		refillInstructions();
		updatePrivate();
		updatePermissions();
	}

	/**
	 * Five hundred wide, and as tall as the form now is: wrapped text measures
	 * its height at the width it was last laid out at, so the dialog is packed
	 * twice, and again when the private template's rows come and go.
	 */
	@Override
	public Dimension getPreferredSize() {
		return new Dimension(com.formdev.flatlaf.util.UIScale.scale(500), super.getPreferredSize().height);
	}

	/**
	 * Keeps Unrestricted off while {@code connected} is (empty: offered
	 * again), saying why under the option, from the same list the guard
	 * checks when the agent is made.
	 */
	public void blockUnrestricted(List<String> connected) {
		blockers = (connected == null) ? List.of() : List.copyOf(connected);
		boolean blocked = !blockers.isEmpty();
		if (blocked) unrestricted.setSelected(false);
		unrestricted.setEnabled(!blocked);
		unrestrictedBlocked.setText(blocked ? tau.UnrestrictedGuard.unavailable(blockers) : " ");
		unrestrictedBlocked.setVisible(blocked && unrestricted.isVisible());
		openConnections.setVisible(unrestrictedBlocked.isVisible() && toConnections != null);
		updatePermissions();
		revalidate();
		// Only an open form: the answer can land after the dialog closed, and
		// packing a disposed dialog would make its native window again.
		java.awt.Window w = SwingUtilities.getWindowAncestor(this);
		if (w != null && w.isShowing()) w.pack();
	}

	/** What keeps Unrestricted off now; empty when nothing does. For tests. */
	List<String> unrestrictedBlockers() {
		return blockers;
	}

	/** The form closes and {@code go} runs: Open Connections, under the reason Unrestricted is off. */
	public void offerConnections(Runnable go) {
		toConnections = go;
		openConnections.setVisible(unrestrictedBlocked.isVisible() && go != null);
	}

	private void goToConnections() {
		wentToConnections = true;
		if (close != null) close.run();
	}

	/** Whether the form was closed to go to Connections; for tests. */
	boolean wentToConnections() {
		return wentToConnections;
	}

	/** Shows the shared form in a modal dialog, returning null when cancelled. */
	public static Options showDialog(Component parent, String currentModelOp, Map<String, List<String>> served) {
		return showDialog(parent, currentModelOp, served, PrivateAgent.Ollama.UNKNOWN, null);
	}

	/**
	 * As above, with Ollama's models for the private template. Create stays
	 * off while the private template is chosen and Ollama has no model here.
	 */
	public static Options showDialog(Component parent, String currentModelOp, Map<String, List<String>> served,
			PrivateAgent.Ollama ollama, Supplier<CompletableFuture<PrivateAgent.Ollama>> recheck) {
		return showDialog(parent, currentModelOp, served, ollama, recheck, null);
	}

	/** As above; {@code blockers}: what is connected, read off the event thread, keeping Unrestricted off (null: none). */
	public static Options showDialog(Component parent, String currentModelOp, Map<String, List<String>> served,
			PrivateAgent.Ollama ollama, Supplier<CompletableFuture<PrivateAgent.Ollama>> recheck,
			CompletableFuture<List<String>> blockers) {
		return showDialog(parent, currentModelOp, served, ollama, recheck, blockers, null);
	}

	/** As above; {@code openConnections} goes to Connections from the form, closing it (null: not offered). */
	public static Options showDialog(Component parent, String currentModelOp, Map<String, List<String>> served,
			PrivateAgent.Ollama ollama, Supplier<CompletableFuture<PrivateAgent.Ollama>> recheck,
			CompletableFuture<List<String>> blockers, Runnable openConnections) {
		return showDialog(parent, currentModelOp, served, ollama, recheck, blockers, openConnections, List.of(), null);
	}

	/**
	 * As above; {@code included}: the linked plan's included models to offer
	 * (empty: none). {@code shown} is given the form's model picker while the
	 * form is up and null once it closes, so models found meanwhile reach it
	 * (null: nobody is told).
	 */
	public static Options showDialog(Component parent, String currentModelOp, Map<String, List<String>> served,
			PrivateAgent.Ollama ollama, Supplier<CompletableFuture<PrivateAgent.Ollama>> recheck,
			CompletableFuture<List<String>> blockers, Runnable openConnections,
			List<tau.model.Providers.Model> included, java.util.function.Consumer<ModelSelector> shown) {
		NewAgentPanel panel = new NewAgentPanel(currentModelOp, served, ollama, recheck);
		panel.offerIncluded(included);
		panel.offerConnections(openConnections);
		if (shown == null) return create(panel, parent, blockers, openConnections);
		shown.accept(panel.model);
		try {
			return create(panel, parent, blockers, openConnections);
		} finally {
			shown.accept(null);
		}
	}

	private static Options create(NewAgentPanel panel, Component parent, CompletableFuture<List<String>> blockers,
			Runnable openConnections) {
		if (blockers != null) {
			blockers.thenAccept(list -> SwingUtilities.invokeLater(() -> panel.blockUnrestricted(list)));
		}
		while (true) {
			SwingUtilities.invokeLater(panel.name::requestFocusInWindow);
			if (!panel.ask(parent)) {
				if (panel.wentToConnections && openConnections != null) SwingUtilities.invokeLater(openConnections);
				return null;
			}
			Options options = panel.options();
			if (options != null) return options;
			Dialogs.warn(parent, "New agent", "Give the agent a name and a model.");
		}
	}

	/** The form with Create and Cancel, Create following {@link #canCreate()}; true when Create was pressed. */
	private boolean ask(Component parent) {
		JButton create = Buttons.primary("Create");
		JButton cancel = Buttons.secondary("Cancel");
		JOptionPane pane = new JOptionPane(this, JOptionPane.PLAIN_MESSAGE, JOptionPane.OK_CANCEL_OPTION, null,
			new Object[] { create, cancel }, create);
		create.addActionListener(e -> pane.setValue(create));
		cancel.addActionListener(e -> pane.setValue(cancel));
		create.setEnabled(canCreate());
		close = () -> pane.setValue(cancel);
		Consumer<Boolean> follow = create::setEnabled;
		canCreate.add(follow);
		try {
			JDialog dialog = pane.createDialog(parent, "New agent");
			dialog.setResizable(true);
			dialog.validate();
			dialog.pack();
			dialog.setVisible(true);
			dialog.dispose();
			return pane.getValue() == create;
		} finally {
			canCreate.remove(follow);
		}
	}

	Options options() {
		String chosenName = name.getText().trim();
		AgentTemplate chosenTemplate = (AgentTemplate) template.getSelectedItem();
		String modelOp = isPrivate() ? localModelOp() : model.selectedModelOp();
		return (chosenName.isEmpty() || chosenTemplate == null || modelOp == null)
			? null : new Options(chosenName, chosenTemplate, modelOp, instructions.getText().trim(),
				!isPrivate() && unrestricted.isSelected());
	}

	/**
	 * Whether Create can be pressed: always, except for the private template
	 * while Ollama has no model on this computer.
	 */
	boolean canCreate() {
		return !isPrivate() || (ollama.usable() && localModel.getSelectedItem() != null);
	}

	JTextField nameField() {
		return name;
	}

	JComboBox<AgentTemplate> templateField() {
		return template;
	}

	JTextArea instructionsField() {
		return instructions;
	}

	/** The private template's local model choice, for tests. */
	JComboBox<String> localModelField() {
		return localModel;
	}

	/** The words shown when Ollama is missing, or null while they are not shown; for tests. */
	String guideText() {
		return guidePanel.isVisible() ? guide.getText() : null;
	}

	/** The cloud model picker, for tests. */
	ModelSelector modelField() {
		return model;
	}

	/** Shows what Ollama has now, as after Check again. */
	void setOllama(PrivateAgent.Ollama now) {
		ollama = (now != null) ? now : PrivateAgent.Ollama.UNKNOWN;
		updatePrivate();
	}

	private boolean isPrivate() {
		return template.getSelectedItem() == AgentTemplate.PRIVATE;
	}

	private String localModelOp() {
		Object chosen = localModel.getSelectedItem();
		return (ollama.usable() && chosen != null) ? PrivateAgent.modelOp(chosen.toString()) : null;
	}

	/**
	 * Offers the paid plan's included models in the picker, as Settings →
	 * Models does; only while a plan is linked and working, so with none (or
	 * the plan off) the picker is as before.
	 */
	public void offerIncluded(List<tau.model.Providers.Model> included) {
		if (included == null || included.isEmpty()) return;
		model.offerIncluded(included, null, null);
		model.selectModelOp(currentModelOp);
		updateNote();
	}

	/** Where the model's key comes from: Ollama on this computer, the plan, or the key saved in Settings. */
	private void updateNote() {
		boolean included = tau.plan.IncludedModels.isIncluded(model.selectedModelOp());
		note.setText(isPrivate() || PrivateAgent.localModel(model.selectedModelOp())
			? "Its model runs in Ollama on this computer, so your messages stay here. You can change the instructions later on the Agent tab."
			: included
				? "It uses a model included with your plan. You can change the instructions later on the Agent tab."
				: "It uses the model key you saved in Settings. You can change the instructions later on the Agent tab.");
	}

	/** The note under the form, for tests. */
	String noteText() {
		return note.getText();
	}

	/** The private template's model, guidance and note in place of the picker and Unrestricted, or the reverse. */
	private void updatePrivate() {
		boolean priv = isPrivate();
		model.setVisible(!priv);
		unrestricted.setVisible(!priv);
		unrestrictedHint.setVisible(!priv);
		unrestrictedBlocked.setVisible(!priv && !blockers.isEmpty());
		openConnections.setVisible(unrestrictedBlocked.isVisible() && toConnections != null);
		if (priv) unrestricted.setSelected(false);
		Object was = localModel.getSelectedItem();
		localModel.removeAllItems();
		if (ollama.usable()) for (String m : ollama.models()) localModel.addItem(m);
		if (was != null && ollama.models().contains(was.toString())) localModel.setSelectedItem(was);
		localLabel.setVisible(priv);
		// Beside the model field, centred on it; over the guidance, on its first line.
		if (getLayout() instanceof MigLayout mig) mig.setComponentConstraints(localLabel, ollama.usable() ? "hidemode 3"
			: "aligny top, hidemode 3");
		localModel.setVisible(priv && ollama.usable());
		guide.setVisible(priv && !ollama.usable());
		guidePanel.setVisible(guide.isVisible());
		guide.setText(guidance(ollama, recheck != null));
		checkAgain.setVisible(recheck != null);
		updateNote();
		boolean can = canCreate();
		for (Consumer<Boolean> c : List.copyOf(canCreate)) c.accept(can);
		revalidate();
		repaint();
		fitDialog();
	}

	/** The open dialog fits the rows shown now, so nothing is cut off and no gap is left. */
	private void fitDialog() {
		if (javax.swing.SwingUtilities.getWindowAncestor(this) instanceof JDialog d && d.isShowing()) {
			javax.swing.SwingUtilities.invokeLater(d::pack);
		}
	}

	/** What to do to make a private agent, in one sentence, when Ollama cannot serve one here; blank when it can. */
	static String guidance(PrivateAgent.Ollama ollama, boolean canRecheck) {
		if (ollama.usable()) return " ";
		String pull = "ollama pull " + PrivateAgent.RECOMMENDED_MODEL;
		String then = canRecheck ? ", then choose Check again." : ".";
		if (ollama.ready() && !PrivateAgent.loopback(ollama.url())) {
			return "Ollama is set to another computer (" + PrivateAgent.host(ollama.url())
				+ "), so a private agent would not stay on this one: point OLLAMA_BASE_URL at Ollama on this computer.";
		}
		if (ollama.ready()) {
			return "Ollama is running but has no model yet: in a terminal, run " + pull + then;
		}
		return "A private agent needs Ollama on this computer: install it, start it, and run " + pull
			+ " in a terminal" + then;
	}

	private void checkAgain() {
		if (recheck == null) return;
		checkAgain.setEnabled(false);
		checkAgain.setText("Checking…");
		recheck.get().whenComplete((now, failure) -> SwingUtilities.invokeLater(() -> {
			checkAgain.setEnabled(true);
			checkAgain.setText("Check again");
			setOllama(failure == null ? now : PrivateAgent.Ollama.UNKNOWN);
		}));
	}

	/** Fills the instructions from the template and name, unless the owner has edited them. */
	private void refillInstructions() {
		if (!instructions.getText().equals(filled)) return;
		AgentTemplate selected = (AgentTemplate) template.getSelectedItem();
		filled = (selected != null) ? selected.systemPrompt(name.getText()) : "";
		instructions.setText(filled);
		instructions.setCaretPosition(0);
	}

	/** What the chosen template lets the agent do, in a line, or the Unrestricted warning. */
	private void updatePermissions() {
		AgentTemplate selected = (AgentTemplate) template.getSelectedItem();
		if (selected == null) return;
		boolean all = !isPrivate() && unrestricted.isSelected();
		java.util.List<String> words = tau.model.AgentPermissions.words(
			tau.model.AgentPermissions.caps(selected, all));
		if (all) {
			permissions.setText(tau.model.AgentPermissions.UNRESTRICTED_WORDS);
		} else if (isPrivate()) {
			permissions.setText("It can read your workspace and files, keep its own notes, and ask you things in the Inbox. "
				+ "It has no internet, tool servers, Claude Code, keys, or other agents, and it checks with you before it "
				+ "overwrites or deletes a file.");
		} else {
			permissions.setText("It can read your workspace and files, keep notes, and ask you things in the Inbox."
				+ (words.stream().anyMatch(w -> w.contains("asks you first"))
					? " It checks with you before it overwrites or deletes anything." : "")
				+ " The full list is on its page.");
		}
		// The count, kept for anyone who wants it, where it doesn't crowd the sentence.
		permissions.setToolTipText(words.size() + " permissions; the full list is on the agent's page.");
	}

	/** The Unrestricted choice, for tests. */
	javax.swing.JCheckBox unrestrictedField() {
		return unrestricted;
	}

	private void updateTemplateDescription() {
		AgentTemplate selected = (AgentTemplate) template.getSelectedItem();
		templateDescription.setText((selected != null) ? selected.description() : " ");
	}

	/** Two lines of small, muted explanation that never takes focus from the fields. */
	private static SelectableText descriptionArea() {
		SelectableText area = SelectableText.description(" ").small().unfocusable();
		area.setRows(2);
		area.setColumns(20);
		return area;
	}
}
