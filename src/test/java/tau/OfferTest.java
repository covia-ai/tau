package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.Maps;
import convex.core.util.JSON;
import tau.ui.nav.NavPoint;
import tau.ui.nav.Place;

/** What an agent may offer the owner to press: one thing at a time, never a key, and read back from the chat by the same checks. */
class OfferTest {

	private static final String WHY = "You asked for it.";
	private static final String KEY = "ghp_" + "a1B2".repeat(9);

	@Test
	void eachOfferReadsBackFromTheChatAsItWasMade() {
		for (ACell input : List.of(Maps.of("place", "files/a%2Fb/c", "reason", WHY), Maps.of("connect", "github", "reason", WHY),
			server("Issue tracker", "https://mcp.example.com/mcp"))) {
			Offer made = Offer.of(input);
			assertEquals(made, Offer.of(step("tau_show", JSON.print(made.toCell()).toString(), false)));
		}
		assertEquals(NavPoint.of("files", "a/b", "c"), Offer.of(Maps.of("place", "files/a%2Fb/c", "reason", WHY)).place());
	}

	@Test
	void onlyAFinishedShowIsACard() {
		String card = JSON.print(Offer.of(Maps.of("connect", "github", "reason", WHY)).toCell()).toString();
		assertNotNull(Offer.of(step("tau_show", card, false)));
		assertNull(Offer.of(step("tau_show", card, true)), "refused");
		assertNull(Offer.of(step("tau_show", null, false)), "still running");
		assertNull(Offer.of(step("web_fetch", card, false)), "another tool's answer");
		assertNull(Offer.of(step("tau_show", "not JSON", false)));
	}

	@Test
	void whatCannotBeOfferedIsRefused() {
		refused(Maps.of("reason", WHY));
		refused(Maps.of("place", "settings", "connect", "github", "reason", WHY));
		refused(Maps.of("place", "settings"));
		refused(Maps.of("place", "settings//theme", "reason", WHY));
		refused(Maps.of("connect", "no-such-service", "reason", WHY));
		refused(server("Plain", "http://mcp.example.com/mcp"));
		refused(server("!!!", "https://mcp.example.com/mcp"));
		refused(Maps.of("place", "settings", "reason", "x".repeat(Offer.MAX_REASON + 1)));
	}

	@Test
	void aKeyIsRefusedWhereverItIs() {
		refused(Maps.of("place", "settings", "reason", "Paste " + KEY));
		refused(server("Tracker", "https://mcp.example.com/mcp?key=" + KEY));
		refused(server(KEY, "https://mcp.example.com/mcp"));
	}

	@Test
	void charactersThatDoNotShowNeitherHideAKeyNorReachTheCard() {
		String zeroWidth = "\u200B", rightToLeft = "\u202E";
		refused(Maps.of("place", "settings", "reason", "Paste " + KEY.substring(0, 2) + zeroWidth + KEY.substring(2)));
		refused(Maps.of("place", "settings", "reason", zeroWidth + rightToLeft));
		refused(server("Tracker", "https://mcp.example.com/" + zeroWidth + "mcp"));
		Offer made = Offer.of(Maps.of("mcpServer", Maps.of("name", "Track" + zeroWidth + "er", "address", "https://mcp.example.com/mcp"),
			"reason", rightToLeft + WHY));
		assertEquals("Tracker", made.server().name());
		assertEquals(WHY, made.reason());
	}

	@Test
	void aPlaceMustBeOnTheMapUnlessItIsAnItemOfOneThatIs() {
		List<Place> map = List.of(new Place("jobs", "Jobs", null, List.of()),
			new Place("settings", "Settings", null, List.of(new Place("settings/theme", "Theme", null, List.of()))));
		assertNotNull(Offer.names(map, NavPoint.of("settings", "theme")));
		assertNotNull(Offer.names(map, NavPoint.of("jobs", "0x12")));
		assertNull(Offer.names(map, NavPoint.of("settings", "nowhere")));
		assertNull(Offer.names(map, NavPoint.of("rooms", "launch")), "not on this map");
	}

	private static ACell server(String name, String address) {
		return Maps.of("mcpServer", Maps.of("name", name, "address", address), "reason", WHY);
	}

	private static void refused(ACell input) {
		assertThrows(IllegalArgumentException.class, () -> Offer.of(input), String.valueOf(input));
	}

	private static SessionHistory.Step step(String tool, String result, boolean error) {
		return new SessionHistory.Step(true, tool, result, error, null);
	}
}
