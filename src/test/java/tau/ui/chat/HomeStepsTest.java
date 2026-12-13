package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.List;

import javax.swing.AbstractButton;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import tau.SessionHistory;
import tau.ui.LAF;

/**
 * The steps from Home, the venue's own exchanges, are folded away: a reply's
 * opened steps offer them on a link, and the View switch shows them in every
 * reply, including one with no steps of its own. Headless; isolated because
 * the switch is the whole app's.
 */
@Isolated
class HomeStepsTest {

	private static final String PINNED = covia.adapter.agent.ContextAssembler.PINNED_CONTEXT_TOOL;
	private static final SessionHistory.Step HOME = new SessionHistory.Step(true, PINNED, "[]", false, null);
	private static final SessionHistory.Step WORK = new SessionHistory.Step(true, "http_get", "ok", false, "{}");

	@Test
	void foldedAwayUntilAskedFor() throws Exception {
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			LAF.init(LAF.TAU_DARK, null, null, false, null);
			HomeSteps.show(false);
			try {
				ExpandableActivity mixed = new ExpandableActivity(new SessionHistory.Activity(List.of(HOME, WORK)), null, null);
				assertTrue(mixed.isVisible());
				assertEquals("Used 1 tool · ", ExpandableActivity.summary(1, false, 0));
				assertEquals(2, mixed.body().getComponentCount(), "the agent's step and the link");
				AbstractButton show = button(mixed.body(), "Show");
				assertNotNull(show, "the link offers the steps from Home");
				show.doClick(0);
				assertEquals(3, mixed.body().getComponentCount(), "both steps and the link");
				assertNotNull(button(mixed.body(), "Hide"));

				ExpandableActivity homeOnly = new ExpandableActivity(new SessionHistory.Activity(List.of(HOME, HOME)), null, null);
				assertFalse(homeOnly.isVisible(), "no steps line for a turn with only steps from Home");

				HomeSteps.show(true);
				assertTrue(homeOnly.isVisible(), "the switch shows it");
				assertEquals(2, homeOnly.body().getComponentCount(), "both steps, no link");
				assertNull(button(homeOnly.body(), "Show"));
				assertEquals("2 steps from Home · ", ExpandableActivity.summary(0, false, 2));
				assertEquals(2, new ExpandableActivity(new SessionHistory.Activity(List.of(HOME, WORK)), null, null)
					.body().getComponentCount(), "a new reply shows both steps, no link");

				HomeSteps.show(false);
				assertFalse(homeOnly.isVisible(), "and folds them away again");
			} finally {
				HomeSteps.show(false);
			}
		});
	}

	private static AbstractButton button(Container c, String text) {
		for (Component k : c.getComponents()) {
			if (k instanceof AbstractButton b && text.equals(b.getText())) return b;
			if (k instanceof Container kc) {
				AbstractButton found = button(kc, text);
				if (found != null) return found;
			}
		}
		return null;
	}
}
