package tau.ui.settings.signin;

import java.net.URI;

import javax.swing.JButton;
import javax.swing.JPanel;

import tau.connections.signin.SignIn;
import tau.ui.components.Buttons;
import tau.ui.components.Card;
import tau.ui.components.Clipboard;
import tau.ui.components.IconTile;
import tau.ui.components.Labels;
import tau.ui.components.Loading;
import tau.ui.components.SelectableText;
import net.miginfocom.swing.MigLayout;

/**
 * What the screen shows while a sign-in is in the browser: the provider by
 * name, that the owner finishes there, and a Cancel. When Tau couldn't open
 * the browser, the provider's address is shown to copy and open by hand. The
 * address carries no secret: only the public client id, the challenge and
 * the state, which are no use to anyone without the listener on this
 * computer.
 */
@SuppressWarnings("serial")
public final class SigningInPanel extends Card {

	private final JButton cancel = Buttons.secondary("Cancel");

	/** The panel for {@code provider} at {@code progress}; {@code onCancel} runs on Cancel. */
	public SigningInPanel(String provider, SignIn.Progress progress, Runnable onCancel) {
		setLayout(new MigLayout("insets 16 16 16 16, fillx, hidemode 3", "[]14[grow,fill]", "[]"));
		add(new IconTile("globe", IconTile.Family.NEUTRAL, 36), "spany, aligny top");
		JPanel text = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 4", "[grow,fill]", ""));
		text.setOpaque(false);
		boolean inBrowser = progress != null && progress.phase() == SignIn.Phase.IN_BROWSER;
		boolean finishing = progress != null && progress.phase() == SignIn.Phase.FINISHING;
		String heading = finishing ? "Finishing signing in to " + provider
			: inBrowser ? "Finish signing in to " + provider + " in your browser" : "Getting " + provider + " ready";
		text.add(Labels.heading(heading));
		String words;
		if (finishing) words = "Your browser came back. Tau is saving the sign-in.";
		else if (!inBrowser) words = "Finding where to sign in.";
		else if (progress.opened()) words = "A page from " + provider + " has opened in your browser. Choose your account, check what "
			+ "Tau asks for, and choose Allow. This window updates by itself when you are done.";
		else words = "Tau couldn't open your browser. Copy this address into it, sign in, and choose Allow. "
			+ "This window updates by itself when you are done.";
		text.add(SelectableText.description(words).small().muted(), "growx, wmin 0, w 10::");
		if (inBrowser && !progress.opened() && progress.page() != null) {
			URI page = progress.page();
			text.add(SelectableText.description(page.toString()).mono().small(), "growx, wmin 0, w 10::, gaptop 4");
			JButton copy = Buttons.small("Copy address");
			copy.addActionListener(e -> Clipboard.copy(page.toString(), copy));
			copy.getAccessibleContext().setAccessibleName("Copy the " + provider + " sign-in address");
			text.add(copy, "growx 0, gaptop 2");
		}
		text.add(new Loading(finishing ? "Saving…" : inBrowser ? "Waiting for your browser…" : "Looking…"), "gaptop 6");
		cancel.addActionListener(e -> onCancel.run());
		cancel.getAccessibleContext().setAccessibleName("Cancel signing in to " + provider);
		text.add(cancel, "growx 0, gaptop 8");
		add(text, "growx, wmin 0");
		getAccessibleContext().setAccessibleName(heading);
	}

	JButton cancelButton() {
		return cancel;
	}
}
