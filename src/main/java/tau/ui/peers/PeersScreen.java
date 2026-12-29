package tau.ui.peers;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.HierarchyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JTextField;
import com.formdev.flatlaf.util.UIScale;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import covia.venue.AgentAddress;
import tau.AgentInfo;
import tau.peers.PeerLayer;
import tau.peers.MapLayout;
import tau.peers.MapSettings;
import tau.peers.MapSettingsStore;
import tau.peers.Node;
import tau.peers.P2PSource;
import tau.peers.PeerAttempts;
import tau.peers.PeerConnection;
import tau.peers.PeerDirectory;
import tau.peers.PeerGraph;
import tau.peers.PeerSource;
import tau.peers.PeerVisibility;
import tau.ui.components.Borders;
import tau.ui.components.Buttons;
import tau.ui.components.Clipboard;
import tau.ui.components.Dialogs;
import tau.ui.components.Documents;
import tau.ui.components.IdentityMark;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.ScreenBar;
import tau.ui.components.Scrolls;
import tau.ui.components.SelectableText;
import tau.ui.components.PressButton;
import tau.ui.components.RowKeys;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import net.miginfocom.swing.MigLayout;

/**
 * The <b>Peers</b> screen: the nodes a {@link PeerSource} reports, drawn as a
 * solar map ({@link SolarMap}) by this person's {@link MapSettings}, with a
 * card beside it for the one chosen. Peer data and settings stay apart: the
 * map never writes to the source, and the settings, saved shortly after each
 * change, hold nothing but how the map is drawn.
 */
@SuppressWarnings("serial")
public final class PeersScreen extends JPanel {

	private static final Logger log = LoggerFactory.getLogger(PeersScreen.class);
	/** How long after the last change the settings are saved. */
	private static final int SAVE_AFTER_MS = 700;

	private final PeerSource source;
	private final P2PSource network;
	private P2PSource.Snapshot discovery;
	private final PeerAttempts attempts = new PeerAttempts();
	/** The peer whose card is showing, and the connection the card offers it. */
	private Node carded;
	private PeerConnection offered;
	private final JCheckBox discover = new JCheckBox("Discover");
	private final JTextField search = new JTextField(20);
	private record Filter(P2PSource.Scope scope, String label) {
		@Override public String toString() { return label; }
	}

	private static final Filter ALL = new Filter(P2PSource.Scope.ALL, "All visible peers");
	private static final Filter REMOVED = new Filter(P2PSource.Scope.REMOVED, "Removed from map");
	private static final Filter LISTING = new Filter(P2PSource.Scope.LISTING, "Listing this relay ID");
	private final JComboBox<Filter> routes = new JComboBox<>(new Filter[] {
		ALL, new Filter(P2PSource.Scope.SAVED, "Saved peers"), new Filter(P2PSource.Scope.FORWARDERS, "Offering forwarding"),
		new Filter(P2PSource.Scope.VIA_RELAY, "Advertising a relay"), REMOVED
	});
	private final JLabel count = Labels.small(" ");
	private boolean frameResults;
	private final ScreenBar filters = new ScreenBar();
	private final Timer searchLater = new Timer(160, e -> filterPeers());
	private volatile PeerDirectory directory;
	private PeerDirectory.Snapshot choices = PeerDirectory.Snapshot.EMPTY;
	private AutoCloseable subscription;
	private final Supplier<PeerGraph> local;
	private final Supplier<MapSettingsStore> stores;
	private final SolarMap map;
	private final JPanel side = new JPanel(new BorderLayout());
	/** The body whose card {@link #side} shows, or null for the overview. */
	private String shown;
	private final JButton pause = Buttons.icon(null, null);
	private final JLabel view = Labels.small(" ");
	private final JButton reset = Buttons.icon(Lucide.icon("rotate-ccw", 16, Theme::muted),
		"Put every planet, moon, home, and orbit back as it started");
	private final JButton follow = Buttons.icon(null, null);
	/** The header's buttons and the words they show on a wide window. */
	private final java.util.Map<JButton, String> labelled = new java.util.LinkedHashMap<>();
	/** Called when the owner changes a layer's visibility. */
	private java.util.function.Consumer<PeerLayer> onLayer = layer -> {
	};
	/** At or above this width the header's buttons carry words as well as icons. */
	static final int LABELLED_FROM = 1100;
	private final Actions actions;
	private final Actions host;
	private String principal;
	private PeerVisibility visibility = PeerVisibility.DEFAULT;
	private final Timer saveLater;
	private final ExecutorService saver = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "tau-peers-settings");
		t.setDaemon(true);
		return t;
	});
	private MapSettingsStore store;
	private MapSettings unsaved;

	/**
	 * What the map's menu can do in the rest of the app: chat, and switch
	 * between acting as the named user and as the venue operator.
	 */
	public interface Actions {
		/** Nothing beyond the map itself: for previews and tests. */
		Actions NONE = new Actions() {
			@Override
			public boolean actingAsOperator() {
				return false;
			}

			@Override
			public void actAs(boolean operator) {
			}

			@Override
			public void chat(boolean operator, String agentId) {
			}
		};

		default PeerDirectory peerDirectory() { return null; }

		default PeerVisibility peerVisibility(String principal) {
			return PeerVisibility.DEFAULT;
		}

		default void savePeerVisibility(String principal, PeerVisibility visibility) {}

		boolean actingAsOperator();

		void actAs(boolean operator);

		/** Opens the chat with {@code agentId}, or the principal's standard agent when null, as that principal. */
		void chat(boolean operator, String agentId);
	}

	public PeersScreen(PeerSource source, Supplier<MapSettingsStore> stores) {
		this(source, null, () -> PeerGraph.EMPTY, stores, Actions.NONE);
	}

	public PeersScreen(PeerSource source, Supplier<PeerGraph> local, Supplier<MapSettingsStore> stores, Actions actions) {
		this(source, null, local, stores, actions);
	}

	/**
	 * @param source  where the peer data comes from
	 * @param network optional P2P nodes, always subordinate to the embedded venue
	 * @param local   only the embedded venue's part of that data, for local actions
	 * @param stores  the acting person's settings store, asked again each time the tab opens
	 * @param actions what the map's menu can do in the rest of the app
	 */
	public PeersScreen(PeerSource source, P2PSource network, Supplier<PeerGraph> local,
			Supplier<MapSettingsStore> stores, Actions actions) {
		super(new BorderLayout());
		this.network = network;
		this.host = actions;
		this.source = network == null ? source : PeerSource.combined(network, source);
		this.local = local;
		this.stores = stores;
		map = new SolarMap(this::show, this::syncView, this::settingsChanged);
		// Switching who you act as from the menu moves the yellow at once.
		this.actions = new Actions() {
			@Override
			public boolean actingAsOperator() {
				return actions.actingAsOperator();
			}

			@Override
			public void actAs(boolean operator) {
				actions.actAs(operator);
				source.refresh();
				loadChoices();
				filterPeers();
				update(map.settings(), true);
				syncActing();
			}

			@Override
			public void chat(boolean operator, String agentId) {
				actions.chat(operator, agentId);
				syncActing();
			}
		};
		map.setOnMenu((key, at) -> menu().build(key).show(map, at.x, at.y));
		saveLater = new Timer(SAVE_AFTER_MS, e -> save());
		saveLater.setRepeats(false);

		ScreenBar header = new ScreenBar();
		if (network != null) {
			discover.setOpaque(false);
			discover.setToolTipText("Browse peers known to this Home without connecting to them");
			header.detail(discover);
			discover.addActionListener(e -> {
				filters.setVisible(discover.isSelected());
				frameResults = true;
				map.select(null);
				filterPeers();
				if (discover.isSelected()) search.requestFocusInWindow();
			});
			search.putClientProperty(com.formdev.flatlaf.FlatClientProperties.TEXT_FIELD_SHOW_CLEAR_BUTTON, true);
			search.getAccessibleContext().setAccessibleName("Search peers");
			searchLater.setRepeats(false);
			Documents.onChange(search, searchLater::restart);
			routes.getAccessibleContext().setAccessibleName("Filter peers");
			routes.setToolTipText("Filter the map without changing your connections");
			routes.addActionListener(e -> filterPeers());
			filters.detail(search).detail(routes).detail(count);
		}
		for (PeerLayer layer : source.layers()) {
			javax.swing.JCheckBox show = new javax.swing.JCheckBox(layer.group().label(), layer.shown());
			show.setOpaque(false);
			show.setToolTipText("Change what's visible on the map without changing any connections");
			show.addActionListener(e -> {
				layer.setShown(show.isSelected());
				onLayer.accept(layer);
			});
			header.detail(show);
		}
		pause.addActionListener(e -> {
			map.togglePaused();
			syncPause();
		});
		reset.addActionListener(e -> map.resetLayout());
		follow.addActionListener(e -> {
			String you = map.acting();
			map.track(you != null && !you.equals(map.tracking()) ? you : null);
		});
		// Where the view is, then moving about the map, then the map itself.
		header.action(view);
		header.group(label(button("zoom-out", "Zoom out (or scroll)", () -> map.zoomStep(false)), "Zoom out"));
		header.action(label(button("zoom-in", "Zoom in (or scroll)", () -> map.zoomStep(true)), "Zoom in"));
		header.action(label(button("locate-fixed", "Your system (or double-click the map)", map::home), "Your system"));
		header.action(label(button("telescope", "The whole map", map::universe), "Whole map"));
		header.action(label(follow, "Track"));
		header.group(label(pause, "Hold"));
		header.action(label(reset, "Reset"));
		// Words beside the icons once the window is wide enough for them.
		addComponentListener(new java.awt.event.ComponentAdapter() {
			@Override
			public void componentResized(java.awt.event.ComponentEvent e) {
				syncLabels();
			}
		});

		side.setOpaque(false);
		side.getAccessibleContext().setAccessibleName("Map details");
		side.setPreferredSize(new Dimension(310, 0));
		side.setBorder(Borders.hairline(false, true, false, false));

		JPanel body = new JPanel(new BorderLayout());
		body.add(map, BorderLayout.CENTER);
		body.add(side, BorderLayout.EAST);
		JPanel bars = new JPanel(new BorderLayout());
		bars.add(header, BorderLayout.NORTH);
		bars.add(filters, BorderLayout.SOUTH);
		filters.setVisible(false);
		add(bars, BorderLayout.NORTH);
		add(body, BorderLayout.CENTER);

		// Escape leaves a body's card for the overview, as a click on the sky does.
		getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(javax.swing.KeyStroke.getKeyStroke("ESCAPE"), "overview");
		getActionMap().put("overview", new AbstractAction() {
			@Override
			public boolean accept(Object sender) {
				return shown != null;
			}

			@Override
			public void actionPerformed(java.awt.event.ActionEvent e) {
				map.select(null);
			}
		});

		// Adapter operations can change the acting person's saved peers without a network event.
		if (network != null) tau.ui.binding.Watcher.watch(this, () -> {
			var current = directory;
			return current == null ? null : current.savedValue();
		}, ignored -> {
			// A change of principal can overtake delivery. Always read the current binding.
			readDirectory(false);
			filterPeers();
		});
		addHierarchyListener(e -> {
			if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) followSource();
		});
		reload();
	}

	private void loadChoices() {
		String before = principal;
		principal = PeersMenu.actingPlanet(local.get(), host.actingAsOperator());
		if (!java.util.Objects.equals(before, principal)) attempts.forget();
		// Older builds kept only hashes of removed IDs. Honour those until restored.
		visibility = principal == null ? PeerVisibility.DEFAULT : host.peerVisibility(principal);
		readDirectory(true);
	}

	private void readDirectory(boolean rebind) {
		choices = PeerDirectory.Snapshot.EMPTY;
		try {
			if (rebind) directory = host.peerDirectory();
			if (directory != null) choices = directory.read();
		} catch (RuntimeException e) {
			log.warn("Could not read the peer directory", e);
			directory = null;
		}
	}

	private boolean hasRemoved() {
		return !choices.hidden().isEmpty() || !visibility.removed().isEmpty();
	}

	private void filterPeers() {
		if (network == null) return;
		searchLater.stop();
		Filter filter = (Filter) routes.getSelectedItem();
		P2PSource.Scope scope = discover.isSelected() && filter != null ? filter.scope() : P2PSource.Scope.MINE;
		search.putClientProperty(com.formdev.flatlaf.FlatClientProperties.PLACEHOLDER_TEXT,
			scope == P2PSource.Scope.LISTING ? "Exact relay node ID" : "Search by name or node ID");
		network.setView(new P2PSource.View(choices, scope, discover.isSelected() ? search.getText() : "", visibility));
	}

	private void followSource() {
		if (isShowing()) {
			if (subscription == null) subscription = source.onChange(() -> SwingUtilities.invokeLater(() -> {
				if (isShowing()) update(map.settings(), false);
			}));
		} else if (subscription != null) {
			try {
				subscription.close();
			} catch (Exception e) {
				log.warn("Could not stop watching peers", e);
			}
			subscription = null;
			searchLater.stop();
		}
	}

	private void update(MapSettings settings, boolean opening) {
		P2PSource.Snapshot previous = discovery;
		discovery = network == null ? null : network.snapshot();
		PeerGraph graph = source.graph();
		for (Node peer : graph.nodes()) {
			if (peer.is(Node.PEER) && Node.CONNECTED.equals(peer.status())) attempts.connected(peer.key());
		}
		// An incomplete or changing snapshot cannot tell which placements are obsolete.
		if (network == null || (discovery.complete() && discovery == network.snapshot())) {
			settings = settings.prune(graph, source.layers());
		}
		if (network != null && discovery.state() != P2PSource.State.LOADING) {
			if (settings.view().track() != null && graph.get(settings.view().track()) == null) {
				settings = settings.withView(settings.view().tracking(null));
			}
			boolean listing = routes.getItemAt(routes.getItemCount() - 1) == LISTING;
			if (discovery.relayIds() && !listing) routes.addItem(LISTING);
			if (!discovery.relayIds() && listing) {
				if (routes.getSelectedItem() == LISTING) routes.setSelectedItem(ALL);
				routes.removeItem(LISTING);
			}
			int shown = (int) discovery.nodes().stream().filter(n -> n.is(Node.PEER)).count();
			count.setText(shown < discovery.matched() ? "Showing " + shown + " of " + discovery.matched()
				: SolarMap.plural(shown, "peer"));
		}
		map.setData(graph, settings, opening);
		if ((previous != null && previous.state() != discovery.state())
				|| (carded != null && !java.util.Objects.equals(offered, network.connection(carded)))) {
			map.refreshPeerCard();
		}
		if (frameResults && discovery.state() != P2PSource.State.LOADING) {
			frameResults = false;
			map.universe();
		}
		syncView();
	}

	/**
	 * Reads the acting person's settings and the source's data afresh — on
	 * opening the tab, and after the person acting changes — and opens on the
	 * stored view. Anything still waiting to be saved for the previous store is
	 * saved first.
	 */
	public void reload() {
		if (saveLater.isRunning()) {
			saveLater.stop();
			save();
		}
		store = stores.get();
		source.refresh();
		if (network != null) {
			loadChoices();
			frameResults = false;
			discover.setSelected(false);
			filters.setVisible(false);
			search.setText("");
			routes.setSelectedItem(ALL);
			filterPeers();
		}
		update(store.load(), true);
		syncActing();
		syncPause();
	}

	PeersMenu menu() {
		return new PeersMenu(map, local.get(), actions, this::peerActions);
	}

	/** Tells the map who you are acting as now, so it is drawn in yellow. */
	private void syncActing() {
		map.setActing(PeersMenu.actingPlanet(local.get(), actions.actingAsOperator()));
		syncView();
	}

	private void settingsChanged(MapSettings s) {
		unsaved = s;
		saveLater.restart();
		syncView();
	}

	private void save() {
		MapSettings s = unsaved;
		MapSettingsStore target = store;
		unsaved = null;
		if (s == null || target == null) return;
		saver.execute(() -> {
			try {
				target.save(s);
			} catch (RuntimeException e) {
				log.warn("Could not save the Peers map settings: {}", e.toString());
			}
		});
	}

	// The header's changing icons, made once: syncView runs on every step of a glide.
	private static final Icon PLAY = Lucide.icon("play", 16, Theme::muted);
	private static final Icon HOLD = Lucide.icon("circle-pause", 16, Theme::muted);
	private static final Icon TRACKING = Lucide.icon("orbit", 16, Theme::accentText);
	private static final Icon TRACK = Lucide.icon("orbit", 16, Theme::muted);

	private void syncPause() {
		boolean p = map.isPaused();
		pause.setIcon(p ? PLAY : HOLD);
		pause.setToolTipText(p ? "Set the map turning again" : "Hold the map still");
		syncLabels();
	}

	private void syncView() {
		view.setText(map.viewName() + " · " + Math.round(map.zoom() * 100) + "%");
		reset.setEnabled(map.rearranged());
		boolean following = map.tracking() != null;
		String you = map.acting();
		follow.setIcon(following ? TRACKING : TRACK);
		follow.setToolTipText(following ? "Stop tracking" : "Track your planet");
		follow.setEnabled(following || you != null);
	}

	private JButton label(JButton b, String words) {
		labelled.put(b, words);
		return b;
	}

	/** Whether the header's buttons show their words: on a window at least {@link #LABELLED_FROM} wide. */
	boolean labelsShown() {
		return getWidth() >= UIScale.scale(LABELLED_FROM);
	}

	private void syncLabels() {
		boolean words = labelsShown();
		for (var e : labelled.entrySet()) {
			String text = words ? e.getKey() == pause ? (map.isPaused() ? "Turn" : "Hold") : e.getValue() : null;
			if (!java.util.Objects.equals(text, e.getKey().getText())) e.getKey().setText(text);
		}
	}

	/** Remembers layer visibility wherever the app keeps its preferences. */
	public void onLayerChanged(java.util.function.Consumer<PeerLayer> remember) {
		this.onLayer = remember;
	}

	private static JButton button(String icon, String tooltip, Runnable action) {
		JButton b = Buttons.icon(Lucide.icon(icon, 16, Theme::muted), tooltip);
		b.addActionListener(e -> action.run());
		return b;
	}

	// ------------------------------------------------------------------
	// The side card
	// ------------------------------------------------------------------

	/** An overview with nothing chosen, else the chosen body's card. */
	private void show(String key) {
		// Someone working by keyboard goes with it: into the new card, and back to the row of the body it was for.
		String to = java.util.Objects.equals(key, shown) ? null : (key == null) ? shown : key;
		shown = key;
		RowKeys.rebuild(side, to, () -> build(key));
	}

	private void build(String key) {
		side.removeAll();
		carded = null;
		JPanel content = new JPanel(new MigLayout("insets 18 18 18 22, fillx, wrap 1, gapy 6", "[grow,fill]", ""));
		content.setOpaque(false);
		PeerGraph graph = map.graph();
		MapLayout.Body b = (key == null) ? null : map.body(key);
		if (b == null) overview(content, graph);
		else card(content, b);
		side.add(Scrolls.vertical(content), BorderLayout.CENTER);
		side.revalidate();
		side.repaint();
	}

	private void overview(JPanel c, PeerGraph graph) {
		MapSettings s = map.settings();
		Node home = map.homeVenue();
		List<Node> users = (home == null) ? List.of() : map.childrenOf(home.key());
		int agents = (home == null) ? 0 : map.descendants(home.key()) - users.size();
		c.add(Labels.section("Home"));
		if (home != null) c.add(Labels.small(home.label()));
		c.add(Labels.small(SolarMap.plural(users.size(), "user") + " · " + SolarMap.plural(agents, "agent")), "gapbottom 10");

		// The gods: the team of agents that belong to this computer's own account.
		PeerGraph embedded = local.get();
		if (home != null && home.equals(embedded.home())) {
			List<Node> gods = embedded.partsOf(home.key() + tau.peers.HomePeers.OPERATOR_FRAGMENT);
			if (!gods.isEmpty()) {
				c.add(godsHeading());
				PeersMenu menu = menu();
				for (Node g : gods) {
					AgentAddress agent = menu.localAgent(g);
					if (agent != null) c.add(bodyRow(g, iconFor(g), AgentInfo.godRole(agent.agentId().toString())), ROW);
				}
				c.add(Labels.small(" "), "gapbottom 4");
			}
		}

		if (network != null) discovery(c, graph);
		for (PeerLayer layer : source.layers()) {
			if (!layer.shown() || !layer.group().equals(PeerLayer.SERVICES)) continue;
			List<Node> services = layer.graph().nodes();
			c.add(heading("Services"));
			if (services.isEmpty()) c.add(Labels.small("No services to show for this account."));
			if (services.size() < layer.total()) c.add(Labels.small("Showing " + services.size() + " of " + layer.total()));
			for (Node service : services.stream().limit(4).toList()) {
				c.add(bodyRow(service, iconFor(service), role(service, null)), ROW);
			}
			if (services.size() > 4) c.add(Labels.small("Choose Whole map to see more."));
		}
		if (source.sample()) c.add(Labels.small("Example homes are also shown."), "gapbottom 10");

		c.add(heading("Rings"));
		List<MapSettings.Ring> rings = s.rings();
		for (int i = 0; i < rings.size(); i++) {
			int ring = i;
			long count = users.stream().filter(n -> s.ringOf(n) == ring).count();
			c.add(legendRow(new RingIcon(i + 1, rings.size()), rings.get(i).name(), String.valueOf(count)));
		}
		c.add(heading("Reading the map"), "gaptop 10");
		c.add(legendRow(new SunIcon(), "Stars are homes, peers or services", null));
		c.add(legendRow(new PlanetIcon(new Color(0x5EC8F2), 18, false), "Planets are the people there", null));
		c.add(legendRow(lamp(new Color(0xA9AFBC)), "Moons are their agents", null));
		c.add(legendRow(new PlanetIcon(Theme.localNode(), 18, false), "Who you are acting as", null));
		c.add(legendRow(lamp(Theme.accent()), "Your main assistant", null));
		c.add(legendRow(new PlanetIcon(new Color(0xE8C66A), 18, true), "Rings mark who runs it", null));
		c.add(legendRow(new PlanetIcon(SolarMap.greyed(new Color(0x5EC8F2)), 18, false), "Greyed out: offline or not connected", null));

		c.add(new SelectableText("Click a body to see it, or drag it somewhere new; drag a ring's line to resize it. "
			+ "Scroll to zoom, drag the sky to pan, double-click a body to visit it, or the sky to come home.")
			.small().muted(), "gaptop 16, wmin 0");
	}

	private void discovery(JPanel c, PeerGraph graph) {
		List<Node> peers = graph.nodes().stream().filter(n -> n.is(Node.PEER)).toList();
		c.add(heading(discover.isSelected() ? "Peer discovery" : "My peers"));
		String status = switch (discovery.state()) {
			case LOADING -> "Checking your Home…";
			case OFF -> "Peer discovery is off";
			case UNAVAILABLE -> "Couldn’t check connections";
			case JOINED -> {
				if (discover.isSelected()) yield peers.isEmpty() ? "No matching peers" : count.getText();
				if (discovery.matched() > peers.size()) yield count.getText();
				long active = peers.stream().filter(n -> Node.CONNECTED.equals(n.status())).count();
				yield active + (!hasRemoved() ? " connected" : " connected on map")
					+ (choices.saved().isEmpty() ? "" : " · " + choices.saved().size() + " saved");
			}
		};
		c.add(Labels.small(status), "gapbottom 4");
		if (directory != null && !directory.canSave()) {
			c.add(new SelectableText("Your saved peers can’t be shown or changed now: Covia’s P2P adapter isn’t running, "
				+ "or an older list is still to be moved.").small().muted(), "wmin 0");
		}
		if (!discover.isSelected() && discovery.state() == P2PSource.State.JOINED) {
			c.add(Labels.small("Choose Discover to browse other peers."));
		}
		for (Node peer : peers.stream().limit(4).toList()) {
			c.add(bodyRow(peer, lamp(SolarMap.lamp(peer.status())), null), ROW);
		}
		if (peers.size() > 4) c.add(Labels.small("Choose Whole map to see more."));
		if (directory != null && directory.canSave()) {
			JButton add = RowKeys.id(Buttons.secondary("Save peer by ID…"), "action:save");
			add.addActionListener(e -> editPeer(null));
			c.add(add, "gaptop 6");
		}
		if (hasRemoved()) {
			c.add(Labels.small("Removal only changes this map."));
			JButton review = RowKeys.id(Buttons.secondary("Review removed peers"), "action:review");
			review.addActionListener(e -> browse(REMOVED, ""));
			c.add(review, "gaptop 6");
			JButton restore = RowKeys.id(Buttons.plain("Restore all to map"), "action:restore");
			restore.addActionListener(e -> {
				if (choices.hidden().isEmpty()) changeVisibility(PeerVisibility.DEFAULT);
				else writeDirectory(directory, directory::restoreAll, PeerVisibility.DEFAULT);
			});
			c.add(restore);
		}
	}

	/**
	 * Any body's card, built the same way whatever it is: what it is and
	 * whose, its status and facts, what orbits it, and what can be done.
	 */
	private void card(JPanel c, MapLayout.Body b) {
		Node n = b.node;
		Node owner = (b.parent == null) ? null : b.parent.node;
		boolean ours = isOurs(b);
		title(c, n, role(n, owner));
		PeersMenu menu = menu();
		AgentAddress agent = menu.localAgent(n);
		if (n.is(Node.AGENT)) {
			Node venue = b.star().node;
			if (venue.is(Node.VENUE)) c.add(fact("Venue", new SelectableText(map.labelOf(venue))));
			String did = agent == null ? n.reference().value() : agent.did().toString();
			JLabel mark = new JLabel(IdentityMark.fingerprint(did), IdentityMark.icon(did, 20), SwingConstants.LEADING);
			mark.setToolTipText(did);
			c.add(fact("Agent ID", mark));
		}
		c.add(fact("Status", new JLabel(SolarMap.statusLabel(n), lamp(SolarMap.lamp(n.status())), SwingConstants.LEADING)));
		if (n.is(Node.PEER) && network != null) {
			carded = n;
			offered = network.connection(n);
			connectionDetails(c, n);
			Action connect = connectAction(n);
			if (connect != null) {
				JButton button = Buttons.primary("");
				button.setAction(connect);
				c.add(button, "growx, wmin 0, gapbottom 4");
			}
		}
		if (n.is(Node.PEER) && choices.saved().containsKey(n.key())) {
			c.add(fact("Directory", Labels.small(choices.hidden().contains(n.key()) || visibility.hidden(n.key())
				? "Saved · hidden" : "Saved")));
		}
		if (n.name() != null || n.is(Node.PEER)) {
			facts(c, n);
		} else {
			c.add(new SelectableText("Nobody has introduced it to you: nothing is known about it until someone you "
				+ "trust vouches for it.").small().muted(), "gaptop 6, wmin 0");
		}
		List<Node> kids = map.childrenOf(n.key());
		if (!kids.isEmpty()) {
			String noun = MapLayout.childNoun(n);
			c.add(heading(noun.equals("body") ? "Round it" : noun + "s"), "gaptop 12");
			for (Node k : kids) {
				int grand = map.childCount(k.key());
				String trailing = (grand > 0) ? SolarMap.plural(grand, MapLayout.childNoun(k)) : stateOf(k);
				c.add(bodyRow(k, iconFor(k), trailing), ROW);
			}
		}
		if (n.is(Node.PEER)) {
			c.add(heading("Actions"), "gaptop 12");
			for (Action action : peerTools(n)) {
				JButton button = Buttons.secondary("");
				button.setAction(action);
				// By what it does, since its words can change under the keyboard: Track, then Stop tracking.
				RowKeys.id(button, "action:" + action.getValue(Action.SHORT_DESCRIPTION));
				c.add(button, "growx, wmin 0");
			}
			return;
		}
		List<JButton> buttons = new ArrayList<>();
		if (agent != null) buttons.add(menu.chatLink(agent).button());
		if (!kids.isEmpty() && !(b.isRoot() && ours)) {
			JButton visit = RowKeys.id(Buttons.secondary("Visit"), "action:visit");
			visit.setToolTipText("Fly over to " + n.label() + " to see what orbits it (or double-click it)");
			visit.addActionListener(e -> map.visit(n.key()));
			buttons.add(visit);
		}
		if (!ours && n.is(Node.PERSON)) {
			buttons.add(disabled("Message"));
			buttons.add(disabled("Manage access…"));
		} else if (!ours && b.isRoot() && n.is(Node.VENUE)) {
			buttons.add(disabled(Node.LINKED.equals(n.relation()) ? "Manage access…" : "Ask for an introduction…"));
		}
		if (!buttons.isEmpty()) actions(c, buttons);
	}

	/** The peer menu and card share commands, bound to the full node key. */
	private List<Action> peerActions(Node peer) {
		List<Action> commands = peerTools(peer);
		Action connect = connectAction(peer);
		if (connect != null) commands.addFirst(connect);
		return commands;
	}

	private Action connectAction(Node peer) {
		PeerConnection request = network == null ? null : network.connection(peer);
		if (request == null) return null;
		boolean busy = attempts.running(request);
		Action connect = command(busy ? "Connecting…" : "Connect…", "plug",
			"Connect your Home to this node over TCP", () -> connect(peer, request));
		connect.setEnabled(!busy);
		return connect;
	}

	private List<Action> peerTools(Node peer) {
		String key = peer.key();
		List<Action> commands = new ArrayList<>();
		if (discovery != null && discovery.targets().containsKey(key)) {
			String address = discovery.targets().get(key);
			commands.add(command("Copy P2P address", "copy", address, () -> Clipboard.copy(address, map)));
		}
		if (map.childCount(key) > 0) commands.add(command("Visit", "telescope", "Visit this system", () -> map.visit(key)));
		boolean tracking = key.equals(map.tracking());
		commands.add(command(tracking ? "Stop tracking" : "Track", "orbit", "Follow this node on the map",
			() -> map.track(key.equals(map.tracking()) ? null : key)));
		if (map.placed(key)) commands.add(command("Put back", "rotate-ccw", "Restore this node's original position",
			() -> map.unplace(key)));
		if (discovery != null && discovery.relayIds()) {
			commands.add(command("Who lists this node?", "search", "Find peers that list this node as a point of presence",
				() -> browse(LISTING, key)));
		}
		commands.add(command("Copy node ID", "copy", key, () -> Clipboard.copy(key, map)));
		PeerDirectory target = directory;
		if (target != null && target.canSave()) {
			boolean saved = choices.saved().containsKey(key);
			commands.add(command(saved ? "Edit local name…" : "Save peer…", "book-open",
				"Keep this peer on your map when disconnected and optionally give it a local name", () -> {
					if (target == directory) editPeer(key);
				}));
			if (saved) commands.add(command("Forget peer…", "trash-2",
				"Forget the saved entry and local name. Connections and visibility stay unchanged.", () -> {
					if (target == directory && Dialogs.confirm(this, "Forget peer",
							"Remove the saved entry and local name for this peer?\n" + key
							+ "\nIt can still appear when connected.", "Forget")) {
						writeDirectory(target, () -> target.forget(key), null);
					}
				}));
		}
		if (network != null && (target != null || principal != null)) {
			boolean removed = choices.hidden().contains(key) || visibility.hidden(key);
			String actor = principal;
			commands.add(command(removed ? "Restore to map" : "Remove from map", removed ? "eye" : "eye-off",
				removed ? "Show this peer again when connected or discovered"
					: "Hide this peer and its agents on your map. The connection stays open.", () -> {
					if (!java.util.Objects.equals(actor, principal) || target != directory) return;
					if (target == null) changeVisibility(visibility.withHidden(key, !removed));
					else writeDirectory(target, () -> target.hide(key, !removed),
						visibility.hidden(key) ? visibility.withHidden(key, false) : null);
				}));
		}
		return commands;
	}

	private void connectionDetails(JPanel card, Node peer) {
		String text;
		if (Node.CONNECTED.equals(peer.status())) {
			text = "Your Home verified this node’s key. Choose Discover to browse the peers your Home knows. Agent access is separate.";
		} else if (discovery.state() == P2PSource.State.OFF) {
			text = "P2P is off for this Home. Saving a peer keeps its ID for later.";
		} else if (discovery.state() != P2PSource.State.JOINED) {
			text = "Waiting for connection details from your Home.";
		} else {
			PeerConnection request = network.connection(peer);
			if (request != null && attempts.running(request)) text = "Connecting over TCP and checking the node ID…";
			else if (request != null && attempts.outcome(request) != null) text = attempts.outcome(request);
			else if (request == null) text = "No connection available for this node ID.";
			else if (discovery.targets().containsKey(peer.key())) text = "Connect over TCP to check this node’s key and discover peers. Web access is separate.";
			else text = "To connect over TCP, choose Connect… and enter the address the peer’s operator gave you.";
		}
		card.add(new SelectableText(text).small().muted(), "wmin 0");
	}

	private void connect(Node peer, PeerConnection request) {
		if (attempts.running(request)) return;
		String actor = principal;
		// Only the owner's own address is filled in. Home dials one for each peer, so another would replace a starting point's.
		String known = discovery.targets().get(peer.key());
		boolean configured = known != null;
		JTextField field = new JTextField(known, 30);
		field.setEditable(!configured);
		field.getAccessibleContext().setAccessibleName("TCP address");
		Object[] form = {
			"Connect as your Home’s operator? Check the node ID first.\n" + request.did(),
			configured ? "TCP address, from your starting points. To use another, change the starting point."
				: "TCP address (host:port) from the peer’s operator. Use only an address you trust.", field,
			"Your Home shares its public identity and may contact other peers it learns about. Once it finishes connecting at this address, it reconnects there until Tau closes."
		};
		if (!Dialogs.confirm(this, "Connect to peer", form, "Connect")) return;
		if (!java.util.Objects.equals(actor, principal) || !request.equals(network.connection(peer))) {
			Dialogs.warn(this, "Not connected", "This peer can’t be connected now. It may have connected already, or your Home’s"
				+ " connection to the network changed. Check its status and try again.");
			return;
		}
		String latest = network.snapshot().targets().get(peer.key());
		if (!java.util.Objects.equals(known, latest)) {
			Dialogs.warn(this, "Not connected", "The starting points changed. Choose Connect… again to see the new address.");
			return;
		}
		String address = configured ? known : PeerConnection.tcp(field.getText().strip());
		if (address == null) {
			Dialogs.warn(this, "Invalid TCP address", "Enter host:port or tcp://host:port with a port from 1 to 65535.");
			return;
		}
		if (!attempts.begin(request)) return;
		map.select(peer.key());
		request.connect(address).whenComplete((ignored, error) -> SwingUtilities.invokeLater(() -> {
			// A peer can connect and still be too slow to confirm it.
			boolean connected = network.snapshot().nodes().stream()
				.anyMatch(n -> n.key().equals(peer.key()) && Node.CONNECTED.equals(n.status()));
			attempts.end(request, address, error, !connected && java.util.Objects.equals(actor, principal));
			network.refresh();
			map.refreshPeerCard();
		}));
	}

	private static Action command(String text, String icon, String tip, Runnable run) {
		Action command = new AbstractAction(text, Lucide.icon(icon, 14, Theme::muted)) {
			@Override public void actionPerformed(java.awt.event.ActionEvent e) {
				run.run();
			}
		};
		command.putValue(Action.SHORT_DESCRIPTION, tip);
		return command;
	}

	private void editPeer(String key) {
		PeerDirectory target = directory;
		if (target == null) return;
		if (key == null) {
			String input = Dialogs.prompt(this, "Save peer", "Full node ID (did:key:z…). Saving does not connect to it.", "");
			if (input == null || target != directory) return;
			key = input.strip();
			if (!PeerDirectory.validKey(key)) {
				Dialogs.warn(this, "Invalid node ID", "Enter the complete did:key ID of a peer.");
				return;
			}
		}
		String did = key;
		String title = choices.saved().containsKey(key) ? "Edit local name" : "Save peer";
		String name = Dialogs.prompt(this, title, "Local name for " + key
			+ "\nLeave blank to use the advertised name.", choices.saved().getOrDefault(key, ""));
		if (name != null) writeDirectory(target, () -> target.save(did, name), null);
	}

	/** Serialise with layout saves. Only consult the current principal when refreshing the view. */
	private void writeDirectory(PeerDirectory target, Runnable write, PeerVisibility legacy) {
		if (target != directory) return;
		saver.execute(() -> {
			try {
				write.run();
			} catch (RuntimeException e) {
				log.warn("Could not update the peer directory", e);
				SwingUtilities.invokeLater(() -> {
					if (target == directory) Dialogs.warn(this, "Couldn’t save peer settings",
						e instanceof IllegalArgumentException ? e.getMessage() : "Check your Home and try again.");
				});
				return;
			}
			SwingUtilities.invokeLater(() -> {
				readDirectory(false);
				if (target == directory) changeVisibility(legacy);
				else filterPeers();
			});
		});
	}

	private void changeVisibility(PeerVisibility next) {
		if (next != null) {
			visibility = next;
			if (principal != null) host.savePeerVisibility(principal, next);
		}
		if (!hasRemoved() && routes.getSelectedItem() == REMOVED) {
			browse(ALL, "");
		} else {
			filterPeers();
			map.select(null);
		}
	}

	private void browse(Filter choice, String query) {
		discover.setSelected(true);
		filters.setVisible(true);
		frameResults = true;
		map.select(null);
		search.setText(query);
		search.setCaretPosition(0);
		routes.setSelectedItem(choice);
		filterPeers();
	}

	/** What a body is doing, if its source says (an agent's run state), else its status. */
	private static String stateOf(Node n) {
		for (Node.Fact f : n.facts()) if (f.label().equals("State") && !f.section()) return f.value();
		return SolarMap.statusLabel(n);
	}

	/** Whether a body is in your own venue's system. */
	private boolean isOurs(MapLayout.Body b) {
		Node home = map.homeVenue();
		return home != null && b.star().node == home;
	}

	/** What a body is, and whose. */
	private String role(Node n, Node owner) {
		String what;
		if (n.is(Node.PEER)) {
			what = "P2P node · " + IdentityMark.fingerprint(n.key());
		} else if (n.is(Node.MCP)) {
			what = "MCP server";
		} else if (n.is(Node.VENUE)) {
			what = Node.SELF.equals(n.relation()) ? "Home" : n.name() != null ? "Another home" : "Not in your directory";
		} else if (n.is(Node.PERSON)) {
			what = Node.SELF.equals(n.relation()) ? "You" : SolarMap.ringed(n) ? "Admin" : "User";
		} else if (n.is(Node.AGENT)) {
			what = Node.MAIN.equals(n.relation()) ? "Main assistant" : "Agent";
		} else {
			String k = (n.kind() == null) ? "Body" : n.kind();
			what = k.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + k.substring(1).replace('-', ' ');
		}
		if (source.sample() && n.key().startsWith("did:example:")) what = "Example · " + what;
		return (owner == null) ? what : what + " · " + map.labelOf(owner);
	}

	/** How a body looks in a list: as a moon if it is an agent, else as its planet, coloured as on the map. */
	private Icon iconFor(Node n) {
		if (n.is(Node.AGENT)) return Colours.moon(() -> map.colourOf(n), 14);
		Color colour = SolarMap.disconnected(n) ? SolarMap.greyed(map.colourOf(n)) : map.colourOf(n);
		return new PlanetIcon(colour, 18, SolarMap.ringed(n));
	}

	private void title(JPanel c, Node n, String subtitle) {
		JPanel title = new JPanel(new MigLayout("insets 0, gap 12", "[][grow,fill]", "[][]"));
		title.setOpaque(false);
		title.add(new JLabel(new PlanetIcon(map.colourOf(n), 40, SolarMap.ringed(n))), "spany 2");
		String name = n.name() != null ? n.name() : map.labelOf(n);
		title.add(Styles.style(Labels.text(name), "font: bold +3"), "wrap, wmin 0");
		title.add(Labels.small(subtitle));
		title.setToolTipText(n.reference().value());
		c.add(title, "gapbottom 8");
	}

	/** Whatever the source says: plain facts as rows, lists as sections, in its order. */
	private static void facts(JPanel c, Node n) {
		for (Node.Fact f : n.facts()) {
			if (f.section()) continue;
			c.add(fact(f.label(), new SelectableText(f.value())));
		}
		for (Node.Fact f : n.facts()) {
			if (!f.section() || f.values().isEmpty()) continue;
			c.add(heading(f.label()), "gaptop 12");
			for (String v : f.values()) {
				c.add(Labels.plain(new JLabel(v, Lucide.icon("circle-check", 14, Theme::success), SwingConstants.LEADING)));
			}
		}
	}

	private static JButton disabled(String text) {
		JButton b = Buttons.plain(text);
		b.setEnabled(false);
		b.setToolTipText("Arrives with federation; this is a preview");
		return b;
	}

	private static void actions(JPanel c, List<JButton> buttons) {
		JPanel row = new JPanel(new MigLayout("insets 0, gap 8", "", ""));
		row.setOpaque(false);
		for (JButton b : buttons) row.add(b);
		c.add(row, "gaptop 18");
	}

	// ------------------------------------------------------------------
	// Pieces
	// ------------------------------------------------------------------

	/** The heading over the gods, in sentence case as written. */
	static final String GODS_HEADING = "Tau's own agents (The Gods)";

	/** The gods' heading: styled as an overline, kept as written, since capitals would shout the name. */
	static JLabel godsHeading() {
		return Styles.classes(Labels.text(GODS_HEADING), Styles.OVERLINE);
	}

	private static JComponent heading(String text) {
		return Labels.overline(text);
	}

	private static JComponent fact(String label, JComponent value) {
		JPanel row = new JPanel(new MigLayout("insets 0, fillx, gap 10", "[80!][grow,fill]", ""));
		row.setOpaque(false);
		row.add(Labels.small(label), "aligny top, gaptop 1");
		row.add(value, "wmin 0");
		return row;
	}

	/** Widens a body's row by its own margin, so what it draws lines up with the words above it. */
	private static final String ROW = "pad 0 -4 0 4";

	/**
	 * A row for a body on the map, drawn as it is there: press to choose it,
	 * right-click for the same menu the map gives it.
	 */
	private JComponent bodyRow(Node n, Icon icon, String trailing) {
		String name = n.is(Node.PEER) ? map.labelOf(n) : n.label();
		PressButton row = RowKeys.id(new PressButton(""), n.key());
		row.setLayout(new BorderLayout());
		row.setMargin(new java.awt.Insets(1, 3, 1, 3));
		JComponent drawn = legendRow(icon, name, trailing);
		row.add(drawn, BorderLayout.CENTER);
		row.setToolTipText("Click to choose " + map.labelOf(n) + " or right-click for more");
		row.getAccessibleContext().setAccessibleName((trailing == null) ? name : name + ", " + trailing);
		row.onPress(() -> {
			map.select(n.key());
			if (n.belongsTo() == null) map.visit(n.key());
		});
		row.onPopup(() -> menu().build(n.key()));
		// The name wraps, so it is text that takes the mouse for itself: its clicks are the row's.
		java.awt.event.MouseAdapter mouse = new java.awt.event.MouseAdapter() {
			@Override
			public void mousePressed(java.awt.event.MouseEvent e) {
				if (e.isPopupTrigger()) menu(e);
			}

			@Override
			public void mouseReleased(java.awt.event.MouseEvent e) {
				if (e.isPopupTrigger()) menu(e);
			}

			@Override
			public void mouseClicked(java.awt.event.MouseEvent e) {
				if (SwingUtilities.isLeftMouseButton(e)) row.doClick(0);
			}

			private void menu(java.awt.event.MouseEvent e) {
				PeersScreen.this.menu().build(n.key()).show(e.getComponent(), e.getX(), e.getY());
			}
		};
		for (Component child : drawn.getComponents()) {
			if (!(child instanceof tau.ui.components.SelectableText text)) continue;
			text.setFocusable(false);
			text.setCursor(row.getCursor());
			text.addMouseListener(mouse);
		}
		return row;
	}

	private static JComponent legendRow(Icon icon, String text, String trailing) {
		JPanel row = new JPanel(new MigLayout("insets 0, fillx, gap 8", "[20!][grow,fill][]", ""));
		row.setOpaque(false);
		row.add(new JLabel(icon), "aligny top, gaptop 2, center");
		// Wraps in the side panel's width, so no line of the legend is cut short.
		row.add(new tau.ui.components.SelectableText(text), "growx, wmin 0, w 10::");
		if (trailing != null) row.add(Labels.small(trailing));
		return row;
	}


	private static Icon lamp(Color colour) {
		return new Painted(10, (g, s) -> {
			g.setColor(colour);
			g.fillOval(1, 1, s - 2, s - 2);
		});
	}

	/** A small painted icon, drawn by {@code painter} into a square of {@code size}. */
	private record Painted(int size, Painter painter) implements Icon {
		interface Painter {
			void paint(Graphics2D g, int size);
		}

		@Override
		public void paintIcon(Component c, Graphics g, int x, int y) {
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.translate(x, y);
			painter.paint(g2, getIconWidth());
			g2.dispose();
		}

		@Override
		public int getIconWidth() {
			return com.formdev.flatlaf.util.UIScale.scale(size);
		}

		@Override
		public int getIconHeight() {
			return getIconWidth();
		}
	}

	/** A shaded planet, as on the map, for the card's title and the legend. */
	private static final class PlanetIcon implements Icon {
		private final Color hue;
		private final int size;
		private final boolean ringed;

		PlanetIcon(Color hue, int size, boolean ringed) {
			this.hue = hue;
			this.size = size;
			this.ringed = ringed;
		}

		@Override
		public void paintIcon(Component c, Graphics g, int x, int y) {
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			int s = getIconWidth();
			float r = s * 0.34f;
			float cx = x + s / 2f, cy = y + s / 2f;
			g2.setPaint(new java.awt.RadialGradientPaint(new java.awt.geom.Point2D.Float(cx, cy), r * 1.25f,
				new java.awt.geom.Point2D.Float(cx - r * 0.4f, cy - r * 0.4f), new float[] { 0f, 0.5f, 1f },
				new Color[] { Theme.blend(hue, Color.WHITE, 0.45f), hue, Theme.blend(hue, Color.BLACK, 0.7f) },
				java.awt.MultipleGradientPaint.CycleMethod.NO_CYCLE));
			g2.fill(new java.awt.geom.Ellipse2D.Float(cx - r, cy - r, 2 * r, 2 * r));
			if (ringed) {
				g2.setStroke(new java.awt.BasicStroke(s * 0.05f));
				g2.setColor(Theme.fade(Theme.blend(hue, Color.WHITE, 0.3f), 0.8f));
				g2.draw(new java.awt.geom.Ellipse2D.Float(cx - r * 1.9f, cy - r * 0.5f, r * 3.8f, r * 1.0f));
			}
			g2.dispose();
		}

		@Override
		public int getIconWidth() {
			return com.formdev.flatlaf.util.UIScale.scale(size);
		}

		@Override
		public int getIconHeight() {
			return getIconWidth();
		}
	}

	/** Concentric orbits, the one in question picked out. */
	private record RingIcon(int ring, int of) implements Icon {
		@Override
		public void paintIcon(Component c, Graphics g, int x, int y) {
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			int s = getIconWidth();
			for (int i = 1; i <= of; i++) {
				float r = s * (0.14f + 0.36f * i / of);
				g2.setColor(i == ring ? Theme.accentText() : Theme.fade(Theme.muted(), 0.35f));
				g2.setStroke(new java.awt.BasicStroke(i == ring ? 1.6f : 1f));
				g2.draw(new java.awt.geom.Ellipse2D.Float(x + s / 2f - r, y + s / 2f - r * 0.6f, 2 * r, 2 * r * 0.6f));
			}
			g2.dispose();
		}

		@Override
		public int getIconWidth() {
			return com.formdev.flatlaf.util.UIScale.scale(18);
		}

		@Override
		public int getIconHeight() {
			return getIconWidth();
		}
	}

	private static final class SunIcon implements Icon {
		@Override
		public void paintIcon(Component c, Graphics g, int x, int y) {
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			int s = getIconWidth();
			Color a = Theme.localNode(); // Home, your own venue, is the local node
			g2.setPaint(new java.awt.RadialGradientPaint(x + s / 2f, y + s / 2f, s / 2f, new float[] { 0f, 0.45f, 1f },
				new Color[] { Color.WHITE, a, Theme.fade(a, 0f) }));
			g2.fillOval(x, y, s, s);
			g2.dispose();
		}

		@Override
		public int getIconWidth() {
			return com.formdev.flatlaf.util.UIScale.scale(16);
		}

		@Override
		public int getIconHeight() {
			return getIconWidth();
		}
	}
}
