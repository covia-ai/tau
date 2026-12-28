package tau.ui.agents;

import java.awt.Component;

import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JRadioButton;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import com.formdev.flatlaf.FlatClientProperties;

import net.miginfocom.swing.MigLayout;
import tau.LinkedAgents;
import tau.model.LinkedAgent;
import tau.ui.components.Buttons;
import tau.ui.components.Fields;
import tau.ui.components.Labels;
import tau.ui.components.SelectableText;

/**
 * The form that links an agent outside Tau (docs/REMOTE_AGENTS.md, "Linked
 * agents"): its address, the key it gave the owner, what to call it and who
 * may message it. It only gathers the request; {@link LinkedAgents} makes
 * the link.
 */
public final class LinkAgentPanel extends JPanel {

	static final String TITLE = "Link an agent";
	static final String ONLY_ME = "Only me";
	static final String MY_AGENTS = "Me and my agents";
	static final String ANYONE = "Anyone";

	private final JTextField address = new JTextField(28);
	private final JPasswordField key = Fields.secret(new JPasswordField(28));
	private final JTextField name = new JTextField(28);
	private final JRadioButton onlyMe = new JRadioButton(ONLY_ME);
	private final JRadioButton myAgents = new JRadioButton(MY_AGENTS, true);
	private final JRadioButton anyone = new JRadioButton(ANYONE);
	private final SelectableText who = SelectableText.description(" ").small().unfocusable();
	private final JButton link = Buttons.primary("Link");

	public LinkAgentPanel() {
		super(new MigLayout("insets 8, fillx, wrap 2", "[]14[grow,fill]", ""));
		setOpaque(false);
		address.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "https://agents.example.org/a2a");
		address.setToolTipText("The agent's A2A address, as its owner gave it");
		key.setToolTipText("Kept in your Secrets, and sent only to this agent's address");
		name.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "e.g. Mina");
		name.setToolTipText("What the agent is called here");
		ButtonGroup group = new ButtonGroup();
		for (JRadioButton b : new JRadioButton[] { onlyMe, myAgents, anyone }) {
			group.add(b);
			b.setOpaque(false);
			b.addActionListener(e -> explain());
		}
		add(SelectableText.description("An agent that lives outside Tau, which your Home reaches over A2A. "
			+ "Your messages to it leave this computer.").small().unfocusable(), "span 2, growx, wmin 0, gapbottom 6");
		add(Labels.text("Address"));
		add(address);
		add(Labels.text("Key"));
		add(key);
		add(SelectableText.description("Leave the key empty if the agent asks for none.").small().unfocusable(),
			"skip, growx, wmin 0");
		add(Labels.text("Name"));
		add(name);
		add(Labels.text("Who may message it"), "aligny top, gaptop 6");
		JPanel choices = new JPanel(new MigLayout("insets 0, wrap 1, gapy 2"));
		choices.setOpaque(false);
		choices.add(onlyMe);
		choices.add(myAgents);
		choices.add(anyone);
		add(choices, "gaptop 6");
		add(who, "skip, growx, wmin 0");
		DocumentListener follow = new DocumentListener() {
			@Override public void insertUpdate(DocumentEvent e) { link.setEnabled(ready()); }
			@Override public void removeUpdate(DocumentEvent e) { link.setEnabled(ready()); }
			@Override public void changedUpdate(DocumentEvent e) { link.setEnabled(ready()); }
		};
		address.getDocument().addDocumentListener(follow);
		name.getDocument().addDocumentListener(follow);
		link.setEnabled(false);
		explain();
	}

	/** What the chosen answer to "who may message it" means, under the choices. */
	static String meaning(LinkedAgent.Accepts accepts) {
		return switch (accepts) {
			case OWNER -> "Only you, in person. Your agents, schedules and messages from Telegram or Discord are refused.";
			case ANYONE -> "Anyone who can reach your Home, signed in or not. Each message is sent with your key.";
			default -> "You and your own agents, such as your assistant handing it a task.";
		};
	}

	private void explain() {
		who.setText(meaning(accepts()));
	}

	private LinkedAgent.Accepts accepts() {
		return onlyMe.isSelected() ? LinkedAgent.Accepts.OWNER
			: anyone.isSelected() ? LinkedAgent.Accepts.ANYONE : LinkedAgent.Accepts.AGENTS;
	}

	/** Whether the form holds enough to try. */
	boolean ready() {
		return LinkedAgents.problem(request()) == null;
	}

	/** What the form asks for, as it stands. */
	LinkedAgents.Link request() {
		return new LinkedAgents.Link(name.getText().trim(), address.getText().trim(), new String(key.getPassword()), accepts());
	}

	/** Fills the form, for tests. */
	void fill(String address, String key, String name, String choice) {
		this.address.setText(address);
		this.key.setText(key);
		this.name.setText(name);
		for (JRadioButton b : new JRadioButton[] { onlyMe, myAgents, anyone }) if (b.getText().equals(choice)) b.doClick(0);
	}

	/** The text under the choices, for tests. */
	String explanation() {
		return who.getText();
	}

	/** Shows the form; the request when Link was pressed, null when it was cancelled. */
	public static LinkedAgents.Link showDialog(Component parent) {
		LinkAgentPanel panel = new LinkAgentPanel();
		JButton cancel = Buttons.secondary("Cancel");
		JOptionPane pane = new JOptionPane(panel, JOptionPane.PLAIN_MESSAGE, JOptionPane.OK_CANCEL_OPTION, null,
			new Object[] { panel.link, cancel }, panel.link);
		panel.link.addActionListener(e -> pane.setValue(panel.link));
		cancel.addActionListener(e -> pane.setValue(cancel));
		SwingUtilities.invokeLater(panel.address::requestFocusInWindow);
		JDialog dialog = pane.createDialog(parent, TITLE);
		dialog.setResizable(true);
		dialog.pack();
		dialog.setVisible(true);
		dialog.dispose();
		return (pane.getValue() == panel.link) ? panel.request() : null;
	}
}
