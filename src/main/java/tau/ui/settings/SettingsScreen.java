package tau.ui.settings;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Insets;
import java.util.EnumMap;
import java.util.Map;

import javax.swing.Box;
import javax.swing.JPanel;
import javax.swing.SwingConstants;

import com.formdev.flatlaf.ui.FlatEmptyBorder;
import com.formdev.flatlaf.util.UIScale;

import tau.ui.components.Borders;
import tau.ui.components.IconTile;
import tau.ui.components.Panels;
import tau.ui.components.PressButton;
import tau.ui.components.RowKeys;
import tau.ui.components.Scrolls;
import tau.ui.components.Theme;
import tau.ui.nav.NavPage;
import tau.ui.nav.NavPoint;
import tau.ui.nav.Navigator;

/**
 * The <b>Settings</b> screen: a vertical section nav on the left, each section
 * with its icon, in three groups — you and the app (Identity, General, Theme),
 * what the assistant runs on and reaches (Model, Connections, Files,
 * Schedule), and keys and access (Secrets, Vault, Access) — selecting the
 * content shown on the right. One consistent place to find
 * application actions and configuration. Identity comes first: who the app
 * is acting as frames everything below it.
 */
@SuppressWarnings("serial")
public final class SettingsScreen extends JPanel implements NavPage {

	public enum Tab {
		// Who you are, what you run on, who you know, and what you pay with.
		PROFILE("Identity", IconTile.Concept.IDENTITY, false),
		MODEL("Models", IconTile.Concept.MODEL, false),
		/** The paid plan: listed only when the plan is on and its page is installed. */
		PLAN("Plan", IconTile.Concept.PLAN, false),
		PEERS("Peers", IconTile.Concept.CONSTELLATION, false),
		TREASURY("Treasury", IconTile.Concept.TREASURY, false),
		// The app.
		GENERAL("General", "sliders-horizontal", IconTile.Family.NEUTRAL, true),
		THEME("Theme", "palette", IconTile.Family.NEUTRAL, false),
		/** Connections, which was Integrations: the constant keeps the old name, and search still finds it by it. */
		INTEGRATIONS("Connections", IconTile.Concept.INTEGRATIONS, false),
		SCHEDULE("Schedule", IconTile.Concept.SCHEDULE, false),
		FEEDBACK("Skill feedback", "message-square-text", IconTile.Family.NEUTRAL, false),
		// On screens of their own in the sidebar layout.
		JOBS("Jobs", IconTile.Concept.JOBS, true),
		// Keys and access.
		SECRETS("Secrets", IconTile.Concept.SECRETS, false), VAULT("Vault", IconTile.Concept.VAULT, false),
		ACCESS("Access", IconTile.Concept.ACCESS, false),
		// For whoever builds on or debugs Tau.
		DEVELOPER("Developer", "wrench", IconTile.Family.NEUTRAL, true);

		final String label;
		/** The {@link Lucide} icon in the section's tile. */
		final String icon;
		/** The colour family the tile is tinted from. */
		final IconTile.Family family;
		/** Whether a gap sets this section apart from the one above, starting a group. */
		final boolean startsGroup;

		Tab(String label, IconTile.Concept concept, boolean startsGroup) {
			this(label, concept.icon, concept.family, startsGroup);
		}

		Tab(String label, String icon, IconTile.Family family, boolean startsGroup) {
			this.label = label;
			this.icon = icon;
			this.family = family;
			this.startsGroup = startsGroup;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	private final tau.ui.components.Deck content = new tau.ui.components.Deck();
	private final Map<Tab, PressButton> nav = new EnumMap<>(Tab.class);
	/** Sections with no page in this build of the screen: never listed (the plan, while it is off). */
	private final java.util.Set<Tab> absent = java.util.EnumSet.of(Tab.PLAN);
	private final GeneralPanel general;
	private final ThemePanel theme;
	private final ModelPanel model;
	private final ProfilePanel profile;
	private final IntegrationsPanel integrations;
	private final SchedulePanel schedule;
	private final tau.ui.jobs.JobsScreen jobs;
	private final SecretsPanel secrets;
	private final VaultPanel vault;
	private final AccessPanel access;

	public SettingsScreen(GeneralPanel general, ThemePanel theme, ModelPanel model, ProfilePanel profile,
			IntegrationsPanel integrations, SchedulePanel schedule, tau.ui.jobs.JobsScreen jobs,
			SecretsPanel secrets, VaultPanel vault, AccessPanel access) {
		super(new BorderLayout());
		this.general = general;
		this.theme = theme;
		this.model = model;
		this.profile = profile;
		this.integrations = integrations;
		this.schedule = schedule;
		this.jobs = jobs;
		this.secrets = secrets;
		this.vault = vault;
		this.access = access;

		content.setOpaque(false);
		content.add(profile, Tab.PROFILE.name());
		content.add(general, Tab.GENERAL.name());
		content.add(theme, Tab.THEME.name());
		content.add(model, Tab.MODEL.name());
		content.add(integrations, Tab.INTEGRATIONS.name());
		content.add(schedule, Tab.SCHEDULE.name());
		content.add(jobs, Tab.JOBS.name());
		content.add(secrets, Tab.SECRETS.name());
		content.add(vault, Tab.VAULT.name());
		content.add(access, Tab.ACCESS.name());

		// One list row per section. The column is as wide as its widest section.
		JPanel column = Panels.column();
		column.setBorder(new FlatEmptyBorder(8, 6, 8, 6));
		// Search: by a section's name or what is on it ("lock", "passphrase", "token"); Enter opens the first match.
		search.putClientProperty(com.formdev.flatlaf.FlatClientProperties.PLACEHOLDER_TEXT, "Search settings");
		search.putClientProperty(com.formdev.flatlaf.FlatClientProperties.TEXT_FIELD_LEADING_ICON,
			tau.ui.components.Lucide.icon("search", 14, tau.ui.components.Theme::muted));
		search.getAccessibleContext().setAccessibleName("Search settings");
		search.setAlignmentX(LEFT_ALIGNMENT);
		search.setMaximumSize(new Dimension(Integer.MAX_VALUE, search.getPreferredSize().height));
		tau.ui.components.Documents.onChange(search, this::filter);
		search.addActionListener(e -> {
			for (Tab t : Tab.values()) if (nav.get(t).isVisible()) { choose(t); return; }
		});
		column.add(search);
		column.add(Box.createVerticalStrut(UIScale.scale(8)));
		JPanel rows = Panels.column();
		RowKeys.install(rows);
		column.add(rows);
		for (Tab t : Tab.values()) {
			// Selected as the Chats list is: the warm surface and the sidebar's 3 px bar.
			PressButton b = new PressButton(t.label);
			b.setIcon(new IconTile(t.icon, t.family, 24).asIcon());
			b.setIconTextGap(10);
			b.setHorizontalAlignment(SwingConstants.LEFT);
			b.setMargin(new Insets(4, 8, 4, 16)); // the tile carries its own padding
			b.listRow();
			b.setAlignmentX(LEFT_ALIGNMENT);
			// As wide as the column; the column hugs the top, so each is as tall as it prefers.
			b.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
			b.onPress(() -> choose(t));
			nav.put(t, b);
			b.setVisible(!absent.contains(t));
			if (t.startsGroup) rows.add(Box.createVerticalStrut(UIScale.scale(14)));
			rows.add(b);
			rows.add(Box.createVerticalStrut(UIScale.scale(2)));
		}
		// Scrolls when the window is too short for every section, so none is ever out of reach.
		// The view keeps its own width (the widest section), so no label is cut short.
		javax.swing.JScrollPane navHolder = new javax.swing.JScrollPane(Scrolls.hugTop(column),
			javax.swing.ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
			javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
		navHolder.setOpaque(false);
		navHolder.getViewport().setOpaque(false);
		navHolder.getVerticalScrollBar().setUnitIncrement(UIScale.scale(16));
		navHolder.setBorder(Borders.hairlineRight());

		add(navHolder, BorderLayout.WEST);
		add(content, BorderLayout.CENTER);
		select(Tab.values()[0]);
	}

	private Tab selected = Tab.values()[0];
	private final javax.swing.JTextField search = new javax.swing.JTextField();

	/** What each section is about, beyond its name, for search. */
	static String keywords(Tab t) {
		return switch (t) {
			case PROFILE -> "identity name operator switch user acting as id did seed recovery key";
			case MODEL -> "models model provider api key included plan";
			case PLAN -> "plan paid included usage limit billing subscription";
			case PEERS -> "peers people homes follow relay discovery network map";
			case TREASURY -> "treasury budgets convex coins balance payments money njord limits";
			case GENERAL -> "general lock quit startup sign in tray voice read aloud data store compact dashboard logs about";
			case THEME -> "theme dark light system accent colour density layout sidebar bottom bar motion animation reduce";
			case INTEGRATIONS -> "connections integrations platforms tokens discord moltbook claude code web reading trusted sites "
				+ platformNames();
			case SCHEDULE -> "schedule timer remind repeat later";
			case FEEDBACK -> "skill feedback backlog misses problems improvement loop diagnostics";
			case JOBS -> "jobs tasks running record";
			case SECRETS -> "secrets keys passwords";
			case VAULT -> "vault change new passphrase password remember stored";
			case ACCESS -> "access tokens token mcp login permissions connect";
			case DEVELOPER -> "developer logs log diagnostics venue status adapters version config raw context dashboard debug";
		};
	}

	/** Every platform's name on Connections, lower-cased, so searching for one finds the page. */
	private static String platformNames() {
		StringBuilder b = new StringBuilder();
		for (tau.connections.Platform p : tau.connections.Catalogue.get().platforms()) {
			b.append(p.name().toLowerCase(java.util.Locale.ROOT)).append(' ');
		}
		return b.toString();
	}

	/** Shows the sections whose name or keywords match the search; all of them when it is empty. */
	void filter() {
		String q = search.getText().strip().toLowerCase(java.util.Locale.ROOT);
		for (Tab t : Tab.values()) nav.get(t).setVisible(!absent.contains(t) && matches(t, q));
		revalidate();
		repaint();
	}

	/** Whether section {@code t} answers the search {@code query} (by its name or what is on it). */
	static boolean matches(Tab t, String query) {
		String q = query.strip().toLowerCase(java.util.Locale.ROOT);
		return q.isEmpty() || t.label.toLowerCase(java.util.Locale.ROOT).contains(q) || keywords(t).contains(q);
	}

	/** The sections shown just now, for tests. */
	java.util.List<Tab> visibleSections() {
		return java.util.Arrays.stream(Tab.values()).filter(t -> nav.get(t).isVisible()).toList();
	}

	/** Types into the search, for tests. */
	void search(String text) {
		search.setText(text);
	}
	/** Pages that live on a screen of their own (the sidebar layout): their entry here opens it instead. */
	private final Map<Tab, Runnable> elsewhere = new EnumMap<>(Tab.class);

	/** Puts a page that is built outside the constructor (Peers, Treasury) into its section. */
	public void install(Tab tab, java.awt.Component page) {
		content.add(page, tab.name());
		if (absent.remove(tab)) filter();
		content.revalidate();
	}

	/** Whether {@code tab}'s page lives on a screen of its own just now. */
	public boolean isElsewhere(Tab tab) {
		return elsewhere.containsKey(tab);
	}

	/** {@code tab}'s page lives elsewhere: its entry opens it there. Null brings it back here. */
	public void livesElsewhere(Tab tab, Runnable open) {
		if (open == null) elsewhere.remove(tab);
		else elsewhere.put(tab, open);
		// Its panel has gone to that screen: the section on view is the first, not its empty place.
		if (open != null && tab == selected) select(Tab.values()[0]);
	}

	/** Puts a page's panel back in this screen, after it was shown on a screen of its own. */
	public void restore(Tab tab, java.awt.Component panel) {
		content.add(panel, tab.name());
		content.revalidate();
	}

	/** The section on view. */
	public Tab selected() {
		return selected;
	}

	/** The owner chooses section {@code t}: the one on view is asked first, as before any other move. */
	void choose(Tab t) {
		boolean here = !absent.contains(t) && !elsewhere.containsKey(t); // one that lives elsewhere is a move of its own
		if (here && t != selected && !mayLeave(step(selected))) return;
		select(t);
	}

	/** Select a section (also shows its content). */
	public void select(Tab t) {
		if (absent.contains(t)) return;
		Runnable open = elsewhere.get(t);
		if (open != null) {
			open.run();
			return;
		}
		selected = t;
		for (Map.Entry<Tab, PressButton> e : nav.entrySet()) {
			e.getValue().setSelected(e.getKey() == t);
		}
		content.show(t.name());
		Navigator.moved(this);
	}

	/**
	 * Whether {@code tab} belongs to a place of its own, Jobs or the Vault, in
	 * either layout: it has that place's address, not one in Settings.
	 */
	public static boolean hasOwnPlace(Tab tab) {
		return tab == Tab.JOBS || tab == Tab.SECRETS || tab == Tab.VAULT || tab == Tab.ACCESS;
	}

	/** {@code tab}'s address within Settings. */
	public static String step(Tab tab) {
		return NavPoint.slug(tab.label);
	}

	private Tab section(String step) {
		for (Tab t : Tab.values()) if (!hasOwnPlace(t) && step(t).equals(step)) return t;
		return null;
	}

	@Override
	public String at() {
		return step(selected);
	}

	@Override
	public String front() {
		return step(Tab.values()[0]);
	}

	@Override
	public boolean mayLeave(String step) {
		return switch (section(step)) {
			case PROFILE -> profile.mayLeave();
			case MODEL -> model.mayLeave();
			case null, default -> true;
		};
	}

	@Override
	public void open(String step) {
		Tab t = (step == null) ? Tab.values()[0] : section(step);
		if (t != null) select(t);
	}

	@Override
	public String name(String step) {
		Tab t = section(step);
		return (t == null) ? step : t.label;
	}

	@Override
	public java.util.List<String> steps() {
		return java.util.Arrays.stream(Tab.values()).filter(t -> !hasOwnPlace(t) && !absent.contains(t))
			.map(SettingsScreen::step).toList();
	}

	@Override
	public String about(String step) {
		Tab t = section(step);
		return (t == null) ? null : keywords(t).strip();
	}

	@Override
	public java.util.List<String> facts(String step) {
		return step(Tab.MODEL).equals(step) ? model.facts() : java.util.List.of();
	}

	@Override
	public NavPage inside(String step) {
		return step(Tab.INTEGRATIONS).equals(step) ? integrations : null;
	}

	public ModelPanel model() {
		return model;
	}

	public GeneralPanel general() {
		return general;
	}

	public ThemePanel theme() {
		return theme;
	}

	public ProfilePanel profile() {
		return profile;
	}

	public IntegrationsPanel integrations() {
		return integrations;
	}

	public SchedulePanel schedule() {
		return schedule;
	}

	public tau.ui.jobs.JobsScreen jobs() {
		return jobs;
	}

	public SecretsPanel secrets() {
		return secrets;
	}

	public VaultPanel vault() {
		return vault;
	}

	public AccessPanel access() {
		return access;
	}
}
