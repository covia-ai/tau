package tau.ui.inbox;

import java.awt.BorderLayout;
import java.awt.event.HierarchyEvent;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

import tau.Inbox;
import tau.Notifications;
import tau.Notifications.Kind;
import tau.Notifications.Notice;
import tau.ui.components.Buttons;
import tau.ui.components.EmptyState;
import tau.ui.components.Labels;
import tau.ui.components.Panels;
import tau.ui.components.Scrolls;
import tau.ui.components.Styles;
import tau.ui.components.Tone;

/**
 * The <b>Inbox</b>: every request waiting for the owner's decision, every
 * notice for them, and what they have dealt with, as one scrolling column of
 * {@link RequestCard}s and {@link NoticeCard}s in four sections
 * (docs/NOTIFICATIONS.md, "In the Inbox"). One request is open at a time and
 * the rest are a line each, so what waits can be taken in at once; the header
 * of any card opens it. When the open one has been dealt with the next opens,
 * and for {@link #SETTLE} nothing in the list takes a press, so a click meant
 * for the last request never answers this one. The {@link InboxBar} narrows
 * the list by kind and by words.
 *
 * <p>Dumb: it renders what it is given and reports what the owner does through
 * the {@link Listener}; the app acts on it. A card being filled in survives a
 * refresh unless its request changed underneath. Having a notice in front of
 * the owner is what reads it, except a security notice, which waits for their
 * <i>Seen</i>; one read this way stays in its place, marked as new, until they
 * leave the Inbox.
 */
@SuppressWarnings("serial")
public final class InboxScreen extends JPanel {

	/** What the owner does here: answers requests, follows a notice, and sees what is new. */
	public interface Listener extends RequestForm.Listener {
		/** Opens what {@code notice} is about. Returns whether it could. */
		default boolean onOpen(Notice notice) {
			return true;
		}

		/** These have been in front of the owner, or a security notice has been acknowledged. */
		default void onRead(List<Notifications.Told> read) {
		}
	}

	/** A section of the column, in the order shown. */
	enum Section {
		SECURITY("Security"), WAITING("Waiting on you"), NOTICES("Notices"), EARLIER("Earlier");

		final String title;

		Section(String title) {
			this.title = title;
		}
	}

	/** How long the list ignores presses after the next request has opened by itself. */
	static final long SETTLE = 500_000_000L;
	/** How long the word that an answer went through stays. */
	private static final int NOTICE_MILLIS = 6_000;
	/** How often the time left is said again. */
	private static final int TICK_MILLIS = 5_000;

	private final Listener listener;
	/** The time in nanoseconds, for tests to set. */
	java.util.function.LongSupplier clock = System::nanoTime;
	/** While {@link #settling}, when that began. */
	private long opened;
	private boolean settling;
	private final JPanel column = new JPanel() {
		@Override
		public boolean contains(int x, int y) {
			return !settling() && super.contains(x, y);
		}
	};
	private final InboxBar bar = new InboxBar(this::narrowed);
	private final JLabel notice = Labels.small(" ");
	private final javax.swing.Timer noticeOver = new javax.swing.Timer(NOTICE_MILLIS, e -> say(" ", false));
	private final javax.swing.Timer ticker = new javax.swing.Timer(TICK_MILLIS, e -> tick());
	/** Shown when a filter or a search leaves nothing. */
	private final EmptyState nothing = new EmptyState("search", Tone.MUTED, "Nothing matches", null).bare()
		.action("Show everything", this::showEverything);
	private final EmptyState empty = new EmptyState("inbox", Tone.MUTED, "Nothing is waiting for you",
		"When one of your agents needs a decision only you can make, or has news for you, it shows here.").withMark(104).bare();
	/** Cards by owner and request id, in display order. */
	private final Map<String, RequestCard> cards = new LinkedHashMap<>();
	/** Notices' cards by owner and id, in display order. */
	private final Map<String, NoticeCard> noticeCards = new LinkedHashMap<>();
	private final Map<Section, List<JComponent>> sections = new EnumMap<>(Section.class);
	private List<Inbox.Request> requests = List.of();
	private Notifications.Snapshot told = Notifications.Snapshot.NONE;
	/** What was unread when the owner opened the Inbox, or has come since: it keeps its place until they leave. */
	private final Set<String> fresh = new HashSet<>();
	/** Notifications already reported as read, so each is reported once. */
	private final Set<Notifications.Told> reported = new HashSet<>();
	private boolean dirty;
	/** The {@link InboxBinding#key key} of the one open request, or null when all are folded. */
	private String open;
	/** Whether {@link #open} was waiting for an answer when last drawn, so that its going opens the next. */
	private boolean openWaited;
	/** The owner folded the open request away themselves, so none opens by itself. */
	private boolean folded;
	/** Whether the list has been drawn since the owner came: what opens after that opens under their eyes. */
	private boolean drawn;
	/** Requests whose answer or rejection from here is on its way. */
	private final Set<String> answered = new HashSet<>();
	/** Set while the screen opens and folds cards itself. */
	private boolean arranging;

	public InboxScreen(Listener listener) {
		super(new BorderLayout());
		this.listener = listener;

		noticeOver.setRepeats(false);
		nothing.setAlignmentX(LEFT_ALIGNMENT);

		column.setLayout(new javax.swing.BoxLayout(column, javax.swing.BoxLayout.Y_AXIS));
		column.setOpaque(false);
		column.setAlignmentX(LEFT_ALIGNMENT);
		column.setBorder(BorderFactory.createEmptyBorder(14, 18, 12, 18));
		empty.setAlignmentX(LEFT_ALIGNMENT);

		notice.setBorder(BorderFactory.createEmptyBorder(6, 18, 8, 18));

		add(bar, BorderLayout.NORTH);
		add(Scrolls.vertical(Scrolls.hugTop(column)), BorderLayout.CENTER);
		JPanel notices = Panels.column();
		notice.setAlignmentX(LEFT_ALIGNMENT);
		notices.add(notice);
		add(notices, BorderLayout.SOUTH);
		addHierarchyListener(e -> {
			if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) {
				if (isShowing()) ticker.start();
				else {
					ticker.stop();
					left();
				}
				renderIfShowing();
				viewed();
				// On opening the Inbox, the card being worked on, and its primary, are in view; a security notice comes first.
				if (isShowing() && !shown(Section.SECURITY).isEmpty()) {
					javax.swing.SwingUtilities.invokeLater(() -> column.scrollRectToVisible(new java.awt.Rectangle(0, 0, 1, 1)));
				} else if (isShowing() && cards.get(open) instanceof RequestCard card) {
					bringIntoView(card);
				}
			}
		});
		setRequests(List.of());
	}

	/** The requests alone, leaving the notices as they are. */
	void setRequests(List<Inbox.Request> requests) {
		setInbox(requests, told);
	}

	/**
	 * Replace what the Inbox holds (open requests first). A card whose request
	 * or notice is unchanged is kept as it is, with whatever has been typed
	 * into it, folded or not; a changed one gets a fresh card. The open request
	 * stays open whatever else arrives.
	 */
	public void setInbox(List<Inbox.Request> requests, Notifications.Snapshot told) {
		this.requests = List.copyOf(requests);
		this.told = told;
		dirty = true;
		renderIfShowing();
		viewed();
	}

	/**
	 * The owner is looking at the Inbox, if they are: reports what is new in it
	 * as read. Also called when they come back to the window with the Inbox
	 * already open, since a window behind another app is not being read.
	 */
	public void viewed() {
		java.awt.Window window = javax.swing.SwingUtilities.getWindowAncestor(this);
		if (isShowing() && window != null && window.isActive()) read();
	}

	/** Reports what is new as read, but for what a filter or a search leaves out: for tests, and {@link #viewed}. */
	void read() {
		List<Notifications.Told> read = new ArrayList<>(narrow() ? List.of() : told.requests());
		for (Notice n : told.notices()) {
			if (n.unread() && n.kind() != Kind.SECURITY && shows(n)) read.add(new Notifications.Told(n.id(), n.owner()));
		}
		read.removeIf(t -> !reported.add(t));
		if (!read.isEmpty()) listener.onRead(List.copyOf(read));
	}

	/** The owner has left the Inbox: what they saw there is no longer new, and all of it shows when they return. */
	void left() {
		fresh.clear();
		reported.clear();
		answered.clear();
		bar.widen();
		folded = false;
		drawn = false;
		settling = false;
		if (!openWaited) open = null; // an earlier one they were looking at
		say(" ", false);
		dirty = true;
	}

	/** The owner has narrowed the Inbox or widened it: draws what is left, and what has just come into view is read. */
	private void narrowed() {
		dirty = true;
		renderIfShowing();
		viewed();
	}

	private void showEverything() {
		bar.widen();
		narrowed();
	}

	private boolean narrow() {
		return bar.narrowed();
	}

	/** Whether everything in the Inbox is listed, so that something arriving would be in front of the owner. */
	public boolean showsEverything() {
		return !narrow();
	}

	private boolean shows(Inbox.Request r) {
		return bar.filter().admits(r) && InboxFilter.finds(bar.query(), r);
	}

	private boolean shows(Notice n) {
		return bar.filter().admits(n) && InboxFilter.finds(bar.query(), n);
	}

	/** Whether the next request has only just opened by itself, so a press may still have been meant for the last. */
	boolean settling() {
		if (settling && clock.getAsLong() - opened >= SETTLE) settling = false;
		return settling;
	}

	/** Says again how long is left, on each card and in the bar. */
	private void tick() {
		tick(System.currentTimeMillis());
	}

	void tick(long at) {
		cards.values().forEach(card -> card.tick(at));
		bar.expires(summary(requests, at));
	}

	/** Preserve cards while hidden and reconcile the latest snapshot when shown. */
	private void renderIfShowing() {
		if (!dirty || !isShowing()) return;
		render();
	}

	/** Reconciles the cards now, shown or not: for tests. */
	void renderNow() {
		dirty = true;
		render();
	}

	private void render() {
		dirty = false;
		for (Notice n : told.notices()) {
			if (n.unread()) fresh.add(InboxBinding.key(n));
			// Only the owner's own Seen reads a security notice, so it is new no longer.
			else if (n.kind() == Kind.SECURITY) fresh.remove(InboxBinding.key(n));
		}
		fresh.addAll(told.expired());
		sections.clear();
		for (Section section : Section.values()) sections.put(section, new ArrayList<>());

		java.awt.Component typing = focused();
		List<String> before = List.copyOf(cards.keySet());

		Map<String, RequestCard> next = new LinkedHashMap<>();
		for (Inbox.Request r : requests) {
			String key = InboxBinding.key(r);
			RequestCard old = cards.get(key);
			RequestCard card = (old != null && old.request().equals(r)) ? old : wired(new RequestCard(r, answering, false));
			card.setFresh(fresh.contains(key));
			next.put(key, card);
			// One that still waits but has changed needs a new answer, whatever was sent for it as it was.
			if (card != old && r.open()) answered.remove(key);
		}
		cards.clear();
		cards.putAll(next);
		Map<String, NoticeCard> nextNotices = new LinkedHashMap<>();
		for (Notice n : told.notices()) {
			String key = InboxBinding.key(n);
			NoticeCard old = noticeCards.get(key);
			boolean isFresh = fresh.contains(key);
			nextNotices.put(key, (old != null && old.notice().equals(n) && old.fresh() == isFresh) ? old
				// A line until it is opened; one that has been dealt with folds again.
				: new NoticeCard(n, actions, isFresh, old != null && old.fresh() == isFresh && old.expanded()));
		}
		// A card drawn again, as when its notice is marked as read, keeps what it said about its link.
		nextNotices.forEach((key, card) -> {
			NoticeCard old = noticeCards.get(key);
			if (old != null && old != card && old.unopened()) card.showUnopened(true);
		});
		noticeCards.clear();
		noticeCards.putAll(nextNotices);
		fill();

		bar.count(f -> (int) (requests.stream().filter(f::admits).count() + told.notices().stream().filter(f::admits).count()));
		tick();
		boolean advanced = choose(before);
		arrange();

		column.removeAll();
		sections.forEach((section, shown) -> {
			if (shown.isEmpty()) return;
			column.add(heading(section, column.getComponentCount() == 0));
			for (JComponent card : shown) {
				column.add(Box.createVerticalStrut(section == Section.EARLIER ? 8 : 10));
				column.add(card);
			}
		});
		if (column.getComponentCount() == 0) {
			boolean left = narrow() && !(requests.isEmpty() && told.notices().isEmpty());
			column.add(left ? nothing : empty);
		}
		column.revalidate();
		column.repaint();
		// Drawing the list again takes the keyboard from whatever in it had it. When that has gone, it goes to
		// the next request's line, where a key can answer nothing, and never to whatever happens to come after.
		if (advanced && typing != null) {
			RequestCard following = cards.get(open);
			following.takeFocus();
			bringIntoView(following);
		} else if (typing != null && javax.swing.SwingUtilities.isDescendingFrom(typing, column)) {
			typing.requestFocusInWindow();
		} else if (typing != null && column.getComponentCount() > 1) {
			// What had it has gone, as a security notice's Seen does: the first line in the list, and never outside it.
			sections.values().stream().flatMap(List::stream).findFirst().ifPresent(c -> {
				if (c instanceof NoticeCard n) n.takeFocus();
				else ((RequestCard) c).takeFocus();
			});
		}
	}

	/**
	 * Settles which request is open. The one that is stays so while it waits,
	 * whatever arrives; once it has been dealt with the one after it opens, or
	 * the first. Returns whether one did, in place of one that has gone.
	 */
	private boolean choose(List<String> before) {
		List<String> waiting = sections.get(Section.WAITING).stream().map(c -> InboxBinding.key(((RequestCard) c).request())).toList();
		boolean gone = open != null && openWaited && !(cards.get(open) instanceof RequestCard c && c.request().open());
		if (requests.stream().noneMatch(Inbox.Request::open)) folded = false;
		boolean advanced = false;
		if (gone || open == null || !cards.containsKey(open)) {
			String last = open;
			int at = (last == null) ? -1 : before.indexOf(last);
			open = folded || waiting.isEmpty() ? null : waiting.stream().filter(k -> before.indexOf(k) > at).findFirst().orElse(waiting.get(0));
			if (open != null && drawn) {
				opened = clock.getAsLong();
				settling = true;
				advanced = gone;
			}
		}
		answered.removeIf(k -> !(cards.get(k) instanceof RequestCard c && c.request().open()));
		drawn = true;
		return advanced;
	}

	/** What in the list has the keyboard, or null when nothing there does. */
	private java.awt.Component focused() {
		java.awt.Component c = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
		return c != null && javax.swing.SwingUtilities.isDescendingFrom(c, column) ? c : null;
	}

	/** Opens the one open request and folds the rest; the view's one filled primary is the open one's. */
	private void arrange() {
		arranging = true;
		try {
			cards.forEach((key, card) -> {
				card.setExpanded(key.equals(open));
				card.form().setPrimaryActive(key.equals(open));
			});
			openWaited = cards.get(open) instanceof RequestCard c && c.request().open();
		} finally {
			arranging = false;
		}
	}

	/** {@code card}, reporting to the screen when the owner opens it or folds it. */
	private RequestCard wired(RequestCard card) {
		card.onToggle(() -> {
			if (arranging) return;
			// A second press, meant for the last request, must not fold this one, nor fold one whose answer is on its way.
			boolean sending = !card.expanded() && answered.contains(InboxBinding.key(card.request()));
			if (!settling() && !sending) {
				open = card.expanded() ? InboxBinding.key(card.request()) : null;
				folded = open == null;
			}
			arrange();
		});
		return card;
	}

	private void bringIntoView(JComponent card) {
		javax.swing.SwingUtilities.invokeLater(() -> card.scrollRectToVisible(
			new java.awt.Rectangle(0, 0, card.getWidth(), Math.min(card.getHeight(), 400))));
	}

	/** Puts each card in its section: requests in the order given, the rest newest first. */
	private void fill() {
		record Placed(JComponent card, long at) {
		}
		Map<Section, List<Placed>> mixed = new EnumMap<>(Section.class);
		for (Section section : Section.values()) mixed.put(section, new ArrayList<>());
		for (Map.Entry<String, NoticeCard> e : noticeCards.entrySet()) {
			if (shows(e.getValue().notice())) mixed.get(section(e.getValue().notice())).add(new Placed(e.getValue(), e.getValue().notice().created()));
		}
		for (Map.Entry<String, RequestCard> e : cards.entrySet()) {
			Inbox.Request r = e.getValue().request();
			if (!shows(r)) continue;
			if (r.open()) sections.get(Section.WAITING).add(e.getValue());
			else if (fresh.contains(e.getKey())) mixed.get(Section.NOTICES).add(new Placed(e.getValue(), r.expires()));
			else mixed.get(Section.EARLIER).add(new Placed(e.getValue(), r.created()));
		}
		mixed.forEach((section, placed) -> {
			placed.sort(java.util.Comparator.comparingLong(Placed::at).reversed());
			for (Placed p : placed) sections.get(section).add(p.card());
		});
	}

	/**
	 * Where a notice belongs: at the top while it is about security and not
	 * acknowledged, among the news while it is new or still needs fixing, and
	 * earlier after that.
	 */
	private Section section(Notice n) {
		if (n.kind() == Kind.SECURITY) return n.unread() ? Section.SECURITY : Section.EARLIER;
		return (n.kind() == Kind.FIX || fresh.contains(InboxBinding.key(n))) ? Section.NOTICES : Section.EARLIER;
	}

	/** A section's heading; Security's has one button for the lot when it holds several. */
	private JComponent heading(Section section, boolean first) {
		JPanel row = Panels.row();
		row.setAlignmentX(LEFT_ALIGNMENT);
		row.setBorder(BorderFactory.createEmptyBorder(first ? 0 : 18, 2, 0, 2));
		row.add(Labels.section(section.title));
		row.add(Box.createHorizontalGlue());
		// Only those listed: one that a filter or a search leaves out hasn't been seen.
		if (section == Section.SECURITY && sections.get(section).size() > 1) {
			row.add(Buttons.action("Mark all as seen", () -> listener.onRead(told.notices().stream()
				.filter(n -> n.kind() == Kind.SECURITY && n.unread() && shows(n))
				.map(n -> new Notifications.Told(n.id(), n.owner())).toList())));
		}
		return row;
	}

	private final NoticeCard.Listener actions = new NoticeCard.Listener() {
		@Override
		public boolean open(Notice notice) {
			return listener.onOpen(notice);
		}

		@Override
		public void seen(Notice notice) {
			listener.onRead(List.of(new Notifications.Told(notice.id(), notice.owner())));
		}
	};

	/** Notes what the owner has answered here, and lets the last failure go as they try again. */
	private final RequestForm.Listener answering = new RequestForm.Listener() {
		@Override
		public void onAnswer(Inbox.Request request, Inbox.Answer answer) {
			if (sending(request)) listener.onAnswer(request, answer);
		}

		@Override
		public void onReject(Inbox.Request request, String reason) {
			if (sending(request)) listener.onReject(request, reason);
		}

		/** Whether to send it: a press by keyboard within {@link #SETTLE} is ignored, as the list ignores the mouse. */
		private boolean sending(Inbox.Request request) {
			RequestCard card = cards.get(InboxBinding.key(request));
			if (settling()) {
				if (card != null) card.form().setBusy(false);
				return false;
			}
			answered.add(InboxBinding.key(request));
			say(" ", false);
			// Its buttons are off while it is sent, which would pass the keyboard to whatever is next.
			if (card != null && focused() != null) javax.swing.SwingUtilities.invokeLater(card::takeFocus);
			return true;
		}
	};

	/** Brings {@code request}'s card forward: the one open, holding the primary, and scrolled into view. */
	public void focus(Inbox.Request request) {
		focus(InboxBinding.key(request));
	}

	/** Brings forward the card of the request or notice with this {@link InboxBinding#key key}, if it is still here, whatever the list was narrowed to. */
	public void focus(String key) {
		if (narrow()) {
			bar.widen();
			dirty = true;
		}
		if (dirty) render();
		JComponent card;
		if (cards.get(key) instanceof RequestCard request) {
			open = key;
			folded = false;
			settling = false; // the owner asked for this one
			arrange();
			card = request;
		} else if (noticeCards.get(key) instanceof NoticeCard told) {
			told.setExpanded(true);
			card = told;
		} else {
			return;
		}
		bringIntoView(card);
	}

	/**
	 * "Next expires in 28 min": the soonest expiry among the open requests, or
	 * null when none expires. The count is the top line's and the sidebar's.
	 */
	static String summary(List<Inbox.Request> requests, long now) {
		long next = requests.stream().filter(Inbox.Request::open).mapToLong(Inbox.Request::expires)
			.filter(t -> t > now).min().orElse(0);
		if (next == 0) return null;
		// Rounded as each request's own line is, so the two never differ.
		long mins = (next - now) / 60_000;
		String in = (mins < 1) ? "under a minute" : (mins < 60) ? mins + " min" : (mins < 48 * 60) ? (mins / 60) + " h" : (mins / (24 * 60)) + " days";
		return "Next expires in " + in;
	}

	/** The requests' cards in order, for tests. */
	List<RequestCard> cardsShown() {
		return List.copyOf(cards.values());
	}

	/** What a section shows, in order, for tests. */
	List<JComponent> shown(Section section) {
		return List.copyOf(sections.getOrDefault(section, List.of()));
	}

	/** Principal changes and logout discard drafts, even while the screen is hidden. */
	public void clear() {
		cards.clear();
		noticeCards.clear();
		sections.clear();
		left();
		open = null;
		openWaited = false;
		column.removeAll();
		setInbox(List.of(), Notifications.Snapshot.NONE);
	}

	/**
	 * What became of a response: {@code failed} stays until the owner tries
	 * again or leaves, anything else goes by itself. A response completes only
	 * its own form; other requests may still be sending.
	 */
	public void showNotice(Inbox.Request request, String text, boolean failed) {
		say(text, failed);
		if (failed) answered.remove(InboxBinding.key(request));
		RequestCard card = cards.get(InboxBinding.key(request));
		if (card != null) card.form().setBusy(false);
	}

	private void say(String text, boolean failed) {
		notice.setText(text);
		Styles.classes(notice, Styles.SMALL, failed ? Styles.ERROR : Styles.MUTED);
		if (text.isBlank() || failed) noticeOver.stop();
		else noticeOver.restart();
	}

	/** The line under the list, for tests. */
	JLabel notice() {
		return notice;
	}

	/** Clears the line under the list as its timer does, for tests. */
	javax.swing.Timer noticeTimer() {
		return noticeOver;
	}

	/** The bar above the list, for tests. */
	InboxBar bar() {
		return bar;
	}

	/** The list itself, for tests. */
	JPanel column() {
		return column;
	}

}
