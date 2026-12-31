package tau.ui.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** The navigation history over a window of plain pages: what is a step, going back and forward, and what is forgotten. */
class NavigatorTest {

	/** A page that opens on its first step, or on itself when {@code bare}. */
	private static class Page implements NavPage {
		final Map<String, Page> pages = new LinkedHashMap<>();
		final boolean bare;
		final List<String> opened = new ArrayList<>();
		final Map<String, String> facts = new LinkedHashMap<>();
		/** The steps whose owner would rather stay, and each step asked about. */
		final Set<String> held = new HashSet<>();
		final List<String> asked = new ArrayList<>();
		String at;

		Page(boolean bare, String... steps) {
			this.bare = bare;
			for (String s : steps) pages.put(s, null);
			open(null);
			opened.clear();
		}

		@Override
		public String at() {
			return at;
		}

		@Override
		public void open(String step) {
			opened.add(step);
			if (step == null) at = bare ? null : pages.keySet().iterator().next();
			else if (pages.containsKey(step)) at = step;
		}

		@Override
		public String name(String step) {
			return step.toUpperCase(java.util.Locale.ROOT);
		}

		@Override
		public List<String> facts(String step) {
			return facts.containsKey(step) ? List.of(facts.get(step)) : List.of();
		}

		@Override
		public String front() {
			return bare || pages.isEmpty() ? null : pages.keySet().iterator().next();
		}

		@Override
		public boolean mayLeave(String step) {
			asked.add(step);
			return !held.contains(step);
		}

		@Override
		public NavPage inside(String step) {
			return pages.get(step);
		}
	}

	private static final NavPoint HOME = NavPoint.of("home"), JOBS = NavPoint.of("jobs"), RECORD = NavPoint.of("record"),
		SETTINGS = NavPoint.of("settings"), THEME = SETTINGS.to("theme"), SERVERS = SETTINGS.to("servers"), GOOGLE = SERVERS.to("google");

	private final Page servers = new Page(true, "google");
	private final Page settings = new Page(false, "identity", "theme", "servers");
	private final Page window = new Page(false, "home", "jobs", "record", "settings");
	private final Navigator nav;

	NavigatorTest() {
		window.pages.put("settings", settings);
		settings.pages.put("servers", servers);
		nav = new Navigator(window);
	}

	@Test
	void backReturnsToWhereTheOwnerJustWasAndForwardUndoesIt() {
		assertFalse(nav.back(), "nowhere yet");
		nav.go(THEME);
		nav.go(JOBS);
		assertEquals("THEME", nav.backName());
		assertTrue(nav.back());
		assertEquals(THEME, nav.current());
		assertTrue(nav.forward());
		assertEquals(JOBS, nav.current());
		assertFalse(nav.forward());
		nav.back();
		nav.back();
		assertEquals(HOME, nav.current());
		assertEquals("home", window.at);
	}

	@Test
	void whereTheOwnerWasBeforeIsTheLastOtherPlaceWithWhatItSaysOfItself() {
		assertNull(nav.before(), "nowhere yet");
		nav.go(THEME);
		nav.go(SERVERS);
		assertEquals(HOME, nav.before().trail().getLast().point(), "a page of the same place is not another place");
		servers.facts.put("google", "Google failed");
		settings.facts.put("servers", "One server");
		nav.go(GOOGLE);
		nav.go(HOME);
		assertEquals(GOOGLE, nav.before().trail().getLast().point());
		assertEquals(List.of("One server", "Google failed"), nav.before().facts());
		assertEquals(List.of(), nav.seen().facts());
	}

	@Test
	void anAddressNamesItsPlaceAgain() {
		NavPoint folder = NavPoint.of("files", "a/b", "100%", "%2F");
		assertEquals(folder, NavPoint.parse(folder.address()));
		assertThrows(IllegalArgumentException.class, () -> NavPoint.parse(""));
		assertThrows(IllegalArgumentException.class, () -> NavPoint.parse("settings//theme"));
	}

	@Test
	void goingSomewhereNewForgetsTheWayForward() {
		nav.go(RECORD);
		nav.back();
		nav.go(JOBS);
		assertFalse(nav.canGoForward());
	}

	@Test
	void goingWhereTheOwnerIsShowsItAfreshAndAddsNoStep() {
		nav.go(JOBS);
		nav.go(JOBS);
		assertEquals(List.of("jobs", "jobs"), window.opened);
		nav.back();
		assertEquals(HOME, nav.current());
	}

	@Test
	void changingLayoutFollowsThePageThatActuallyOpenedWithoutAddingHistory() {
		nav.go(THEME);
		nav.go(RECORD);
		window.pages.remove("record");
		window.open("jobs");
		nav.show();
		assertEquals(JOBS, nav.current());
		assertTrue(nav.back());
		assertEquals(THEME, nav.current());
		assertTrue(nav.forward());
		assertEquals(JOBS, nav.current());
	}

	@Test
	void aPlaceWithPagesOpensOnItsFirstOrAsItWasLeft() {
		nav.go(THEME);
		nav.go(HOME);
		nav.go(nav.asLeft(SETTINGS));
		assertEquals(THEME, nav.current());
		nav.go(SETTINGS);
		assertEquals(SETTINGS.to("identity"), nav.current());
	}

	@Test
	void backWithinAPlaceDoesNotOpenThePlaceAgain() {
		nav.go(SETTINGS);
		nav.go(THEME);
		window.opened.clear();
		nav.back();
		assertEquals(List.of(), window.opened);
		assertEquals("identity", settings.at);
	}

	@Test
	void aPageThatMovesItselfAddsAStepOnlyWhileOnView() {
		settings.open("theme");
		nav.moved();
		assertEquals(HOME, nav.current(), "behind another screen");
		nav.go(SERVERS);
		servers.open("google");
		nav.moved();
		assertEquals(GOOGLE, nav.current());
		nav.back();
		assertEquals(SERVERS, nav.current());
	}

	@Test
	void whatHasGoneIsPassedOverOnTheWayBack() {
		nav.go(THEME);
		nav.go(GOOGLE);
		servers.pages.clear();
		servers.open(null);
		nav.go(JOBS);
		nav.back();
		assertEquals(SERVERS, nav.current(), "one level out");
		nav.back();
		assertEquals(THEME, nav.current());
		settings.pages.remove("theme");
		settings.open("identity");
		nav.go(SETTINGS);
		nav.back();
		assertEquals(HOME, nav.current(), "not a step that goes nowhere");
	}

	@Test
	void aFinishedPageIsForgotten() {
		nav.go(SERVERS);
		servers.open("google");
		nav.moved();
		servers.open(null);
		nav.closed();
		assertEquals(SERVERS, nav.current());
		nav.back();
		assertEquals(HOME, nav.current(), "neither the finished page nor the same one twice");
	}

	@Test
	void aPageThatSettlesOnSomethingElseAddsNoStep() {
		nav.go(SETTINGS);
		settings.open("theme");
		nav.settled();
		assertEquals(THEME, nav.current());
		nav.back();
		assertEquals(HOME, nav.current(), "not where it stood before it settled");
	}

	@Test
	void whatIsForgottenIsInNeitherDirection() {
		nav.go(GOOGLE);
		nav.go(THEME);
		nav.go(SERVERS);
		nav.back();
		nav.forget(SERVERS);
		assertFalse(nav.canGoForward());
		nav.back();
		assertEquals(HOME, nav.current(), "past the page inside it too");
	}

	@Test
	void aPageThatSendsItsVisitorOnIsOneMove() {
		window.pages.put("jobs", new Page(false, "list") {
			@Override
			public void open(String step) {
				if (nav != null) nav.go(THEME);
				else super.open(step);
			}
		});
		nav.go(JOBS);
		assertEquals(THEME, nav.current());
		nav.back();
		assertEquals(HOME, nav.current());
	}

	@Test
	void aNewStartAndAClearEmptyTheHistory() {
		nav.go(JOBS);
		nav.go(RECORD);
		nav.back();
		nav.clear();
		assertEquals(JOBS, nav.current());
		assertFalse(nav.canGoBack() || nav.canGoForward());
		nav.go(RECORD);
		nav.start(HOME);
		assertEquals(HOME, nav.current());
		assertFalse(nav.canGoBack() || nav.canGoForward());
	}

	@Test
	void aShutGateKeepsTheOwnerWhereTheyAre() {
		NavPoint[] asked = { null };
		nav.gate(point -> {
			asked[0] = point;
			return point.equals(HOME);
		});
		nav.go(JOBS);
		assertEquals(JOBS, asked[0]);
		assertEquals(HOME, nav.current());
		assertFalse(nav.canGoBack());
		nav.gate(point -> true);
		nav.go(JOBS);
		assertEquals(JOBS, nav.current());
	}

	@Test
	void anOwnerWhoWouldRatherStayStaysHoweverTheyWereLeaving() {
		nav.go(JOBS);
		nav.go(RECORD);
		nav.back();
		nav.go(SETTINGS);
		NavPoint identity = SETTINGS.to("identity");
		assertEquals(identity, nav.current());
		nav.back();
		nav.forward();
		assertTrue(nav.canGoBack());
		settings.held.add("identity");
		window.opened.clear();
		settings.opened.clear();
		assertFalse(nav.go(HOME), "to another place");
		assertFalse(nav.go(THEME), "to another section");
		assertFalse(nav.back());
		assertFalse(nav.mayGo(JOBS), "asked ahead of the move");
		assertEquals(identity, nav.current());
		assertEquals(List.of(), window.opened, "nothing moved, even for a moment");
		assertEquals(List.of(), settings.opened);
		settings.held.clear();
		assertTrue(nav.back(), "Back still leads where it did");
		assertEquals(JOBS, nav.current());
		settings.held.add("identity");
		assertTrue(nav.go(RECORD), "a page they are not on holds nobody");
		settings.held.clear();
		nav.back();
		nav.go(SETTINGS);
		nav.back();
		window.held.add("jobs");
		assertFalse(nav.forward());
		assertTrue(nav.canGoForward(), "nor is Forward used up");
	}

	@Test
	void stayingInsideAStepIsNotLeavingIt() {
		nav.go(SETTINGS);
		settings.asked.clear();
		nav.go(SETTINGS); // its front page is the section on view
		nav.go(SETTINGS.to("identity"));
		assertEquals(List.of(), settings.asked);
		nav.go(SERVERS);
		settings.asked.clear();
		nav.go(GOOGLE);
		assertEquals(List.of(), settings.asked, "further in");
		nav.quietly(() -> nav.go(HOME));
		assertEquals(List.of(), settings.asked, "the window moving its own pages about asks nobody");
	}

	@Test
	void theHistoryIsBounded() {
		for (int i = 0; i < Navigator.LIMIT + 20; i++) nav.go((i % 2 == 0) ? JOBS : RECORD);
		int steps = 0;
		while (nav.back()) steps++;
		assertEquals(Navigator.LIMIT, steps);
	}

	@Test
	void theTrailNamesEachLevelAndLeadsToIt() {
		nav.go(GOOGLE);
		assertEquals(List.of("SETTINGS", "SERVERS", "GOOGLE"), nav.trail().stream().map(Crumb::name).toList());
		assertEquals(SERVERS, nav.trail().get(1).point());
		assertEquals("settings/servers/google", GOOGLE.address());
		assertEquals("rooms/a%2Fb", NavPoint.of("rooms", "a/b").address(), "an id with a slash stays one step");
		assertEquals("mcp-servers", NavPoint.slug("MCP servers"));
	}
}
