package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;

import javax.swing.AbstractButton;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.Maps;
import convex.core.util.JSON;
import tau.Offer;
import tau.SessionHistory;
import tau.ui.OnEventThread;
import tau.ui.Problems;
import tau.ui.ReadsLook;
import tau.ui.nav.NavPoint;

/** An agent's card in the chat: drawn from the record, doing nothing until pressed, and offering no way to a place that has gone. */
@ReadsLook
@OnEventThread
class OfferCardTest {

	private final List<Offer> taken = new ArrayList<>();
	private String place = "Settings → Theme";
	private final ChatPanel chat = new ChatPanel();

	OfferCardTest() {
		chat.setHost((ChatPanel.Host) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
			new Class<?>[] { ChatPanel.Host.class }, (p, m, args) -> switch (m.getName()) {
				case "take" -> {
					taken.add((Offer) args[0]);
					yield null;
				}
				case "placeNames" -> place;
				default -> m.isDefault() ? java.lang.reflect.InvocationHandler.invokeDefault(p, m, args) : null;
			}));
	}

	private AbstractButton button(ACell... offers) {
		List<SessionHistory.Step> steps = new ArrayList<>();
		for (ACell o : offers) steps.add(new SessionHistory.Step(true, "tau_show", JSON.print(o).toString(), false, null));
		chat.restore(List.of(new SessionHistory.Activity(steps)));
		return (AbstractButton) PlanCardTest.find(chat, "offer-take");
	}

	@Test
	void nothingHappensUntilItIsPressed() {
		AbstractButton go = button(Maps.of("place", "settings/theme", "reason", "The colours are here."));
		assertEquals(List.of(), taken);
		go.doClick();
		assertEquals(NavPoint.of("settings", "theme"), taken.getFirst().place());
	}

	@Test
	void aFormIsOfferedTheSameWay() {
		button(Maps.of("mcpServer", Maps.of("name", "Tracker", "address", "https://mcp.example.com/mcp"), "reason", "You use it.")).doClick();
		button(Maps.of("connect", "github", "reason", "You use it.")).doClick();
		assertEquals("https://mcp.example.com/mcp", taken.get(0).server().address());
		assertEquals("github", taken.get(1).connect());
	}

	@Test
	void aPlaceThatHasGoneHasNoButton() {
		place = null;
		assertNull(button(Maps.of("place", "settings/theme", "reason", "The colours are here.")));
		assertNotNull(PlanCardTest.find(chat, "offer"));
	}

	@Test
	void aTurnShowsOnlyItsLatestFewAndARepeatOnce() {
		ACell[] many = new ACell[ExpandableActivity.MAX_CARDS + 3];
		for (int i = 0; i < many.length; i++) many[i] = Maps.of("place", "settings/p" + Math.min(i, many.length - 2), "reason", "Here.");
		button(many);
		assertEquals(ExpandableActivity.MAX_CARDS, count(chat));
	}

	@Test
	void theChatSaysTheLastProblemItShowsUntilItIsCleared() {
		assertEquals(List.of(), chat.facts());
		Problems.Problem p = Problems.classify("No API key provided");
		chat.appendProblem(p);
		assertFalse(chat.facts().isEmpty());
		chat.restore(List.of());
		assertEquals(List.of(), chat.facts());
	}

	private static int count(java.awt.Container c) {
		int n = 0;
		for (java.awt.Component k : c.getComponents()) {
			if ("offer".equals(k.getName())) n++;
			else if (k instanceof java.awt.Container cc) n += count(cc);
		}
		return n;
	}
}
