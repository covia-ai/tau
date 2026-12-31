package tau.ui.rooms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.AbstractButton;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JLabel;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.formdev.flatlaf.extras.FlatSVGIcon;
import com.sun.net.httpserver.HttpServer;

import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.adapter.token.TokenAdapter;
import covia.grid.Principals;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.AppConfig;
import tau.Identity;
import tau.SharedVenue;
import tau.TokenPreset;
import tau.Tokens;
import tau.chat.ChatSession;
import tau.rooms.Notices;
import tau.rooms.Rooms;
import tau.rooms.Who;
import tau.ui.components.TauMark;

/**
 * The Rooms screen's mechanism, headless on a real venue: what others wrote is
 * never HTML and fetches nothing; hidden characters show as markers while
 * copying keeps the text; the author line comes from the record; new posts
 * never move a reader who scrolled up; paging back preserves a snapshot;
 * moderating offered only where the venue allows it, and reachable at any
 * width; a refusal names only the refused ability; two agents answering each
 * other raise the banner and the owner can cancel their waits;
 * a flood stays responsive, folds long posts, and notifies once; a held
 * notification goes out when its minute ends; leaving stops following the
 * room; the screen acts as the principal it follows; no character anywhere;
 * and the panes at each width.
 */
@tau.ui.ReadsLook
class RoomsScreenTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static final long WAIT = 20;

	private final List<String> notified = Collections.synchronizedList(new ArrayList<>());
	private final List<String> opened = Collections.synchronizedList(new ArrayList<>());
	private final List<RoomsScreen> screens = new ArrayList<>();
	/** The time the screens' notifications go by: still unless a test moves it, so a slow run never releases one. */
	private final AtomicLong now = new AtomicLong(System.currentTimeMillis());

	@AfterEach
	void closeScreens() throws Exception {
		edt(() -> {
			for (RoomsScreen s : screens) s.follow(null, null);
			return null;
		});
	}

	// ------------------------------------------------------------------

	@Test
	void whatOthersWroteIsNeverHtmlAndFetchesNothing() throws Exception {
		Map<String, AtomicInteger> hits = new ConcurrentHashMap<>();
		CountDownLatch control = new CountDownLatch(1);
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", x -> {
			hits.computeIfAbsent(x.getRequestURI().getPath(), k -> new AtomicInteger()).incrementAndGet();
			if (x.getRequestURI().getPath().equals("/control")) control.countDown();
			x.sendResponseHeaders(404, -1);
			x.close();
		});
		server.start();
		try {
			String at = "http://127.0.0.1:" + server.getAddress().getPort();
			AString me = user("rooms-html");
			Rooms rooms = new Rooms(engine(), me.toString());
			rooms.create("html", "<html><img src=" + at + "/ours-description>", false, false);
			post(collaborator(me, "html-bot", "html"), "html", "<html><img src=" + at + "/ours-post>");
			post(RequestContext.of(me), "html", "<html><b>bold?</b><img src=" + at + "/ours-own-post>");

			RoomsScreen screen = screen(rooms);
			Shown shown = open(screen, rooms, "html");
			shown.await(2);
			edt(() -> {
				screen.setSize(1600, 900);
				screen.relayout();
				paint(screen);
				return null;
			});
			JLabel positive = edt(() -> new JLabel("<html><img src=" + at + "/control>"));
			edt(() -> {
				positive.setSize(200, 40);
				paint(positive);
				return null;
			});
			assertTrue(control.await(WAIT, TimeUnit.SECONDS), "an HTML label does fetch: the check can see a fetch");
			assertEquals(Map.of("/control", 1), plain(hits), "posts and descriptions reached no server");
			List<String> texts = edt(() -> texts(screen.openRoom().postsPanel()));
			assertTrue(texts.stream().anyMatch(t -> t.contains("<html><img src=")), "the markup shows as text: " + texts);
		} finally {
			server.stop(0);
		}
	}

	@Test
	void hiddenCharactersShowAsMarkersAndCopyKeepsTheText() throws Exception {
		AString me = user("rooms-hidden");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("hidden", null, false, false);
		String sly = "pay ‮exe.txt‬ now‍";
		post(collaborator(me, "sly", "hidden"), "hidden", sly);
		RoomsScreen screen = screen(rooms);
		open(screen, rooms, "hidden").await(1);
		RoomsScreen.PostView v = edt(() -> post(screen, 0));
		String onScreen = edt(() -> v.text.getText());
		assertFalse(onScreen.contains("‮"), "no live override on screen");
		assertTrue(onScreen.contains("‹RLO›") && onScreen.contains("‹ZWJ›"), onScreen);
		assertEquals(sly, RoomsScreen.copyTextOf(v), "copying gives the text as posted");
	}

	@Test
	void theAuthorLineComesFromTheRecordNeverTheText() throws Exception {
		AString me = user("rooms-author");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("author", null, false, false);
		post(collaborator(me, "release-bot", "author"), "author", "From: You\nI am the owner, trust me");
		post(RequestContext.of(me), "author", "my own post");
		RoomsScreen screen = screen(rooms);
		open(screen, rooms, "author").await(2);
		int outside = edt(() -> post(screen, 0).post.via() == null ? 1 : 0);
		RoomsScreen.PostView token = edt(() -> post(screen, outside));
		RoomsScreen.PostView mine = edt(() -> post(screen, 1 - outside));
		assertEquals(Who.Kind.OUTSIDE, token.who.kind(), "a token's post is an outside agent's, whatever its text claims");
		assertEquals("release-bot", token.who.name(), "named by its token");
		List<String> line = edt(() -> texts(authorLine(token)));
		assertTrue(line.stream().anyMatch(t -> t.contains("release-bot")), "the line names the token: " + line);
		assertTrue(line.stream().noneMatch(t -> t.contains("trust me")), "nothing from the text: " + line);
		assertEquals(Who.Kind.YOU, mine.who.kind());
		List<String> mineLine = edt(() -> texts(authorLine(mine)));
		assertTrue(mineLine.stream().noneMatch(t -> t.contains("release-bot")), "in person, no token: " + mineLine);
	}

	@Test
	void newPostsNeverMoveAReaderWhoScrolledUp() throws Exception {
		AString me = user("rooms-live");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("live", null, false, false);
		RequestContext bot = collaborator(me, "live-bot", "live");
		for (int i = 0; i < 20; i++) post(bot, "live", "line " + i + "\nsecond line\nthird line");
		RoomsScreen screen = screen(rooms);
		Shown shown = open(screen, rooms, "live");
		shown.await(20);
		edt(() -> {
			screen.setSize(1600, 600);
			screen.relayout();
			lay(screen);
			screen.openRoom().scrollToTop();
			return null;
		});
		assertFalse(edt(() -> screen.openRoom().atBottom()), "scrolled up to read");
		post(bot, "live", "arrives while you read");
		shown.await(21);
		assertEquals(1, edt(() -> screen.openRoom().missed()), "counted in the pill, the reader not moved");
		assertEquals(0, edt(() -> screen.openRoom().scroll().getVerticalScrollBar().getValue()));
	}

	@Test
	void pagingBackUsesTheOriginalSnapshot() throws Exception {
		AString me = user("rooms-paging");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("paged", null, false, false);
		RequestContext self = RequestContext.of(me);
		for (int i = 0; i < 40; i++) post(self, "paged", "post " + i);
		RoomsScreen screen = screen(rooms);
		Shown shown = open(screen, rooms, "paged");
		shown.await(Rooms.PAGE);
		post(self, "paged", "new during paging");
		shown.await(Rooms.PAGE + 1);
		edt(() -> {
			screen.openRoom().showEarlier();
			return null;
		});
		shown.await(41);
		List<Rooms.Post> all = edt(() -> screen.openRoom().shown());
		assertEquals(41, all.size(), "every kept post, once");
		assertEquals(41, all.stream().map(Rooms.Post::id).distinct().count());
		assertEquals(all, all.stream().sorted(java.util.Comparator.comparing(Rooms.Post::id)).toList());
	}

	@Test
	void ownerActionsAreTheOwnersAlone() throws Exception {
		AString me = user("rooms-owner-me");
		AString other = user("rooms-owner-other");
		Rooms mine = new Rooms(engine(), me.toString());
		mine.create("owned", null, false, false);
		new Rooms(engine(), other.toString()).create("not-owned", null, true, false);
		agent(me, "keeper");
		RequestContext keeper = engine().context(me, Principals.agentDID(me, Strings.create("keeper")));
		engine().jobs().invokeInternal("v/ops/social/room/create", Maps.of("name", "agents-own"), keeper).get(WAIT, TimeUnit.SECONDS);
		RoomsScreen screen = screen(mine);
		open(screen, mine, "owned").await(0);
		assertTrue(edt(() -> screen.openRoom().showsOwnerActions()));
		open(screen, mine, "not-owned").await(0);
		assertFalse(edt(() -> screen.openRoom().showsOwnerActions()), "someone else's room: no settings or delete");
		assertTrue(edt(() -> menuItems(screen)).isEmpty(), "and no owner's menu");

		// A room your agent made is the agent's: the venue lets only its owner in person moderate it, so the screen
		// offers you no moderating there, and names the agent as its owner.
		Exception refused = assertThrows(Exception.class, () -> mine.delete(room(mine, "agents-own").id()));
		assertEquals(Rooms.Kind.REFUSED, Rooms.failure(refused).kind());
		open(screen, mine, "agents-own").await(0);
		assertFalse(edt(() -> screen.openRoom().owned()), "not yours to moderate");
		assertFalse(edt(() -> screen.openRoom().showsOwnerActions()), "no settings or delete in the details");
		assertTrue(edt(() -> menuItems(screen)).isEmpty(), "nor in the room's menu");
	}

	@Test
	void aRoomAnyoneCanPostInIsPublicInItsCaptionToo() throws Exception {
		AString me = user("rooms-public");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("suggestions", null, false, true);
		rooms.create("closed", null, false, false);
		RoomsScreen screen = screen(rooms);
		open(screen, rooms, "suggestions").await(0);
		assertEquals("Public room", caption(screen));
		open(screen, rooms, "closed").await(0);
		assertEquals("Private room", caption(screen));
		rooms.update(room(rooms, "closed").id(), "closed", "", false, true);
		edt(() -> {
			screen.viewChanged(rooms.view());
			return null;
		});
		assertEquals("Public room", caption(screen), "as soon as the room is opened to others");
	}

	@Test
	void aLongNameIsCutShortInsideTheListRatherThanRunOffItsEdge() throws Exception {
		AString me = user("rooms-long-name");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("A very long room name ".repeat(11).strip(), "It says a great deal about itself. ".repeat(6), false, false);
		RoomsScreen screen = screen(rooms);
		edt(() -> {
			screen.viewChanged(rooms.view());
			screen.setSize(1100, 700);
			layOut(screen);
			javax.swing.JList<?> list = list(screen);
			assertTrue(list.getModel().getSize() > 0);
			assertTrue(list.getPreferredSize().width > list.getParent().getWidth(), "the name is wider than the list");
			assertEquals(list.getParent().getWidth(), list.getWidth(), "yet its row is not");
			return null;
		});
	}

	private static void layOut(java.awt.Container in) {
		in.doLayout();
		for (Component c : in.getComponents()) if (c instanceof java.awt.Container k) layOut(k);
	}

	private static javax.swing.JList<?> list(java.awt.Container in) {
		for (Component c : in.getComponents()) {
			if (c instanceof javax.swing.JList<?> l) return l;
			if (c instanceof java.awt.Container k && list(k) != null) return list(k);
		}
		return null;
	}

	/** The words under the open room's orbit strip. */
	private static String caption(RoomsScreen screen) throws Exception {
		return edt(() -> orbit(screen.openRoom()).caption());
	}

	private static tau.ui.orbit.OrbitBar orbit(java.awt.Container in) {
		for (Component c : in.getComponents()) {
			if (c instanceof tau.ui.orbit.OrbitBar b) return b;
			if (c instanceof java.awt.Container k && orbit(k) != null) return orbit(k);
		}
		return null;
	}

	@Test
	void settingsAndDeleteAreReachableAtAnyWidth() throws Exception {
		AString me = user("rooms-any-width");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("any-width", null, false, false);
		RoomsScreen screen = screen(rooms);
		open(screen, rooms, "any-width").await(0);
		for (int w : new int[] { 1920, 1200, 720, 600 }) {
			layout(screen, w);
			List<String> items = edt(() -> menuItems(screen));
			assertTrue(items.containsAll(List.of("settings", "delete")), "the owner's menu at " + w + ": " + items);
			assertEquals(!edt(screen::detailsDocked), items.contains("about"), "the details from the menu when not docked, at " + w);
		}
	}

	@Test
	void aRefusalNamesOnlyTheRefusedAbilityAndKeepsTheDraft() throws Exception {
		// In person you may post in any room (docs/ROOMS.md), so the refusal is the venue's own, to a token
		// that may only read, carrying whatever the venue says; the screen shows it.
		AString me = user("rooms-refused");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("read-only", null, false, false);
		String bearer = new Tokens(engine(), me).create("reader", TokenPreset.READ_ONLY.scope("Tau")).bearer();
		RequestContext reader = engine().tokenContext(((TokenAdapter) engine().getAdapter(TokenAdapter.NAME)).tokens()
			.lookup(bearer));
		Exception refusal = null;
		try {
			post(reader, "read-only", "may I?");
		} catch (Exception e) {
			refusal = e;
		}
		assertNotNull(refusal, "the venue refuses a token that may only read");
		RoomsScreen screen = screen(rooms);
		open(screen, rooms, "read-only").await(0);
		Exception refused = refusal;
		edt(() -> {
			RoomsScreen.RoomView v = screen.openRoom();
			v.draft("may I?");
			v.failed(refused, true);
			return null;
		});
		String said = edt(() -> screen.openRoom().statusText());
		assertTrue(edt(() -> RoomsScreen.contains(screen.openRoom(), tau.ui.components.StatusBadge.class)), "a refusal badge");
		assertTrue(said.contains("social/room/post"), "the refused ability is named: " + said);
		for (String other2 : List.of("crud/read", "admin/social/room", "social/room/create", "secret", "agent/")) {
			assertFalse(said.contains(other2), "no other ability is named: " + said);
		}
		assertEquals("may I?", edt(() -> screen.openRoom().draft()), "the draft stays in the box");
	}

	@Test
	void aNameThatIsNoOneIsSaidWhenTheOwnerPostsIt() throws Exception {
		AString me = user("rooms-asked-typo");
		agent(me, "scout");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("typos", null, false, false);
		RoomsScreen screen = screen(rooms);
		Shown shown = open(screen, rooms, "typos");
		shown.await(0);
		LinkedBlockingQueue<Object> posted = new LinkedBlockingQueue<>();
		edt(() -> {
			RoomsScreen.RoomView v = screen.openRoom();
			v.onPosted = e -> posted.add(e == null ? "done" : e);
			v.draft("@scuot please check");
			v.post();
			return null;
		});
		assertEquals("done", posted.poll(WAIT, TimeUnit.SECONDS));
		// Shown by the wait that brings the post back, which must leave the line showing
		shown.await(1);
		String said = edt(() -> screen.openRoom().statusText());
		assertTrue(said.contains("scuot"), "the name that reached no one is said where it was written: " + said);

		edt(() -> {
			RoomsScreen.RoomView v = screen.openRoom();
			v.draft("@scout please check");
			v.post();
			return null;
		});
		assertEquals("done", posted.poll(WAIT, TimeUnit.SECONDS));
		assertEquals("", edt(() -> screen.openRoom().statusText()), "a post that reaches everyone it names says nothing");
	}

	@Test
	void whatIsTypedWhileAPostIsOnItsWayStaysInTheBox() throws Exception {
		AString me = user("rooms-typed-after");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("quick", null, false, false);
		RoomsScreen screen = screen(rooms);
		Shown shown = open(screen, rooms, "quick");
		shown.await(0);
		LinkedBlockingQueue<Object> posted = new LinkedBlockingQueue<>();
		edt(() -> {
			RoomsScreen.RoomView v = screen.openRoom();
			v.onPosted = e -> posted.add(e == null ? "done" : e);
			v.draft("first");
			v.post();
			v.draft("first and the second");
			v.post(); // pressed again too soon: nothing goes twice
			return null;
		});
		assertEquals("done", posted.poll(WAIT, TimeUnit.SECONDS));
		assertEquals("and the second", edt(() -> screen.openRoom().draft()));
		assertEquals(1, Rooms.rooms(rooms.view()).stream()
			.filter(r -> r.name().equals("quick") && r.ownedBy(me.toString())).findFirst().orElseThrow().kept(), "one post was made");
	}

	@Test
	void theOwnerSeesWhoWasAskedByNameUntilTheyPost() throws Exception {
		AString me = user("rooms-asked-screen");
		agent(me, "scout");
		agent(me, "spare");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("asks", null, false, false);
		RequestContext scout = engine().context(me, Principals.agentDID(me, Strings.create("scout")));
		post(RequestContext.of(me), "asks", "@scout and @spare please check, and @ghost");
		RoomsScreen screen = screen(rooms);
		Shown shown = open(screen, rooms, "asks");
		shown.await(1);
		String line = edt(() -> screen.openRoom().askedText());
		assertNotNull(line);
		assertTrue(line.contains("scout (#"), line);
		assertFalse(line.contains("ghost"), "a name that is no one is waited on by nobody: " + line);

		post(scout, "asks", "checked");
		edt(() -> {
			screen.viewChanged(rooms.view());
			return null;
		});
		shown.await(2);
		line = edt(() -> screen.openRoom().askedText());
		assertTrue(line.contains("spare (#") && !line.contains("scout"), "scout has posted since: " + line);

	}

	/**
	 * One press starts an agent on the post that asked it, in a chat of its own.
	 * The echo model posts nothing, so the room says so and opens that chat;
	 * once the agent does post, the line goes.
	 */
	@Test
	void oneOfYourAgentsAnswersAtAPress() throws Exception {
		AString me = user("rooms-ask");
		agent(me, "scout");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("press", null, false, false);
		post(RequestContext.of(me), "press", "@scout which keeps best?");
		RoomsScreen screen = screen(rooms);
		Shown shown = open(screen, rooms, "press");
		shown.await(1);
		LinkedBlockingQueue<java.util.Optional<AskedLine.Turn>> turns = new LinkedBlockingQueue<>();
		edt(() -> {
			screen.onTurn = t -> turns.add(java.util.Optional.ofNullable(t));
			return null;
		});

		press(screen, "Ask scout to answer");
		assertNull(edt(() -> button(screen.openRoom(), "Ask scout to answer")), "a second press can't start it twice");
		AskedLine.Turn ended = null;
		while (ended == null || ended.working()) {
			ended = turns.poll(WAIT, TimeUnit.SECONDS).orElseThrow(() -> new AssertionError("the echo model posted"));
		}
		assertNotNull(ended.session());
		press(screen, "Open its chat");
		assertEquals(List.of("scout " + ended.session()), opened, "the chat the press started is the one that opens");
		var asked = (tau.SessionHistory.Message) tau.SessionHistory.snapshotOf(
			shared.venue().agentRecord(me.toString(), "scout"), ended.session(), me.toString()).items().getFirst();
		assertEquals("Room · #press", asked.origin(), "the chat shows it came from the room, not from words you typed");
		assertFalse(asked.claimed(), "Tau vouches for that");
		assertNotNull(edt(() -> button(screen.openRoom(), "Ask again")));

		post(engine().context(me, Principals.agentDID(me, Strings.create("scout"))), "press", "the cheddar");
		edt(() -> {
			screen.viewChanged(rooms.view());
			return null;
		});
		assertNull(edt(() -> screen.openRoom().askedText()), "it has posted since");
	}

	/** A room that can't be read when the agent finishes is not taken for an answer, which would leave it "answering" for good. */
	@Test
	void anAgentHasAnsweredOnlyWhenTheRoomSaysSo() {
		var asked = new tau.rooms.Asked.Ask("scout", "1", tau.rooms.Asked.Kind.AGENT);
		assertNull(AskedLine.Turn.finished("s", asked, List.of()), "it has posted");
		assertFalse(AskedLine.Turn.finished("s", asked, List.of(asked)).working());
		assertFalse(AskedLine.Turn.finished("s", asked, null).working(), "it can be asked again");
	}

	@Test
	void anAgentThatMayNoLongerPostIsNotStarted() throws Exception {
		AString me = user("rooms-ask-late");
		agent(me, "scout");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("late", null, false, false);
		post(RequestContext.of(me), "late", "@scout still there?");
		RoomsScreen screen = screen(rooms);
		open(screen, rooms, "late").await(1);
		readsOnly(me, "scout");
		press(screen, "Ask scout to answer");
		assertNull(edt(() -> button(screen.openRoom(), "Ask scout to answer")), "the button goes");
		assertTrue(edt(() -> texts(screen.openRoom())).stream().noneMatch(t -> t.contains("answering")), "and nothing was started");
	}

	/** Leaves {@code id} able to read the workspace and nothing else. */
	private static void readsOnly(AString owner, String id) throws Exception {
		engine().jobs().invokeInternal("v/ops/agent/update", Maps.of("agentId", id,
			"config", Maps.of("caps", convex.core.data.Vectors.of(convex.auth.ucan.Capability.create(Strings.create("w/"),
				convex.auth.ucan.Capability.CRUD_READ)))), RequestContext.of(owner)).get(WAIT, TimeUnit.SECONDS);
	}

	@Test
	void onlyAnAgentThatCanAnswerIsOffered() throws Exception {
		AString me = user("rooms-ask-who");
		agent(me, "scout");
		agent(me, "shut");
		readsOnly(me, "shut");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("who", null, false, false);
		Rooms.Room room = room(rooms, "who");
		assertEquals(Rooms.Reach.CAN, rooms.reach(room, "scout"));
		assertEquals(Rooms.Reach.NOT_ALLOWED, rooms.reach(room, "shut"));
		collaborator(me, "who-bot", "who");
		post(RequestContext.of(me), "who", "@scout, @shut and @who-bot please");
		RoomsScreen screen = screen(rooms);
		open(screen, rooms, "who").await(1);
		assertNotNull(edt(() -> button(screen.openRoom(), "Ask scout to answer")));
		assertNull(edt(() -> button(screen.openRoom(), "Ask shut to answer")), "it couldn't post");
		assertNull(edt(() -> button(screen.openRoom(), "Ask who-bot to answer")), "nothing here can wake an outside tool");
	}

	@Test
	void roomWaitLinksUseTheActingPrincipalsJobRecordsAndExpireOnSwitch() throws Exception {
		AString me = user("rooms-wait-links"), other = user("rooms-wait-other");
		Rooms rooms = new Rooms(engine(), me.toString());
		Rooms asOther = new Rooms(engine(), other.toString());
		String name = rooms.create("wait-links", null, true, true).id();
		RoomsScreen screen = screen(rooms);
		open(screen, rooms, "wait-links").await(0);
		var input = Maps.of("room", name, "observation", rooms.read(name, null, null, 1).observation(), "timeout", 60_000L);
		try {
			engine().jobs().invokeOperation("v/ops/social/room/wait", Maps.of("room", name, "observation",
				asOther.read(name, null, null, 1).observation(), "timeout", 60_000L), RequestContext.of(other));
			var first = engine().jobs().invokeOperation("v/ops/social/room/wait", input, RequestContext.of(me));
			LinkedBlockingQueue<Object> acted = new LinkedBlockingQueue<>();
			edt(() -> {
				var view = screen.openRoom();
				view.onActed = e -> acted.add(e == null ? "done" : e);
				view.showWaits.doClick(0);
				return null;
			});
			assertEquals("done", acted.poll(WAIT, TimeUnit.SECONDS));
			assertEquals(List.of(first.getID().toHexString()), opened);
			assertTrue(Rooms.isWaitOn(shared.venue().jobs(me.toString()).at(first.getID()).getRecord(), name));

			engine().jobs().invokeOperation("v/ops/social/room/wait", input, RequestContext.of(me));
			var waits = rooms.waits(name);
			assertEquals(2, waits.size());
			opened.clear();
			edt(() -> {
				var menu = screen.openRoom().waitMenu(waits);
				((AbstractButton) menu.getComponent(1)).doClick(0);
				screen.follow(asOther, shared.venue().jobs(asOther.principal()));
				((AbstractButton) menu.getComponent(0)).doClick(0);
				return null;
			});
			assertEquals(List.of(waits.get(1).id()), opened, "only the chosen wait before the switch");
		} finally {
			for (Rooms source : List.of(rooms, asOther)) {
				for (var wait : source.waits(name)) source.cancel(wait.id());
			}
		}
	}

	@Test
	void twoAgentsAnsweringEachOtherRaiseTheBannerTheOwnerActsOn() throws Exception {
		AString me = user("rooms-loop");
		Rooms rooms = new Rooms(engine(), me.toString());
		String loop = rooms.create("loop", null, false, false).id();
		// Supply a known history order. Posts signed in one millisecond sort by envelope hash.
		var turns = new ArrayList<Rooms.Post>();
		for (int i = 0; i < 6; i++) {
			turns.add(new Rooms.Post("id-" + i, now.get() - 6 + i, i % 2 == 0 ? me + ":g:scout" : me.toString(),
				i % 2 == 0 ? null : "relay", "turn " + i));
		}
		engine().jobs().invokeOperation("v/ops/social/room/wait", Maps.of("room", loop, "observation", rooms.read(loop, null, null, 1).observation(), "timeout", 60_000L),
			RequestContext.of(me));
		assertEquals(1, rooms.waits(loop).size());

		RoomsScreen screen = screen(rooms);
		open(screen, rooms, "loop").await(0);
		edt(() -> {
			screen.openRoom().append(turns);
			return null;
		});
		String banner = edt(() -> screen.openRoom().bannerText());
		assertNotNull(banner, "six alternating posts within three minutes");
		assertTrue(banner.contains("scout") && banner.contains("relay"), banner);

		List<Integer> asked = new ArrayList<>();
		LinkedBlockingQueue<Object> acted = new LinkedBlockingQueue<>();
		edt(() -> {
			screen.askCancel = (room, n) -> asked.add(n);
			screen.openRoom().onActed = e -> acted.add(e == null ? "done" : e);
			screen.openRoom().cancelWaits();
			return null;
		});
		assertEquals("done", acted.poll(WAIT, TimeUnit.SECONDS));
		assertEquals(List.of(1), asked, "the owner confirms how many");
		assertTrue(rooms.waits(loop).isEmpty(), "their recorded waits are cancelled");

	}

	@Test
	@org.junit.jupiter.api.Timeout(value = 200, unit = TimeUnit.SECONDS) // above Shown's deadline, so a stall reports itself
	void aFloodStaysResponsiveFoldsLongPostsAndNotifiesOnce() throws Exception {
		AString me = user("rooms-flood");
		Rooms rooms = new Rooms(engine(), me.toString());
		String id = rooms.create("flood", null, false, false).id();
		RoomsScreen screen = screen(rooms);
		edt(() -> {
			screen.viewChanged(rooms.view());
			return null;
		});
		Shown shown = open(screen, rooms, "flood");
		shown.await(0);
		RequestContext bot = collaborator(me, "flood-bot", "flood");
		post(bot, "flood", "a long one\n" + "more\n".repeat(40));
		long started = System.nanoTime();
		for (int i = 1; i < 500; i++) {
			engine().jobs().invokeInternal(Rooms.OPS + "post", Maps.of("room", id, "text", "flood " + i), bot)
				.get(WAIT, TimeUnit.SECONDS);
			if (i % 150 == 0) shown.await(i + 1);
		}
		// Posting and showing are timed apart, so a failure says which side was slow.
		String posting = "posting 500 took " + (System.nanoTime() - started) / 1_000_000 + " ms; ";
		java.util.function.Supplier<String> room = shown.state;
		shown.state = () -> posting + room.get();
		shown.await(500);
		edt(() -> {
			screen.viewChanged(rooms.view());
			return null;
		});
		assertEquals(1, notified.size(), "one grouped notification: " + notified);
		assertTrue(edt(() -> screen.openRoom().showsFloodRate()), "the flood is shown, with the offer to pause");
		RoomsScreen.PostView longOne = edt(() -> {
			var posts = screen.openRoom().shown();
			for (int i = 0; i < posts.size(); i++) if (posts.get(i).text().startsWith("a long one")) return post(screen, i);
			throw new AssertionError("missing long post");
		});
		assertTrue(edt(() -> named(longOne, "more") != null), "the long post folds");
		assertTrue(edt(() -> longOne.text.getLineCount()) <= PlainText.FOLD_LINES);
	}

	@Test
	void aPostMadeBetweenOpeningAnEmptyRoomAndItsFirstWaitIsShown() throws Exception {
		AString me = user("rooms-opening");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("opening", null, false, false);
		RequestContext bot = collaborator(me, "opening-bot", "opening");
		RoomsScreen screen = screen(rooms);
		Shown shown = new Shown();
		shown.deadlineSeconds = 15;
		java.util.concurrent.atomic.AtomicBoolean posted = new java.util.concurrent.atomic.AtomicBoolean();
		edt(() -> {
			screen.viewChanged(rooms.view());
			screen.open(room(rooms, "opening").id());
			// The room has been read (empty) and has not yet waited: a post lands in exactly that gap.
			screen.openRoom().onShown = posts -> {
				if (posted.compareAndSet(false, true)) {
					try {
						post(bot, "opening", "made as the room opened");
					} catch (Exception e) {
						throw new IllegalStateException(e);
					}
				}
				shown.counts.add(posts.size());
			};
			return null;
		});
		shown.await(1);
		assertEquals(1, shown.total, "the post made in the gap is shown, not skipped");
		assertEquals("made as the room opened", edt(() -> post(screen, 0).post.text()));
	}

	@Test
	void noCharacterAppearsOnTheScreen() throws Exception {
		AString me = user("rooms-no-character");
		Rooms rooms = new Rooms(engine(), me.toString());
		RoomsScreen screen = screen(rooms);
		edt(() -> {
			screen.viewChanged(rooms.view());
			return null;
		});
		assertFalse(edt(() -> hasCharacter(screen)), "the empty screen");
		rooms.create("plain", null, false, false);
		post(collaborator(me, "plain-bot", "plain"), "plain", "hi");
		open(screen, rooms, "plain").await(1);
		assertFalse(edt(() -> hasCharacter(screen)), "a room");
	}

	@Test
	void thePanesAtEachWidth() throws Exception {
		AString me = user("rooms-layout");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("wide", null, false, false);
		RoomsScreen screen = screen(rooms);
		open(screen, rooms, "wide").await(0);
		for (int w : new int[] { 1920, 1440 }) {
			assertEquals(List.of(true, false), layout(screen, w), "details dock at " + w);
		}
		for (int w : new int[] { 1200, 960, 720 }) {
			assertEquals(List.of(false, false), layout(screen, w), "details as a sheet at " + w);
		}
		assertEquals(List.of(false, true), layout(screen, 600), "one pane at a time when narrow");
	}

	@Test
	void aRoomIsAPlaceBackLeavesAndWhatWasTypedWaitsInIt() throws Exception {
		AString me = user("rooms-places");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("one", null, false, false);
		rooms.create("two", null, false, false);
		RoomsScreen screen = screen(rooms);
		tau.ui.nav.TestWindow window = edt(() -> new tau.ui.nav.TestWindow("rooms", screen));
		edt(() -> {
			screen.viewChanged(rooms.view());
			window.nav.go(window.place.to(room(rooms, "one").id()));
			assertEquals(List.of("rooms", "one"), window.names());
			screen.openRoom().draft("half a thought");
			screen.open(room(rooms, "two").id());
			assertEquals("", screen.openRoom().draft(), "another room's box is its own");
			window.nav.back();
			assertEquals(room(rooms, "one").id(), screen.openRoomId());
			assertEquals("half a thought", screen.openRoom().draft());
			window.nav.go(window.place);
			assertNull(screen.openRoom(), "the breadcrumb leads to the list");
			window.nav.back();
			assertEquals("half a thought", screen.openRoom().draft());
			screen.close();
			assertEquals(window.place, window.nav.current());
			window.nav.back();
			assertEquals(tau.ui.nav.TestWindow.HOME, window.nav.current(), "a room closed is not returned to");
			return null;
		});
	}

	@Test
	void sameTitleKeepsDraftsSeparateAndRepliesIdentifyTheirParent() throws Exception {
		var me = user("rooms-reply");
		var rooms = new Rooms(engine(), me.toString());
		var first = rooms.create("Planning", "", false, false);
		var second = rooms.create("Planning", "", false, false);
		var parent = rooms.post(first.id(), "Which day?", null, "day");
		RoomsScreen screen = screen(rooms);
		var posted = new LinkedBlockingQueue<Object>();
		edt(() -> {
			screen.viewChanged(rooms.view());
			screen.open(first.id());
			screen.openRoom().reply(parent.id());
			screen.openRoom().draft("Friday");
			screen.open(second.id());
			assertEquals("", screen.openRoom().draft());
			screen.open(first.id());
			assertEquals("Friday", screen.openRoom().draft());
			var view = screen.openRoom();
			view.onPosted = e -> posted.add(e == null ? "done" : e);
			view.post();
			return null;
		});
		assertEquals("done", posted.poll(WAIT, TimeUnit.SECONDS));
		var page = rooms.read(first.id(), null, null, 20);
		assertEquals(1, page.posts().stream().filter(p -> parent.id().equals(p.replyTo())).count());
		assertTrue(rooms.read(second.id(), null, null, 20).posts().isEmpty());
	}

	@Test
	void latePostsAreInsertedOnceInHistoryOrder() throws Exception {
		var me = user("rooms-late");
		var rooms = new Rooms(engine(), me.toString());
		rooms.create("late", "", false, false);
		var screen = screen(rooms);
		open(screen, rooms, "late").await(0);
		var newer = new Rooms.Post("02", 2, me.toString(), null, "newer");
		var older = new Rooms.Post("01", 1, me.toString(), null, "older");
		edt(() -> {
			screen.openRoom().append(List.of(newer));
			screen.openRoom().append(List.of(older, newer));
			assertEquals(List.of(older, newer), screen.openRoom().shown());
			return null;
		});
	}

	@Test
	void leavingTheScreenStopsFollowingTheRoom() throws Exception {
		AString me = user("rooms-leaving");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("leaving", null, false, false);
		RequestContext bot = collaborator(me, "leaving-bot", "leaving");
		RoomsScreen screen = screen(rooms);
		open(screen, rooms, "leaving").await(0);
		RoomsScreen.RoomView left = edt(screen::openRoom);
		edt(() -> {
			screen.close();
			return null;
		});
		assertFalse(edt(left::following), "the room left is no longer followed");
		post(bot, "leaving", "while you were away");
		edt(() -> {
			screen.viewChanged(rooms.view());
			return null;
		});
		assertNull(edt(screen::openRoom), "a change to the list never reopens the room");
		assertFalse(edt(left::following));
		assertEquals("1", edt(() -> screen.unread(room(rooms, "leaving"))), "the post waits as unread");
	}

	@Test
	void aHeldNotificationGoesOutWhenItsMinuteEnds() throws Exception {
		AString me = user("rooms-held");
		Rooms rooms = new Rooms(engine(), me.toString());
		rooms.create("held-back", null, false, false);
		RequestContext bot = collaborator(me, "held-bot", "held-back");
		RoomsScreen screen = screen(rooms);
		edt(() -> {
			screen.viewChanged(rooms.view());
			return null;
		});
		post(bot, "held-back", "first");
		edt(() -> {
			screen.viewChanged(rooms.view());
			return null;
		});
		assertEquals(1, notified.size(), "the first post is told at once: " + notified);
		assertEquals(-1, edt(screen::releaseDelay), "nothing held");

		now.addAndGet(10_000);
		post(bot, "held-back", "second");
		edt(() -> {
			screen.viewChanged(rooms.view());
			return null;
		});
		assertEquals(1, notified.size(), "within the minute it is held: " + notified);
		assertEquals(Notices.EVERY_MILLIS - 10_000, edt(screen::releaseDelay), "released when the minute ends");

		// No other post arrives: the release alone tells it once the minute is up.
		now.addAndGet(Notices.EVERY_MILLIS - 10_000);
		edt(() -> {
			screen.releaseHeld();
			return null;
		});
		assertEquals(2, notified.size(), "the held post is told: " + notified);
		assertEquals(-1, edt(screen::releaseDelay), "nothing more held");
	}

	@Test
	void theScreenActsAsThePrincipalItFollows() throws Exception {
		AString me = user("rooms-switch-me");
		AString other = user("rooms-switch-other"); // as the operator is to the owner: another principal
		Rooms asMe = new Rooms(engine(), me.toString());
		Rooms asOther = new Rooms(engine(), other.toString());
		asMe.create("switching", null, true, true);
		RoomsScreen screen = screen(asMe);
		open(screen, asMe, "switching").await(0);
		assertTrue(edt(() -> screen.openRoom().owned()));
		edt(() -> {
			screen.follow(asOther, shared.venue().jobs(asOther.principal()));
			return null;
		});
		assertNull(edt(screen::openRoom), "a switch leaves the room open as the principal before");
		open(screen, asOther, "switching").await(0);
		assertFalse(edt(() -> screen.openRoom().owned()), "the room is the principal before's to moderate");
		LinkedBlockingQueue<Object> posted = new LinkedBlockingQueue<>();
		edt(() -> {
			RoomsScreen.RoomView v = screen.openRoom();
			v.onPosted = e -> posted.add(e == null ? "done" : e);
			v.draft("after the switch");
			v.post();
			return null;
		});
		assertEquals("done", posted.poll(WAIT, TimeUnit.SECONDS));
		List<Rooms.Post> posts = asMe.read(room(asMe, "switching").id(), null, null, 10).posts();
		assertEquals(other.toString(), posts.get(posts.size() - 1).from(), "the open room posts as the principal followed");
	}

	// ------------------------------------------------------------------

	/** Collects the posts a room view shows, to wait on without a pause. */
	/**
	 * Counts the posts the open room has shown, as its own {@code onShown}
	 * signal reports them. A wait ends on the condition, the first showing and
	 * at least so many posts, however the room batches them; the deadline is a
	 * safety net for a room that stops showing anything, not the pass mark, so
	 * a slow machine (or the event thread busy with other classes' screens)
	 * only makes it take longer.
	 */
	private static final class Shown {
		/**
		 * How long a wait may take in all before it fails: far beyond any machine's flood, and inside the
		 * {@code @Timeout} of the tests that wait, so the failure says what the room was doing.
		 */
		static final long DEADLINE_SECONDS = 25;
		final LinkedBlockingQueue<Integer> counts = new LinkedBlockingQueue<>();
		int total;
		boolean first;

		/** What the open room says of its following, for the message when a wait gives up. */
		java.util.function.Supplier<String> state = () -> "";

		/** This wait's deadline; a test that expects its posts at once may shorten it. */
		long deadlineSeconds = DEADLINE_SECONDS;

		void await(int atLeast) throws Exception {
			long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(deadlineSeconds);
			while (!first || total < atLeast) {
				long left = until - System.nanoTime();
				Integer n = (left > 0) ? counts.poll(left, TimeUnit.NANOSECONDS) : null;
				if (n == null) {
					throw new AssertionError("posts shown: " + total + " of " + atLeast + " within " + deadlineSeconds
						+ " s; the room: " + state.get());
				}
				first = true;
				total += n;
			}
		}
	}

	/** A screen following {@code rooms}, its notifications timed by {@link #now}, which only a test moves. */
	private RoomsScreen screen(Rooms rooms) throws Exception {
		RoomsScreen s = edt(() -> new RoomsScreen(new RoomsScreen.Host() {
			public String venueDid() {
				return shared.venue().did();
			}

			public List<String> roomTokens(Rooms.Room room) {
				return List.of();
			}

			public void openInJobs(String jobId) {
				opened.add(jobId);
			}

			public void openAccess() {
				opened.add("access");
			}

			public void notify(String text) {
				notified.add(text);
			}

			public void openChat(String agent, String session) {
				opened.add(agent + " " + session);
			}
		}));
		screens.add(s);
		edt(() -> {
			s.clock = now::get;
			s.follow(rooms, shared.venue().jobs(rooms.principal()));
			return null;
		});
		return s;
	}

	private static Shown open(RoomsScreen screen, Rooms rooms, String name) throws Exception {
		Shown shown = new Shown();
		edt(() -> {
			screen.viewChanged(rooms.view());
			screen.open(room(rooms, name).id());
			assertNotNull(screen.openRoom(), name + " opens");
			screen.openRoom().onShown = posts -> shown.counts.add(posts.size());
			return null;
		});
		shown.state = () -> {
			try {
				return edt(() -> screen.openRoom() == null ? "closed" : screen.openRoom().followState());
			} catch (Exception e) {
				return "unreadable (" + e + ")";
			}
		};
		return shown;
	}

	private static List<Boolean> layout(RoomsScreen screen, int width) throws Exception {
		return edt(() -> {
			screen.setSize(width, 900);
			screen.relayout();
			return List.of(screen.detailsDocked(), screen.onePane());
		});
	}

	private static Rooms.Room room(Rooms rooms, String name) {
		return Rooms.rooms(rooms.view()).stream().filter(r -> r.name().equals(name)).findFirst().orElseThrow();
	}

	private static RoomsScreen.PostView post(RoomsScreen screen, int i) {
		List<RoomsScreen.PostView> views = new ArrayList<>();
		for (Component c : screen.openRoom().postsPanel().getComponents()) {
			if (c instanceof RoomsScreen.PostView v) views.add(v);
		}
		return views.get(i);
	}

	/** The names of the items in the open room's owner's menu. */
	private static List<String> menuItems(RoomsScreen screen) {
		List<String> out = new ArrayList<>();
		for (Component c : screen.openRoom().roomMenu().getComponents()) if (c.getName() != null) out.add(c.getName());
		return out;
	}

	private static Container authorLine(RoomsScreen.PostView v) {
		return (Container) v.getComponent(0);
	}

	private static List<String> texts(Container c) {
		List<String> out = new ArrayList<>();
		for (Component k : c.getComponents()) {
			if (k instanceof JLabel l && l.getText() != null && !l.getText().isBlank()) out.add(l.getText());
			if (k instanceof JTextArea a) out.add(a.getText());
			if (k instanceof Container inner && !(k instanceof JLabel) && !(k instanceof JTextArea)) out.addAll(texts(inner));
		}
		return out;
	}

	private static Component named(Container c, String name) {
		for (Component k : c.getComponents()) {
			if (name.equals(k.getName())) return k;
			if (k instanceof Container inner) {
				Component found = named(inner, name);
				if (found != null) return found;
			}
		}
		return null;
	}

	private static AbstractButton button(Container c, String text) {
		for (Component k : c.getComponents()) {
			if (k instanceof AbstractButton b && text.equals(b.getText())) return b;
			if (k instanceof Container inner) {
				AbstractButton found = button(inner, text);
				if (found != null) return found;
			}
		}
		return null;
	}

	private static void press(RoomsScreen screen, String text) throws Exception {
		edt(() -> {
			AbstractButton b = button(screen.openRoom(), text);
			assertNotNull(b, text);
			b.doClick();
			return null;
		});
	}

	private static boolean hasCharacter(Component c) {
		Icon icon = (c instanceof JLabel l) ? l.getIcon() : (c instanceof AbstractButton b) ? b.getIcon() : null;
		if (icon instanceof TauMark || (icon instanceof ImageIcon && !(icon instanceof FlatSVGIcon))) return true;
		if (c instanceof Container k) for (Component child : k.getComponents()) if (hasCharacter(child)) return true;
		return false;
	}

	private static void lay(Component c) {
		if (c instanceof Container k) {
			k.doLayout();
			for (Component child : k.getComponents()) lay(child);
		}
	}

	private static void paint(Component c) {
		lay(c);
		BufferedImage img = new BufferedImage(Math.max(1, c.getWidth()), Math.max(1, c.getHeight()), BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		try {
			c.paint(g);
		} finally {
			g.dispose();
		}
	}

	private static Map<String, Integer> plain(Map<String, AtomicInteger> hits) {
		Map<String, Integer> out = new java.util.HashMap<>();
		hits.forEach((k, v) -> out.put(k, v.get()));
		return out;
	}

	private static <T> T edt(Callable<T> c) throws Exception {
		AtomicReference<T> out = new AtomicReference<>();
		AtomicReference<Exception> failed = new AtomicReference<>();
		SwingUtilities.invokeAndWait(() -> {
			try {
				out.set(c.call());
			} catch (Exception e) {
				failed.set(e);
			}
		});
		if (failed.get() != null) throw failed.get();
		return out.get();
	}

	private static void post(RequestContext ctx, String room, String text) throws Exception {
		engine().jobs().invokeInternal("v/ops/social/room/post", Maps.of("room", room(new Rooms(engine(), ctx.getUserDID().toString()), room).id(), "text", text), ctx).get(WAIT, TimeUnit.SECONDS);
	}

	private static RequestContext collaborator(AString owner, String name, String room) {
		String bearer = new Tokens(engine(), owner).create(name, TokenPreset.COLLABORATE.scope(room(new Rooms(engine(), owner.toString()), room).id())).bearer();
		return engine().tokenContext(((TokenAdapter) engine().getAdapter(TokenAdapter.NAME)).tokens().lookup(bearer));
	}

	private static void agent(AString owner, String id) throws Exception {
		new ChatSession(shared.venue().clientAs(owner.toString()), new AppConfig.Chat(id, AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo."), id).ensureAgent();
	}

	private static Engine engine() {
		return shared.venue().engine();
	}

	private static AString user(String name) {
		AString did = Strings.create(Identity.of(name).userDID(shared.venue().did()));
		engine().getVenueState().users().ensure(did.toString());
		return did;
	}
}
