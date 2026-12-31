package tau.ui.agents;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

import com.formdev.flatlaf.util.UIScale;

import tau.ui.components.Buttons;
import tau.ui.components.Density;
import tau.ui.components.Dialogs;
import tau.ui.components.EntityLink;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.ScreenBar;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import tau.ui.shell.Keys;

/**
 * Agents: every agent this computer's venue knows, which Tau coordinates under
 * your identity. Your own agents, the venue's own agents (when acting as the
 * operator), linked agents the venue reaches over A2A, and outside agents that
 * reach the venue over MCP with a named token. Columns: agent and id, kind,
 * where its instance lives, state, and grant. Tabs: All, Yours, Linked,
 * Connected. "Add an agent" is the view's one primary
 * action. Agents are shown by name and id, never with a face.
 *
 * <p>Dumb: the window supplies the rows and performs every action.
 */
@SuppressWarnings("serial")
public final class AgentsScreen extends JPanel {

	/** What a row is. */
	public enum Kind {
		YOURS("Yours"), VENUE("Built in"),
		/** An agent outside this Tau that the venue reaches over A2A ({@link tau.model.LinkedAgent}). */
		LINKED("Linked · A2A"), OUTSIDE_MCP("Connected · MCP");

		public final String label;

		Kind(String label) {
			this.label = label;
		}
	}

	/**
	 * One agent.
	 *
	 * @param id     the agent id (or the token's name for an outside agent)
	 * @param name   its display name
	 * @param kind   what it is
	 * @param venue  where its instance lives, in words
	 * @param state  in words
	 * @param grant  what it may do, in words; for a linked agent, who may message it
	 * @param role   for the venue's own agents, its role ("the administrator"); else null
	 * @param did    its identity (an agent's DID), from which its mark and fingerprint come; null when it has none to show
	 * @param status its run state as the venue names it ({@code RUNNING}, {@code SLEEPING}, …), from which the
	 *               State column's mark comes; null when the venue names none
	 */
	public record Row(String id, String name, Kind kind, String venue, String state, String grant, String role, String did,
			String status) {

		/** A row whose run state the venue does not name: an outside agent, or states that couldn't be read. */
		public Row(String id, String name, Kind kind, String venue, String state, String grant, String role, String did) {
			this(id, name, kind, venue, state, grant, role, did, null);
		}

		public Row(String id, String name, Kind kind, String venue, String state, String grant, String role) {
			this(id, name, kind, venue, state, grant, role, null, null);
		}
	}

	public interface Host {
		void open(Row agent);

		void info(Row agent);

		/** Agent info, brought to its permissions. */
		default void permissions(Row agent) {
			info(agent);
		}

		/** Already confirmed. */
		void delete(Row agent);

		void createHere();

		/** Issue a named token for an outside agent: Settings → Access. */
		void connectOutside();

		void manageAccess(Row agent);

		/** Link an agent outside Tau that the venue reaches over A2A ({@link LinkAgentPanel}). */
		default void linkAgent() {
		}

		void copy(String text);

		/** Opens a room on the Rooms screen. */
		default void openRoom(String name) {
		}

		/** Opens the Rooms screen, for the orbit map's "+N" rooms. */
		default void openRooms() {
		}
	}

	/** A room of yours, for the orbit map's outer orbit; public when anyone can read or post, as on Rooms. */
	public record RoomRef(String id, String name, boolean isPublic) {
	}

	/**
	 * What your agents are doing, for the orbit map: each agent's run state by
	 * id ({@code RUNNING}, {@code SLEEPING}, {@code SUSPENDED}), the agents with
	 * an open Inbox request, the agents Tau is asking for help in a turn in
	 * flight, and your rooms. Only what the venue and the chat already record.
	 */
	public record Activity(java.util.Map<String, String> runs, java.util.Set<String> waiting, java.util.Set<String> asking,
			List<RoomRef> rooms, java.util.Map<String, String> refused) {

		public static final Activity NONE = new Activity(null, null, null, null, null);

		/**
		 * @param refused your agents whose request from Tau in the open chat was refused, by agent id, each with the
		 *                permission that was missing ("" when the refusal names none)
		 */
		public Activity {
			runs = (runs == null) ? java.util.Map.of() : java.util.Map.copyOf(runs);
			waiting = (waiting == null) ? java.util.Set.of() : java.util.Set.copyOf(waiting);
			asking = (asking == null) ? java.util.Set.of() : java.util.Set.copyOf(asking);
			rooms = (rooms == null) ? List.of() : List.copyOf(rooms);
			refused = (refused == null) ? java.util.Map.of() : java.util.Map.copyOf(refused);
		}

		public Activity(java.util.Map<String, String> runs, java.util.Set<String> waiting, java.util.Set<String> asking,
				List<RoomRef> rooms) {
			this(runs, waiting, asking, rooms, null);
		}

		/** The same, with {@code more} refusals beneath its own: its own, from the open chat, win. */
		Activity withRefusals(java.util.Map<String, String> more) {
			if (more == null || more.isEmpty()) return this;
			java.util.Map<String, String> all = new java.util.HashMap<>(more);
			all.putAll(refused);
			return new Activity(runs, waiting, asking, rooms, all);
		}
	}

	/** For each connected token, by name, the rooms it has posted in. */
	private java.util.Map<String, java.util.List<RoomRef>> roomsByToken = java.util.Map.of();

	/** The rooms each connected token has posted in, for its menu's "Open room" items. */
	public void setRoomsByToken(java.util.Map<String, java.util.List<RoomRef>> rooms) {
		roomsByToken = (rooms == null) ? java.util.Map.of() : rooms;
	}

	private enum Filter {
		ALL("All"), YOURS("Yours"), LINKED("Linked"), OUTSIDE("Connected");

		final String label;

		Filter(String label) {
			this.label = label;
		}
	}

	/** The State column's words for an agent with an open question, as the map and the sidebar say it. */
	static final String WAITING_ON_YOU = "Waiting on you";

	private static final String[] COLUMNS = { "Agent", "Kind", "Lives on", "State", "Access" };
	private static final int STATE_COLUMN = 3;

	private final Host host;
	private final Model model = new Model();
	private final JTable table = new JTable(model);
	private final JLabel empty = Labels.small(" ");
	private final tau.ui.components.PressButton bringIn;
	/** The width the orbit map takes beside the table: the panel and its margin. */
	static final int RING_BESIDE = tau.ui.orbit.RingMap.PANEL_WIDTH + 20;
	private final JPanel tableArea = new JPanel(new BorderLayout());
	private final JScrollPane scroll;
	private List<Row> all = List.of();
	/** The two halves of {@link #all}: the principal's own agents, then the connected tools. */
	private List<Row> agents = List.of(), tools = List.of();
	private String defaultId;
	private Filter filter = Filter.ALL;
	/** The orbit map: beside the table in a wide window, else a band above it. */
	private final tau.ui.orbit.RingMap ring = new tau.ui.orbit.RingMap();
	private final JPanel ringBox = new JPanel(new BorderLayout());
	/** The table with the band above it, when the map is a band. */
	private final JPanel centre = new JPanel(new BorderLayout());
	private Activity activity = Activity.NONE;
	private final java.util.Map<Filter, JToggleButton> tabButtons = new java.util.EnumMap<>(Filter.class);
	/** The window's width, which decides between the side panel and the band. */
	java.util.function.IntSupplier windowWidth = () -> {
		java.awt.Window w = javax.swing.SwingUtilities.getWindowAncestor(this);
		return (w != null) ? w.getWidth() : getWidth() + UIScale.scale(tau.ui.shell.ShellLayout.RAIL);
	};
	/** Your agents whose last job was refused, by agent id, and the watch on the jobs that says so. */
	private java.util.Map<String, String> jobRefused = java.util.Map.of();
	private tau.ui.binding.Watcher.Watch<?> jobWatch;
	/** Set while the map selects a row or clears the selection, so the row does not mark the map back. */
	private boolean fromMap;
	/** The acting principal, whose agents the inner ring's colours are keyed by. */
	private String owner;

	public AgentsScreen(Host host) {
		super(new BorderLayout());
		this.host = host;

		JButton add = Buttons.primary("Add an agent");
		add.setIcon(Lucide.icon("plus", 16, add::getForeground));
		add.setToolTipText("Create an agent here, or bring in one you already use");
		add.addActionListener(e -> addMenu().show(add, 0, add.getHeight()));
		ScreenBar header = new ScreenBar();
		header.action(add);

		JPanel tabs = new JPanel(new FlowLayout(FlowLayout.LEFT, UIScale.scale(4), 0));
		tabs.setOpaque(false);
		tabs.setBorder(BorderFactory.createEmptyBorder(8, 20, 8, 20));
		ButtonGroup group = new ButtonGroup();
		for (Filter f : Filter.values()) {
			JToggleButton t = Buttons.filter(f.label, f == filter);
			if (f == Filter.OUTSIDE) t.setIcon(Lucide.icon("cable", 14, Theme::muted));
			t.addActionListener(e -> {
				filter = f;
				refilter();
			});
			group.add(t);
			tabs.add(t);
			tabButtons.put(f, t);
		}
		JLabel note = Labels.small("Peers' agents are coming.");
		Styles.classes(note, Styles.SMALL, Styles.MUTED);
		tabs.add(note);

		table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		table.setShowVerticalLines(false);
		table.setFillsViewportHeight(true);
		table.getTableHeader().setReorderingAllowed(false);
		table.setDefaultRenderer(Object.class, new Cell());
		table.getAccessibleContext().setAccessibleName("Agents");
		table.addMouseListener(new MouseAdapter() {
			@Override
			public void mouseClicked(MouseEvent e) {
				if (e.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(e)) return;
				int view = table.rowAtPoint(e.getPoint());
				if (view >= 0) activate(model.rows.get(table.convertRowIndexToModel(view)));
			}

			@Override
			public void mousePressed(MouseEvent e) {
				popup(e);
			}

			@Override
			public void mouseReleased(MouseEvent e) {
				popup(e);
			}

			private void popup(MouseEvent e) {
				if (!e.isPopupTrigger()) return;
				int r = table.rowAtPoint(e.getPoint());
				if (r < 0) return;
				table.setRowSelectionInterval(r, r);
				Row row = selected();
				if (row != null) menuFor(row).show(table, e.getX(), e.getY());
			}
		});
		table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
			.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "open");
		table.getActionMap().put("open", new AbstractAction() {
			@Override
			public void actionPerformed(java.awt.event.ActionEvent e) {
				Row row = selected();
				if (row != null) activate(row);
			}
		});
		Keys.onMenu(table, () -> {
			Row row = selected();
			if (row == null) return;
			java.awt.Rectangle at = table.getCellRect(table.getSelectedRow(), 0, true);
			menuFor(row).show(table, at.x + 16, at.y + at.height);
		});

		JPanel body = new JPanel(new BorderLayout());
		body.setOpaque(false);
		body.add(tabs, BorderLayout.NORTH);
		scroll = new JScrollPane(table);
		scroll.setBorder(BorderFactory.createEmptyBorder(0, 20, 0, 20));
		tableArea.setOpaque(false);
		tableArea.add(scroll, BorderLayout.CENTER);
		centre.setOpaque(false);
		centre.add(tableArea, BorderLayout.CENTER);
		body.add(centre, BorderLayout.CENTER);
		empty.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
		// A quiet way in while the roster is all but empty.
		bringIn = Buttons.action("Add an agent to bring your other agents in", () -> addMenu().show(empty, 0, 0));
		JPanel foot = new JPanel(new BorderLayout());
		foot.setOpaque(false);
		foot.setBorder(BorderFactory.createEmptyBorder(4, 20, 12, 20));
		foot.add(empty, BorderLayout.NORTH);
		foot.add(bringIn, BorderLayout.WEST);
		tableArea.add(foot, BorderLayout.SOUTH);
		add(header, BorderLayout.NORTH);
		add(body, BorderLayout.CENTER);

		ring.onSelect(this::selectPlanet);
		ring.onMark(this::selectRow);
		ring.onMore(this::showAll);
		// A row chosen in the table marks its planet on the map; the map's own marks select rows without telling it back.
		// While the map has the keyboard, a refresh that clears the table's selection leaves its mark be; a row chosen
		// meanwhile (a click on the table before the keyboard has moved) still marks its planet.
		table.getSelectionModel().addListSelectionListener(e -> {
			if (e.getValueIsAdjusting() || fromMap) return;
			Row r = selected();
			if (r == null && ring.isFocusOwner()) return;
			ring.setMarked(planetFor(r));
		});
		ringBox.setOpaque(false);
		ringBox.add(ring, BorderLayout.NORTH);
		ringBox.setVisible(false);
		body.add(ringBox, BorderLayout.EAST);
		addComponentListener(new java.awt.event.ComponentAdapter() {
			@Override
			public void componentResized(java.awt.event.ComponentEvent e) {
				fitRing();
			}
		});
	}

	/**
	 * Whether the orbit map fits beside the table on a main column {@code width}
	 * pixels wide: only while the table keeps at least the main column's floor.
	 */
	public static boolean ringFits(int width) {
		return width - UIScale.scale(RING_BESIDE) >= UIScale.scale(tau.ui.shell.ShellLayout.MAIN_FLOOR);
	}

	/**
	 * Where the orbit map goes: beside the table from a 1440 point window, while
	 * the table still keeps the main column's floor and every cell whole; a band
	 * above the table otherwise; and nowhere while there is nothing to draw.
	 */
	private void fitRing() {
		int[] widths = columnNeeds();
		for (int c = 0; c < widths.length; c++) {
			javax.swing.table.TableColumn col = table.getColumnModel().getColumn(c);
			if (col.getPreferredWidth() != widths[c]) col.setPreferredWidth(widths[c]);
		}
		boolean any = !ring.isEmpty();
		boolean panel = any && windowWidth.getAsInt() >= UIScale.scale(tau.ui.shell.ShellLayout.DOCK_FROM)
			&& ringFits(getWidth()) && getWidth() - UIScale.scale(RING_BESIDE) >= tableNeed(widths);
		tau.ui.orbit.RingMap.Placement want = panel ? tau.ui.orbit.RingMap.Placement.PANEL : tau.ui.orbit.RingMap.Placement.BAND;
		java.awt.Container now = ring.getParent();
		java.awt.Container should = panel ? ringBox : centre;
		boolean changed = ring.placement() != want || now != should || ringBox.isVisible() != panel || ring.isVisible() != any;
		if (!changed) return;
		ring.setPlacement(want);
		if (now != should) {
			if (now != null) now.remove(ring);
			if (panel) {
				ringBox.add(ring, BorderLayout.NORTH);
				ringBox.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 20));
			} else {
				centre.add(ring, BorderLayout.NORTH);
			}
		}
		ring.setBorder(panel ? null : BorderFactory.createEmptyBorder(0, 20, 8, 20));
		ringBox.setVisible(panel);
		ring.setVisible(any);
		revalidate();
		repaint();
	}

	/**
	 * Each column's widest header or cell, with its spacing. These become the
	 * columns' preferred widths, so the table shares out spare width on top of
	 * them and a long cell (an access grant) stays whole while the total fits.
	 */
	private int[] columnNeeds() {
		int[] widths = new int[table.getColumnCount()];
		for (int c = 0; c < widths.length; c++) {
			javax.swing.table.TableColumn col = table.getColumnModel().getColumn(c);
			javax.swing.table.TableCellRenderer hr = col.getHeaderRenderer() != null ? col.getHeaderRenderer()
				: table.getTableHeader().getDefaultRenderer();
			int w = hr.getTableCellRendererComponent(table, col.getHeaderValue(), false, false, -1, c).getPreferredSize().width;
			for (int r = 0; r < table.getRowCount(); r++) {
				w = Math.max(w, table.prepareRenderer(table.getCellRenderer(r, c), r, c).getPreferredSize().width);
			}
			widths[c] = w + table.getIntercellSpacing().width + UIScale.scale(8);
		}
		return widths;
	}

	/**
	 * The width the roster needs to show every cell whole: the columns' needs
	 * plus the scroll pane's insets. Beside the ring map the table keeps at
	 * least this much, so the map gives way first.
	 */
	int tableNeed() {
		return tableNeed(columnNeeds());
	}

	private int tableNeed(int[] widths) {
		int need = 0;
		for (int w : widths) need += w;
		java.awt.Insets in = scroll.getInsets();
		return need + in.left + in.right;
	}

	/** The acting principal, whose agents the ring map's inner ring holds. */
	public void setOwner(String owner) {
		if (java.util.Objects.equals(this.owner, owner)) return;
		this.owner = owner;
		activity = Activity.NONE;
		roomsByToken = java.util.Map.of();
		clearJobs();
		setRows(List.of(), null);
	}

	/** The orbit map, for tests. */
	public tau.ui.orbit.RingMap ring() {
		return ring;
	}

	/** Whether the orbit map is showing beside the table. */
	public boolean ringShown() {
		return ring.isVisible() && ringBox.isVisible() && ring.getParent() == ringBox;
	}

	/** Whether the orbit map is showing as a band above the table. */
	public boolean bandShown() {
		return ring.isVisible() && ring.getParent() == centre;
	}

	/** What your agents are doing, for the orbit map. */
	public void setActivity(Activity next) {
		activity = (next == null) ? Activity.NONE : next;
		updateRing();
		// The State column follows the open questions; rows updated, not replaced, so the selection stays.
		if (model.getRowCount() > 0) model.fireTableRowsUpdated(0, model.getRowCount() - 1);
	}

	/**
	 * A row's State column: "Waiting on you" while one of your agents has an
	 * open question, as the map (the same {@link #agentState}) and the sidebar
	 * say, else its run state.
	 */
	static String stateWords(Row row, Activity a) {
		if (row.kind() == Kind.OUTSIDE_MCP) return row.state();
		if (agentState(row.id(), a) == tau.ui.orbit.OrbitPainter.State.WAITING) return WAITING_ON_YOU;
		String status = status(row, a);
		return (status == null) ? row.state() : tau.AgentInfo.state(status);
	}

	/**
	 * An agent's run state as the venue names it now: what the activity being
	 * followed says, so the column keeps up while the screen is open, else what
	 * the row said when it was read. Null when neither names one.
	 */
	static String status(Row row, Activity a) {
		String live = a.runs().get(row.id());
		return (live != null) ? live : row.status();
	}

	/**
	 * The mark before an agent's state, in the State column here and in the
	 * header of its own page: a {@code Lucide} icon in a tone, chosen from the
	 * run state as the venue names it, never from the words shown for it.
	 */
	public record StateMark(String icon, tau.ui.components.Tone tone) {

		/** While one of your agents waits on your answer: the amber hourglass, as everywhere it waits on you. */
		static final StateMark WAITING = new StateMark("hourglass", tau.ui.components.Tone.WARNING);

		/** The mark for the venue's run state ({@code RUNNING}, {@code SLEEPING}, …); null for none or one with no mark. */
		public static StateMark of(String status) {
			if (status == null) return null;
			return switch (status) {
				case "RUNNING" -> new StateMark("loader-circle", tau.ui.components.Tone.ACCENT);
				case "SLEEPING" -> new StateMark("moon", tau.ui.components.Tone.MUTED);
				case "SUSPENDED" -> new StateMark("circle-pause", tau.ui.components.Tone.WARNING);
				case "TERMINATED" -> new StateMark("circle-x", tau.ui.components.Tone.MUTED);
				default -> null;
			};
		}
	}

	/** A row's mark in the State column, by the rule of {@link #stateWords}: waiting on you first, else its run state's. */
	static StateMark stateMark(Row row, Activity a) {
		if (row.kind() == Kind.OUTSIDE_MCP) return null;
		boolean waiting = agentState(row.id(), a) == tau.ui.orbit.OrbitPainter.State.WAITING;
		return waiting ? StateMark.WAITING : StateMark.of(status(row, a));
	}

	/**
	 * A planet chosen on the map: its row selected in the table (without taking
	 * the keyboard from the map), or its room opened.
	 */
	private void selectPlanet(tau.ui.orbit.OrbitPainter.Planet p) {
		selectRow(p);
		ring.setMarked(p.id());
		if (p.kind() == tau.ui.orbit.OrbitPainter.Kind.ROOM) host.openRoom(ownId(p));
	}

	/**
	 * A planet's id on the map: its kind and then the id it is known by (the
	 * agent id, the token's name, or the room's ID), so an agent, a token,
	 * and a room that share a name never share a planet. The name under the
	 * planet is still the display name.
	 */
	static String planetId(tau.ui.orbit.OrbitPainter.Kind kind, String id) {
		return kind.name().toLowerCase(java.util.Locale.ROOT) + ":" + id;
	}

	/** The id a planet is known by off the map: its agent id, token name, or room ID. */
	static String ownId(tau.ui.orbit.OrbitPainter.Planet p) {
		String id = p.id();
		return id.substring(id.indexOf(':') + 1);
	}

	/** The planet a row is drawn as, or null (Tau itself is the centre, not a planet). */
	private String planetFor(Row r) {
		if (r == null) return null;
		tau.ui.orbit.OrbitPainter.Kind want = (r.kind() == Kind.OUTSIDE_MCP) ? tau.ui.orbit.OrbitPainter.Kind.CLIENT
			: tau.ui.orbit.OrbitPainter.Kind.AGENT;
		String id = planetId(want, r.id());
		return (ring.model().planet(id) != null) ? id : null;
	}

	/**
	 * Selects the planet's row in the table, leaving the keyboard where it is.
	 * A room has no row, so for a room the table's selection clears: no agent's
	 * row stays chosen while the map marks the room.
	 */
	private void selectRow(tau.ui.orbit.OrbitPainter.Planet p) {
		if (p.kind() == tau.ui.orbit.OrbitPainter.Kind.ROOM) {
			fromMap = true;
			try {
				table.clearSelection();
			} finally {
				fromMap = false;
			}
			return;
		}
		Filter needed = (p.kind() == tau.ui.orbit.OrbitPainter.Kind.CLIENT) ? Filter.OUTSIDE : Filter.YOURS;
		if (filter != Filter.ALL && filter != needed) showFilter(Filter.ALL);
		for (int i = 0; i < model.rows.size(); i++) {
			Row r = model.rows.get(i);
			if (r.id().equals(ownId(p)) && (r.kind() == Kind.OUTSIDE_MCP) == (p.kind() == tau.ui.orbit.OrbitPainter.Kind.CLIENT)) {
				int v = table.convertRowIndexToView(i);
				fromMap = true;
				try {
					table.setRowSelectionInterval(v, v);
				} finally {
					fromMap = false;
				}
				table.scrollRectToVisible(table.getCellRect(v, 0, true));
				return;
			}
		}
	}

	/** An orbit's "+N": your agents or the connected tools in the table, or the Rooms screen for rooms. */
	private void showAll(tau.ui.orbit.OrbitPainter.Kind kind) {
		switch (kind) {
			case AGENT -> showFilter(Filter.YOURS);
			case CLIENT -> showFilter(Filter.OUTSIDE);
			case ROOM -> host.openRooms();
		}
	}

	private void showFilter(Filter f) {
		filter = f;
		JToggleButton t = tabButtons.get(f);
		if (t != null) t.setSelected(true);
		refilter();
	}

	/** Shows the rows of the filter labelled {@code label} ("All", "Yours", "Linked", "Connected"): for tests. */
	void showFilter(String label) {
		for (Filter f : Filter.values()) if (f.label.equals(label)) showFilter(f);
	}

	/** The selected row's id, for tests. */
	public String selectedId() {
		Row r = selected();
		return (r == null) ? null : r.id();
	}

	/**
	 * The map's planets: your agents but the main one (Tau, the centre) on the
	 * inner orbit, the connected tools on the middle one under their token's
	 * name, and your rooms on the outer one; each agent in the state the venue
	 * and the chat record for it.
	 */
	static tau.ui.orbit.OrbitPainter.Model orbitModel(List<Row> rows, String defaultId, String owner, Activity a) {
		List<tau.ui.orbit.OrbitPainter.Planet> planets = new ArrayList<>();
		List<tau.ui.orbit.OrbitPainter.Route> routes = new ArrayList<>();
		for (Row r : rows) {
			if (r.kind() == Kind.YOURS && !r.id().equals(defaultId)) {
				String key = (owner != null) ? owner + "/g/" + r.id() : (r.did() != null ? r.did() : r.id());
				tau.ui.orbit.OrbitPainter.State st = agentState(r.id(), a);
				String id = planetId(tau.ui.orbit.OrbitPainter.Kind.AGENT, r.id());
				String missing = (st == tau.ui.orbit.OrbitPainter.State.REFUSED) ? a.refused().get(r.id()) : null;
				planets.add(new tau.ui.orbit.OrbitPainter.Planet(id, r.name(), tau.ui.orbit.OrbitPainter.Kind.AGENT, st,
					r.grant() == null ? null : r.grant().toLowerCase(java.util.Locale.ROOT), key, null,
					(missing == null || missing.isBlank()) ? null : missing));
				if (st == tau.ui.orbit.OrbitPainter.State.ASKING) routes.add(new tau.ui.orbit.OrbitPainter.Route(id, 0, false));
			} else if (r.kind() == Kind.OUTSIDE_MCP) {
				String key = (r.did() != null) ? r.did() : "token/" + r.id();
				planets.add(new tau.ui.orbit.OrbitPainter.Planet(planetId(tau.ui.orbit.OrbitPainter.Kind.CLIENT, r.id()), r.name(),
					tau.ui.orbit.OrbitPainter.Kind.CLIENT,
					tau.ui.orbit.OrbitPainter.State.IDLE, "token " + r.id(), key, r.id(), null));
			}
		}
		for (RoomRef room : a.rooms()) {
			planets.add(new tau.ui.orbit.OrbitPainter.Planet(planetId(tau.ui.orbit.OrbitPainter.Kind.ROOM, room.id()), room.name(),
				tau.ui.orbit.OrbitPainter.Kind.ROOM,
				tau.ui.orbit.OrbitPainter.State.IDLE, room.isPublic() ? "public room" : "private room", "room/" + room.id(), null,
				null));
		}
		return new tau.ui.orbit.OrbitPainter.Model(planets, routes);
	}

	/**
	 * An agent's state: waiting on you first, then asked for help, then at
	 * work, then suspended, then refused (its last job, or Tau's request to it
	 * in the open chat, refused for a missing permission).
	 */
	static tau.ui.orbit.OrbitPainter.State agentState(String id, Activity a) {
		if (a.waiting().contains(id)) return tau.ui.orbit.OrbitPainter.State.WAITING;
		if (a.asking().contains(id)) return tau.ui.orbit.OrbitPainter.State.ASKING;
		String run = a.runs().get(id);
		if ("RUNNING".equals(run)) return tau.ui.orbit.OrbitPainter.State.WORKING;
		if ("SUSPENDED".equals(run)) return tau.ui.orbit.OrbitPainter.State.SUSPENDED;
		if (a.refused().containsKey(id)) return tau.ui.orbit.OrbitPainter.State.REFUSED;
		return tau.ui.orbit.OrbitPainter.State.IDLE;
	}

	/**
	 * {@code byKey}'s entries for {@code owner}'s own agents ({@code <owner>/g/<id>}), by agent id: the chat
	 * keys its refusals by colour key, and another Home's agent is not on this map.
	 */
	public static java.util.Map<String, String> yoursByKey(java.util.Map<String, String> byKey, String owner) {
		java.util.Map<String, String> out = new java.util.HashMap<>();
		if (byKey == null || owner == null) return out;
		String prefix = owner + "/g/";
		byKey.forEach((k, v) -> {
			if (k.startsWith(prefix) && k.length() > prefix.length()) out.put(k.substring(prefix.length()), v == null ? "" : v);
		});
		return out;
	}

	/** The most recent jobs read for refusals: an agent's last job is among them while it has worked lately. */
	static final int JOBS_READ = 200;

	/**
	 * Your agents whose last job was refused for a missing permission, by
	 * agent id, each with the permission ("" when the refusal names none):
	 * from {@code jobs}, oldest first. A later job that was not refused clears
	 * the agent. Jobs others started for you are left out, as the Jobs lanes
	 * leave them out of an agent's lane.
	 */
	static java.util.Map<String, String> jobRefusals(List<tau.JobList.Job> jobs) {
		java.util.Map<String, String> out = new java.util.HashMap<>();
		for (tau.JobList.Job j : jobs) {
			if (j.agent() == null || j.starter() == tau.JobList.Starter.OTHERS) continue;
			if (tau.ui.jobs.JobsScreen.mark(j) == tau.ui.orbit.JobLanes.Mark.REFUSED) {
				String ability = tau.ui.jobs.JobsScreen.refusedAbility(j);
				out.put(j.agent(), ability == null ? "" : ability);
			} else {
				out.remove(j.agent());
			}
		}
		return out;
	}

	/** {@code owner}'s jobs, watched while the screen is showing, for the agents whose last job was refused; null for none. */
	public void setJobs(covia.venue.Jobs jobs, String owner) {
		clearJobs();
		if (jobs == null) return;
		jobWatch = tau.ui.binding.Watcher.watch(this, jobs,
			index -> setJobRefusals(jobRefusals(tau.JobList.from(index, owner, 0, java.util.Set.of(), null, JOBS_READ))));
	}

	/** Stops watching the jobs and forgets their refusals, as when the principal changes or the app locks. */
	public void clearJobs() {
		if (jobWatch != null) jobWatch.close();
		jobWatch = null;
		setJobRefusals(java.util.Map.of());
	}

	/** The agents whose last job was refused, by agent id: what the job index says. */
	void setJobRefusals(java.util.Map<String, String> next) {
		java.util.Map<String, String> r = (next == null) ? java.util.Map.of() : java.util.Map.copyOf(next);
		if (r.equals(jobRefused)) return;
		jobRefused = r;
		updateRing();
	}

	private void updateRing() {
		ring.setModel(orbitModel(all, defaultId, owner, activity.withRefusals(jobRefused)));
		fitRing();
	}

	/** Replace the rows; {@code defaultId} is the standard agent, which can't be deleted. */
	public void setRows(List<Row> rows, String defaultId) {
		List<Row> agents = new ArrayList<>(), tools = new ArrayList<>();
		for (Row r : rows) (r.kind() == Kind.OUTSIDE_MCP ? tools : agents).add(r);
		this.tools = List.copyOf(tools);
		this.agents = List.copyOf(agents);
		this.defaultId = defaultId;
		showRows();
	}

	/**
	 * Replace the principal's own agents' rows, as {@link AgentRoster#agents}
	 * works them out from the lattice; the connected tools' rows stay.
	 * {@code defaultId} is the standard agent, which can't be deleted.
	 */
	public void setAgentRows(List<Row> agents, String defaultId) {
		// An agent's record changes with every step it takes; most changes leave its row as it was.
		if (agents.equals(this.agents) && java.util.Objects.equals(defaultId, this.defaultId)) return;
		this.agents = List.copyOf(agents);
		this.defaultId = defaultId;
		showRows();
	}

	/** Replace the connected tools' rows ({@link AgentRoster#tools}); the agents' rows stay. */
	public void setToolRows(List<Row> tools) {
		if (tools.equals(this.tools)) return;
		this.tools = List.copyOf(tools);
		showRows();
	}

	private void showRows() {
		List<Row> rows = new ArrayList<>(agents);
		rows.addAll(tools);
		this.all = List.copyOf(rows);
		// The selection is of an agent or a tool, not of a place in the table: it follows its row.
		Row was = selected();
		updateRing();
		refilter();
		fitRing();
		if (was != null) select(was.kind(), was.id());
	}

	private void select(Kind kind, String id) {
		for (int i = 0; i < model.rows.size(); i++) {
			Row r = model.rows.get(i);
			if (r.id().equals(id) && r.kind() == kind) {
				int at = table.convertRowIndexToView(i);
				table.getSelectionModel().setSelectionInterval(at, at);
				return;
			}
		}
	}

	/** Select the {@code r}th row on view: for tests. */
	void selectAt(int r) {
		int at = table.convertRowIndexToView(r);
		table.getSelectionModel().setSelectionInterval(at, at);
	}

	/** The rows on view, for tests. */
	public List<Row> visibleRows() {
		return model.rows;
	}

	/** What the State column shows for the {@code r}th row on view: for tests. */
	Object stateAt(int r) {
		return table.getValueAt(table.convertRowIndexToView(r), 3);
	}

	private void refilter() {
		List<Row> out = new ArrayList<>();
		for (Row r : all) {
			if (filter == Filter.YOURS && (r.kind() == Kind.OUTSIDE_MCP || r.kind() == Kind.LINKED)) continue;
			if (filter == Filter.LINKED && r.kind() != Kind.LINKED) continue;
			if (filter == Filter.OUTSIDE && r.kind() != Kind.OUTSIDE_MCP) continue;
			out.add(r);
		}
		model.rows = out;
		model.fireTableDataChanged();
		table.setRowHeight(UIScale.scale(Density.compact() ? 26 : 34));
		boolean sparse = all.size() <= 1 || (filter == Filter.OUTSIDE && out.isEmpty());
		bringIn.setVisible(sparse);
		// While it is all but empty the table hugs its rows, so the hint sits right under them.
		tableArea.removeAll();
		if (sparse) {
			table.setFillsViewportHeight(false);
			int h = table.getTableHeader().getPreferredSize().height + Math.max(1, out.size())
				* UIScale.scale(Density.compact() ? 26 : 34) + 4;
			scroll.setPreferredSize(new java.awt.Dimension(0, h));
			tableArea.add(scroll, BorderLayout.NORTH);
			JPanel below = new JPanel(new BorderLayout());
			below.setOpaque(false);
			below.add(foot(), BorderLayout.NORTH);
			tableArea.add(below, BorderLayout.CENTER);
		} else {
			table.setFillsViewportHeight(true);
			scroll.setPreferredSize(null);
			tableArea.add(scroll, BorderLayout.CENTER);
			tableArea.add(foot(), BorderLayout.SOUTH);
		}
		tableArea.revalidate();
		empty.setText(out.isEmpty() ? switch (filter) {
			case OUTSIDE -> "No connected agents yet. Add an agent, then Connected · MCP, to give one a named token.";
			case LINKED -> "No linked agents yet. A linked agent is one outside Tau that your Home reaches over A2A.";
			default -> "No agents yet.";
		} : " ");
	}

	private JPanel foot() {
		return (JPanel) bringIn.getParent();
	}

	private Row selected() {
		int r = table.getSelectedRow();
		return (r < 0) ? null : model.rows.get(table.convertRowIndexToModel(r));
	}

	/** The sources an agent can come from. Those that need the network say so. */
	JPopupMenu addMenu() {
		JPopupMenu menu = new JPopupMenu();
		JMenuItem here = new JMenuItem("Create here");
		here.setToolTipText("A new agent on this computer, with its own instructions and model");
		here.addActionListener(e -> host.createHere());
		menu.add(here);
		JMenuItem mcp = new JMenuItem("Connected · MCP: give it a named token");
		mcp.setIcon(Lucide.icon("cable", 14, Theme::muted));
		mcp.setToolTipText("For an agent you already use: a token with only the access you choose (Settings → Access)");
		mcp.addActionListener(e -> host.connectOutside());
		menu.add(mcp);
		JMenuItem a2a = new JMenuItem("Linked · A2A: link an agent…");
		a2a.setIcon(Lucide.icon("plug", 14, Theme::muted));
		a2a.setToolTipText("For an agent that lives outside Tau: your Home reaches it at its A2A address, with the key it gave you");
		a2a.addActionListener(e -> host.linkAgent());
		menu.add(a2a);
		JMenuItem peer = new JMenuItem("A peer's agent (coming)");
		peer.setEnabled(false);
		menu.add(peer);
		return menu;
	}

	/** The default action is the same by keyboard, double-click and menu. A token is never a local chat id. */
	private void activate(Row row) {
		switch (row.kind()) {
			case YOURS, VENUE, LINKED -> host.open(row);
			case OUTSIDE_MCP -> host.manageAccess(row);
		}
	}

	/** The roster's menu for {@code row}. */
	public JPopupMenu menuFor(Row row) {
		return menuFor(row, defaultId);
	}

	/** The sidebar and chat picker know the standard agent even before the roster has loaded. */
	public JPopupMenu menuFor(Row row, String standardId) {
		JPopupMenu menu = new JPopupMenu();
		if (row.kind() == Kind.OUTSIDE_MCP) {
			JMenuItem manage = new JMenuItem("Manage its access");
			manage.addActionListener(e -> activate(row));
			menu.add(manage);
			for (RoomRef room : roomsByToken.getOrDefault(row.id(), java.util.List.of())) {
				menu.add(EntityLink.room(room.id(), room.name(), host::openRoom).menuItem());
			}
		} else {
			JMenuItem open = new JMenuItem("Open");
			open.addActionListener(e -> activate(row));
			menu.add(open);
			JMenuItem info = new JMenuItem("Agent info");
			info.addActionListener(e -> host.info(row));
			menu.add(info);
			// A linked agent does its work elsewhere: what it may do here is nothing, so there is nothing to set.
			if (row.kind() != Kind.LINKED) {
				JMenuItem permissions = new JMenuItem("Permissions…");
				permissions.addActionListener(e -> host.permissions(row));
				menu.add(permissions);
			}
		}
		JMenuItem copy = new JMenuItem("Copy id");
		copy.addActionListener(e -> host.copy(row.id()));
		menu.add(copy);
		if (row.did() != null) {
			JMenuItem did = new JMenuItem("Copy Agent ID (DID)");
			did.addActionListener(e -> host.copy(row.did()));
			menu.add(did);
		}
		if (row.kind() == Kind.YOURS || row.kind() == Kind.LINKED) {
			menu.addSeparator();
			JMenuItem delete = new JMenuItem("Delete…");
			delete.setEnabled(!row.id().equals(standardId));
			delete.addActionListener(e -> {
				if (Dialogs.confirmDanger(this, "Delete agent", deleteQuestion(row))) host.delete(row);
			});
			menu.add(delete);
		}
		return menu;
	}

	/**
	 * What deleting {@code row} is asked with. A linked agent has no memory
	 * here, the agent itself goes on elsewhere, and its key is a secret of the
	 * owner's that deleting the agent leaves in place.
	 */
	static String deleteQuestion(Row row) {
		if (row.kind() == Kind.LINKED) {
			return "Delete " + row.name() + "? Its conversations here will be removed, and your agents can no longer reach it. "
				+ "The agent itself is not told, and its key stays in your Secrets until you delete it there. "
				+ "This can't be undone.";
		}
		return "Delete " + row.name() + "? Its conversations and memory will be removed. This can't be undone.";
	}

	private final class Model extends AbstractTableModel {
		List<Row> rows = List.of();

		@Override
		public int getRowCount() {
			return rows.size();
		}

		@Override
		public int getColumnCount() {
			return COLUMNS.length;
		}

		@Override
		public String getColumnName(int c) {
			return COLUMNS[c];
		}

		@Override
		public Object getValueAt(int r, int c) {
			Row row = rows.get(r);
			return switch (c) {
				case 0 -> row;
				case 1 -> row.role() != null ? row.kind().label + " · " + row.role() : row.kind().label;
				case 2 -> row.venue();
				case 3 -> stateWords(row, activity);
				default -> row.grant();
			};
		}
	}

	/**
	 * The agent cell: its generated mark (a pattern, never a face), its display
	 * name, and, muted in mono, the short fingerprint of its Agent ID. Ids stay
	 * one step away (Copy id, Agent info). A state leads with its {@linkplain
	 * #stateMark mark}. The rest is plain text on the card colour.
	 */
	private final class Cell extends DefaultTableCellRenderer {
		@Override
		public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus, int r,
				int c) {
			super.getTableCellRendererComponent(t, value, selected, focus, r, c);
			setIcon(null);
			if (value instanceof Row row) {
				String key = (row.did() != null) ? row.did() : row.kind() + ":" + row.id();
				setIcon(tau.ui.components.IdentityMark.icon(key, 20));
				setIconTextGap(UIScale.scale(8));
				setText(row.did() == null ? row.name()
					: "<html>" + Labels.escape(row.name()) + "&nbsp;&nbsp;<span style='font-family:monospace;color:"
						+ hex(Theme.muted()) + "'>" + Labels.escape(tau.ui.components.IdentityMark.fingerprint(row.did()))
						+ "</span></html>");
				setToolTipText(row.did() != null ? "Agent ID " + row.did() : null);
			}
			if (c == STATE_COLUMN) {
				StateMark mark = stateMark(model.rows.get(t.convertRowIndexToModel(r)), activity);
				if (mark != null) {
					setIcon(tau.ui.components.Lucide.icon(mark.icon(), 14, mark.tone()::colour));
					setIconTextGap(UIScale.scale(6));
				}
			}
			setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
			if (!selected) setBackground(Theme.card());
			setForeground(Theme.foreground());
			return this;
		}

		private String hex(java.awt.Color c) {
			return String.format("#%06X", c.getRGB() & 0xFFFFFF);
		}
	}
}
