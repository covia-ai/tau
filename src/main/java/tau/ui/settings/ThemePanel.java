package tau.ui.settings;

import static tau.Tau.APP_NAME;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.DefaultListModel;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JColorChooser;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.UIManager;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.ui.FlatUIUtils;
import com.formdev.flatlaf.util.UIScale;

import tau.ui.LAF;
import tau.ui.components.Buttons;
import tau.ui.components.Card;
import tau.ui.components.Disclosure;
import tau.ui.components.Documents;
import tau.ui.components.FlowRow;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.PressButton;
import tau.ui.components.Scrolls;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import net.miginfocom.swing.MigLayout;

/**
 * The <b>Theme</b> settings page. A <b>Light / Dark</b> switch comes first,
 * with <b>Higher contrast</b> beside it for whichever theme is chosen; then
 * Tau's own two themes, each with a picture ({@link ThemeTile}). The mode's
 * other themes fold under <b>More themes</b>, with a search: FlatLaf's own, the
 * IntelliJ theme pack, and any {@code .theme.json} the owner drops into the
 * data home's {@code themes} folder. Each mode keeps its own chosen theme
 * and the switch flips between them. On FlatLaf's own themes there is also an
 * accent colour: a row of swatches or any colour from the chooser. Every
 * choice applies to the running app at once (the host cross-fades every
 * window) and is remembered on this computer, so there is nothing to save.
 *
 * <p>Dumb: it reports the choice through the {@link Host}; the app persists
 * it and switches the look.
 */
@SuppressWarnings("serial")
public final class ThemePanel extends SettingsPage {

	/** What a choice does; the app persists it and applies it live. */
	public interface Host {
		/** {@link LAF#LIGHT} or {@link LAF#DARK}. */
		void setMode(String mode);

		/** A {@link LAF.Choice#id() theme id}; it becomes its mode's theme. */
		void setTheme(String id);

		/** The accent as {@code #RRGGBB}, or null for the default. */
		void setAccent(String accent);

		/** Whether higher contrast is wanted. */
		void setHigherContrast(boolean on);

		/** Open the folder the owner's own {@code .theme.json} files go in. */
		void openThemesFolder();

		/** Choose a character pack (its folder or zip) and copy it into the data folder. */
		default void addCharacterPack() {
		}

		/** The sidebar ({@code true}) or the classic bottom bar. */
		default void setShell(boolean rail) {
		}

		/** Compact rows in tables and lists ({@code true}) or comfortable ones. */
		default void setDensity(boolean compact) {
		}

		/** How much the character moves: a level, or null to match the system. */
		default void setMotion(tau.ui.character.Motion motion) {
		}
	}

	/** A Motion choice on offer: a level, or null for the system's own setting. */
	private record MotionChoice(String label, tau.ui.character.Motion level) {
		@Override
		public String toString() {
			return label;
		}
	}

	private static final MotionChoice[] MOTIONS = {
		new MotionChoice("Match the system", null),
		new MotionChoice("Full", tau.ui.character.Motion.FULL),
		new MotionChoice("Reduced", tau.ui.character.Motion.REDUCED),
		new MotionChoice("Off", tau.ui.character.Motion.OFF) };

	/** A named accent on offer. */
	private record Accent(String label, String hex) {
	}

	private static final List<Accent> ACCENTS = List.of(
		new Accent(APP_NAME, LAF.TAU_ACCENT),
		new Accent("Sky", "#3B82F6"),
		new Accent("Teal", "#14B8A6"),
		new Accent("Leaf", "#3FB950"),
		new Accent("Amber", "#F59E0B"),
		new Accent("Rose", "#EC4899"));

	private static final int SWATCH = 22;

	private final Host host;
	private final JRadioButton dark = new JRadioButton("Dark");
	private final JRadioButton light = new JRadioButton("Light");
	private final JRadioButton system = new JRadioButton("Match the system");
	private final JCheckBox higherContrast = new JCheckBox("Higher contrast");
	private final DefaultListModel<LAF.Choice> themes = new DefaultListModel<>();
	private final JList<LAF.Choice> list = new JList<>(themes);
	private final JTextField find = new JTextField();
	private final JLabel noneFound = Labels.small("No theme has that name.");
	private final List<ThemeTile> tiles = new ArrayList<>();
	private final JLabel moreLabel = Labels.text(" ");
	private final Disclosure more;
	private JScrollPane scroll;
	/** The theme in use, as last shown. */
	private String themeId;
	/** Swatches by their colour, upper-case {@code #RRGGBB}. */
	private final Map<String, Swatch> swatches = new LinkedHashMap<>();
	private final JButton custom = Buttons.secondary("Custom…");
	private final SelectableText accentNote = SelectableText.description(
		"This theme sets its own colours, so the accent colour has no effect.").small().unfocusable();
	private final JRadioButton sidebarLayout = new JRadioButton("Sidebar");
	private final JRadioButton bottomLayout = new JRadioButton("Bottom bar");
	private final JRadioButton comfortable = new JRadioButton("Comfortable");
	private final JRadioButton compact = new JRadioButton("Compact");
	final javax.swing.JComboBox<MotionChoice> motion = new javax.swing.JComboBox<>(MOTIONS);
	private String mode = LAF.DARK;
	/** Whether the mode follows the system, so choosing the mode it shows still leaves it. */
	private boolean followingSystem;
	private String currentAccent = LAF.TAU_ACCENT;
	private boolean syncing;

	public ThemePanel(Host host) {
		super(null);
		this.host = host;

		// The switch. Each mode keeps its own theme from those below.
		group(dark, light, system);
		onChosen(dark, () -> chooseMode(LAF.DARK));
		onChosen(light, () -> chooseMode(LAF.LIGHT));
		system.setToolTipText("Dark or Light, as your computer is set; checked when Tau starts and when you choose it");
		onChosen(system, () -> host.setMode(LAF.SYSTEM));
		// Applies to whichever theme is chosen, so it sits beside the switch rather than with a theme.
		higherContrast.setOpaque(false);
		higherContrast.setToolTipText("All text at 7:1 (WCAG AAA), with placeholders and field borders made readable, whatever the theme");
		higherContrast.addActionListener(e -> {
			if (!syncing) host.setHigherContrast(higherContrast.isSelected());
		});
		JPanel switcher = new FlowRow(18);
		switcher.add(dark);
		switcher.add(light);
		switcher.add(system);
		JPanel top = new JPanel(new MigLayout("insets 0, fillx", "[grow,fill]16[]", "[top]"));
		top.setOpaque(false);
		top.add(switcher, "wmin 0");
		top.add(higherContrast);
		addSpan(top, "wmax " + CARD_WIDTH);

		heading(APP_NAME + "'s own");
		JPanel own = new FlowRow(12);
		for (LAF.Choice c : LAF.themes()) {
			if (!LAF.GROUP_TAU.equals(c.group())) continue;
			ThemeTile tile = new ThemeTile(c, () -> Color.decode(currentAccent), () -> chooseOwn(c));
			tiles.add(tile);
			own.add(tile);
		}
		addSpan(own);
		more = new Disclosure(moreLabel, moreThemes());
		more.compact();
		addSpan(more, "wmax " + CARD_WIDTH);

		heading("Accent colour");
		JPanel row = new FlowRow(4);
		for (Accent a : ACCENTS) {
			Swatch s = new Swatch(a.label(), a.hex());
			swatches.put(key(a.hex()), s);
			row.add(s);
		}
		custom.setToolTipText("Choose any colour");
		custom.addActionListener(e -> chooseCustom());
		row.add(custom);
		addSpan(row);
		accentNote.setVisible(false); // until refresh says the theme takes no accent
		addSpan(accentNote, "hidemode 3");

		// How the window is laid out: the sidebar, or the bottom bar as before;
		// and how tightly tables and lists are set.
		group(sidebarLayout, bottomLayout);
		group(comfortable, compact);
		onChosen(sidebarLayout, () -> host.setShell(true));
		onChosen(bottomLayout, () -> host.setShell(false));
		onChosen(comfortable, () -> host.setDensity(false));
		onChosen(compact, () -> host.setDensity(true));
		motion.getAccessibleContext().setAccessibleName("Motion");
		motion.addActionListener(e -> {
			if (syncing) return;
			MotionChoice c = (MotionChoice) motion.getSelectedItem();
			host.setMotion(c == null ? null : c.level());
		});
		group("Window");
		addFieldTop("Layout", choices(new Choice(sidebarLayout, "Screens in a sidebar on the left"),
			new Choice(bottomLayout, "Screens in a bar along the bottom, as before")));
		addFieldTop("Density", choices(new Choice(comfortable, null),
			new Choice(compact, "Tighter rows in tables and lists; text stays the same size")));
		addField("Motion", "How much " + APP_NAME + "'s character moves. Reduced keeps only crossfades; Off shows still "
			+ "poses. Match the system follows your computer's reduce-motion setting.", motion);

		group("Add your own");
		JPanel adding = new FlowRow(8);
		JButton open = Buttons.withIcon(Buttons.action("Open themes folder"), "folder", host::openThemesFolder);
		open.setToolTipText("Drop a FlatLaf or IntelliJ .theme.json here and restart; it appears under its mode");
		adding.add(open);
		JButton pack = Buttons.withIcon(Buttons.action("Add character pack…"), "plus", host::addCharacterPack);
		pack.setToolTipText("Choose a character pack, its folder, or its zip; " + APP_NAME + " keeps a copy in its data folder");
		adding.add(pack);
		addSpan(adding);
		addSpan(SelectableText.description("Drop a FlatLaf or IntelliJ .theme.json in the themes folder and restart; it appears "
			+ "under More themes, in its mode. A character pack is its folder or its zip; " + APP_NAME + " keeps a copy in its data folder.")
			.small().unfocusable());
	}

	/** The rest of the mode's themes: a field to find one by its name or who made it, and the list. */
	private JComponent moreThemes() {
		find.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Find a theme");
		find.putClientProperty(FlatClientProperties.TEXT_FIELD_LEADING_ICON, Lucide.icon("search", 14, Theme::muted));
		find.getAccessibleContext().setAccessibleName("Find a theme");
		Documents.onChange(find, this::showThemes);
		// Down goes on into the list, as in the app's other searches.
		find.getInputMap().put(KeyStroke.getKeyStroke("DOWN"), "list");
		find.getActionMap().put("list", new AbstractAction() {
			@Override
			public void actionPerformed(ActionEvent e) {
				if (!themes.isEmpty()) list.requestFocusInWindow();
			}
		});

		list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		list.getAccessibleContext().setAccessibleName("More themes");
		list.setCellRenderer(new Row());
		list.setVisibleRowCount(8);
		list.addListSelectionListener(e -> {
			if (syncing || e.getValueIsAdjusting()) return;
			LAF.Choice chosen = list.getSelectedValue();
			if (chosen != null && !chosen.id().equals(themeId)) host.setTheme(chosen.id());
		});

		Card card = new Card();
		card.setLayout(new MigLayout("insets 12 16 12 16, fillx, wrap 1, gapy 8, hidemode 3", "[grow,fill]", ""));
		card.add(find, "wmin 0, wmax 360");
		scroll = Scrolls.passesOn(new JScrollPane(list));
		card.add(scroll, "wmin 0");
		noneFound.setVisible(false);
		card.add(noneFound, "wmin 0");
		card.add(SelectableText.description("Your own themes are listed here too, marked " + LAF.GROUP_OWN + ".").small().unfocusable(),
			"wmin 0");
		return card;
	}

	/** Lists the mode's themes that answer the search; choosing none of them. */
	private void showThemes() {
		boolean was = syncing;
		syncing = true;
		try {
			List<LAF.Choice> rest = LAF.themes(mode).stream().filter(c -> !LAF.GROUP_TAU.equals(c.group())).toList();
			String q = find.getText().strip().toLowerCase(Locale.ROOT);
			List<LAF.Choice> found = rest.stream().filter(c -> c.name().toLowerCase(Locale.ROOT).contains(q)
				|| c.group().toLowerCase(Locale.ROOT).contains(q)).toList();
			// Left alone when it lists the same themes, so choosing one doesn't move the list under the pointer.
			if (!found.equals(Collections.list(themes.elements()))) {
				themes.clear();
				themes.addAll(found);
			}
			int at = -1;
			for (int i = 0; i < found.size(); i++) if (found.get(i).id().equals(themeId)) at = i;
			if (at < 0) list.clearSelection();
			else if (at != list.getSelectedIndex()) {
				list.setSelectedIndex(at);
				list.ensureIndexIsVisible(at);
			}
			scroll.setVisible(!found.isEmpty());
			noneFound.setVisible(found.isEmpty());
			LAF.Choice used = LAF.choice(themeId);
			moreLabel.setText("More themes · " + rest.size() + " for " + (LAF.isLight(mode) ? "Light" : "Dark")
				+ (used != null && !LAF.GROUP_TAU.equals(used.group()) ? " · " + used.name() + " in use" : ""));
			revalidate();
			repaint();
		} finally {
			syncing = was;
		}
	}

	/** One of {@code choices} at a time. */
	private static void group(JRadioButton... choices) {
		ButtonGroup g = new ButtonGroup();
		for (JRadioButton b : choices) {
			b.setOpaque(false);
			g.add(b);
		}
	}

	/**
	 * Runs {@code then} when the owner chooses {@code b}: by a click, or by the
	 * arrow keys, which choose the next one of a group without running its action.
	 */
	private void onChosen(JRadioButton b, Runnable then) {
		b.addItemListener(e -> {
			if (!syncing && b.isSelected()) then.run();
		});
	}

	private static JPanel choices(Choice... choices) {
		JPanel column = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 6", "[grow,fill]", ""));
		column.setOpaque(false);
		for (Choice c : choices) column.add(c, "wmin 0");
		return column;
	}

	/** Shows that the mode follows the system (its radio chosen), or not; fires no host call. */
	public void refreshSystem(boolean matching) {
		followingSystem = matching;
		syncing = true;
		try {
			modeButton().setSelected(true);
		} finally {
			syncing = false;
		}
	}

	/** Reflect the Motion choice: a level, or null when it matches the system; fires no host call. */
	public void refreshMotion(tau.ui.character.Motion level) {
		syncing = true;
		try {
			for (MotionChoice c : MOTIONS) if (c.level() == level) motion.setSelectedItem(c);
		} finally {
			syncing = false;
		}
	}

	/** The switch's button for the mode in force: Match the system while following it, else Dark or Light. */
	private JRadioButton modeButton() {
		return followingSystem ? system : LAF.isLight(mode) ? light : dark;
	}

	/** Reflect the layout and density in use; fires no host call. */
	public void refreshLayout(boolean rail, boolean compactRows) {
		syncing = true;
		try {
			(rail ? sidebarLayout : bottomLayout).setSelected(true);
			(compactRows ? compact : comfortable).setSelected(true);
		} finally {
			syncing = false;
		}
	}

	/** Reflect the app's current mode, theme, accent and contrast; fires no host call. */
	public void refresh(String mode, String themeId, String accent, boolean higher) {
		syncing = true;
		try {
			this.mode = LAF.isLight(mode) ? LAF.LIGHT : LAF.DARK;
			modeButton().setSelected(true);
			higherContrast.setSelected(higher);

			LAF.Choice chosen = LAF.choice(themeId);
			// One of the rest is in use: shown, until the owner folds the list again.
			if (chosen != null && !chosen.id().equals(this.themeId) && !LAF.GROUP_TAU.equals(chosen.group())) more.setExpanded(true);
			this.themeId = themeId;
			for (ThemeTile t : tiles) t.setInUse(t.theme.id().equals(themeId));
			showThemes();

			// Only FlatLaf's own themes take an accent; the others bring their own.
			boolean core = chosen != null && chosen.core();
			String valid = LAF.validAccent(accent);
			currentAccent = (valid != null) ? valid : LAF.TAU_ACCENT;
			Swatch match = swatches.get(key(currentAccent));
			for (Swatch s : swatches.values()) {
				s.setEnabled(core);
				s.setSelected(core && s == match);
			}
			custom.setEnabled(core);
			// A colour from the chooser shows on the Custom button instead.
			custom.setIcon(core && match == null ? new Dot(Color.decode(currentAccent), () -> true, () -> true) : null);
			// Says why the swatches are disabled; nothing to say when they work.
			accentNote.setVisible(!core);
			repaint(); // the tiles' pictures show the accent
		} finally {
			syncing = false;
		}
	}

	private void chooseMode(String chosen) {
		if (syncing || (chosen.equals(mode) && !followingSystem)) return;
		host.setMode(chosen);
	}

	/**
	 * Chooses one of Tau's own. The two are side by side, so this can also
	 * change the mode, which then no longer follows the system, as when the
	 * owner chooses that mode itself.
	 */
	private void chooseOwn(LAF.Choice theme) {
		if (theme.id().equals(themeId)) return;
		host.setTheme(theme.id());
		if (followingSystem && theme.dark() == LAF.isLight(mode)) host.setMode(theme.dark() ? LAF.DARK : LAF.LIGHT);
	}

	private void chooseAccent(String hex) {
		if (syncing) return;
		refresh(mode, themeId, hex, higherContrast.isSelected());
		host.setAccent(LAF.TAU_ACCENT.equalsIgnoreCase(hex) ? null : hex);
	}

	private void chooseCustom() {
		Color picked = JColorChooser.showDialog(this, "Accent colour", Color.decode(currentAccent));
		if (picked != null) chooseAccent(hex(picked));
	}

	private static String key(String hex) {
		return hex.trim().toUpperCase(java.util.Locale.ROOT);
	}

	static String hex(Color c) {
		return String.format("#%02X%02X%02X", c.getRed(), c.getGreen(), c.getBlue());
	}

	/** One theme: its name, with its family in small muted type. */
	private static final class Row extends JPanel implements ListCellRenderer<LAF.Choice> {
		private final JLabel name = Labels.text("");
		private final JLabel tag = Labels.small("");

		Row() {
			super(new BorderLayout(12, 0));
			setBorder(BorderFactory.createEmptyBorder(5, 10, 5, 10));
			add(name, BorderLayout.CENTER);
			add(tag, BorderLayout.EAST);
		}

		@Override
		public Component getListCellRendererComponent(JList<? extends LAF.Choice> list, LAF.Choice value,
				int index, boolean selected, boolean focus) {
			name.setText(value.name());
			tag.setText(value.group());
			setOpaque(selected);
			setBackground(UIManager.getColor("List.selectionBackground"));
			Color selectedText = UIManager.getColor("List.selectionForeground");
			name.setForeground(selected ? selectedText : list.getForeground());
			Styles.classes(tag, selected ? new String[] { Styles.SMALL } : new String[] { Styles.SMALL, Styles.MUTED });
			tag.setForeground(selected ? selectedText : null);
			return this;
		}
	}

	/** One accent on offer: a {@link PressButton} whose icon is a dot of the colour; the chosen one is selected. */
	private final class Swatch extends PressButton {
		Swatch(String label, String hex) {
			super("");
			setToolTipText(label);
			setMargin(new Insets(4, 4, 4, 4));
			setIcon(new Dot(Color.decode(hex), this::isSelected, this::isEnabled));
			onPress(() -> chooseAccent(hex));
		}
	}

	/** A filled disc of a colour — faded when unavailable — with a white centre when it is the chosen one. */
	private static final class Dot implements Icon {
		private final Color colour;
		private final BooleanSupplier chosen;
		private final BooleanSupplier enabled;

		Dot(Color colour, BooleanSupplier chosen, BooleanSupplier enabled) {
			this.colour = colour;
			this.chosen = chosen;
			this.enabled = enabled;
		}

		@Override
		public int getIconWidth() {
			return UIScale.scale(SWATCH);
		}

		@Override
		public int getIconHeight() {
			return UIScale.scale(SWATCH);
		}

		@Override
		public void paintIcon(Component c, Graphics g, int x, int y) {
			Graphics2D g2 = (Graphics2D) g.create();
			try {
				FlatUIUtils.setRenderingHints(g2);
				int d = getIconWidth();
				g2.setColor(enabled.getAsBoolean() ? colour : Theme.fade(colour, 0.3f));
				g2.fillOval(x, y, d, d);
				if (chosen.getAsBoolean()) {
					int inner = d / 3;
					g2.setColor(Color.WHITE);
					g2.fillOval(x + (d - inner) / 2, y + (d - inner) / 2, inner, inner);
				}
			} finally {
				g2.dispose();
			}
		}
	}
}
