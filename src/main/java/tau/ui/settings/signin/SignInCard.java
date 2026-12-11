package tau.ui.settings.signin;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;

import tau.connections.signin.SignIn;
import tau.ui.components.Buttons;
import tau.ui.components.Chip;
import tau.ui.components.IconTile;
import tau.ui.components.Labels;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.components.Tone;
import net.miginfocom.swing.MigLayout;

/**
 * One signed-in connection's row, in the same shape as a platform's card on
 * the Platforms tab: its tile, its name and a status chip, what it lets the
 * assistant do, where it stands in plain words, and one action. Signed in,
 * the chip says so and the quiet action is <b>Sign out…</b>. When the
 * provider has ended the sign-in, the chip turns to a warning and the main
 * button is <b>Sign in again</b>, with the reason underneath. Never a token.
 */
@SuppressWarnings("serial")
public final class SignInCard extends JPanel {

	/** What the card's buttons do; the panel that holds it supplies them. */
	public interface Actions {
		/** Starts a sign-in (first time or again). */
		void signIn();

		/** Asks, then signs out. */
		void signOut();
	}

	private final JButton primary;
	private final Chip chip;

	/**
	 * A card for {@code status}, titled {@code name}, saying {@code does}, with
	 * {@code icon} on its tile.
	 */
	public SignInCard(String name, String icon, String does, SignIn.Status status, Actions actions) {
		super(new MigLayout("insets 10 0 10 0, fillx, hidemode 3, gapy 2", "[]12[grow,fill]12[]", "[]"));
		setOpaque(false);
		add(new IconTile(icon, IconTile.Family.NEUTRAL, 32), "spany, aligny top");

		JPanel text = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 3, hidemode 3", "[grow,fill]", ""));
		text.setOpaque(false);
		chip = chip(status.state());
		text.add(Labels.heading(name), (chip == null) ? "" : "split 2, growx 0");
		if (chip != null) text.add(chip, "gapleft 8, growx 0, gapright push");
		text.add(SelectableText.description(does).small().muted(), "growx, wmin 0, w 10::");
		if (status.state() != SignIn.State.NOT_CONNECTED) {
			SelectableText line = SelectableText.description(status.words()).small();
			if (status.state() == SignIn.State.NEEDS_SIGN_IN) line.tone(Styles.WARNING);
			text.add(line, "growx, wmin 0, w 10::, gaptop 2");
		}
		if (status.state() != SignIn.State.NOT_CONNECTED) {
			JComponent out = Buttons.inlineLink("Sign out…", actions::signOut);
			out.getAccessibleContext().setAccessibleName("Sign out of " + name);
			text.add(out, "gaptop 2, growx 0, w " + (out.getPreferredSize().width + 4) + "!, " + flush(out));
		}
		add(text, "growx, wmin 0");

		primary = switch (status.state()) {
			case NOT_CONNECTED -> Buttons.plain("Sign in…");
			case NEEDS_SIGN_IN -> Buttons.primary("Sign in again");
			case CONNECTED -> null;
		};
		if (primary != null) {
			primary.getAccessibleContext().setAccessibleName(primary.getText().replace("…", "") + " to " + name);
			primary.addActionListener(e -> actions.signIn());
			add(primary, "aligny top");
		}
		getAccessibleContext().setAccessibleName(name + ", " + ((chip == null) ? "not signed in" : chip.getText()));
	}

	/** A link sits at the start of the text column, its words in line with the text above, as on the Platforms tab. */
	static String flush(JComponent link) {
		return "alignx left, " + Buttons.flush(link);
	}

	/** The chip for {@code state}: none before a sign-in. */
	static Chip chip(SignIn.State state) {
		return switch (state) {
			case CONNECTED -> new Chip("Signed in", "circle-check", Tone.SUCCESS);
			case NEEDS_SIGN_IN -> new Chip("Signed out", "circle-alert", Tone.WARNING);
			case NOT_CONNECTED -> null;
		};
	}

	/** The main button, or null when signed in: for tests. */
	JButton primary() {
		return primary;
	}

	/** The chip's words, or null: for tests. */
	String chipText() {
		return (chip == null) ? null : chip.getText();
	}
}
