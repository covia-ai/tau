package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.concurrent.Callable;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.SessionHistory;
import tau.ui.ChangesLook;
import tau.ui.LAF;

/**
 * A turn's tool use reads as one quiet line under the reply, "Used 3 tools ·
 * Show steps": closed by default, each message's line on its own, and
 * "Using a tool…" while a step runs. Closed, its steps are not on screen.
 * Headless.
 */
@ChangesLook
class ToolSummaryLineTest {

	private static <T> T onEdt(Callable<T> c) throws Exception {
		Object[] out = new Object[1];
		Exception[] err = new Exception[1];
		SwingUtilities.invokeAndWait(() -> {
			try {
				out[0] = c.call();
			} catch (Exception e) {
				err[0] = e;
			}
		});
		if (err[0] != null) throw err[0];
		@SuppressWarnings("unchecked")
		T t = (T) out[0];
		return t;
	}

	private static SessionHistory.Step done(String name) {
		return new SessionHistory.Step(true, name, "ok", false, "{}");
	}

	private static SessionHistory.Activity turn(SessionHistory.Step... steps) {
		return new SessionHistory.Activity(List.of(steps));
	}

	@Test
	void itSaysHowManyToolsAndStartsClosed() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		onEdt(() -> {
			ExpandableActivity three = new ExpandableActivity(turn(done("a"), done("b"), done("c")), null, null);
			assertEquals("Used 3 tools · Show steps", three.line().getText());
			assertFalse(three.line().isOpen(), "closed by default");
			assertFalse(three.line().body().isVisible(), "its steps, and any route among them, are not on screen");
			ExpandableActivity one = new ExpandableActivity(turn(done("a")), null, null);
			assertEquals("Used 1 tool · Show steps", one.line().getText());

			three.line().toggle();
			assertEquals("Used 3 tools · Hide steps", three.line().getText());
			assertFalse(one.line().isOpen(), "each message's line opens on its own");
			return null;
		});
	}

	@Test
	void aLiveTurnSaysItIsUsingATool() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		onEdt(() -> {
			SessionHistory.Step running = new SessionHistory.Step(true, "covia_read", null, false, "{}");
			ExpandableActivity live = new ExpandableActivity(turn(done("a"), running), null, null);
			assertEquals("Using a tool… · Show steps", live.line().getText());
			assertFalse(live.line().isOpen(), "a live turn shows only its line unless opened");
			live.update(turn(done("a"), done("covia_read")));
			assertEquals("Used 2 tools · Show steps", live.line().getText());
			return null;
		});
	}

	@Test
	void theLineSitsUnderItsReply() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		List<Component> rows = onEdt(() -> {
			ChatPanel panel = new ChatPanel();
			panel.restore(List.of(new SessionHistory.Message("user", "Find the launch notes", null, false, false),
				turn(done("covia_read")),
				new SessionHistory.Message("assistant", "Here they are.", null, false, false)));
			return panel.rows();
		});
		assertEquals(3, rows.size());
		assertTrue(holds(rows.get(2), ExpandableActivity.class), "the tool line comes last, under the reply");
		assertFalse(holds(rows.get(1), ExpandableActivity.class), "the reply comes straight after the question");
	}

	private static boolean holds(Component c, Class<?> type) {
		if (type.isInstance(c)) return true;
		if (c instanceof Container k) for (Component child : k.getComponents()) if (holds(child, type)) return true;
		return false;
	}

	@Test
	void anOpenedLineIsNoWiderThanItsRow() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		onEdt(() -> {
			String longResult = "word ".repeat(80);
			ExpandableActivity a = new ExpandableActivity(turn(new SessionHistory.Step(true, "covia_read", longResult, false, "{}")),
				null, null);
			javax.swing.JPanel row = new javax.swing.JPanel(new java.awt.BorderLayout());
			row.add(a, java.awt.BorderLayout.WEST);
			row.setSize(300, 400);
			a.line().setOpen(true);
			assertTrue(a.getPreferredSize().width <= 300, "capped at the row: " + a.getPreferredSize().width);
			return null;
		});
	}
}
