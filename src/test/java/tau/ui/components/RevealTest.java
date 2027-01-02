package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import javax.accessibility.AccessibleState;
import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.ui.character.Motion;

/**
 * The quiet row that shows or hides a visual: its words, its accessible
 * state, Enter and Space, what it remembers, and that a closed body is not
 * visible (so nothing in it can tick). Headless.
 */
class RevealTest {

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

	private static Reveal row() {
		return new Reveal("timeline", new JPanel()).motion(() -> Motion.OFF);
	}

	@Test
	void itStartsClosedAndSaysWhatItShows() throws Exception {
		onEdt(() -> {
			Reveal r = row();
			assertFalse(r.isOpen());
			assertEquals("Show timeline", r.getText());
			assertFalse(r.body().isVisible(), "a closed body is not visible, so nothing in it is showing");
			r.toggle();
			assertTrue(r.isOpen());
			assertEquals("Hide timeline", r.getText());
			assertTrue(r.body().isVisible());
			r.lead("Used 3 tools · ");
			assertEquals("Used 3 tools · Hide timeline", r.getText());
			return null;
		});
	}

	/** A window is fitted once, so what it is fitted to must have its whole height by then. */
	@Test
	void whatFitsItsWindowIsWholeWhenTheWindowIsFitted() throws Exception {
		onEdt(() -> {
			JPanel tall = new JPanel();
			tall.setPreferredSize(new java.awt.Dimension(100, 300));
			Reveal r = new Reveal("details", tall).motion(() -> Motion.FULL).fitsWindow();
			List<Integer> heights = new ArrayList<>();
			r.onChange(open -> heights.add(r.body().isVisible() ? r.body().getPreferredSize().height : 0));
			r.toggle();
			r.toggle();
			assertEquals(List.of(300, 0), heights);
			return null;
		});
	}

	@Test
	void itReadsAsExpandedOrCollapsed() throws Exception {
		onEdt(() -> {
			Reveal r = row();
			assertTrue(r.isFocusable());
			var ac = r.getAccessibleContext();
			assertEquals("Show timeline", ac.getAccessibleName());
			assertTrue(ac.getAccessibleStateSet().contains(AccessibleState.EXPANDABLE));
			assertTrue(ac.getAccessibleStateSet().contains(AccessibleState.COLLAPSED));
			r.toggle();
			assertEquals("Hide timeline", ac.getAccessibleName());
			assertTrue(ac.getAccessibleStateSet().contains(AccessibleState.EXPANDED));
			assertFalse(ac.getAccessibleStateSet().contains(AccessibleState.COLLAPSED));
			return null;
		});
	}

	@Test
	void enterAndSpaceToggleIt() throws Exception {
		onEdt(() -> {
			Reveal r = row();
			press(r, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0));
			assertTrue(r.isOpen(), "Enter opens it");
			press(r, KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0, false));
			press(r, KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0, true));
			assertFalse(r.isOpen(), "Space closes it");
			return null;
		});
	}

	/** Runs what the focused row binds to {@code key}, as the keyboard does. */
	private static void press(Reveal r, KeyStroke key) {
		Object name = r.getInputMap(JComponent.WHEN_FOCUSED).get(key);
		assertTrue(name != null, key + " is bound");
		Action a = r.getActionMap().get(name);
		assertTrue(a != null && a.isEnabled(), key + " acts");
		a.actionPerformed(new ActionEvent(r, ActionEvent.ACTION_PERFORMED, String.valueOf(name)));
	}

	@Test
	void itRemembersWhetherItWasLeftOpen() throws Exception {
		Map<String, String> kept = new HashMap<>();
		Reveal.Memory memory = new Reveal.Memory() {
			@Override
			public String get(String key) {
				return kept.get(key);
			}

			@Override
			public void put(String key, String value) {
				kept.put(key, value);
			}
		};
		onEdt(() -> {
			Reveal first = row().remembered(memory, "jobs.timeline");
			assertFalse(first.isOpen(), "closed until it is opened");
			first.toggle();
			assertEquals("open", kept.get("jobs.timeline"));
			assertTrue(row().remembered(memory, "jobs.timeline").isOpen(), "the next one opens as it was left");
			assertFalse(row().remembered(memory, "access.reach").isOpen(), "each screen keeps its own");
			first.toggle();
			assertFalse(row().remembered(memory, "jobs.timeline").isOpen());
			return null;
		});
	}

	@Test
	void reducedMotionOpensAtOnceAndFullMotionTakesAMoment() throws Exception {
		onEdt(() -> {
			Reveal still = new Reveal("reach", new JPanel()).motion(() -> Motion.REDUCED);
			still.toggle();
			assertFalse(still.moving(), "no animation with reduced motion");
			assertTrue(still.body().isVisible());
			return null;
		});
		Reveal moving = onEdt(() -> {
			Reveal r = new Reveal("reach", new JPanel()).motion(() -> Motion.FULL);
			r.toggle();
			r.toggle();
			assertTrue(r.moving(), "full motion closes over a moment");
			return r;
		});
		long until = System.currentTimeMillis() + 5_000;
		while (onEdt(moving::moving) && System.currentTimeMillis() < until) Thread.sleep(20);
		assertFalse(onEdt(moving::moving), "the animation stops itself");
		assertFalse(onEdt(() -> moving.body().isVisible()), "and a closed body ends up not visible");
	}

	@Test
	void listenersHearEachChange() throws Exception {
		List<Boolean> heard = new ArrayList<>();
		onEdt(() -> {
			Reveal r = row().onChange(heard::add);
			r.toggle();
			r.setOpen(true);
			r.setOpen(false);
			return null;
		});
		assertEquals(List.of(true, false), heard, "a state it is already in is no change");
	}
}
