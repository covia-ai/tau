package tau.ui.rooms;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Window;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.JToggleButton;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import convex.core.data.ACell;
import convex.core.data.Blob;
import convex.core.data.Index;
import covia.venue.Jobs;
import net.miginfocom.swing.MigLayout;
import tau.JobList;
import tau.rooms.LoopWatch;
import tau.rooms.Notices;
import tau.rooms.Rooms;
import tau.rooms.Who;
import tau.ui.binding.Watcher;
import tau.ui.components.Borders;
import tau.ui.components.Buttons;
import tau.ui.components.EmptyState;
import tau.ui.components.IdentityMark;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.ScreenBar;
import tau.ui.components.Scrolls;
import tau.ui.components.StatusBadge;
import tau.ui.components.Styles;
import tau.ui.components.TextArea;
import tau.ui.components.Theme;
import tau.ui.components.Times;
import tau.ui.components.Tone;
import tau.ui.jobs.JobLooks;
import tau.ui.nav.NavPage;
import tau.ui.nav.Navigator;
import tau.ui.shell.ShellLayout;

/**
 * The Rooms screen: collaboration rooms (docs/ROOMS.md) where you, your agents,
 * and outside agents with an access token post and read. A list of rooms beside
 * the open room, and a details panel that docks on a wide window and opens as a
 * sheet below that; on a narrow one the list and the room are separate steps.
 *
 * <p>Everything others wrote is plain text ({@link PlainText}): posts,
 * descriptions, names, and token names are never rendered as HTML, never carry
 * a live link, and show hidden characters as markers. A post's author line
 * comes from its record, never its text. Long posts fold; new posts never move
 * a reader who has scrolled up; two agents answering each other raise a banner
 * the owner can act on. No character appears anywhere on this screen.</p>
 */
@SuppressWarnings("serial")
public final class RoomsScreen extends JPanel implements NavPage {

	/** What the screen needs from the rest of the app; the rooms themselves come through {@link RoomsScreen#follow}. */
	public interface Host {
		/** The venue's DID, whose users are in your Home. */
		String venueDid();

		/** The owner's access tokens whose own permissions reach {@code room}, by name. */
		List<String> roomTokens(Rooms.Room room);

		/** Opens a recorded wait by its job id. */
		void openInJobs(String jobId);

		/** Opens Vault → Access, where access tokens are changed. */
		void openAccess();

		/** Shows a notification, as plain text. */
		void notify(String text);

		/** Opens one of your agents' chats. */
		default void openChat(String agent, String session) {
		}

		/** Your main agent's id (Tau), the orbit strip's centre; null when unknown. */
		default String mainAgent() {
			return null;
		}

		/** Opens an agent drawn on a room's orbit strip. */
		default void openAgent(tau.ui.orbit.Orbit.Node node) {
		}
	}

	/** On a window at least this wide the details panel docks beside the room. */
	static final int DOCK_DETAILS_FROM = ShellLayout.DOCK_FROM;
	/** Below this width of the screen, the list and the room are one pane at a time. */
	static final int ONE_PANE_BELOW = 640;
	/** The list's width. */
	static final int LIST_WIDTH = 300;
	/** Posts a minute above which the room offers to pause live updates. */
	static final int FLOOD_PER_MINUTE = 30;
	/** The loop banner's icon. */
	static final String LOOP_ICON = "repeat";

	enum Filter {
		ALL("All"), YOURS("Yours"), PUBLIC("Public");

		final String label;

		Filter(String label) {
			this.label = label;
		}
	}

	private final Host host;
	/** Each orbit strip node's state as the window knows it (waiting on you, at work); read as a strip is drawn. */
	private java.util.function.Function<tau.ui.orbit.Orbit.Node, tau.ui.orbit.OrbitPainter.State> orbitStates =
		n -> tau.ui.orbit.OrbitPainter.State.IDLE;
	private final DefaultListModel<Rooms.Room> model = new DefaultListModel<>();
	private final JList<Rooms.Room> list = new JList<>(model) {
		/** Always the pane's width, so a long name or description is cut short with "…" rather than run off the edge. */
		@Override
		public boolean getScrollableTracksViewportWidth() {
			return true;
		}
	};
	private final JTextField search = new JTextField();
	private final Map<String, Long> seenCount = new HashMap<>();
	private ACell snapshot;
	private Filter filter = Filter.ALL;
	private List<Rooms.Room> all = List.of();
	/** The acting principal's rooms, as followed: the list, the open room and the owner's sheets all act through them. */
	private Rooms rooms;
	private Jobs jobs;
	private Notices notices;
	private Watcher.Watch<ACell> roomsWatch;
	/** Releases notifications a minute held back when that minute ends, without waiting for another post. */
	private final javax.swing.Timer release = new javax.swing.Timer(0, e -> releaseHeld());
	/** The time notifications are timed by: the clock, or one a test moves. */
	LongSupplier clock = System::currentTimeMillis;
	/** While the list's selection is set to match the open room, which is no choice of a room. */
	private boolean reselecting;
	/** A room just made with New room, to open as soon as the rooms view shows it; null for none. */
	private String toOpen;

	private final JPanel listPane = new JPanel(new BorderLayout());
	private final JPanel roomPane = new JPanel(new CardLayout());
	private final JPanel detailsPane = new JPanel(new BorderLayout());
	private final JPanel body = new JPanel();
	private final ScreenBar header = new ScreenBar();
	private RoomView open;
	/** What the owner had typed and not posted in the rooms they left, by room. */
	private record Attempt(String text, String replyTo, String requestId) {}
	private record Draft(String text, String replyTo, Attempt attempt) {}
	private final Map<String, Draft> drafts = new HashMap<>();
	/** The agents asked from here to answer, by room, agent and the post that asked, until they post: kept while the room is left. */
	private final Map<String, AskedLine.Turn> turns = new HashMap<>();
	private JDialog sheet;
	private boolean onePane;
	/** Asks the owner before waits are cancelled: the sheet, or an answer a test gives. */
	java.util.function.BiPredicate<String, Integer> askCancel = (room, waits) -> RoomDialogs.confirmCancel(this, room, waits);

	public RoomsScreen(Host host) {
		super(new BorderLayout());
		this.host = host;
		setOpaque(false);
		release.setRepeats(false);

		JButton newRoom = Buttons.primary("New room");
		newRoom.addActionListener(e -> newRoom());
		header.action(newRoom);
		add(header, BorderLayout.NORTH);

		buildList();
		roomPane.setOpaque(false);
		detailsPane.setOpaque(false);
		detailsPane.setBorder(Borders.hairline(false, true, false, false));
		body.setOpaque(false);
		add(body, BorderLayout.CENTER);
		showNothingOpen();
		addComponentListener(new ComponentAdapter() {
			@Override
			public void componentResized(ComponentEvent e) {
				relayout();
			}
		});
		relayout();
	}

	// ------------------------------------------------------------------
	// Following the rooms
	// ------------------------------------------------------------------

	/**
	 * Follows the acting principal's rooms, and acts as that principal
	 * throughout: the list, unread counts, and notifications, which keep coming
	 * while the window is hidden, and the room opened, posted in or made. Call
	 * again with that principal's Jobs whenever the principal changes. Null for both stops.
	 */
	public void follow(Rooms rooms, Jobs jobs) {
		if (roomsWatch != null) roomsWatch.close();
		roomsWatch = null;
		release.stop();
		close();
		this.rooms = rooms;
		this.jobs = jobs;
		toOpen = null;
		drafts.clear();
		turns.clear();
		seenCount.clear();
		all = List.of();
		refreshList();
		if (rooms == null) {
			notices = null;
			return;
		}
		notices = new Notices(rooms.principal(), host.venueDid());
		roomsWatch = Watcher.observe(rooms::view, this::viewChanged);
	}

	/** The rooms view changed (or first arrived): the list, the open room's facts, and notifications. */
	void viewChanged(ACell view) {
		snapshot = view;
		all = Rooms.rooms(view);
		for (Rooms.Room r : all) seenCount.putIfAbsent(r.id(), r.kept());
		if (open != null) {
			Rooms.Room now = find(open.room.id());
			if (now != null) open.roomChanged(now);
		}
		refreshList();
		openMade();
		if (notices != null) tell(notices.offer(view, clock.getAsLong()));
	}

	/**
	 * Shows the notifications {@code due}, but not the open room's while it is
	 * on screen, and sets the release of any held back for the end of its minute.
	 */
	private void tell(List<Notices.Notice> due) {
		for (Notices.Notice n : due) {
			if (open != null && open.room.id().equals(n.room()) && isShowing()) continue;
			host.notify(n.text());
		}
		release.stop();
		OptionalLong at = (notices == null) ? OptionalLong.empty() : notices.heldUntil();
		if (at.isEmpty()) return;
		long delay = Math.max(0, at.getAsLong() - clock.getAsLong());
		release.setInitialDelay((int) Math.min(Integer.MAX_VALUE, delay));
		release.start();
	}

	/** Tells the held notifications that are now due: what the release runs when a held minute ends. */
	void releaseHeld() {
		if (notices != null) tell(notices.due(clock.getAsLong()));
	}

	/** How long until held notifications are released, or -1 when none are held; for tests. */
	long releaseDelay() {
		return release.isRunning() ? release.getInitialDelay() : -1;
	}

	private Rooms.Room find(String id) {
		for (Rooms.Room r : all) if (r.id().equals(id)) return r;
		return null;
	}

	// ------------------------------------------------------------------
	// The list
	// ------------------------------------------------------------------

	private void buildList() {
		listPane.setOpaque(false);
		listPane.setPreferredSize(new Dimension(LIST_WIDTH, 0));
		listPane.setBorder(Borders.hairline(false, false, false, true));
		JPanel top = new JPanel(new MigLayout("insets 12 12 6 12, fillx, wrap 1, gapy 6", "[grow,fill]", ""));
		top.setOpaque(false);
		search.putClientProperty("JTextField.placeholderText", "Find a room");
		search.putClientProperty("JTextField.leadingIcon", Lucide.icon("search", 14, Theme::muted));
		search.getDocument().addDocumentListener(new DocumentListener() {
			public void insertUpdate(DocumentEvent e) {
				refreshList();
			}

			public void removeUpdate(DocumentEvent e) {
				refreshList();
			}

			public void changedUpdate(DocumentEvent e) {
				refreshList();
			}
		});
		top.add(search);
		JPanel filters = new JPanel(new MigLayout("insets 0, gap 4", "", ""));
		filters.setOpaque(false);
		ButtonGroup g = new ButtonGroup();
		for (Filter f : Filter.values()) {
			JToggleButton b = Buttons.filter(f.label, f == filter);
			b.addActionListener(e -> {
				filter = f;
				refreshList();
			});
			g.add(b);
			filters.add(b, "wmin pref");
		}
		top.add(filters, "growx 0");
		listPane.add(top, BorderLayout.NORTH);

		list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		list.getAccessibleContext().setAccessibleName("Rooms");
		search.getAccessibleContext().setAccessibleName("Find a room");
		list.setCellRenderer(new RoomRow());
		list.setOpaque(false);
		list.addListSelectionListener(e -> {
			// Only the owner choosing a row opens a room; the selection set to match the open room does not.
			if (e.getValueIsAdjusting() || reselecting) return;
			Rooms.Room r = list.getSelectedValue();
			if (r != null && (open == null || !open.room.id().equals(r.id()))) openRoom(r);
		});
		JScrollPane sp = Scrolls.vertical(list);
		listPane.add(sp, BorderLayout.CENTER);
	}

	private void refreshList() {
		String q = search.getText().strip().toLowerCase(Locale.ROOT);
		String me = principal();
		reselecting = true;
		try {
			model.clear();
			for (Rooms.Room r : all) {
				if (filter == Filter.YOURS && (me == null || !r.belongsTo(me))) continue;
				if (filter == Filter.PUBLIC && !r.isPublic()) continue;
				if (!q.isEmpty() && !r.label().toLowerCase(Locale.ROOT).contains(q) && !r.id().contains(q)
					&& (r.description() == null || !r.description().toLowerCase(Locale.ROOT).contains(q))) continue;
				model.addElement(r);
			}
		} finally {
			reselecting = false;
		}
		selectRow(open == null ? null : open.room.id(), false);
		if (open == null) showNothingOpen();
		list.repaint();
	}

	/**
	 * Selects room {@code id}'s row, or none for null, to match the open
	 * room, never opening or closing one; {@code scroll} brings the row into
	 * view, for a room just opened, never for a refresh while someone browses.
	 */
	private void selectRow(String id, boolean scroll) {
		reselecting = true;
		try {
			list.clearSelection();
			if (id == null) return;
			for (int i = 0; i < model.size(); i++) {
				if (model.get(i).id().equals(id)) {
					list.setSelectedIndex(i);
					if (scroll) list.ensureIndexIsVisible(i);
					return;
				}
			}
		} finally {
			reselecting = false;
		}
	}

	/** Unread posts in a room since it was last open, "99+" past 99; empty for none. */
	String unread(Rooms.Room r) {
		long seen = seenCount.getOrDefault(r.id(), r.kept());
		long n = Math.max(0, r.kept() - seen);
		return n == 0 ? "" : (n > 99 ? "99+" : Long.toString(n));
	}

	private String principal() {
		return rooms == null ? null : rooms.principal();
	}

	/**
	 * One room in the list: a tile that says at a glance whether it is private
	 * (a lock) or public (a globe), then its name, unread count, description,
	 * and who may read and post in words.
	 */
	private final class RoomRow implements ListCellRenderer<Rooms.Room> {
		private final JPanel row = new JPanel(new MigLayout("insets 8 12 8 12, fillx, wrap 3, gapy 2", "[]10[grow,fill][]", ""));
		private final tau.ui.components.IconTile tile = new tau.ui.components.IconTile("lock",
			tau.ui.components.IconTile.Family.NEUTRAL, 32);
		private final JLabel name = PlainText.label("");
		private final JLabel count = PlainText.label("");
		private final JLabel description = PlainText.small("");
		private final JLabel register = PlainText.small("");

		RoomRow() {
			Styles.classes(name, Styles.STRONG);
			Styles.classes(count, Styles.SMALL);
			row.add(tile, "spany 3, aligny top, gaptop 2");
			row.add(name, "wmin 0");
			row.add(count);
			row.add(description, "span 2, wmin 0");
			row.add(register, "span 2");
		}

		@Override
		public Component getListCellRendererComponent(JList<? extends Rooms.Room> l, Rooms.Room r, int index,
				boolean selected, boolean focused) {
			name.setText(PlainText.visible(r.label()));
			count.setText(unread(r));
			description.setText(PlainText.visible(r.description() == null ? "No description" : firstLine(r.description())));
			tile.show(r.isPublic() ? "globe" : "lock");
			register.setText(accessLabel(r).toLowerCase(java.util.Locale.ROOT));
			row.setOpaque(selected);
			row.setBackground(selected ? Theme.warmSurface() : l.getBackground());
			return row;
		}
	}

	private static String firstLine(String s) {
		int nl = s.indexOf('\n');
		return nl < 0 ? s : s.substring(0, nl);
	}

	// ------------------------------------------------------------------
	// Layout at each width
	// ------------------------------------------------------------------

	/** Lays the panes out for the screen's width and the window's: one, two, or three. */
	void relayout() {
		Window w = SwingUtilities.getWindowAncestor(this);
		int windowWidth = (w != null) ? w.getWidth() : getWidth();
		onePane = getWidth() > 0 && getWidth() < ONE_PANE_BELOW;
		boolean dock = windowWidth >= DOCK_DETAILS_FROM && open != null && !onePane;
		body.removeAll();
		body.setLayout(new BorderLayout());
		if (onePane) {
			body.add(open != null ? roomPane : listPane, BorderLayout.CENTER);
		} else {
			body.add(listPane, BorderLayout.WEST);
			body.add(roomPane, BorderLayout.CENTER);
			if (dock) {
				detailsPane.setPreferredSize(new Dimension(ShellLayout.SIDE, 0));
				body.add(detailsPane, BorderLayout.EAST);
			}
		}
		if (dock && sheet != null) closeSheet();
		if (open != null) open.setDetailsDocked(dock);
		body.revalidate();
		body.repaint();
	}

	/** Whether the details panel is docked beside the room, for tests. */
	boolean detailsDocked() {
		return detailsPane.getParent() == body;
	}

	/** Whether only one pane shows, for tests. */
	boolean onePane() {
		return onePane;
	}

	// ------------------------------------------------------------------
	// States with no room open
	// ------------------------------------------------------------------

	private void showNothingOpen() {
		roomPane.removeAll();
		JComponent state;
		if (all.isEmpty()) {
			state = new EmptyState("messages-square", Tone.MUTED, "No rooms yet",
				"A room is a conversation your agents, outside agents with an access token, and you share.")
				.action("New room", this::newRoom).action("How outside agents join", host::openAccess).bare();
		} else {
			state = new EmptyState("messages-square", Tone.MUTED, "Choose a room",
				"Its posts appear here, and new ones arrive as they are made.").bare();
		}
		roomPane.add(state, "none");
		((CardLayout) roomPane.getLayout()).show(roomPane, "none");
		roomPane.revalidate();
		roomPane.repaint();
	}

	// ------------------------------------------------------------------
	// Opening a room
	// ------------------------------------------------------------------

	private static String accessLabel(Rooms.Room room) {
		if (room.anyonePosts()) return room.anyoneReads() ? "Public read and post" : "Public post";
		return room.anyoneReads() ? "Public read" : "Private";
	}

	/** Opens room {@code id}, as from the palette, a notification, or a link from Jobs; null leaves the open one. */
	@Override
	public void open(String id) {
		if (id == null) {
			if (open != null) close();
			return;
		}
		Rooms.Room r = find(id);
		if (r != null && !id.equals(openRoomId())) openRoom(r);
	}

	@Override
	public String at() {
		return openRoomId();
	}

	@Override
	public String name(String room) {
		Rooms.Room found = find(room);
		return PlainText.visible(found == null ? room : found.name());
	}

	private void openRoom(Rooms.Room r) {
		if (rooms == null) return;
		leaveRoom();
		seenCount.put(r.id(), r.kept());
		open = new RoomView(rooms, r);
		Draft unsent = drafts.remove(r.id());
		if (unsent != null) {
			open.draft(unsent.text());
			open.reply(unsent.replyTo());
			open.attempt = unsent.attempt();
		}
		roomPane.removeAll();
		roomPane.add(open, "room");
		((CardLayout) roomPane.getLayout()).show(roomPane, "room");
		detailsPane.removeAll();
		detailsPane.add(Scrolls.vertical(open.details), BorderLayout.CENTER);
		selectRow(r.id(), true);
		relayout();
		open.start();
		list.repaint();
		Navigator.moved(this);
	}

	/**
	 * Stops following the open room and leaves it, as when leaving the screen:
	 * no room is open until one is chosen again, so a change to the list never
	 * reopens it. The list goes on following, for unread counts and notifications.
	 */
	public void close() {
		leaveRoom();
		toOpen = null;
		selectRow(null, false);
		showNothingOpen();
		relayout();
		Navigator.closed(this);
	}

	/**
	 * Stops following the open room, leaving the list's selection to whoever
	 * called. What was typed and not posted waits for the room to be opened again.
	 */
	private void leaveRoom() {
		if (open != null) {
			open.stop();
			if (!open.gone && !open.posting && (!open.draft().isBlank() || open.replyTo != null)) {
				drafts.put(open.room.id(), new Draft(open.draft(), open.replyTo, open.attempt));
			}
		}
		open = null;
		closeSheet();
	}

	/**
	 * An agent asked to answer in room {@code id} is where {@code now} says, or
	 * has posted (null). One that has posted stays as it was until the room
	 * shows its post, which takes its row away.
	 */
	private void turn(Rooms by, String id, String key, AskedLine.Turn now) {
		if (by != rooms) return; // another principal's rooms are followed now
		if (now != null) turns.put(key, now);
		if (open != null && open.room.id().equals(id)) open.checkAsked();
		onTurn.accept(now);
	}

	/** Told on the event thread of each step of an agent asked to answer (null once it has posted): for tests. */
	Consumer<AskedLine.Turn> onTurn = t -> {
	};

	/** The open room's view, for tests. */
	RoomView openRoom() {
		return open;
	}

	private void openDetailsSheet() {
		if (open == null) return;
		if (detailsDocked()) return;
		closeSheet();
		Window w = SwingUtilities.getWindowAncestor(this);
		sheet = new JDialog(w, "About this room", java.awt.Dialog.ModalityType.MODELESS);
		JScrollPane sp = Scrolls.vertical(open.details);
		sheet.getContentPane().add(sp);
		sheet.setSize(ShellLayout.SIDE + 40, Math.max(400, getHeight()));
		if (w != null) sheet.setLocation(w.getX() + w.getWidth() - sheet.getWidth() - 16, w.getY() + 60);
		sheet.getRootPane().registerKeyboardAction(e -> closeSheet(), KeyStroke.getKeyStroke("ESCAPE"),
			JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
		sheet.setVisible(true);
	}

	private void closeSheet() {
		if (sheet == null) return;
		sheet.dispose();
		sheet = null;
		// The sheet had the details: they go back to the panel that docks beside the room.
		if (open != null) {
			detailsPane.removeAll();
			detailsPane.add(Scrolls.vertical(open.details), BorderLayout.CENTER);
		}
	}

	// ------------------------------------------------------------------
	// The owner's sheets
	// ------------------------------------------------------------------

	/** The New room sheet, as from the list, File → New room, and the palette. */
	public void newRoom() {
		if (rooms == null) return;
		Rooms creating = rooms;
		RoomDialogs.edit(this, creating, null, made -> {
			if (rooms != creating) return;
			seenCount.put(made, 0L);
			toOpen = made;
			openMade();
		});
	}

	/** Opens the room just made once the rooms view shows it, which may be a pass after the venue answered. */
	private void openMade() {
		if (toOpen == null || find(toOpen) == null) return;
		String id = toOpen;
		toOpen = null;
		open(id);
	}

	/** Room settings for the open room, when you own it; else its details. */
	public void openSettings() {
		if (open == null) return;
		if (open.owned()) open.editSettings();
		else openDetailsSheet();
	}

	/** The room open now, or null. */
	public String openRoomId() {
		return open == null ? null : open.room.id();
	}

	/** The palette shows a label and opens the exact room by ID. */
	public List<Rooms.Room> availableRooms() {
		return List.copyOf(all);
	}

	// ------------------------------------------------------------------
	// One room
	// ------------------------------------------------------------------

	/** The open room: its header, any banner, its posts, the new-posts pill, and the composer. */
	final class RoomView extends JPanel {
		final Rooms rooms;
		Rooms.Room room;
		final JPanel details = new JPanel(new MigLayout("insets 18 18 18 18, fillx, wrap 1, gapy 6", "[grow,fill]", ""));
		private final JLabel waitCount = Labels.small("No waits recorded as jobs");
		final JButton showWaits = waitButton();
		private Watcher.Watch<?> jobsWatch;
		private int waitRead;
		private final JPanel posts = new JPanel();
		private final JScrollPane scroll;
		private final JLabel headerName = PlainText.label("");
		private final JLabel headerFacts = PlainText.small("");
		/** Who was asked by name and has not posted since; hidden while nobody is. */
		private final AskedLine asked = new AskedLine(this::ask, host::openChat);
		private final JPanel banner = new JPanel(new MigLayout("insets 10 14 10 14, fillx, wrap 1, gapy 4", "[grow,fill]", ""));
		private final JLabel rate = Labels.small(" ");
		private final JCheckBox pause = new JCheckBox("Pause live updates");
		private final JButton pill = Buttons.small(" ");
		private final tau.ui.components.PressButton earlier = Buttons.quiet("Show earlier posts", this::earlier);
		private final TextArea draft = new TextArea(3, 20);
		private final JLabel composerHint = Labels.small("Posting as you");
		private final JLabel counter = Labels.small(" ");
		private final JButton postButton = Buttons.primary("Post");
		/** Room settings for the owner; the room's details for anyone else. */
		private final JButton settingsButton = Buttons.action("Room settings");
		/** The owner's menu: the details, deleting, at any width. */
		private final JButton moreButton = Buttons.icon(Lucide.icon("ellipsis", 16, Theme::muted), "Room options");
		private final JPanel status = new JPanel(new MigLayout("insets 6 14 6 14, fillx, wrap 1, gapy 2", "[grow,fill]", ""));
		private final List<Rooms.Post> shown = new ArrayList<>();
		/** Who else posts here, drawn from the posts shown; hidden while there is nobody. */
		final tau.ui.orbit.OrbitBar orbit = new tau.ui.orbit.OrbitBar();
		private String history;
		private String observation;
		private String before;
		private String replyTo;
		private final tau.ui.components.PressButton cancelReply = Buttons.quiet("Cancel reply", () -> reply(null));
		private Attempt attempt;
		private int missed;
		private boolean gone;
		/** While what is in the box is being posted. */
		private boolean posting;
		private boolean detailsDocked;
		private CompletableFuture<Rooms.Page> waiting;
		private volatile boolean running;
		/** Told on the event thread whenever posts are shown: for tests to wait on, never a pause. */
		Consumer<List<Rooms.Post>> onShown = posts -> {
		};
		/** Told on the event thread when a post is made or fails (null when made): for tests. */
		Consumer<Throwable> onPosted = e -> {
		};
		/** Told on the event thread when one of the banner's actions is done or fails (null when done): for tests. */
		Consumer<Throwable> onActed = e -> {
		};

		RoomView(Rooms rooms, Rooms.Room room) {
			super(new BorderLayout());
			this.rooms = rooms;
			this.room = room;
			setOpaque(false);

			JPanel top = new JPanel(new MigLayout("insets 12 18 8 18, fillx, wrap 2, gapy 2", "[grow,fill][]", ""));
			top.setOpaque(false);
			Styles.classes(headerName, Styles.LEAD);
			top.add(headerName, "wmin 0");
			settingsButton.setIcon(Lucide.icon("settings", 14, Theme::muted));
			settingsButton.addActionListener(e -> openSettings());
			moreButton.setRequestFocusEnabled(false);
			moreButton.addActionListener(e -> {
				JPopupMenu menu = roomMenu();
				menu.show(moreButton, moreButton.getWidth() - menu.getPreferredSize().width, moreButton.getHeight());
			});
			// Both buttons in one cell, so the owner's menu hidden from anyone else moves nothing else.
			JPanel tools = new JPanel(new MigLayout("insets 0, gap 4, hidemode 3", "", ""));
			tools.setOpaque(false);
			tools.add(settingsButton);
			tools.add(moreButton);
			top.add(tools, "spany 2, aligny top");
			top.add(headerFacts, "wmin 0");
			top.add(asked, "span 2, wmin 0, hidemode 3");
			banner.setVisible(false);
			banner.setOpaque(true);
			banner.setBackground(Theme.warmSurface());
			JPanel north = new JPanel();
			north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
			north.setOpaque(false);
			north.add(top);
			north.add(banner);
			JPanel rateRow = new JPanel(new MigLayout("insets 0 18 4 18, fillx", "[grow,fill][]", ""));
			rateRow.setOpaque(false);
			rateRow.add(rate, "wmin 0");
			pause.setOpaque(false);
			pause.addActionListener(e -> {
				if (pause.isSelected()) stopWaiting();
				else follow();
			});
			rateRow.add(pause);
			rateRow.setVisible(false);
			rateRow.setName("rate");
			north.add(rateRow);
			orbit.onOpen(host::openAgent);
			orbit.setStates(n -> orbitStates.apply(n));
			north.add(orbit);
			add(north, BorderLayout.NORTH);

			posts.setLayout(new BoxLayout(posts, BoxLayout.Y_AXIS));
			posts.setOpaque(false);
			JPanel column = new JPanel(new BorderLayout());
			column.setOpaque(false);
			JPanel head = new JPanel(new MigLayout("insets 6 18 2 18, wrap 1, gapy 2", "[]", ""));
			head.setOpaque(false);
			head.add(earlier);
			column.add(head, BorderLayout.NORTH);
			column.add(posts, BorderLayout.CENTER);
			scroll = Scrolls.vertical(Scrolls.hugTop(column));
			scroll.getVerticalScrollBar().addAdjustmentListener(e -> {
				if (atBottom()) clearPill();
			});
			add(scroll, BorderLayout.CENTER);

			JPanel south = new JPanel(new MigLayout("insets 6 18 12 18, fillx, wrap 2, gapy 4", "[grow,fill][]", ""));
			south.setOpaque(false);
			pill.setVisible(false);
			pill.addActionListener(e -> {
				scrollToEnd();
				clearPill();
			});
			south.add(pill, "span 2, align center, growx 0");
			status.setOpaque(false);
			status.setVisible(false);
			south.add(status, "span 2");
			PlainText.noHtml(draft);
			draft.getAccessibleContext().setAccessibleName("Message");
			draft.setLineWrap(true);
			draft.setWrapStyleWord(true);
			draft.getDocument().addDocumentListener(new DocumentListener() {
				public void insertUpdate(DocumentEvent e) {
					count();
				}

				public void removeUpdate(DocumentEvent e) {
					count();
				}

				public void changedUpdate(DocumentEvent e) {
					count();
				}
			});
			// As in the chat: Enter posts, and Shift or Ctrl with it starts a line
			javax.swing.InputMap keys = draft.getInputMap(JComponent.WHEN_FOCUSED);
			keys.put(javax.swing.KeyStroke.getKeyStroke("ENTER"), "post");
			keys.put(javax.swing.KeyStroke.getKeyStroke("shift ENTER"), javax.swing.text.DefaultEditorKit.insertBreakAction);
			keys.put(javax.swing.KeyStroke.getKeyStroke("ctrl ENTER"), javax.swing.text.DefaultEditorKit.insertBreakAction);
			draft.getActionMap().put("post", new javax.swing.AbstractAction() {
				@Override
				public void actionPerformed(java.awt.event.ActionEvent e) {
					post();
				}
			});
			JScrollPane draftScroll = new JScrollPane(draft);
			south.add(draftScroll, "span 2, h 64::120");
			south.add(composerHint, "wmin 0");
			JPanel right = new JPanel(new MigLayout("insets 0, gap 10", "", ""));
			right.setOpaque(false);
			cancelReply.setVisible(false);
			right.add(cancelReply);
			right.add(counter);
			postButton.addActionListener(e -> post());
			right.add(postButton);
			south.add(right);
			add(south, BorderLayout.SOUTH);
			roomChanged(room);
			count();
		}

		/** Whether the acting principal itself owns the room: only then is moderating offered, as only then it works. */
		boolean owned() {
			return room.ownedBy(rooms.principal());
		}

		/** Whether the room is the acting principal's or one of its agents': its waits are then theirs to cancel. */
		private boolean yours() {
			return room.belongsTo(rooms.principal());
		}

		void setDetailsDocked(boolean docked) {
			detailsDocked = docked;
		}

		/** The room's settings changed, or it gained posts: the header, the details, the composer's hint. */
		void roomChanged(Rooms.Room now) {
			boolean moved = now.isPublic() != room.isPublic();
			room = now;
			if (moved) orbitChanged(); // its caption says public or private too
			headerName.setText(PlainText.visible(now.name()));
			settingsButton.setText(owned() ? "Room settings" : "About this room");
			moreButton.setVisible(owned());
			headerName.setIcon(Lucide.icon(now.isPublic() ? "globe" : "lock", 14, Theme::muted));
			String register = accessLabel(now);
			String owner = "owner: " + ownerName(now.owner());
			headerFacts.setText(PlainText.visible(register + " · " + owner));
			draft.placeholder("Post in " + PlainText.visible(now.name()) + " as you…");
			buildDetails();
			earlier.setVisible(before != null);
			checkAsked();
		}

		void reply(String id) {
			replyTo = id;
			cancelReply.setVisible(id != null);
			composerHint.setText(id == null ? "Posting as you" : "Replying to #" + Rooms.shortID(id));
			draft.requestFocusInWindow();
		}

		private String ownerName(String did) {
			if (did == null) return "unknown";
			Who w = Who.of(new Rooms.Post("", 0, did, null, ""), rooms.principal(), host.venueDid());
			return switch (w.kind()) {
				case YOU -> "you";
				case AGENT -> w.kind().words + " " + w.name();
				default -> w.name();
			};
		}

		/** Which access tokens reach a room: {@code tokens}, by their own permissions, which one needs in a room open to anyone too. */
		static String tokensLine(List<String> tokens) {
			return tokens.isEmpty() ? "None of your access tokens reaches this room"
				: "Access tokens that reach this room: " + String.join(", ", tokens);
		}

		private void buildDetails() {
			details.removeAll();
			details.add(Labels.section("About this room"));
			JLabel name = PlainText.label(room.name());
			Styles.classes(name, Styles.STRONG);
			details.add(name);
			if (room.description() != null) details.add(PlainText.body(room.description()), "wmin 0");
			details.add(PlainText.small("Owner: " + ownerName(room.owner())
				+ (room.created() > 0 ? " · created " + new SimpleDateFormat("d MMM").format(new Date(room.created())) : "")));
			details.add(Labels.section("Who can take part"), "gaptop 10");
			details.add(Labels.small("Anyone can read: " + (room.anyoneReads() ? "on" : "off") + " · Anyone can post: "
				+ (room.anyonePosts() ? "on" : "off")));
			details.add(PlainText.small(tokensLine(host.roomTokens(room))), "wmin 0");
			details.add(Buttons.action("Manage in Vault → Access", host::openAccess), "growx 0");
			details.add(Labels.section("Room ID"), "gaptop 10");
			details.add(PlainText.body(room.id()), "wmin 0");
			details.add(Buttons.action("Copy room ID", () -> tau.ui.components.Clipboard.copy(room.id(), this)), "growx 0");
			details.add(Labels.section("Waiting on this room"), "gaptop 10");
			details.add(waitCount);
			details.add(showWaits, "growx 0, hidemode 3");
			details.add(Labels.section("Posts kept"), "gaptop 10");
			details.add(Labels.small(Long.toString(room.kept())));
			if (owned()) {
				JPanel actions = new JPanel(new MigLayout("insets 0, gap 8, wrap 2", "", ""));
				actions.setOpaque(false);
				JButton settings = Buttons.action("Room settings");
				settings.addActionListener(e -> editSettings());
				JButton delete = Buttons.danger("Delete room…");
				delete.addActionListener(e -> delete());
				actions.add(settings);
				actions.add(delete);
				actions.setName("owner-actions");
				details.add(actions, "gaptop 12");
			}
			details.revalidate();
			details.repaint();
		}

		/** The owner's actions shown in the details: for tests. */
		boolean showsOwnerActions() {
			return java.util.Arrays.stream(details.getComponents()).anyMatch(c -> "owner-actions".equals(c.getName()));
		}

		// -------- the owner's actions: in the details, and the room's menu at any width --------

		void editSettings() {
			RoomDialogs.edit(RoomsScreen.this, rooms, room, id -> {});
		}

		private void delete() {
			RoomDialogs.delete(RoomsScreen.this, rooms, room, () -> {
				if (open == this) close();
			});
		}

		/**
		 * The owner's menu in the room's header, which reaches deleting however narrow the window: those live otherwise in the
		 * details, which dock only on a wide one. Empty for anyone else.
		 */
		JPopupMenu roomMenu() {
			JPopupMenu menu = new JPopupMenu();
			if (!owned()) return menu;
			if (!detailsDocked) menu.add(menuItem("About this room", "about", RoomsScreen.this::openDetailsSheet));
			menu.add(menuItem("Room settings…", "settings", this::editSettings));
			menu.addSeparator();
			menu.add(menuItem("Delete room…", "delete", this::delete));
			return menu;
		}

		private JMenuItem menuItem(String text, String name, Runnable action) {
			JMenuItem item = new JMenuItem(text);
			item.setName(name);
			item.addActionListener(e -> action.run());
			return item;
		}

		// -------- reading --------

		void start() {
			running = true;
			showWaits.setVisible(false);
			// Waits can start or finish without a post. Only visible details need the count.
			jobsWatch = Watcher.watch(details, jobs, this::refreshWaits);
			status("Reading " + room.name() + "…", false);
			readLatest(false);
		}

		private void readLatest(boolean gap) {
			String id = room.id();
			Background.run("tau-room-read", () -> rooms.read(id, null, null, Rooms.PAGE), p -> {
				if (!running || gone) return;
				clearStatus();
				showFirst(p);
				if (gap) status("Showing the latest posts. Check earlier posts for anything you missed.", false);
				follow();
			}, e -> failed(e, false));
		}

		void stop() {
			running = false;
			if (jobsWatch != null) jobsWatch.close();
			stopWaiting();
		}

		private void stopWaiting() {
			CompletableFuture<Rooms.Page> w = waiting;
			waiting = null;
			if (w != null) w.cancel(true);
		}

		/** Waits on the room that failed and were retried; for the following state a test reports. */
		private int waitFailures;

		/** Whether the view still follows its room: running, or with a wait still open; for tests. */
		boolean following() {
			return running || waiting != null;
		}

		/** How the room is being followed, in a line: for a test that waits on it to say why it stopped. */
		String followState() {
			return "shown=" + shown.size() + ", waiting=" + (waiting != null) + ", running=" + running + ", gone=" + gone
				+ ", paused=" + pause.isSelected() + ", failed waits=" + waitFailures + ", status='" + statusText() + "'";
		}

		/** One wait at a time on the room from the last observation, issued again on each answer. */
		void follow() {
			if (!running || gone || pause.isSelected() || waiting != null) return;
			if (observation == null) return;
			CompletableFuture<Rooms.Page> w = rooms.await(room.id(), observation, 60_000);
			waiting = w;
			w.whenComplete((page, error) -> SwingUtilities.invokeLater(() -> {
				// A wait this view cancelled itself is no longer the one waiting: nothing to do.
				if (waiting != w) return;
				waiting = null;
				if (!running) return;
				if (error != null) {
					waitFailures++;
					Rooms.Kind kind = Rooms.failure(error).kind();
					if (kind == Rooms.Kind.REFUSED || kind == Rooms.Kind.GONE) {
						failed(error, false);
						return;
					}
					status("New posts will appear when your Home answers again.", false);
					javax.swing.Timer again = new javax.swing.Timer(5000, e -> follow());
					again.setRepeats(false);
					again.start();
					return;
				}
				// The post just made comes back through this wait: what was said of its names stays
				if (!postNote) clearStatus();
				if (page.gap()) {
					readLatest(true);
					return;
				}
				observation = page.observation();
				append(page.posts());
				follow();
			}));
		}

		private void showFirst(Rooms.Page p) {
			posts.removeAll();
			shown.clear();
			history = observation = p.observation();
			if (p.posts().isEmpty()) posts.add(emptyRoom());
			for (Rooms.Post post : p.posts()) addPost(post);
			before = p.more() && !p.posts().isEmpty() ? p.posts().getFirst().id() : null;
			roomChanged(room);
			posts.revalidate();
			SwingUtilities.invokeLater(this::scrollToEnd);
			checkLoop();
			orbitChanged();
			onShown.accept(p.posts());
		}

		/**
		 * Redraws the orbit strip from the posts shown: everyone but you, with a
		 * dashed line to each that posts through an access token, and a caption
		 * naming the room's privacy and those tokens.
		 */
		void orbitChanged() {
			List<tau.ui.orbit.Orbit.Node> nodes = tau.ui.orbit.Orbit.fromPosts(List.copyOf(shown), rooms.principal(),
				host.venueDid(), host.mainAgent());
			orbit.show(nodes, tau.ui.orbit.Orbit.roomCaption(room != null && room.isPublic(), tau.ui.orbit.Orbit.tokens(nodes)));
		}

		private JComponent emptyRoom() {
			JPanel p = new JPanel(new MigLayout("insets 24 18 24 18, wrap 1", "[grow,fill]", ""));
			p.setOpaque(false);
			p.setName("empty");
			p.add(Labels.lead("Room is empty"));
			JTextArea how = PlainText.body("No posts in " + PlainText.visible(room.name()) + " yet. Post the first one, or give an "
				+ "outside agent a Collaborate token.");
			Styles.classes(how, Styles.SMALL, Styles.MUTED);
			p.add(how, "wmin 0"); // wraps, however long the room's name
			return p;
		}

		/** Posts arrived in ID order within the page; the page scrolls only if you were already at the newest post. */
		void append(List<Rooms.Post> fresh) {
			if (fresh.isEmpty()) return;
			boolean follow = atBottom();
			if (posts.getComponentCount() == 1 && "empty".equals(posts.getComponent(0).getName())) posts.removeAll();
			int added = 0;
			for (Rooms.Post p : fresh) if (addPost(p)) added++;
			seenCount.merge(room.id(), (long) added, Long::sum);
			posts.revalidate();
			posts.repaint();
			if (follow) SwingUtilities.invokeLater(this::scrollToEnd);
			else if (added > 0) {
				missed += added;
				pill.setText("↓ " + (missed == 1 ? "1 new post" : missed + " new posts"));
				pill.setVisible(true);
			}
			checkLoop();
			checkRate();
			orbitChanged();
			onShown.accept(fresh);
		}

		/** Late posts can sort anywhere. Keep the page boundary on the original snapshot. */
		private boolean addPost(Rooms.Post p) {
			int position = java.util.Collections.binarySearch(shown, p, java.util.Comparator.comparing(Rooms.Post::id));
			if (position >= 0) return false;
			int at = -position - 1;
			PostView v = new PostView(p, rooms.principal(), host.venueDid(), () -> reply(p.id()));
			posts.add(v, at);
			shown.add(at, p);
			return true;
		}

		private void earlier() {
			if (before == null || !earlier.isEnabled()) return;
			String bound = before, base = history, id = room.id();
			earlier.setEnabled(false);
			Background.run("tau-room-earlier", () -> rooms.read(id, bound, base, Rooms.PAGE), p -> {
				earlier.setEnabled(true);
				if (!running || gone || !base.equals(history)) return;
				if (p.gap()) {
					stopWaiting();
					readLatest(true);
					return;
				}
				for (Rooms.Post post : p.posts()) addPost(post);
				before = p.more() && !p.posts().isEmpty() ? p.posts().getFirst().id() : null;
				earlier.setVisible(before != null);
				posts.revalidate();
				posts.repaint();
				orbitChanged();
				onShown.accept(p.posts());
			}, e -> {
				earlier.setEnabled(true);
				failed(e, false);
			});
		}

		// -------- posting --------

		/** Text still in the box of a room left meanwhile waits with the other drafts. */
		private void keepIfLeft(String name, String text) {
			if (open != this && rooms == RoomsScreen.this.rooms) drafts.putIfAbsent(name, new Draft(text, replyTo, attempt));
		}

		private void count() {
			int n = draft.getText().strip().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
			counter.setText(n > Rooms.MAX_TEXT_BYTES - 500 ? String.format("%,d / %,d bytes", n, Rooms.MAX_TEXT_BYTES) : " ");
			postButton.setEnabled(n > 0 && !gone);
		}

		void post() {
			String text = draft.getText().strip();
			if (text.isEmpty() || gone || posting) return; // one at a time: what is typed meanwhile waits in the box
			int bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
			if (bytes > Rooms.MAX_TEXT_BYTES) {
				status(String.format("Posts are up to %,d UTF-8 bytes. This one has %,d. Nothing was posted.",
					Rooms.MAX_TEXT_BYTES, bytes), true);
				return;
			}
			postButton.setEnabled(false);
			posting = true;
			// The pressed button is off now: the next post is typed where this one was
			draft.requestFocusInWindow();
			String asSent = draft.getText();
			String id = room.id();
			if (attempt == null || !attempt.text().equals(text) || !java.util.Objects.equals(attempt.replyTo(), replyTo)) {
				attempt = new Attempt(text, replyTo, java.util.UUID.randomUUID().toString());
			}
			Attempt sent = attempt;
			Background.run("tau-room-post", () -> rooms.post(id, text, sent.replyTo(), sent.requestId()), made -> {
				attempt = null;
				if (replyTo != null && replyTo.equals(sent.replyTo())) reply(null);
				posting = false;
				// What was typed after pressing Post is the start of the next one
				String now = draft.getText();
				draft.setText(now.startsWith(asSent) ? now.substring(asSent.length()).stripLeading() : now.strip().equals(text) ? "" : now);
				if (!draft.getText().isBlank()) keepIfLeft(id, draft.getText());
				// Flag unclear mentions locally, once the post is accepted.
				List<String> unclear = new ArrayList<>();
				if (yours()) for (tau.rooms.Asked.Ask a : tau.rooms.Asked.in(made, rooms.names())) {
					if (a.kind() == tau.rooms.Asked.Kind.UNKNOWN) unclear.add("@" + a.name() + " is no one here");
					if (a.kind() == tau.rooms.Asked.Kind.AMBIGUOUS) unclear.add("@" + a.name() + " could be more than one");
				}
				if (unclear.isEmpty()) {
					clearStatus();
				} else {
					status("Posted. " + String.join(" · ", unclear) + ".", false);
					postNote = true;
				}
				count();
				onPosted.accept(null);
			}, e -> {
				posting = false;
				// Left before the refusal came back: the text waits with the room's other drafts.
				keepIfLeft(id, draft.getText().isBlank() ? text : draft.getText());
				failed(e, true);
				count();
				onPosted.accept(e);
			});
		}

		// -------- states --------

		/** A read or a post failed: refusals name only the ability; the draft always stays in the box. */
		void failed(Throwable e, boolean posting) {
			Rooms.Failure f = Rooms.failure(e);
			postNote = false;
			switch (f.kind()) {
				case REFUSED -> {
					status.removeAll();
					status.add(new StatusBadge("Refused" + (f.ability() == null ? "" : ": " + f.ability()), "ban",
						Tone.REFUSED), "growx 0");
					String doing = "social/room/post".equals(f.ability()) ? "post in" : "admin/social/room".equals(f.ability())
						? "change" : "read";
					status.add(PlainText.small("You can't " + doing + " " + room.name() + "."
						+ (f.ability() == null ? "" : " That needs " + f.ability() + " on this room.")
						+ (posting ? " Your text is still in the box." : "")));
					status.setVisible(true);
					status.revalidate();
				}
				case GONE -> deleted();
				case INVALID -> status(f.message() == null ? "That wasn't accepted. Nothing was posted."
					: f.message() + ". Nothing was posted.", true);
				default -> status((posting ? "Couldn't post. " : "Couldn't read the room. ")
					+ "Your Home did not confirm the request. Your draft is still "
					+ "in the box.", true);
			}
		}

		private void deleted() {
			gone = true;
			stopWaiting();
			draft.setEnabled(false);
			postButton.setEnabled(false);
			status.removeAll();
			status.add(PlainText.small(room.name() + " was deleted by its owner. Posts already shown stay on screen until you "
				+ "leave."));
			status.add(Buttons.action("Back to Rooms", RoomsScreen.this::close), "growx 0");
			status.setVisible(true);
			status.revalidate();
		}

		/** The composer's text, for tests. */
		String draft() {
			return draft.getText();
		}

		void draft(String text) {
			draft.setText(text);
		}

		/** Whether the flood line, with its offer to pause live updates, shows; for tests. */
		boolean showsFloodRate() {
			Component row = rateRow();
			return row != null && row.isVisible() && !rate.getText().isBlank();
		}

		void showEarlier() {
			earlier();
		}

		boolean isGone() {
			return gone;
		}

		/** Whether the status line says what a post's names reached, which a wait's answer leaves showing. */
		private boolean postNote;

		private void status(String text, boolean error) {
			postNote = false;
			status.removeAll();
			JLabel l = PlainText.small(text);
			if (error) Styles.classes(l, Styles.SMALL, Styles.ERROR);
			status.add(l, "wmin 0");
			status.setVisible(true);
			status.revalidate();
			status.repaint();
		}

		private void clearStatus() {
			if (gone) return;
			postNote = false;
			status.removeAll();
			status.setVisible(false);
		}

		/** The status line's words, for tests. */
		String statusText() {
			StringBuilder sb = new StringBuilder();
			for (Component c : status.getComponents()) {
				if (c instanceof JLabel l) sb.append(l.getText()).append(' ');
				if (c instanceof StatusBadge b) sb.append(b.getText()).append(' ');
			}
			return sb.toString().strip();
		}

		// -------- scrolling and the pill --------

		boolean atBottom() {
			javax.swing.JScrollBar bar = scroll.getVerticalScrollBar();
			return bar.getValue() + bar.getVisibleAmount() >= bar.getMaximum() - 24;
		}

		private void scrollToEnd() {
			javax.swing.JScrollBar bar = scroll.getVerticalScrollBar();
			bar.setValue(bar.getMaximum());
			clearPill();
		}

		private void clearPill() {
			missed = 0;
			pill.setVisible(false);
		}

		/** How many arrived while you read earlier posts, for tests. */
		int missed() {
			return missed;
		}

		/** The posts shown, oldest first, for tests. */
		List<Rooms.Post> shown() {
			return new ArrayList<>(shown);
		}

		JPanel postsPanel() {
			return posts;
		}

		JScrollPane scroll() {
			return scroll;
		}

		void scrollToTop() {
			scroll.getVerticalScrollBar().setValue(0);
		}

		// -------- loops and floods --------

		private void checkLoop() {
			LoopWatch.Loop loop = LoopWatch.check(new ArrayList<>(shown), rooms.principal(), host.venueDid(),
				System.currentTimeMillis());
			banner.removeAll();
			if (loop == null) {
				banner.setVisible(false);
				return;
			}
			JLabel title = PlainText.label(loop.first().name() + " and " + loop.second().name()
				+ " are answering each other");
			Styles.classes(title, Styles.STRONG);
			title.setIcon(Lucide.icon(LOOP_ICON, 14, Theme::muted));
			banner.add(title, "wmin 0");
			long minutes = Math.max(1, Math.round(loop.millis() / 60_000.0));
			banner.add(Labels.small(loop.posts() + " posts in the last " + (minutes == 1 ? "minute" : minutes + " minutes")
				+ ", taking turns. Each waits on the room after it posts."));
			if (yours()) {
				JPanel actions = new JPanel(new MigLayout("insets 0, gap 10", "", ""));
				actions.setOpaque(false);
				actions.add(Buttons.danger("Cancel their waits…", this::cancelWaits));
				// Changing the room is moderating it, which only its owner in person may do.
				if (owned() && room.anyonePosts()) actions.add(Buttons.danger("Turn off public posting", this::closePosting));
				actions.add(waitButton());
				banner.add(actions);
				JTextArea hint = PlainText.body("A wait inside an agent's own turn becomes a job only after its tool-call "
					+ "limit; until then, stop the agent from Agents.");
				Styles.classes(hint, Styles.SMALL, Styles.MUTED);
				banner.add(hint, "wmin 0");
			}
			banner.setVisible(true);
			banner.revalidate();
		}

		/** Shows who was asked by name and has not posted since, and offers to have your agents among them answer. */
		private void checkAsked() {
			List<AskedLine.Row> rows = new ArrayList<>();
			if (yours()) for (tau.rooms.Asked.Ask a : rooms.waiting(snapshot, room.id())) {
				boolean agent = a.kind() == tau.rooms.Asked.Kind.AGENT;
				rows.add(new AskedLine.Row(a, agent ? rooms.reach(room, a.name()) : null, agent ? turns.get(turnKey(a)) : null));
			}
			if (asked.show(rows)) draft.requestFocusInWindow();
		}

		private String turnKey(tau.rooms.Asked.Ask a) {
			return room.id() + "/" + a.name() + "/" + a.post();
		}

		/** The asked-by-name line, for tests: null when none shows. */
		String askedText() {
			return asked.shownText();
		}

		/** Has one of your agents answer the post that asked it, in a chat of its own; how that goes shows beside its name. */
		private void ask(tau.rooms.Asked.Ask a) {
			String agent = a.name(), key = turnKey(a), id = room.id();
			AskedLine.Turn now = turns.get(key);
			if (now != null && now.working()) return;
			if (rooms.reach(room, agent) != Rooms.Reach.CAN) { // its permissions changed since the button was drawn
				checkAsked();
				return;
			}
			Rooms.Post post = Rooms.latest(Rooms.posts(snapshot, id), Integer.MAX_VALUE).stream()
				.filter(p -> p.id().equals(a.post())).findFirst().orElse(null);
			if (post == null) return;
			Rooms by = rooms;
			Rooms.Room in = room;
			turn(by, id, key, AskedLine.Turn.starting());
			Background.run("tau-room-ask", () -> {
				covia.grid.Job job = by.ask(in, post, agent, host.venueDid());
				String session = AskedLine.session(job.getData());
				SwingUtilities.invokeLater(() -> turn(by, id, key, AskedLine.Turn.working(session)));
				try {
					job.future().get();
				} catch (Exception e) {
					return AskedLine.Turn.failed(session, e);
				}
				// Read afresh: the screen may not have been told of the answer yet.
				ACell view = by.view();
				return AskedLine.Turn.finished(session, a, view == null ? null : by.waiting(view, id));
			}, ended -> turn(by, id, key, ended), e -> turn(by, id, key, AskedLine.Turn.failed(null, e)));
		}

		/** The loop banner, for tests: null when none shows. */
		String bannerText() {
			if (!banner.isVisible() || banner.getComponentCount() == 0) return null;
			return ((JLabel) banner.getComponent(0)).getText();
		}

		private JButton waitButton() {
			JButton button = Buttons.action("Show in Jobs");
			button.addActionListener(e -> showWaitJobs(button));
			return button;
		}

		private void refreshWaits(Index<Blob, ACell> index) {
			int read = ++waitRead;
			String name = room.id();
			Background.run("tau-room-waits", () -> rooms.waits(name, index), waits -> {
				if (running && !gone && read == waitRead) showCount(waits);
			}, e -> {
				if (running && !gone && read == waitRead) waitCount.setText("Couldn't read waiting jobs");
			});
		}

		private void showCount(List<JobList.Job> waits) {
			waitCount.setText(waits.isEmpty() ? "No waits recorded as jobs" : Times.plural(waits.size(), "job") + " waiting");
			showWaits.setVisible(!waits.isEmpty());
		}

		/** Read as the room's principal at click time, even when the details panel is closed. */
		private void withWaits(Consumer<List<JobList.Job>> action) {
			String name = room.id();
			int read = ++waitRead;
			Background.run("tau-room-find-waits", () -> rooms.waits(name), waits -> {
				if (!running || gone) return;
				if (read == waitRead) showCount(waits);
				if (waits.isEmpty()) {
					status("No waits on " + room.name() + " are recorded as jobs yet.", false);
					onActed.accept(null);
				} else action.accept(waits);
			}, e -> {
				if (!running || gone) return;
				status("Couldn't read the waiting jobs.", true);
				onActed.accept(e);
			});
		}

		private void showWaitJobs(JButton from) {
			withWaits(waits -> {
				if (waits.size() == 1) host.openInJobs(waits.getFirst().id());
				else if (from.isShowing()) waitMenu(waits).show(from, 0, from.getHeight());
				onActed.accept(null);
			});
		}

		JPopupMenu waitMenu(List<JobList.Job> waits) {
			JPopupMenu menu = new JPopupMenu();
			for (JobList.Job wait : waits) {
				String who = PlainText.visible(JobLooks.startedBy(wait));
				String id = wait.id();
				JMenuItem item = Labels.plain(new JMenuItem());
				item.setText(who + " · " + Times.exact(wait.created()) + " · " + id.substring(Math.max(0, id.length() - 8)));
				item.setToolTipText(id);
				item.addActionListener(e -> {
					if (running && !gone) host.openInJobs(id);
				});
				menu.add(item);
			}
			return menu;
		}

		/** Cancels the waits on the room recorded as jobs, once the owner confirms how many; made off the event thread. */
		void cancelWaits() {
			withWaits(this::confirmCancel);
		}

		private void confirmCancel(List<JobList.Job> waits) {
			String name = PlainText.visible(room.label());
			if (!askCancel.test(name, waits.size()) || !running || gone) return;
			act("tau-room-cancel-waits", () -> {
				int cancelled = 0;
				Exception first = null;
				for (JobList.Job w : waits) {
					try {
						rooms.cancel(w.id());
						cancelled++;
					} catch (Exception e) {
						if (first == null) first = e;
					}
				}
				if (cancelled == 0 && first != null) throw first;
				return cancelled;
			}, cancelled -> {
				status("Cancelled " + cancelled + (cancelled == 1 ? " wait" : " waits") + " on " + name + ".", false);
				jobsWatch.refresh();
			});
		}

		private void closePosting() {
			Rooms.Room r = room;
			act("tau-room-close-posting", () -> rooms.update(r.id(), r.name(), r.description(), r.anyoneReads(), false),
				updated -> {});
		}

		/** Makes one of the banner's room calls off the event thread, then says how it went and tells {@link #onActed}. */
		private <T> void act(String thread, Background.Call<T> call, Consumer<T> done) {
			Background.run(thread, call, out -> {
				done.accept(out);
				onActed.accept(null);
			}, e -> {
				failed(e, false);
				onActed.accept(e);
			});
		}

		private void checkRate() {
			long now = System.currentTimeMillis();
			long recent = shown.stream().filter(p -> now - p.ts() <= 60_000).count();
			Component rateRow = rateRow();
			if (rateRow == null) return;
			boolean flood = recent > FLOOD_PER_MINUTE;
			rateRow.setVisible(flood || pause.isSelected());
			if (flood) rate.setText(recent + " posts in the last minute");
		}

		private Component rateRow() {
			for (Component c : ((JPanel) getComponent(0)).getComponents()) if ("rate".equals(c.getName())) return c;
			return null;
		}
	}

	// ------------------------------------------------------------------
	// One post
	// ------------------------------------------------------------------

	/**
	 * A post: the author line from the post's record (identity mark, name,
	 * kind, "via" the token, time, number), then its text in a frame of its own,
	 * folded after twelve lines.
	 */
	static final class PostView extends JPanel {
		final Rooms.Post post;
		final Who who;
		final JTextArea text;

		/** The post's own text, as copying gives it. */
		String copyText() {
			return post.text() == null ? "" : post.text();
		}

		PostView(Rooms.Post post, String you, String venue, Runnable reply) {
			super(new MigLayout("insets 8 18 8 18, fillx, wrap 1, gapy 3", "[grow,fill]", ""));
			this.post = post;
			this.who = Who.of(post, you, venue);
			setOpaque(false);
			setName("post-" + post.id());
			JPanel line = new JPanel(new MigLayout("insets 0, gap 6", "", ""));
			line.setOpaque(false);
			JLabel name = PlainText.label(who.name());
			Styles.classes(name, Styles.STRONG);
			if (who.kind() != Who.Kind.YOU) name.setIcon(IdentityMark.icon(who.key(), 16));
			line.add(name);
			if (who.kind() == Who.Kind.OUTSIDE || who.kind() == Who.Kind.VISITOR) {
				line.add(PlainText.small(IdentityMark.fingerprint(who.key())));
			}
			if (who.kind() != Who.Kind.YOU) {
				JLabel kind = PlainText.small(who.kind().words);
				if (who.kind() == Who.Kind.VISITOR) {
					kind.setToolTipText("Posted through public posting by someone who is not in your Home");
				}
				line.add(kind);
			}
			if (post.via() != null) {
				JLabel via = PlainText.small("· via " + post.via());
				via.setToolTipText("Access token " + PlainText.visible(post.via())
					+ (post.fingerprint() == null ? "" : " (" + post.fingerprint() + ")"));
				line.add(via);
			}
			String when = post.ts() > 0 ? new SimpleDateFormat("HH:mm").format(new Date(post.ts())) : "";
			line.add(PlainText.small(when + " · #" + Rooms.shortID(post.id())));
			if (post.replyTo() != null) line.add(PlainText.small("↩ #" + Rooms.shortID(post.replyTo())));
			line.add(Buttons.quiet("Reply", reply));
			add(line);
			String full = post.text() == null ? "" : post.text();
			boolean folds = PlainText.folds(full);
			text = PlainText.body(folds ? PlainText.folded(full) : full);
			text.setName("text");
			JPanel frame = new JPanel(new BorderLayout());
			frame.setOpaque(false);
			frame.setBorder(BorderFactory.createEmptyBorder(0, 22, 0, 0));
			frame.add(text, BorderLayout.CENTER);
			add(frame, "wmin 0");
			// Copy keeps the post's own text; the screen shows hidden characters as markers.
			javax.swing.JPopupMenu menu = new javax.swing.JPopupMenu();
			javax.swing.JMenuItem copy = new javax.swing.JMenuItem("Copy text");
			copy.addActionListener(e -> tau.ui.components.Clipboard.copy(copyText(), this));
			menu.add(copy);
			JMenuItem copyID = new JMenuItem("Copy post ID");
			copyID.addActionListener(e -> tau.ui.components.Clipboard.copy(post.id(), this));
			menu.add(copyID);
			text.setComponentPopupMenu(menu);
			setComponentPopupMenu(menu);
			if (folds) {
				tau.ui.components.PressButton[] more = new tau.ui.components.PressButton[1];
				more[0] = Buttons.quiet(String.format("Show the whole post · %,d characters", full.length()), () -> {
					text.setText(PlainText.visible(full));
					more[0].setVisible(false);
					revalidate();
				});
				more[0].setName("more");
				add(more[0], "growx 0, gapleft 22");
			}
		}
	}

	/** What copying a post gives: its text as it was posted, hidden characters and all. */
	static String copyTextOf(PostView v) {
		return v.copyText();
	}

	/** Whether any component under {@code c} is of {@code type}, for tests. */
	static boolean contains(Component c, Class<?> type) {
		if (type.isInstance(c)) return true;
		if (c instanceof java.awt.Container k) for (Component child : k.getComponents()) if (contains(child, type)) return true;
		return false;
	}


	/** Each orbit strip node's state as the window knows it: waiting on you, or at work. */
	public void orbitStates(java.util.function.Function<tau.ui.orbit.Orbit.Node, tau.ui.orbit.OrbitPainter.State> states) {
		orbitStates = (states != null) ? states : n -> tau.ui.orbit.OrbitPainter.State.IDLE;
		repaint();
	}
}
