package tau.ui.chat;

import static tau.Tau.APP_NAME;

import java.awt.Component;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.List;
import java.util.function.Consumer;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;

import tau.ui.components.Buttons;
import tau.ui.components.Card;
import tau.ui.components.Labels;
import tau.ui.components.Theme;

/**
 * The centred welcome shown before an uncommitted Home conversation has any
 * turns: the mark, the agent on the line introducing itself by name, and a
 * few things worth asking for, each of which goes to the composer to be read,
 * changed and sent by the person.
 */
@SuppressWarnings("serial")
final class EmptyChatState extends JPanel {

	/** Until an agent is on the line. */
	static final String DEFAULT_NAME = APP_NAME;

	/**
	 * Requests that work on a new install with nothing connected, in an order
	 * that builds: the routine can use what was just remembered. Each keeps
	 * something in one turn, asking the person nothing first. The introduction
	 * skill names the same ones as its examples of what the agent can do.
	 */
	static final List<String> STARTERS = List.of("Remember that I work Monday to Thursday",
		"Make me a routine for my working days and keep it", "Make me a checklist for moving house and keep it");

	private final JLabel greeting = Labels.title("");
	private final List<javax.swing.JComponent> choices = new java.util.ArrayList<>();

	/** Whether a starting point can be chosen: only while the composer it fills can be typed in. */
	void setChoosable(boolean on) {
		for (javax.swing.JComponent choice : choices) choice.setEnabled(on);
	}

	/** {@code onStarter} takes the starting point the person chose. */
	EmptyChatState(Consumer<String> onStarter) {
		super(new GridBagLayout());
		setName("chat-empty-state");
		setOpaque(false);
		setAlignmentX(Component.LEFT_ALIGNMENT);
		setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));

		// A quiet elevated surface with a subtle brand-coloured keyline.
		JPanel card = new Card(28).outline(() -> Theme.fade(Theme.accent(), 0.35f));
		card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
		card.setBorder(BorderFactory.createEmptyBorder(32, 48, 34, 48));

		// The τ mark, or the character at rest when there is art for it.
		javax.swing.JComponent mark = tau.ui.character.CharacterView.orMark(104);
		mark.setAlignmentX(Component.CENTER_ALIGNMENT);

		greeting.setHorizontalAlignment(SwingConstants.CENTER);
		greeting.setAlignmentX(Component.CENTER_ALIGNMENT);
		setAgentName(null);

		card.add(mark);
		card.add(Box.createVerticalStrut(16));
		card.add(greeting);
		card.add(Box.createVerticalStrut(20));
		JLabel lead = Labels.muted("Something to try:");
		lead.setAlignmentX(Component.CENTER_ALIGNMENT);
		card.add(lead);
		for (String starter : STARTERS) {
			javax.swing.JComponent choice = Buttons.action(starter, () -> onStarter.accept(starter));
			choice.setName("chat-starter");
			choice.setAlignmentX(Component.CENTER_ALIGNMENT);
			choice.setEnabled(false);
			choices.add(choice);
			card.add(Box.createVerticalStrut(8));
			card.add(choice);
		}

		GridBagConstraints centre = new GridBagConstraints();
		centre.gridx = 0;
		centre.gridy = 0;
		centre.weightx = 1;
		centre.weighty = 1;
		centre.anchor = GridBagConstraints.CENTER;
		centre.insets = new Insets(24, 24, 24, 24);
		add(card, centre);
	}

	/** The agent on the line, by the name it goes by (null or blank: {@value #DEFAULT_NAME}). */
	void setAgentName(String name) {
		String who = (name == null || name.isBlank()) ? DEFAULT_NAME : name.trim();
		greeting.setText(who + ". At your service.");
		revalidate();
		repaint();
	}
}
