package tau.ui.inbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tau.Inbox;
import tau.Notifications.Kind;
import tau.Notifications.Notice;
import tau.Notifications.Snapshot;
import tau.Notifications.Told;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;
import tau.ui.inbox.InboxScreen.Section;
import tau.ui.shell.News;

/** Where the Inbox puts each request and notice, and what reading them does. Headless. */
@ReadsLook
@OnEventThread
class InboxSectionsTest {

	private static final String OWNER = "did:key:z6MkSections";

	private final List<Told> read = new ArrayList<>();
	private final List<Notice> opened = new ArrayList<>();
	private final InboxScreen screen = new InboxScreen(new InboxScreen.Listener() {
		@Override
		public void onAnswer(Inbox.Request r, Inbox.Answer a) {
		}

		@Override
		public void onReject(Inbox.Request r, String reason) {
		}

		@Override
		public void onOpen(Notice notice) {
			opened.add(notice);
		}

		@Override
		public void onRead(List<Told> told) {
			read.addAll(told);
		}
	});

	private static Notice notice(String id, Kind kind, long at, boolean read) {
		return new Notice(id, OWNER, tau.Notifications.Sender.TAU, "tau", kind, id, "Text", null, "home", null, null, null, at, read);
	}

	private static Inbox.Request request(String id, String status, long at) {
		return new Inbox.Request(id, null, null, id, null, List.of(), status, at, at + 10, null, OWNER);
	}

	private void show(List<Inbox.Request> requests, Set<String> expired, Notice... notices) {
		screen.setInbox(requests, new Snapshot(List.of(notices), expired, List.of(new Told("told-of-request", OWNER))));
		screen.renderNow();
	}

	private List<String> ids(Section section) {
		return screen.shown(section).stream().map(c -> c instanceof NoticeCard n ? n.notice().id()
			: ((RequestCard) c).request().id()).toList();
	}

	private NoticeCard card(Section section, int i) {
		return (NoticeCard) screen.shown(section).get(i);
	}

	@Test
	void eachHasItsPlaceAndKeepsItUntilTheOwnerLeaves() {
		List<Inbox.Request> requests = List.of(request("open", "open", 1), request("lapsed", "expired", 30),
			request("answered", "answered", 20));
		show(requests, Set.of(OWNER + "/lapsed"), notice("news", Kind.NEWS, 50, false), notice("quiet", Kind.QUIET, 10, false),
			notice("sign-in", Kind.FIX, 5, true), notice("threat", Kind.SECURITY, 2, false), notice("old", Kind.NEWS, 25, true));
		assertEquals(List.of("threat"), ids(Section.SECURITY));
		assertEquals(List.of("open"), ids(Section.WAITING));
		assertEquals(List.of("news", "lapsed", "quiet", "sign-in"), ids(Section.NOTICES), "newest first, and what needs fixing stays");
		assertEquals(List.of("old", "answered"), ids(Section.EARLIER));

		screen.read();
		assertEquals(Set.of("news", "quiet", "told-of-request"), Set.copyOf(read.stream().map(Told::id).toList()),
			"looking reads all but a security notice");
		int reported = read.size();
		screen.read();
		assertEquals(reported, read.size(), "once each");

		show(requests, Set.of(), notice("news", Kind.NEWS, 50, true), notice("quiet", Kind.QUIET, 10, true),
			notice("sign-in", Kind.FIX, 5, true), notice("threat", Kind.SECURITY, 2, false), notice("old", Kind.NEWS, 25, true));
		assertEquals(List.of("news", "lapsed", "quiet", "sign-in"), ids(Section.NOTICES), "nothing moves under the owner's eyes");
		assertTrue(card(Section.NOTICES, 0).fresh());
		screen.left();
		screen.renderNow();
		assertEquals(List.of("sign-in"), ids(Section.NOTICES));
		assertEquals(List.of("news", "lapsed", "old", "answered", "quiet"), ids(Section.EARLIER));
		assertFalse(card(Section.EARLIER, 0).expanded());
	}

	@Test
	void aSecurityNoticeWaitsForSeen() {
		Notice threat = notice("threat", Kind.SECURITY, 1, false);
		show(List.of(), Set.of(), threat);
		NoticeCard card = card(Section.SECURITY, 0);
		assertNotNull(card.seen);
		card.seen.doClick(0);
		assertEquals(List.of(new Told("threat", OWNER)), read);
		show(List.of(), Set.of(), notice("threat", Kind.SECURITY, 1, true));
		assertEquals(List.of("threat"), ids(Section.EARLIER), "kept as the record of what was done");
		assertNull(card(Section.EARLIER, 0).seen);
	}

	@Test
	void aNoticeThatNamesOnlyAPageLeadsThere() {
		Notice news = new Notice("update", OWNER, tau.Notifications.Sender.TAU, "tau", Kind.NEWS, "Update", "Text", null, null, null, null,
			"https://example.com/", 1, false);
		show(List.of(), Set.of(), news);
		((javax.swing.AbstractButton) card(Section.NOTICES, 0).open).doClick(0);
		assertEquals(List.of(news), opened);
	}

	@Test
	void anUnchangedCardIsKeptAsItIs() {
		Notice news = notice("news", Kind.NEWS, 1, false);
		show(List.of(), Set.of(), news);
		NoticeCard card = card(Section.NOTICES, 0);
		card.setExpanded(false);
		show(List.of(), Set.of(), news, notice("more", Kind.NEWS, 2, false));
		assertSame(card, card(Section.NOTICES, 1));
		screen.focus(OWNER + "/news");
		assertTrue(card.expanded(), "an alert brings its own item forward");
	}

	@Test
	void theDotIsForWhatIsNewAndRedForSecurity() {
		assertEquals(News.NONE, News.of(Snapshot.NONE));
		assertEquals(News.NONE, News.of(new Snapshot(List.of(notice("a", Kind.SECURITY, 1, true)), Set.of(), List.of())));
		assertEquals(News.UNREAD, News.of(new Snapshot(List.of(), Set.of("lapsed"), List.of())));
		assertEquals(News.UNREAD, News.of(new Snapshot(List.of(notice("a", Kind.NEWS, 1, false)), Set.of(), List.of())));
		assertEquals(News.SECURITY, News.of(new Snapshot(List.of(notice("a", Kind.NEWS, 1, false),
			notice("b", Kind.SECURITY, 1, false)), Set.of(), List.of())));
	}
}
