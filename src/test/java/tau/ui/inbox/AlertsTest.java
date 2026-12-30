package tau.ui.inbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tau.Inbox;
import tau.Notifications.Kind;
import tau.Notifications.Notice;
import tau.Notifications.Sender;
import tau.Notifications.Snapshot;
import tau.Notifications.Told;
import tau.ui.inbox.Alerts.Alert;
import tau.ui.inbox.Alerts.Where;

/** What the owner is told of, when, and how much of it, on a clock and in a place the test sets. */
class AlertsTest {

	private static final String OWNER = "did:key:z6MkAlerts";
	private static final long MINUTE = 60_000, HOUR = 60 * MINUTE, DAY = 24 * HOUR;

	private long now = 100 * DAY;
	private Where where = Where.AWAY;
	/** Where an alert is to show, when that isn't {@link #where}. */
	private Where at;
	private final List<Alert> shown = new ArrayList<>();
	private final Set<Alerts.About> off = java.util.EnumSet.noneOf(Alerts.About.class);
	private final Alerts.Delivery delivery = new Alerts.Delivery() {
		@Override
		public boolean wants(Alerts.About about) {
			return !off.contains(about);
		}

		@Override
		public Where where() {
			return where;
		}

		@Override
		public String name(String agent) {
			return agent;
		}

		@Override
		public boolean isPrivate(String agent) {
			return "private".equals(agent);
		}

		@Override
		public void show(Alert alert, Where in) {
			assertEquals(at != null ? at : where, in);
			shown.add(alert);
		}
	};
	private final Alerts alerts = new Alerts(delivery, () -> now, false);

	private Inbox.Request request(String id, String agent, long lifetime) {
		return new Inbox.Request(id, OWNER, agent, "Secret title " + id, null, List.of(),
			covia.grid.hitl.Hitl.OPEN.toString(), now, lifetime == 0 ? 0 : now + lifetime, null, OWNER);
	}

	private Notice notice(String id, String agent, Kind kind) {
		return new Notice(id, OWNER, agent == null ? Sender.TAU : Sender.AGENT, agent == null ? "tau" : OWNER + ":g:" + agent, kind, "Secret title " + id, null, null, null, null, null, null, now, false);
	}

	@Test
	void anAlertOpensItsItemAndNoneComesWhileLookingAtTheInbox() {
		alerts.request(request("r", "scout", DAY));
		assertEquals(OWNER + "/r", shown.get(0).item());
		assertNull(shown.get(0).kind());
		where = Where.INBOX;
		alerts.notice(notice("n", null, Kind.SECURITY));
		assertEquals(1, shown.size());
	}

	@Test
	void oneSourceIsToldOfOnceAMinute() {
		for (String id : List.of("a", "b", "c")) alerts.notice(notice(id, "scout", Kind.NEWS));
		alerts.notice(notice("d", "other", Kind.NEWS));
		assertEquals(2, shown.size(), "the first from each source");
		now += MINUTE - 1;
		alerts.tick(List.of());
		assertEquals(2, shown.size());
		now += 1;
		alerts.tick(List.of());
		assertEquals(3, shown.size(), "the rest together");
		assertNull(shown.get(2).item());
		alerts.notice(notice("e", "scout", Kind.NEWS));
		assertEquals(3, shown.size(), "and the next waits its minute out again");
		now += MINUTE;
		alerts.tick(List.of());
		assertEquals(OWNER + "/e", shown.get(3).item(), "a single one held is told of as itself");
	}

	@Test
	void securityIsNeverHeldBackAndSmallThingsAreNeverAnnounced() {
		alerts.notice(notice("fix", null, Kind.FIX));
		alerts.notice(notice("s1", null, Kind.SECURITY));
		alerts.notice(notice("s2", null, Kind.SECURITY));
		alerts.notice(notice("q", null, Kind.QUIET));
		assertEquals(List.of(OWNER + "/fix", OWNER + "/s1", OWNER + "/s2"), shown.stream().map(Alert::item).toList());
	}

	@Test
	void aLockedTauSaysNothingOfWhatItIsAbout() {
		where = Where.LOCKED;
		alerts.request(request("r", "scout", DAY));
		alerts.notice(notice("n", "other", Kind.NEWS));
		alerts.notice(notice("s", null, Kind.SECURITY));
		assertEquals(3, shown.size());
		for (Alert a : shown) {
			String said = a.title() + a.text();
			assertFalse(said.contains("Secret") || said.contains("scout") || said.contains("other"), said);
			assertNull(a.item());
		}
	}

	/** Whoever else sent it, and whatever they are called, neither the alert nor the card says it is from Tau alone. */
	@Test
	void onlyTausOwnNoticeGoesByTausName() {
		String app = tau.Tau.APP_NAME;
		alerts.notice(notice("tau", null, Kind.NEWS));
		String alert = shown.get(0).title(), card = NoticeCard.from(notice("tau", null, Kind.NEWS));
		for (Notice n : List.of(notice("agent", app, Kind.NEWS), from(Sender.OWNER, OWNER), from(Sender.OTHER, "did:web:elsewhere"))) {
			shown.clear();
			alerts.notice(n);
			assertNotEquals(alert, shown.get(0).title());
			assertNotEquals(card, NoticeCard.from(n));
		}
	}

	/** A notice that gives a time well before it arrived, as a reminder does that came due while Tau was closed. */
	private Notice late(java.time.LocalDateTime occurred, java.time.LocalDateTime arrived) {
		java.time.ZoneId zone = java.time.ZoneId.systemDefault();
		return new Notice("late", OWNER, Sender.TAU, "tau", Kind.NEWS, "Call the dentist", null, null, null, null, null, null,
			arrived.atZone(zone).toInstant().toEpochMilli(), false, occurred.atZone(zone).toInstant().toEpochMilli());
	}

	@Test
	void aLateNoticeSaysWhenItWasForOnItsCardAndInItsAlert() {
		java.time.LocalDateTime evening = java.time.LocalDateTime.of(2026, 6, 15, 18, 2);
		Notice sameDay = late(evening.withHour(9).withMinute(0), evening), dayBefore = late(evening.minusDays(1), evening);
		Notice onTime = notice("n", null, Kind.NEWS);

		assertNull(NoticeCard.earlier(onTime));
		assertEquals(RequestForm.when(onTime.created()), NoticeCard.times(onTime), "an ordinary notice shows when it arrived, as before");

		String time = NoticeCard.earlier(sameDay), arrived = RequestForm.when(sameDay.created());
		String clock = new java.text.SimpleDateFormat("HH:mm").format(new java.util.Date(sameDay.occurred()));
		assertTrue(time.endsWith(clock) && !time.endsWith(RequestForm.when(sameDay.occurred())), "the same day gives the clock time alone");
		assertTrue(NoticeCard.earlier(dayBefore).endsWith(RequestForm.when(dayBefore.occurred())), "another day gives the date too");
		assertNotEquals(clock, time, "it says what the time is, so it is not taken for the arrival");
		assertTrue(NoticeCard.times(sameDay).startsWith(time) && NoticeCard.times(sameDay).endsWith(arrived));

		alerts.notice(onTime);
		alerts.notice(new Notice("late", OWNER, Sender.AGENT, OWNER + ":g:scout", Kind.NEWS, "Call the dentist", null, null, null, null,
			null, null, sameDay.created(), false, sameDay.occurred()));
		assertEquals(onTime.title(), shown.get(0).text());
		assertTrue(shown.get(1).text().startsWith("Call the dentist") && shown.get(1).text().endsWith(time));
	}

	private Notice from(Sender sender, String from) {
		return new Notice(from, OWNER, sender, from, Kind.NEWS, "Title", null, null, null, null, null, null, now, false);
	}

	@Test
	void aPrivateAgentsTitlesStayInTheWindow() {
		alerts.request(request("r", "private", 2 * HOUR));
		alerts.notice(notice("n", "private", Kind.NEWS));
		now += MINUTE;
		alerts.tick(List.of());
		assertEquals(2, shown.size());
		for (Alert a : shown) assertFalse((a.title() + a.text()).contains("Secret"), a.toString());
	}

	@Test
	void aRequestIsRemindedOfOnceBeforeItLapses() {
		Inbox.Request week = request("week", null, 7 * DAY), day = request("day", null, DAY),
			hour = request("hour", null, HOUR), never = request("never", null, 0);
		List<Inbox.Request> open = List.of(week, day, hour, never);
		alerts.tick(open);
		now += DAY - 2 * HOUR;
		alerts.tick(open);
		alerts.tick(open);
		assertEquals(List.of(OWNER + "/day"), shown.stream().map(Alert::item).toList(), "two hours before");
		now += 5 * DAY + 2 * HOUR;
		alerts.tick(open);
		alerts.tick(open);
		assertEquals(List.of(OWNER + "/day", OWNER + "/week"), shown.stream().map(Alert::item).toList(), "a day before");
	}

	@Test
	void whatTheOwnerTurnedOffIsNotToldAndTheRestIs() {
		java.util.Map<Alerts.About, String> items = java.util.Map.of(Alerts.About.REQUESTS, "r", Alerts.About.NEWS, "n", Alerts.About.FIXES, "f", Alerts.About.SECURITY, "s");
		for (Alerts.About about : items.keySet()) {
			shown.clear();
			off.clear();
			off.add(about);
			Alerts some = new Alerts(delivery, () -> now, false);
			some.request(request("r", "scout", DAY));
			some.notice(notice("n", "one", Kind.NEWS));
			some.notice(notice("f", "two", Kind.FIX));
			some.notice(notice("s", null, Kind.SECURITY));
			assertEquals(items.entrySet().stream().filter(e -> e.getKey() != about).map(e -> OWNER + "/" + e.getValue()).collect(java.util.stream.Collectors.toSet()),
				new java.util.HashSet<>(shown.stream().map(Alert::item).toList()), about.name());
		}
	}

	private static final Alerts.Chat CHAT = new Alerts.Chat("scout", "5e55");

	@Test
	void aReplyInAnotherChatIsNamedInTheWindowAndNotOnTheDesktop() {
		for (Where in : List.of(Where.IN_APP, Where.INBOX, Where.AWAY)) {
			shown.clear();
			where = in;
			at = (in == Where.INBOX) ? Where.IN_APP : in; // the Inbox doesn't show it, so looking there is being elsewhere
			alerts.replied(CHAT, "Secret title", false, MINUTE);
			alerts.replied(CHAT, "Secret title", true, MINUTE);
			assertEquals(List.of(CHAT, CHAT), shown.stream().map(Alert::chat).toList(), "each told of, and each opens the chat");
			assertNotEquals(shown.get(0).title(), shown.get(1).title(), "a failure is not told of as a reply");
			for (Alert a : shown) assertEquals(in != Where.AWAY, (a.title() + a.text()).contains("Secret"), in + ": " + a);
		}
		shown.clear();
		where = at = Where.IN_APP;
		alerts.replied(new Alerts.Chat("private", "5e55"), "Secret title", false, MINUTE);
		assertFalse((shown.get(0).title() + shown.get(0).text()).contains("Secret"), "a private agent's stays in its chat");
	}

	@Test
	void aQuickReplyIsNotWorthADesktopNotificationButAFailureIs() {
		alerts.replied(CHAT, "t", false, Alerts.QUICK_MILLIS - 1);
		assertEquals(0, shown.size());
		alerts.replied(CHAT, "t", true, 1);
		assertEquals(1, shown.size());
		where = at = Where.IN_APP;
		alerts.replied(CHAT, "t", false, 1);
		assertEquals(2, shown.size(), "in the window it costs nothing");
		off.add(Alerts.About.CHATS);
		alerts.replied(CHAT, "t", true, MINUTE);
		assertEquals(2, shown.size(), "turned off");
	}

	@Test
	void aLockedTauSaysNothingOfWhichChatReplied() {
		where = at = Where.LOCKED;
		alerts.replied(CHAT, "Secret title", false, MINUTE);
		Alert a = shown.get(0);
		assertEquals(CHAT, a.chat(), "pressed once unlocked, it opens the chat");
		assertFalse((a.title() + a.text()).contains("scout") || (a.title() + a.text()).contains("Secret"), a.toString());
	}

	@Test
	void whatIsHeldIsNotToldOnceItsKindIsTurnedOff() {
		alerts.request(request("a", "scout", DAY));
		alerts.request(request("b", "scout", DAY));
		off.add(Alerts.About.REQUESTS);
		now += MINUTE;
		alerts.tick(List.of());
		assertEquals(1, shown.size());
	}

	@Test
	void theSummaryLeavesOutWhatIsOffAndWithoutItAReminderStillComes() {
		Inbox.Request soon = request("soon", null, 3 * DAY);
		now += 2 * DAY + HOUR;
		Snapshot told = new Snapshot(List.of(notice("n", null, Kind.NEWS)), Set.of(), List.of());
		off.add(Alerts.About.REQUESTS);
		Alerts greeting = new Alerts(delivery, () -> now, true);
		greeting.begin(List.of(soon), told);
		assertEquals(List.of("1 notice"), shown.stream().map(Alert::text).toList());
		shown.clear();
		off.clear();
		off.add(Alerts.About.SUMMARY);
		greeting = new Alerts(delivery, () -> now, true);
		greeting.begin(List.of(soon), told);
		assertEquals(0, shown.size());
		off.add(Alerts.About.REQUESTS);
		greeting.tick(List.of(soon));
		assertEquals(0, shown.size());
		off.remove(Alerts.About.REQUESTS);
		greeting.tick(List.of(soon));
		greeting.tick(List.of(soon));
		assertEquals(List.of(OWNER + "/soon"), shown.stream().map(Alert::item).toList(), "once, and once it is wanted");
	}

	@Test
	void comingBackGetsOneSummary() {
		Inbox.Request soon = request("soon", null, 3 * DAY);
		now += 2 * DAY + HOUR;
		Snapshot told = new Snapshot(List.of(notice("n", null, Kind.NEWS), notice("s", null, Kind.SECURITY)),
			Set.of(OWNER + "/gone"), List.of(new Told("t", OWNER)));
		Alerts greeting = new Alerts(delivery, () -> now, true);
		greeting.begin(List.of(soon), told);
		greeting.tick(List.of(soon));
		assertEquals(1, shown.size(), "a reminder already due is part of it");
		for (String count : List.of("1 ", "1 ", "2 ")) assertTrue(shown.get(0).text().contains(count));
		alerts.begin(List.of(soon), told);
		new Alerts(delivery, () -> now, true).begin(List.of(), Snapshot.NONE);
		assertEquals(1, shown.size(), "none for a view already open, or with nothing new");
	}
}
