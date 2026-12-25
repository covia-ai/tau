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
import tau.ui.components.Chip;
import tau.ui.components.EmptyState;
import tau.ui.components.Labels;
import tau.ui.components.Panels;
import tau.ui.components.ScreenBar;
import tau.ui.components.Scrolls;
import tau.ui.components.Tone;

/**
 * The <b>Inbox</b>: every request waiting for the owner's decision, every
 * notice for them, and what they have dealt with, as one scrolling column of
 * {@link RequestCard}s and {@link NoticeCard}s in four sections
 * (docs/NOTIFICATIONS.md, "In the Inbox"). Each card is its own bordered
 * block, so long requests stay readable and never run into each other; the
 * header of any card folds it away or opens it again.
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
		/** Opens what {@code notice} is about. */
		default void onOpen(Notice notice) {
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

	private final Listener listener;
	private final JPanel column = Panels.column();
	private final ScreenBar header = new ScreenBar();
	/** When the next open request expires; hidden when none does. */
	private final Chip waiting = new Chip(" ");
	private final JLabel notice = Labels.small(" ");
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
	/** The card holding the view's one filled primary: the one being worked on. */
	private RequestCard active;
	private final Set<RequestCard> wired = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

	public InboxScreen(Listener listener) {
		super(new BorderLayout());
		this.listener = listener;

		waiting.setToolTipText("Requests waiting for your decision");
		waiting.setVisible(false);
		header.detail(waiting);

		column.setBorder(BorderFactory.createEmptyBorder(14, 18, 12, 18));
		empty.setAlignmentX(LEFT_ALIGNMENT);

		notice.setBorder(BorderFactory.createEmptyBorder(6, 18, 8, 18));

		add(header, BorderLayout.NORTH);
		add(Scrolls.vertical(Scrolls.hugTop(column)), BorderLayout.CENTER);
		JPanel notices = Panels.column();
		notice.setAlignmentX(LEFT_ALIGNMENT);
		notices.add(notice);
		add(notices, BorderLayout.SOUTH);
		addHierarchyListener(e -> {
			if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) {
				if (!isShowing()) left();
				renderIfShowing();
				viewed();
				// On opening the Inbox, the card being worked on, and its primary, are in view; a security notice comes first.
				if (isShowing() && !shown(Section.SECURITY).isEmpty()) {
					javax.swing.SwingUtilities.invokeLater(() -> column.scrollRectToVisible(new java.awt.Rectangle(0, 0, 1, 1)));
				} else if (isShowing() && active != null) {
					javax.swing.SwingUtilities.invokeLater(() -> active.scrollRectToVisible(
						new java.awt.Rectangle(0, 0, active.getWidth(), Math.min(active.getHeight(), 400))));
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
	 * or notice is unchanged is kept as it is, expanded or not, with whatever
	 * has been typed into it; a changed one gets a fresh card that inherits the
	 * old one's fold state.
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

	/** Reports what is new as read, whether or not it is on screen: for tests, and {@link #viewed}. */
	void read() {
		List<Notifications.Told> read = new ArrayList<>(told.requests());
		for (Notice n : told.notices()) {
			if (n.unread() && n.kind() != Kind.SECURITY) read.add(new Notifications.Told(n.id(), n.owner()));
		}
		read.removeIf(t -> !reported.add(t));
		if (!read.isEmpty()) listener.onRead(List.copyOf(read));
	}

	/** The owner has left the Inbox: what they saw there is no longer new. */
	void left() {
		fresh.clear();
		reported.clear();
		dirty = true;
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
		for (Notice n : told.notices()) if (n.unread()) fresh.add(InboxBinding.key(n));
		fresh.addAll(told.expired());
		sections.clear();
		for (Section section : Section.values()) sections.put(section, new ArrayList<>());

		Map<String, RequestCard> next = new LinkedHashMap<>();
		for (Inbox.Request r : requests) {
			String key = InboxBinding.key(r);
			RequestCard old = cards.get(key);
			RequestCard card;
			if (old != null && old.request().equals(r)) {
				card = old;
			} else {
				boolean expanded = (old != null) ? old.expanded() : r.open();
				card = new RequestCard(r, listener, expanded);
			}
			next.put(key, card);
		}
		cards.clear();
		cards.putAll(next);
		Map<String, NoticeCard> nextNotices = new LinkedHashMap<>();
		for (Notice n : told.notices()) {
			String key = InboxBinding.key(n);
			NoticeCard old = noticeCards.get(key);
			boolean isFresh = fresh.contains(key);
			nextNotices.put(key, (old != null && old.notice().equals(n) && old.fresh() == isFresh) ? old
				: new NoticeCard(n, actions, isFresh,
					(old != null && old.fresh() == isFresh) ? old.expanded() : section(n) != Section.EARLIER));
		}
		noticeCards.clear();
		noticeCards.putAll(nextNotices);
		fill();

		long open = requests.stream().filter(Inbox.Request::open).count();
		String soonest = summary(requests, System.currentTimeMillis());
		waiting.setText(soonest != null ? soonest : " ");
		waiting.setVisible(open > 0 && soonest != null);
		for (RequestCard card : cards.values()) {
			if (wired.add(card)) {
				card.form().onEngaged(() -> activate(card));
				card.onToggle(() -> {
					if (card.expanded()) activate(card);
				});
			}
		}
		if (active == null || !cards.containsValue(active) || !active.expanded()) {
			active = cards.values().stream().filter(c -> c.request().open() && c.expanded()).findFirst().orElse(null);
		}
		activate(active);

		column.removeAll();
		sections.forEach((section, shown) -> {
			if (shown.isEmpty()) return;
			column.add(heading(section, column.getComponentCount() == 0));
			for (JComponent card : shown) {
				column.add(Box.createVerticalStrut(section == Section.EARLIER ? 8 : 10));
				column.add(card);
			}
		});
		if (column.getComponentCount() == 0) column.add(empty);
		column.revalidate();
		column.repaint();
	}

	/** Puts each card in its section: requests in the order given, the rest newest first. */
	private void fill() {
		record Placed(JComponent card, long at) {
		}
		Map<Section, List<Placed>> mixed = new EnumMap<>(Section.class);
		for (Section section : Section.values()) mixed.put(section, new ArrayList<>());
		for (Map.Entry<String, NoticeCard> e : noticeCards.entrySet()) {
			mixed.get(section(e.getValue().notice())).add(new Placed(e.getValue(), e.getValue().notice().created()));
		}
		for (Map.Entry<String, RequestCard> e : cards.entrySet()) {
			Inbox.Request r = e.getValue().request();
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
		if (section == Section.SECURITY && sections.get(section).size() > 1) {
			row.add(Buttons.action("Mark all as seen", () -> listener.onRead(told.notices().stream()
				.filter(n -> n.kind() == Kind.SECURITY && n.unread())
				.map(n -> new Notifications.Told(n.id(), n.owner())).toList())));
		}
		return row;
	}

	private final NoticeCard.Listener actions = new NoticeCard.Listener() {
		@Override
		public void open(Notice notice) {
			listener.onOpen(notice);
		}

		@Override
		public void seen(Notice notice) {
			listener.onRead(List.of(new Notifications.Told(notice.id(), notice.owner())));
		}
	};

	/** Moves the view's one filled primary to {@code card}; every other card shows its action as a secondary. */
	private void activate(RequestCard card) {
		active = card;
		for (RequestCard c : cards.values()) c.form().setPrimaryActive(c == card);
	}

	/** Brings {@code request}'s card forward: unfolded, holding the primary, and scrolled into view. */
	public void focus(Inbox.Request request) {
		focus(InboxBinding.key(request));
	}

	/** Brings forward the card of the request or notice with this {@link InboxBinding#key key}, if it is still here. */
	public void focus(String key) {
		if (dirty) render();
		JComponent card;
		if (cards.get(key) instanceof RequestCard request) {
			request.setExpanded(true);
			if (request.request().open()) activate(request);
			card = request;
		} else if (noticeCards.get(key) instanceof NoticeCard told) {
			told.setExpanded(true);
			card = told;
		} else {
			return;
		}
		javax.swing.SwingUtilities.invokeLater(() -> card.scrollRectToVisible(
			new java.awt.Rectangle(0, 0, card.getWidth(), Math.min(card.getHeight(), 400))));
	}

	/**
	 * "Next expires in 28 min": the soonest expiry among the open requests, or
	 * null when none expires. The count is the top line's and the sidebar's.
	 */
	static String summary(List<Inbox.Request> requests, long now) {
		long next = requests.stream().filter(Inbox.Request::open).mapToLong(Inbox.Request::expires)
			.filter(t -> t > now).min().orElse(0);
		if (next == 0) return null;
		long mins = Math.max(1, (next - now + 59_999) / 60_000);
		String in = (mins < 120) ? mins + " min" : (mins < 48 * 60) ? (mins / 60) + " h" : (mins / (24 * 60)) + " days";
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
		fresh.clear();
		reported.clear();
		column.removeAll();
		notice.setText(" ");
		setInbox(List.of(), Notifications.Snapshot.NONE);
	}

	/** A response completes only its own form; other requests may still be sending. */
	public void showNotice(Inbox.Request request, String text) {
		notice.setText(text);
		RequestCard card = cards.get(InboxBinding.key(request));
		if (card != null) card.form().setBusy(false);
	}

}
