package tau.ui.settings.signin;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JRadioButton;
import javax.swing.JTextField;

import com.formdev.flatlaf.FlatClientProperties;

import tau.connections.signin.Google;
import tau.ui.components.Buttons;
import tau.ui.components.Card;
import tau.ui.components.Labels;
import tau.ui.components.Links;
import tau.ui.components.Lucide;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import net.miginfocom.swing.MigLayout;

/**
 * The guided setup for Google Workspace with the owner's own Google client:
 * the steps in Google's own words with a link to each page, the Client ID
 * and Client Secret to paste, which services to connect, and whether the
 * assistant may only read or may also send and change. Read only is chosen
 * to start with. <b>Sign in with Google</b> checks what was pasted and hands
 * a {@link Choice} to the caller, which starts the sign-in through the seam;
 * the fields are emptied as soon as it has been taken.
 */
@SuppressWarnings("serial")
public final class GoogleSetupPanel extends JPanel {

	/** What the owner chose. */
	public record Choice(String clientId, String clientSecret, Set<Google.Service> services, boolean allowChanges) {
		@Override
		public String toString() {
			return "Choice[" + services + (allowChanges ? ", changes" : ", read only") + "]";
		}
	}

	/** Shown under the choice, always. */
	static final String HONEST = "Your agent can do whatever you allow here, as you, in your Google Account. "
		+ "Read only is safest; you can sign in again later to allow more.";

	private final JTextField clientId = new JTextField(30);
	private final JPasswordField secret = new JPasswordField(30);
	private final Map<Google.Service, JCheckBox> services = new EnumMap<>(Google.Service.class);
	private final JRadioButton readOnly = new JRadioButton("Read only (recommended)");
	private final JRadioButton changes = new JRadioButton("Also allow sending and changing");
	private final JLabel problem = Labels.small(" ", Styles.ERROR);
	private final JButton signIn = Buttons.primary("Sign in with Google");
	private final SelectableText changeWords = SelectableText.description("").small().tone(Styles.WARNING);

	/** {@code onSignIn} gets the owner's choice once it checks out; {@code openLink} opens Google's pages. */
	public GoogleSetupPanel(Consumer<Choice> onSignIn, Consumer<String> openLink) {
		super(new MigLayout("insets 0, fillx, wrap 1, gapy 0, hidemode 3", "[grow,fill]", ""));
		setOpaque(false);
		Consumer<String> open = (openLink == null) ? Links::open : openLink;

		add(Labels.heading("Connect Google Workspace"), "gapbottom 4");
		add(SelectableText.description("Google asks every app for a client of its own. Make one in your own Google Cloud "
			+ "project, just for you, in about three minutes. It needs no review by Google and costs nothing.")
			.small().muted(), "growx, wmin 0, w 10::, gapbottom 12");

		Card steps = new Card();
		steps.setLayout(new MigLayout("insets 6 16 6 16, fillx, wrap 1, gapy 0", "[grow,fill]", ""));
		List<Google.Step> all = Google.steps();
		for (int i = 0; i < all.size(); i++) steps.add(step(i + 1, all.get(i), open), "growx, wmin 0");
		add(steps, "growx, wmin 0, gapbottom 16");

		Card form = new Card();
		form.setLayout(new MigLayout("insets 14 16 14 16, fillx, wrap 2, gapy 8, hidemode 3", "[]14[grow,fill]", ""));
		clientId.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "…apps.googleusercontent.com");
		clientId.getAccessibleContext().setAccessibleName("Google Client ID");
		secret.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "GOCSPX-…");
		secret.getAccessibleContext().setAccessibleName("Google Client Secret");
		form.add(Labels.text("Client ID"));
		form.add(clientId, "wmin 240");
		form.add(Labels.text("Client Secret"));
		form.add(secret, "wmin 240");

		form.add(Labels.text("Connect"), "aligny top, gaptop 6");
		JPanel boxes = new JPanel(new MigLayout("insets 0, wrap 1, gapy 2", "[grow,fill]", ""));
		boxes.setOpaque(false);
		for (Google.Service s : Google.Service.values()) {
			JCheckBox box = new JCheckBox(s.title, true);
			box.getAccessibleContext().setAccessibleName("Connect " + s.title);
			box.getAccessibleContext().setAccessibleDescription(s.does);
			services.put(s, box);
			boxes.add(box, "split 2, growx 0");
			boxes.add(Labels.small(s.does, Styles.MUTED), "gapleft 6");
			box.addActionListener(e -> refresh());
		}
		form.add(boxes, "gaptop 6");

		form.add(Labels.text("Your agent may"), "aligny top, gaptop 6");
		JPanel mode = new JPanel(new MigLayout("insets 0, wrap 1, gapy 2, hidemode 3", "[grow,fill]", ""));
		mode.setOpaque(false);
		ButtonGroup group = new ButtonGroup();
		group.add(readOnly);
		group.add(changes);
		readOnly.setSelected(true);
		readOnly.addActionListener(e -> refresh());
		changes.addActionListener(e -> refresh());
		mode.add(readOnly);
		mode.add(changes);
		mode.add(changeWords, "growx, wmin 0, w 10::, gapleft 24");
		form.add(mode, "gaptop 6, growx, wmin 0");

		JLabel alert = new JLabel(Lucide.icon("circle-alert", 14, Theme::warning));
		form.add(alert, "aligny top, gaptop 8, align right");
		form.add(SelectableText.description(HONEST).small().tone(Styles.WARNING), "growx, wmin 0, w 10::, gaptop 6");
		problem.setVisible(false);
		form.add(problem, "span 2, wmin 0");
		signIn.addActionListener(e -> submit(onSignIn));
		signIn.getAccessibleContext().setAccessibleName("Sign in with Google");
		form.add(signIn, "span 2, growx 0, gaptop 4");
		add(form, "growx, wmin 0");
		refresh();
	}

	private static JPanel step(int n, Google.Step s, Consumer<String> open) {
		JPanel row = new JPanel(new MigLayout("insets 10 0 10 0, fillx, gapy 2", "[]12[grow,fill]", "[]"));
		row.setOpaque(false);
		row.add(numberTile(n), "spany, aligny top");
		JPanel text = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 3", "[grow,fill]", ""));
		text.setOpaque(false);
		JLabel heading = Labels.text(s.heading());
		Styles.classes(heading, Styles.STRONG);
		text.add(heading);
		text.add(SelectableText.description(s.words()).small().muted(), "growx, wmin 0, w 10::");
		if (s.link() != null) {
			JComponent link = Buttons.inlineLink(s.linkText(), () -> open.accept(s.link()));
			link.getAccessibleContext().setAccessibleName(s.linkText() + " (opens your browser)");
			text.add(link, "growx 0, w " + (link.getPreferredSize().width + 4) + "!, gaptop 2, " + SignInCard.flush(link));
		}
		row.add(text, "growx, wmin 0");
		row.getAccessibleContext().setAccessibleName("Step " + n + ": " + s.heading());
		return row;
	}

	/** A round, tinted tile with the step's number. */
	private static JLabel numberTile(int n) {
		JLabel l = new JLabel(String.valueOf(n), JLabel.CENTER) {
			@Override
			protected void paintComponent(java.awt.Graphics g) {
				java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
				g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
				g2.setColor(tau.ui.components.Tone.ACCENT.tint());
				g2.fillOval(0, 0, getWidth() - 1, getHeight() - 1);
				g2.dispose();
				super.paintComponent(g);
			}
		};
		Styles.classes(l, Styles.STRONG, Styles.ACCENT);
		l.setPreferredSize(new java.awt.Dimension(26, 26));
		l.setMinimumSize(l.getPreferredSize());
		return l;
	}

	private void refresh() {
		Set<Google.Service> chosen = chosen();
		StringBuilder w = new StringBuilder();
		if (changes.isSelected()) {
			for (Google.Service s : Google.Service.values()) {
				if (!chosen.contains(s)) continue;
				w.append(w.length() == 0 ? "Your agent could also " : "; ").append(s.writeWords).append(" (").append(s.title).append(')');
			}
			if (w.length() > 0) w.append('.');
		}
		changeWords.setText(w.toString());
		changeWords.setVisible(w.length() > 0);
		signIn.setEnabled(!chosen.isEmpty());
		revalidate();
	}

	private Set<Google.Service> chosen() {
		Set<Google.Service> out = EnumSet.noneOf(Google.Service.class);
		services.forEach((s, b) -> {
			if (b.isSelected()) out.add(s);
		});
		return out;
	}

	/** Checks what was pasted; when it will do, empties the fields and hands the choice on. */
	void submit(Consumer<Choice> onSignIn) {
		String id = clientId.getText();
		String sec = new String(secret.getPassword());
		String why = Google.problem(id, sec);
		if (why == null && chosen().isEmpty()) why = "Choose at least one Google service.";
		if (why != null) {
			problem.setText(why);
			problem.setVisible(true);
			return;
		}
		problem.setVisible(false);
		Choice c = new Choice(id.strip(), sec.strip(), chosen(), changes.isSelected());
		clientId.setText("");
		secret.setText("");
		onSignIn.accept(c);
	}

	/** Types into the fields, chooses, and presses Sign in: for tests and captures. */
	void fill(String id, String sec, boolean allowChanges) {
		clientId.setText(id);
		secret.setText(sec);
		(allowChanges ? changes : readOnly).setSelected(true);
		refresh();
	}

	String problemText() {
		return problem.isVisible() ? problem.getText() : null;
	}

	JCheckBox serviceBox(Google.Service s) {
		return services.get(s);
	}
}
