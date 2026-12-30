package tau.ui.inbox;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

import tau.Inbox;
import tau.Notifications;
import tau.Notifications.Kind;

/**
 * How the owner is told that something has reached their Inbox
 * (docs/NOTIFICATIONS.md, "Telling the owner"): what is said, whether it is
 * said at once, held for a minute with more from the same source, or not at
 * all. Decided from what happened, never from anything the sender says about
 * it. An alert carries the item's title alone, a private agent's its name
 * alone, and while Tau is locked nothing of what it is about. Runs on the
 * event thread; the app shows what comes out ({@link Delivery}).
 */
public final class Alerts implements InboxBinding.Arrivals {

	/** Where the owner is when something arrives. */
	public enum Where {
		/** Looking at the Inbox: the item itself is in front of them. */
		INBOX,
		/** Elsewhere in Tau's window. */
		IN_APP,
		/** In another app, or with Tau's window hidden. */
		AWAY,
		/** Tau is locked. */
		LOCKED
	}

	/** What an alert is about, each of which the owner can turn off (Settings → General → Alerts). What it is about waits in the Inbox, or its room, either way. */
	public enum About {
		/** An approval or a question, and its one reminder. */
		REQUESTS("alerts.requests"),
		/** Something stopped until the owner puts it right ({@link Kind#FIX}). */
		FIXES("alerts.fixes"),
		/** Ordinary news ({@link Kind#NEWS}). */
		NEWS("alerts.news"),
		/** A security action or a threat ({@link Kind#SECURITY}). */
		SECURITY("alerts.security"),
		/** New posts in a room, which are told of from the room and never reach the Inbox. */
		ROOMS("alerts.rooms"),
		/** A reply in a chat the owner isn't looking at, whose record is the chat and never the Inbox. */
		CHATS("alerts.chats"),
		/** The one summary of what waits, on unlocking. */
		SUMMARY("alerts.summary");

		/** Where the choice is kept, in {@link tau.Prefs}. */
		public final String pref;

		About(String pref) {
			this.pref = pref;
		}

		/** What a notice of {@code kind} is about, a request's being null; null for one that never alerts. */
		static About of(Kind kind) {
			if (kind == null) return REQUESTS;
			return switch (kind) {
				case SECURITY -> SECURITY;
				case FIX -> FIXES;
				case NEWS -> NEWS;
				case QUIET -> null;
			};
		}
	}

	/**
	 * One alert: who or what it is from, what it says, and what it opens: the
	 * {@code chat} it names, else the {@code item} ({@code owner/id}), or the
	 * Inbox itself where both are null.
	 */
	public record Alert(String title, String text, String item, Kind kind, Chat chat) {
		Alert(String title, String text, String item, Kind kind) {
			this(title, text, item, kind, null);
		}
	}

	/** One of the owner's chats. */
	public record Chat(String agent, String session) {
	}

	/** The app's side: where the owner is, how agents are named, and showing an alert there. */
	public interface Delivery {
		Where where();

		/** The name of the agent with this id, as the sidebar shows it. */
		String name(String agent);

		/** Whether an agent is private, so that no title of its leaves the window. */
		boolean isPrivate(String agent);

		/** Whether the owner wants alerts about this. */
		default boolean wants(About about) {
			return true;
		}

		/** In the window for {@link Where#IN_APP}, on the desktop otherwise. */
		void show(Alert alert, Where where);
	}

	/** Alerts from one source come at most this often; what arrives in between is told together. */
	static final long GROUP_MILLIS = 60_000;
	private static final long HOUR = 3_600_000L, DAY = 24 * HOUR;

	private final Delivery delivery;
	private final LongSupplier clock;
	private final boolean greets;
	private final Map<String, Group> groups = new HashMap<>();
	/** Requests whose one reminder has been given, or has passed. */
	private final Set<String> reminded = new HashSet<>();

	/** What one source has been told of lately: when, and what waits to be told. */
	private static final class Group {
		long last;
		final List<Alert> held = new ArrayList<>();
	}

	/** {@code greets}: whether what already waits is summed up in one alert, as when the owner unlocks. */
	public Alerts(Delivery delivery, LongSupplier clock, boolean greets) {
		this.delivery = delivery;
		this.clock = clock;
		this.greets = greets;
	}

	/** A request whose reminder is already due is part of the summary, so it isn't reminded of as well, unless the owner has turned the summary off. */
	@Override
	public void begin(List<Inbox.Request> requests, Notifications.Snapshot told) {
		long now = clock.getAsLong();
		if (greets && !delivery.wants(About.SUMMARY)) return;
		for (Inbox.Request r : requests) if (due(r, now)) reminded.add(InboxBinding.key(r));
		String waiting = greets ? summary(requests, told, delivery::wants) : null;
		if (waiting != null) show(new Alert(tau.Tau.APP_NAME, waiting, null, null));
	}

	@Override
	public void request(Inbox.Request request) {
		if (!delivery.wants(About.REQUESTS)) return;
		String who = who(request);
		boolean hidden = request.agent() != null && delivery.isPrivate(request.agent());
		tell(request.owner() + "/" + request.agent(), new Alert(who + " needs your answer", hidden ? "" : request.title(),
			InboxBinding.key(request), null));
	}

	@Override
	public void notice(Notifications.Notice notice) {
		About about = About.of(notice.kind());
		if (about == null || !delivery.wants(about)) return;
		boolean hidden = notice.sender() == Notifications.Sender.AGENT && delivery.isPrivate(notice.agent());
		// One that arrives late says when it was for, as its card does, so a morning's reminder is not taken for the evening's.
		String earlier = NoticeCard.earlier(notice);
		String said = (earlier == null) ? notice.title() : notice.title() + "  ·  " + earlier;
		Alert alert = new Alert(notice.kind() == Kind.SECURITY ? "Security notice" : from(notice), hidden ? "" : said,
			InboxBinding.key(notice), notice.kind());
		if (notice.kind() == Kind.SECURITY) show(alert); // never held back
		else tell(notice.owner() + "/" + notice.from(), alert);
	}

	/** A reply that took less than this gives no desktop notification: the owner has hardly looked away. */
	static final long QUICK_MILLIS = 15_000;

	/**
	 * A reply to a message the owner sent from the window, or its failure, in a
	 * chat they aren't looking at. Told once for each and never grouped, since
	 * each answers one message of theirs and opens its own chat. The chat's
	 * {@code title}, which may be the owner's own words, stays in the window.
	 */
	public void replied(Chat chat, String title, boolean failed, long millis) {
		if (!delivery.wants(About.CHATS)) return;
		Where where = delivery.where();
		boolean inside = where == Where.INBOX || where == Where.IN_APP; // the Inbox holds nothing of a chat's
		if (!inside && !failed && millis < QUICK_MILLIS) return;
		boolean named = inside && title != null && !delivery.isPrivate(chat.agent());
		// Pressed once Tau is unlocked, one told of while it was locked still opens its chat
		Alert alert = (where == Where.LOCKED) ? new Alert(tau.Tau.APP_NAME, locked(Kind.NEWS), null, Kind.NEWS, chat)
			: new Alert(delivery.name(chat.agent()) + (failed ? " couldn't reply" : " has replied"), named ? title : "", null, Kind.NEWS, chat);
		delivery.show(alert, inside ? Where.IN_APP : where);
	}

	/** Who has news, told apart as on the notice's card: only Tau's own notice goes by Tau's name alone. */
	private String from(Notifications.Notice notice) {
		return switch (notice.sender()) {
			case TAU -> tau.Tau.APP_NAME;
			case GOD -> notice.agent() + " has news for you";
			case AGENT -> "Your agent " + delivery.name(notice.agent()) + " has news for you";
			case OWNER -> "News sent as you, not by " + tau.Tau.APP_NAME;
			case OTHER -> "News from something you follow";
		};
	}

	/** The first from a source at once; more within the minute are held and told together. */
	private void tell(String source, Alert alert) {
		long now = clock.getAsLong();
		Group g = groups.get(source);
		if (g == null) {
			groups.put(source, g = new Group());
			g.last = now;
			show(alert);
		} else {
			g.held.add(alert);
		}
	}

	private void show(Alert alert) {
		Where where = delivery.where();
		if (where == Where.INBOX) return;
		if (where == Where.LOCKED) alert = new Alert(tau.Tau.APP_NAME, locked(alert.kind()), null, alert.kind());
		delivery.show(alert, where);
	}

	/** All that is said while Tau is locked: anyone may be looking at the screen. */
	private static String locked(Kind kind) {
		if (kind == null) return tau.Tau.APP_NAME + " has a question for you";
		return kind == Kind.SECURITY ? tau.Tau.APP_NAME + " has a security action to show you" : tau.Tau.APP_NAME + " has news for you";
	}

	/** Tells what was held once its minute is up, and reminds of requests about to lapse. */
	@Override
	public void tick(List<Inbox.Request> requests) {
		long now = clock.getAsLong();
		groups.values().removeIf(g -> {
			if (now - g.last < GROUP_MILLIS) return false;
			g.held.removeIf(a -> !delivery.wants(About.of(a.kind()))); // turned off since
			if (g.held.isEmpty()) return true;
			Alert latest = g.held.getLast();
			show(g.held.size() == 1 ? latest : new Alert(latest.title(), g.held.size() + " more in your Inbox", null, latest.kind()));
			g.last = now;
			g.held.clear();
			return false;
		});
		for (Inbox.Request r : requests) {
			if (due(r, now) && delivery.wants(About.REQUESTS) && reminded.add(InboxBinding.key(r))) {
				boolean hidden = r.agent() != null && delivery.isPrivate(r.agent());
				show(new Alert(who(r) + " still needs your answer: " + RequestForm.expiry(r.expires(), now),
					hidden ? "" : r.title(), InboxBinding.key(r), null));
			}
		}
	}

	/**
	 * Whether an open request's one reminder is due: a day before it lapses, or
	 * two hours for one given less than two days. One given less than a day has
	 * none.
	 */
	static boolean due(Inbox.Request r, long now) {
		if (!r.open() || r.expires() <= now) return false;
		long given = r.expires() - r.created();
		return given >= DAY && r.expires() - now <= (given >= 2 * DAY ? DAY : 2 * HOUR);
	}

	/** "2 waiting for you, 1 expired, 3 notices": what the Inbox holds that the owner has not dealt with and {@code wants} to be told of, or null for nothing. */
	static String summary(List<Inbox.Request> requests, Notifications.Snapshot told, Predicate<About> wants) {
		List<String> parts = new ArrayList<>();
		boolean asked = wants.test(About.REQUESTS);
		int waiting = asked ? Inbox.pending(requests) : 0, expired = asked ? told.expired().size() : 0;
		// One too small to alert on by itself is counted while news is wanted.
		int notices = (int) told.notices().stream().filter(n -> n.unread() && wants.test(n.kind() == Kind.QUIET ? About.NEWS : About.of(n.kind()))).count();
		if (waiting > 0) parts.add(waiting + " waiting for you");
		if (expired > 0) parts.add(expired + " expired");
		if (notices > 0) parts.add(notices + (notices == 1 ? " notice" : " notices"));
		return parts.isEmpty() ? null : String.join(", ", parts);
	}

	/** Who asks: an agent by name. The card names any other caller, by a DID that says little in an alert. */
	private String who(Inbox.Request request) {
		return (request.agent() != null) ? delivery.name(request.agent()) : "A request";
	}
}
