package tau.ui.onboarding;

import static tau.Tau.APP_NAME;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.util.Random;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;

import com.formdev.flatlaf.FlatClientProperties;

import tau.Identity;
import tau.ui.Icons;
import tau.ui.components.Buttons;
import tau.ui.components.Clipboard;
import tau.ui.components.Documents;
import tau.ui.components.IdentityMark;
import tau.ui.components.Labels;
import tau.ui.components.TauMark;
import tau.ui.components.Theme;
import tau.ui.components.Panels;
import tau.ui.components.Styles;
import tau.ui.components.TextArea;
import tau.ui.components.Undo;
import tau.vault.Mnemonic;
import tau.vault.NewPassphrase;

/**
 * The first-run onboarding wizard — the app's first impression. A sequence of
 * full-window steps: welcome, choose a passphrase (the encrypted vault), create
 * or import an identity (a BIP39 recovery phrase), and pick a name: what is
 * needed before the venue can start. It only <em>collects</em> the choices; the
 * vault, identity write and venue launch happen in {@code Tau} once
 * {@link Listener#onComplete} fires. The model is chosen afterwards, in
 * Settings → Models with the venue up. See {@code docs/ONBOARDING.md}.
 */
@SuppressWarnings("serial")
public final class OnboardingWizard extends JPanel {

	/** Everything onboarding gathers. */
	public record Setup(char[] passphrase, String seedHex, String name) {
	}

	public interface Listener {
		void onComplete(Setup setup);

		/** Whether there is data here that an imported phrase is checked against, so one of an unusual length can be tried. */
		default boolean checksPhrase() {
			return false;
		}
	}

	enum Step {
		WELCOME, PASSPHRASE, IDENTITY, RECOVERY, CONFIRM, IMPORT, NAME
	}

	/** The width the app's own copy wraps at on these screens. */
	private static final int COPY_WIDTH = 440;

	private final Listener listener;

	private final JLabel titleLabel = Labels.title("");
	private final JLabel subtitleLabel = Styles.classes(Labels.html("", COPY_WIDTH, SwingConstants.CENTER), Styles.MUTED);
	/** The steps, as tall as the one showing, so a short step sits on a short card. */
	private final JPanel cards = new JPanel(new CardLayout()) {
		@Override
		public Dimension getPreferredSize() {
			for (Component c : getComponents()) {
				if (c.isVisible()) {
					Dimension d = c.getPreferredSize();
					Insets in = getInsets();
					return new Dimension(Math.max(d.width, widest()) + in.left + in.right, d.height + in.top + in.bottom);
				}
			}
			return super.getPreferredSize();
		}

		/** The widest step, so the card keeps one width as the steps change. */
		private int widest() {
			int w = 0;
			for (Component c : getComponents()) w = Math.max(w, c.getPreferredSize().width);
			return w;
		}
	};
	private final JButton back = Buttons.secondary("Back");
	private final JButton next = Buttons.primary("Continue");
	private final JLabel error = Labels.small(" ");
	private final OnboardingUI.Dots dots = new OnboardingUI.Dots();

	// State captured across steps.
	private final JPasswordField pass1 = new JPasswordField(22);
	private final JPasswordField pass2 = new JPasswordField(22);
	private final OnboardingUI.Strength strength = new OnboardingUI.Strength();
	private boolean createNew = true;
	private String mnemonic;
	private int confirmA, confirmB;
	// The phrase and the words asked back from it are secrets that show as they are typed.
	private final JTextField confirmFieldA = Undo.keepNoHistory(new JTextField(14));
	private final JTextField confirmFieldB = Undo.keepNoHistory(new JTextField(14));
	private final TextArea importArea = Undo.keepNoHistory(new TextArea(3, 30).placeholder("your twelve or twenty-four words…"));
	private final JLabel importStatus = Labels.small(" ");
	private final JTextField nameField = new JTextField(16);

	private Step step = Step.WELCOME;
	/** The header's τ: large on Welcome and as Finish sets things up. */
	private final JLabel mark = Labels.icon(TauMark.plain(48));
	/** The identity being made, shown on the name card the moment it exists. */
	private final JLabel identityMark = new JLabel();
	private final JLabel identityPrint = Labels.small(" ");
	/** The orbit as the steps build it: under the τ on Welcome, beside the form after. */
	private final tau.ui.orbit.FirstRunOrbit orbit = new tau.ui.orbit.FirstRunOrbit();
	private final JPanel headerOrbit = column(), sideOrbit = new JPanel(new GridBagLayout());

	public OnboardingWizard(Listener listener) {
		super(new BorderLayout());
		this.listener = listener;
		setOpaque(true);

		add(header(), BorderLayout.NORTH);
		add(centre(), BorderLayout.CENTER);
		add(footer(), BorderLayout.SOUTH);

		cards.setOpaque(false);
		cards.add(welcomeCard(), Step.WELCOME.name());
		cards.add(passphraseCard(), Step.PASSPHRASE.name());
		cards.add(identityCard(), Step.IDENTITY.name());
		cards.add(recoveryCard(), Step.RECOVERY.name());
		cards.add(confirmCard(), Step.CONFIRM.name());
		cards.add(importCard(), Step.IMPORT.name());
		cards.add(nameCard(), Step.NAME.name());

		back.addActionListener(e -> goBack());
		next.addActionListener(e -> goNext());
		// Enter presses the primary button from anywhere in the wizard.
		javax.swing.Action primary = new javax.swing.AbstractAction() {
			@Override
			public void actionPerformed(java.awt.event.ActionEvent e) {
				if (next.isEnabled() && next.isShowing()) next.doClick();
			}
		};
		getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(javax.swing.KeyStroke.getKeyStroke("ENTER"), "primary");
		getActionMap().put("primary", primary);
		// A phrase is one line however it wraps, so Enter goes on from its box too.
		importArea.getInputMap().put(javax.swing.KeyStroke.getKeyStroke("ENTER"), "primary");
		importArea.getActionMap().put("primary", primary);
		show(Step.WELCOME);
		addComponentListener(new java.awt.event.ComponentAdapter() {
			@Override
			public void componentResized(java.awt.event.ComponentEvent e) {
				boolean room = step == Step.WELCOME && roomForOrbit();
				if (headerOrbit.isVisible() != room) {
					headerOrbit.setVisible(room);
					revalidate();
				}
			}
		});
	}

	// ------------------------------------------------------------------
	// Chrome
	// ------------------------------------------------------------------

	private Component header() {
		JPanel p = column();
		p.setBorder(BorderFactory.createEmptyBorder(28, 0, 4, 0));
		mark.setAlignmentX(CENTER_ALIGNMENT);
		JLabel word = Labels.small(APP_NAME);
		word.setAlignmentX(CENTER_ALIGNMENT);
		p.add(mark);
		p.add(Box.createVerticalStrut(6));
		p.add(word);
		headerOrbit.setBorder(BorderFactory.createEmptyBorder(12, 0, 0, 0));
		p.add(headerOrbit);
		return p;
	}

	private Component centre() {
		JPanel wrap = new JPanel(new GridBagLayout());
		wrap.setOpaque(false);
		JPanel col = column();
		col.setBorder(BorderFactory.createEmptyBorder(26, 36, 26, 36));
		titleLabel.setAlignmentX(CENTER_ALIGNMENT);
		subtitleLabel.setAlignmentX(CENTER_ALIGNMENT);
		cards.setAlignmentX(CENTER_ALIGNMENT);
		col.add(titleLabel);
		col.add(Box.createVerticalStrut(10));
		col.add(subtitleLabel);
		col.add(Box.createVerticalStrut(22));
		col.add(cards);
		// The steps sit on a card: white over the gold ground on Light, raised navy on Dark.
		tau.ui.components.Card card = new tau.ui.components.Card(20).fill(Theme::card).outline(Theme::line);
		card.setLayout(new BorderLayout());
		card.add(col, BorderLayout.CENTER);
		sideOrbit.setOpaque(false);
		sideOrbit.setBorder(BorderFactory.createEmptyBorder(26, 28, 26, 0));
		card.add(sideOrbit, BorderLayout.WEST);
		wrap.add(card);
		return wrap;
	}

	private Component footer() {
		JPanel p = column();
		p.setBorder(BorderFactory.createEmptyBorder(0, 0, 22, 0));
		error.setAlignmentX(CENTER_ALIGNMENT);
		error.setHorizontalAlignment(SwingConstants.CENTER);
		dots.setAlignmentX(CENTER_ALIGNMENT);
		JPanel buttons = Panels.row();
		buttons.setAlignmentX(CENTER_ALIGNMENT);
		buttons.add(back);
		buttons.add(Box.createHorizontalStrut(10));
		buttons.add(next);
		p.add(error);
		p.add(Box.createVerticalStrut(10));
		p.add(buttons);
		p.add(Box.createVerticalStrut(16));
		p.add(dots);
		return p;
	}

	// ------------------------------------------------------------------
	// Step cards
	// ------------------------------------------------------------------

	private JComponent welcomeCard() {
		JPanel c = column();
		c.add(copy("Your own agent, on your own machine, under your own identity. "
			+ "Your data is stored here. Models and connected services may receive data when you use them.<br><br>"
			+ "This takes about a minute."));
		return c;
	}

	private JComponent passphraseCard() {
		JPanel c = column();
		pass1.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Passphrase");
		pass2.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Confirm passphrase");
		pass1.getAccessibleContext().setAccessibleName("Passphrase");
		pass2.getAccessibleContext().setAccessibleName("Confirm passphrase");
		big(pass1);
		big(pass2);
		Documents.onChange(pass1, () -> strength.set(OnboardingUI.scorePassphrase(pass1.getPassword())));
		c.add(pass1);
		c.add(Box.createVerticalStrut(10));
		c.add(pass2);
		c.add(Box.createVerticalStrut(16));
		c.add(strength);
		c.add(Box.createVerticalStrut(16));
		// Wraps to the card's width, so no word is cut off at any window size.
		tau.ui.components.SelectableText warn = new tau.ui.components.SelectableText(
			"⚠  Keep your recovery phrase safe. It can reset a forgotten passphrase "
			+ "and reopen retained " + APP_NAME + " data.").small();
		// A card with a navy outline, never red: it asks for care, nothing has gone wrong.
		tau.ui.components.Card note = new tau.ui.components.Card(12).fill(Theme::card)
			.outline(Theme::foreground);
		note.setLayout(new BorderLayout());
		note.setBorder(BorderFactory.createEmptyBorder(10, 14, 10, 14));
		note.add(warn, BorderLayout.CENTER);
		note.setAlignmentX(CENTER_ALIGNMENT);
		note.setMaximumSize(new Dimension(COPY_WIDTH + 28, Integer.MAX_VALUE));
		c.add(note);
		return c;
	}

	private JComponent identityCard() {
		JPanel c = column();
		JRadioButton create = new JRadioButton("Create a new identity", true);
		JRadioButton importer = new JRadioButton("Import an existing recovery phrase");
		for (JRadioButton r : new JRadioButton[] { create, importer }) {
			r.setOpaque(false);
			r.setAlignmentX(CENTER_ALIGNMENT);
			r.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		}
		ButtonGroup g = new ButtonGroup();
		g.add(create);
		g.add(importer);
		create.addActionListener(e -> createNew = true);
		importer.addActionListener(e -> createNew = false);
		c.add(create);
		c.add(Box.createVerticalStrut(8));
		c.add(importer);
		return c;
	}

	private JPanel recoveryGrid = new JPanel(new GridLayout(4, 3, 10, 10));

	private JComponent recoveryCard() {
		JPanel c = column();
		recoveryGrid.setOpaque(false);
		recoveryGrid.setMaximumSize(new Dimension(460, 240));
		JButton copy = Buttons.secondary("Copy");
		copy.addActionListener(e -> {
			if (mnemonic != null) {
				Clipboard.copy(mnemonic);
				setError("Copied to the clipboard.", false);
			}
		});
		copy.setAlignmentX(CENTER_ALIGNMENT);
		c.add(recoveryGrid);
		c.add(Box.createVerticalStrut(14));
		c.add(copy);
		return c;
	}

	private JComponent confirmCard() {
		JPanel c = column();
		big(confirmFieldA);
		big(confirmFieldB);
		JLabel la = Labels.small("");
		JLabel lb = Labels.small("");
		la.putClientProperty("confirm", "a");
		lb.putClientProperty("confirm", "b");
		JPanel rowA = labelled(la, confirmFieldA);
		JPanel rowB = labelled(lb, confirmFieldB);
		this.confirmLabelA = la;
		this.confirmLabelB = lb;
		c.add(rowA);
		c.add(Box.createVerticalStrut(12));
		c.add(rowB);
		return c;
	}

	private JLabel confirmLabelA, confirmLabelB;

	private JComponent importCard() {
		JPanel c = column();
		importArea.getAccessibleContext().setAccessibleName("Your recovery phrase");
		importArea.setLineWrap(true);
		importArea.setWrapStyleWord(true);
		Styles.style(importArea, "font: +2");
		JScrollPane sp = new JScrollPane(importArea);
		sp.setPreferredSize(new Dimension(440, 90));
		sp.setMaximumSize(new Dimension(440, 90));
		sp.setAlignmentX(CENTER_ALIGNMENT);
		Documents.onChange(importArea, this::validateImport);
		c.add(sp);
		c.add(Box.createVerticalStrut(10));
		c.add(importStatus);
		return c;
	}

	private JComponent nameCard() {
		JPanel c = column();
		nameField.setHorizontalAlignment(JTextField.CENTER);
		Styles.style(nameField, "font: +6");
		nameField.setMaximumSize(new Dimension(320, nameField.getPreferredSize().height + 12));
		nameField.setAlignmentX(CENTER_ALIGNMENT);
		nameField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Your name");
		nameField.getAccessibleContext().setAccessibleName("Your name");
		Documents.onChange(nameField, () -> orbit.setName(nameField.getText()));
		c.add(nameField);
		// The identity just made: its mark and short fingerprint, in mono.
		identityMark.setAlignmentX(CENTER_ALIGNMENT);
		identityPrint.setAlignmentX(CENTER_ALIGNMENT);
		Styles.style(identityPrint, "font: $monospaced.font");
		Styles.classes(identityPrint, Styles.SMALL, Styles.MUTED);
		c.add(Box.createVerticalStrut(18));
		c.add(identityMark);
		c.add(Box.createVerticalStrut(6));
		c.add(identityPrint);
		return c;
	}

	// ------------------------------------------------------------------
	// Navigation
	// ------------------------------------------------------------------

	private void show(Step s) {
		step = s;
		setError(" ", false);
		((CardLayout) cards.getLayout()).show(cards, s.name());
		cards.revalidate();
		switch (s) {
			case WELCOME -> set("Welcome to " + APP_NAME, "Your assistant. Yours alone.", "Get started", true);
			case PASSPHRASE -> set("Secure your " + APP_NAME,
				"Your identity, conversations, memory, and saved keys are encrypted on this computer with a passphrase "
					+ "only you know.",
				"Continue", true);
			case IDENTITY -> set("Your identity",
				"A key that's yours alone: what makes this <i>your</i> agent, on your own computer.",
				"Continue", true);
			case RECOVERY -> {
				set("Your recovery phrase",
					"Write these words down and keep them safe. They're the only way to restore your identity elsewhere.",
					"I've saved it", true);
				fillRecovery();
			}
			case CONFIRM -> {
				set("Confirm your phrase", "Just checking you saved it correctly.", "Continue", true);
				prepConfirm();
			}
			case IMPORT -> set("Import your recovery phrase",
				"Paste your 12- or 24-word recovery phrase, from " + APP_NAME + " or a Convex wallet (BIP39).", "Continue", true);
			case NAME -> set("What should I call you?", "So your assistant can address you properly.", "Finish", true);
		}
		dots.set(4, phase(s));
		back.setVisible(s != Step.WELCOME);
		greet(s == Step.WELCOME);
		if (s == Step.NAME) showIdentity();
		placeOrbit(s);
		// Once the step is laid out: otherwise the focus falls on Back, which Enter would press.
		SwingUtilities.invokeLater(() -> {
			if (step == s) firstFocus(s).requestFocusInWindow();
		});
	}

	/** Where typing goes as a step opens: its first box, or its primary button when it has none. */
	JComponent firstFocus(Step s) {
		return switch (s) {
			case PASSPHRASE -> pass1;
			case CONFIRM -> confirmFieldA;
			case IMPORT -> importArea;
			case NAME -> nameField;
			case WELCOME, IDENTITY, RECOVERY -> next;
		};
	}

	/** What the orbit holds on each step: the steps that show the recovery phrase add nothing. */
	static tau.ui.orbit.FirstRunOrbit.Stage stage(Step s) {
		return switch (s) {
			case WELCOME -> tau.ui.orbit.FirstRunOrbit.Stage.FIELD;
			case PASSPHRASE -> tau.ui.orbit.FirstRunOrbit.Stage.RING;
			case IDENTITY, RECOVERY, CONFIRM, IMPORT -> tau.ui.orbit.FirstRunOrbit.Stage.CORE;
			case NAME -> tau.ui.orbit.FirstRunOrbit.Stage.NAME;
		};
	}

	/** Small under the τ on Welcome; full size beside the form on every other step. */
	private void placeOrbit(Step s) {
		boolean welcome = s == Step.WELCOME;
		JPanel to = welcome ? headerOrbit : sideOrbit;
		if (orbit.getParent() != to) {
			if (orbit.getParent() != null) orbit.getParent().remove(orbit);
			orbit.setAlignmentX(CENTER_ALIGNMENT);
			to.add(orbit);
		}
		orbit.setSmall(welcome);
		headerOrbit.setVisible(welcome && roomForOrbit());
		sideOrbit.setVisible(!welcome);
		orbit.setStage(stage(s));
		revalidate();
		repaint();
	}

	/** Whether the window is tall enough for the orbit under the greeting as well as the Welcome card. */
	private boolean roomForOrbit() {
		return getHeight() == 0 || getHeight() >= com.formdev.flatlaf.util.UIScale.scale(ORBIT_ROOM);
	}

	/** The window height, in points, below which Welcome leaves the orbit out so its card fits. */
	static final int ORBIT_ROOM = 700;

	/** The orbit, for tests. */
	tau.ui.orbit.FirstRunOrbit orbit() {
		return orbit;
	}

	private static int phase(Step s) {
		return switch (s) {
			case WELCOME -> 0;
			case PASSPHRASE -> 1;
			case IDENTITY, RECOVERY, CONFIRM, IMPORT -> 2;
			case NAME -> 3;
		};
	}

	private void goNext() {
		String err = validate(step);
		if (err != null) {
			setError(err, true);
			return;
		}
		switch (step) {
			case WELCOME -> show(Step.PASSPHRASE);
			case PASSPHRASE -> show(Step.IDENTITY);
			case IDENTITY -> show(createNew ? Step.RECOVERY : Step.IMPORT);
			case RECOVERY -> show(Step.CONFIRM);
			case CONFIRM, IMPORT -> show(Step.NAME);
			case NAME -> finish();
		}
	}

	private void goBack() {
		switch (step) {
			case PASSPHRASE -> show(Step.WELCOME);
			case IDENTITY -> show(Step.PASSPHRASE);
			case RECOVERY -> show(Step.IDENTITY);
			case CONFIRM -> show(Step.RECOVERY);
			case IMPORT -> show(Step.IDENTITY);
			case NAME -> show(createNew ? Step.CONFIRM : Step.IMPORT);
			default -> { }
		}
	}

	private String validate(Step s) {
		switch (s) {
			case PASSPHRASE -> {
				char[] a = pass1.getPassword();
				char[] b = pass2.getPassword();
				try {
					String problem = NewPassphrase.problem(a, b);
					if (problem != null) return problem;
				} finally {
					java.util.Arrays.fill(a, '\0');
					java.util.Arrays.fill(b, '\0');
				}
			}
			case RECOVERY -> {
				if (mnemonic == null) mnemonic = Mnemonic.generate(Mnemonic.DEFAULT_WORDS);
			}
			case CONFIRM -> {
				String[] w = mnemonic.split(" ");
				if (!confirmFieldA.getText().trim().equalsIgnoreCase(w[confirmA - 1])
					|| !confirmFieldB.getText().trim().equalsIgnoreCase(w[confirmB - 1])) {
					return "Those words don't match; check your phrase.";
				}
			}
			case IMPORT -> {
				if (!canImport(importArea.getText())) return "That's not a valid recovery phrase. It usually has 12 or 24 words.";
			}
			case NAME -> {
				if (Identity.sanitise(nameField.getText()).isEmpty()) return "Please enter a name.";
			}
			default -> { }
		}
		return null;
	}

	private boolean canImport(String phrase) {
		return Mnemonic.isValid(phrase) || (listener.checksPhrase() && Mnemonic.isAnyLength(phrase));
	}

	private void finish() {
		char[] passphrase = pass1.getPassword();
		String seedHex = Mnemonic.toSeedHex(createNew ? mnemonic : importArea.getText());
		String name = nameField.getText().trim();
		next.setEnabled(false);
		greet(true);
		setError("Setting things up…", false);
		listener.onComplete(new Setup(passphrase, seedHex, name));
	}

	/**
	 * The launch that Finish started did not get there: say why, and let the
	 * person try again once they have dealt with it. Event thread.
	 */
	public void showFailure(String message) {
		next.setEnabled(true);
		greet(false);
		setError(message, true);
	}

	// ------------------------------------------------------------------
	// Step helpers
	// ------------------------------------------------------------------

	/** The τ large, greeting (Welcome, Finish), or small on every other card. */
	private void greet(boolean large) {
		greetingLarge = large;
		if (large && greetingFigure != null) {
			greetingFigure.setBeat(tau.ui.character.Presence.Beat.WELCOMING);
			mark.setIcon(greetingFigure.asIcon());
		} else {
			mark.setIcon(large ? TauMark.brand(GREETING) : TauMark.plain(48));
		}
	}

	/** The character greeting on Welcome and Finish, when there is art for it; else the brand τ. */
	private final tau.ui.character.CharacterView greetingFigure = tau.ui.character.CharacterArt.get().present()
		? new tau.ui.character.CharacterView(GREETING, TauMark.brand(GREETING)) : null;
	private boolean greetingLarge;

	/** The τ's size where it greets: within the 160 to 240 the brand sets. */
	static final int GREETING = 176;

	/** Whether the header shows the large τ greeting, for tests. */
	boolean greeting() {
		return greetingLarge;
	}

	/** The new identity's mark and fingerprint, from the phrase chosen or imported. */
	private void showIdentity() {
		String phrase = createNew ? mnemonic : importArea.getText();
		String did = null;
		try {
			if (phrase != null && canImport(phrase)) did = tau.Takeover.venueDIDFor(Mnemonic.toSeedHex(phrase));
		} catch (RuntimeException e) {
			did = null;
		}
		identityMark.setIcon(did == null ? null : IdentityMark.icon(did, 40));
		identityPrint.setText(did == null ? " " : IdentityMark.fingerprint(did));
		identityMark.setVisible(did != null);
		identityPrint.setVisible(did != null);
	}

	/** The fingerprint the name card shows, for tests. */
	String identityShown() {
		return identityPrint.isVisible() ? identityPrint.getText() : null;
	}

	private void fillRecovery() {
		if (mnemonic == null) mnemonic = Mnemonic.generate(Mnemonic.DEFAULT_WORDS);
		recoveryGrid.removeAll();
		String[] w = mnemonic.split(" ");
		for (int i = 0; i < w.length; i++) recoveryGrid.add(OnboardingUI.wordChip(i + 1, w[i]));
		recoveryGrid.revalidate();
		recoveryGrid.repaint();
	}

	private void prepConfirm() {
		Random r = new Random();
		int n = mnemonic.split(" ").length;
		confirmA = 1 + r.nextInt(n);
		do {
			confirmB = 1 + r.nextInt(n);
		} while (confirmB == confirmA);
		if (confirmB < confirmA) {
			int t = confirmA;
			confirmA = confirmB;
			confirmB = t;
		}
		confirmLabelA.setText("Word #" + confirmA);
		confirmLabelB.setText("Word #" + confirmB);
		confirmFieldA.setText("");
		confirmFieldB.setText("");
	}

	private void validateImport() {
		String text = importArea.getText().trim();
		if (text.isEmpty()) {
			importStatus.setText(" ");
			return;
		}
		boolean ok = canImport(text);
		importStatus.setText(ok ? "✓ valid phrase" : "not a valid phrase yet…");
		Styles.classes(importStatus, Styles.SMALL, ok ? Styles.SUCCESS : Styles.MUTED);
	}

	// ------------------------------------------------------------------
	// Small UI utilities
	// ------------------------------------------------------------------

	private void set(String title, String subtitleHtml, String nextText, boolean showNext) {
		titleLabel.setText(title);
		subtitleLabel.setText(Labels.wrap(subtitleHtml, COPY_WIDTH, SwingConstants.CENTER));
		next.setText(nextText);
		next.setVisible(showNext);
	}

	private void setError(String message, boolean isError) {
		error.setText(message);
		Styles.classes(error, Styles.SMALL, isError ? Styles.ERROR : Styles.MUTED);
	}

	/** The app's own copy for a step, centred and wrapped. */
	private static JLabel copy(String html) {
		JLabel l = Labels.html(html, COPY_WIDTH, SwingConstants.CENTER);
		l.setAlignmentX(CENTER_ALIGNMENT);
		return l;
	}

	/** The ground behind the card: the sidebar's gold on Light, the panel's navy on Dark. */
	@Override
	public java.awt.Color getBackground() {
		return Theme.isDark() ? Theme.panel() : Theme.sidebar();
	}

	private static JPanel column() {
		JPanel c = Panels.column();
		c.setAlignmentX(CENTER_ALIGNMENT);
		return c;
	}

	private static void big(JComponent field) {
		Styles.style(field, "font: +3");
		field.setMaximumSize(new Dimension(360, field.getPreferredSize().height + 10));
		field.setAlignmentX(CENTER_ALIGNMENT);
	}

	private static JPanel labelled(JLabel label, JComponent field) {
		JPanel row = column();
		label.setAlignmentX(CENTER_ALIGNMENT);
		label.setLabelFor(field);
		row.add(label);
		row.add(Box.createVerticalStrut(4));
		row.add(field);
		return row;
	}
}
