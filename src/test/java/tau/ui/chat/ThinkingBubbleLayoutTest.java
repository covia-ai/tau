package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import com.formdev.flatlaf.util.UIScale;

import tau.chat.LiveTurn;
import tau.ui.ChangesLook;
import tau.ui.LAF;
import tau.ui.character.CharacterView;

/**
 * The reply's progress bubble with a long step's row, in both Tau themes, at
 * the chat widths a window takes (440, 620 and 1000), with and without the
 * character's figure beside it. The bubble fits the chat; the turn's time,
 * the step's time and Stop step, in either of its words, are never cut short;
 * and the step's name shows whole wherever there is room for it. Headless:
 * laid out without a window.
 */
@ChangesLook
class ThinkingBubbleLayoutTest {

	static final int[] WIDTHS = { 440, 620, 1000 };
	/** The message column's and the bubble row's own margins, as {@code ChatPanel} sets them. */
	static final int MARGINS = 4 + 4 + 2 + 2;
	/** The figure and the three gaps of the row it stands in. */
	static final int FIGURE = CharacterView.FULL_FIGURE + 3 * 8;
	/** A step name at the longest the row shows, {@link ThinkingBubble#STEP_LABEL_CHARS}. */
	static final String LONGEST = "Reading the quarterly board pack and its appendices";

	@Test
	void theBubbleFitsAndItsTimesAndStopsAreNeverCutShort() throws Exception {
		AtomicReference<Throwable> failed = new AtomicReference<>();
		SwingUtilities.invokeAndWait(() -> {
			try {
				check();
			} catch (Throwable t) {
				failed.set(t);
			}
		});
		if (failed.get() instanceof Error e) throw e;
		if (failed.get() != null) throw new AssertionError(failed.get());
	}

	private static void check() {
		List<String> problems = new ArrayList<>();
		for (String theme : List.of(LAF.TAU_DARK, LAF.TAU_LIGHT)) {
			LAF.init(theme, null, null, false, null);
			for (int width : WIDTHS) {
				for (boolean figure : new boolean[] { false, true }) {
					for (boolean stopping : new boolean[] { false, true }) {
						String name = theme + " " + width + (figure ? " beside the figure" : "") + (stopping ? " stopping" : "");
						int room = UIScale.scale(width - MARGINS - (figure ? FIGURE : 0));
						ThinkingBubble b = bubble(room, stopping);
						int bubbleWidth = b.getPreferredSize().width;
						if (bubbleWidth > room) problems.add(name + ": the bubble needs " + bubbleWidth + " of " + room);
						laidOut(b, bubbleWidth);
						whole(name, b.elapsed, problems);
						whole(name, b.stop, problems);
						whole(name, b.stepTime, problems);
						whole(name, b.stopStep, problems);
						apart(name, b, List.of(b.stepName, b.stepTime, b.stopStep), problems);
						// The name gives way first, and only where the chat is too narrow for it.
						boolean roomForName = b.stepRow.getMinimumSize().width + b.stepName.getPreferredSize().width
							+ b.getInsets().left + b.getInsets().right <= room;
						if (roomForName) whole(name, b.stepName, problems);
						if (width >= 620 || !figure) {
							if (!roomForName) problems.add(name + ": no room for the step's name");
						}
					}
				}
			}
		}
		assertTrue(problems.isEmpty(), String.join("\n  ", problems));
	}

	/** A bubble twelve minutes into a turn, its longest step past ten minutes, with Stop step on offer. */
	private static ThinkingBubble bubble(int room, boolean stopping) {
		long[] now = { 0 };
		ThinkingBubble b = new ThinkingBubble("Thinking…", () -> { }, () -> now[0]);
		b.fitWithin(() -> room);
		b.followRunning(() -> new LiveTurn.Running("a", LONGEST, "file_read", 754_000));
		b.onStopStep(r -> { });
		b.start();
		b.stop();
		now[0] = 812_000_000_000L;
		b.tick();
		if (stopping) b.stopStep.doClick(0);
		return b;
	}

	@Test
	void aQuestionIsShownInTheChatThatAskedIt() {
		var here = request("here", 50, "chat-1");
		var elsewhere = request("elsewhere", 200, "chat-2");
		var unnamed = request("unnamed", 150, null);
		assertEquals(here, ChatPanel.askedHere(List.of(here, elsewhere), "chat-1", 100), "its own, even from before Tau saw the turn");
		assertEquals(null, ChatPanel.askedHere(List.of(elsewhere), "chat-1", 100));
		assertEquals(unnamed, ChatPanel.askedHere(List.of(unnamed), "chat-1", 100), "with no chat named, by time");
		assertEquals(null, ChatPanel.askedHere(List.of(unnamed), "chat-1", 160));
		assertEquals(elsewhere, ChatPanel.askedHere(List.of(elsewhere), null, 100), "a new chat has no name yet");
	}

	private static tau.Inbox.Request request(String id, long created, String session) {
		return new tau.Inbox.Request(id, null, null, id, null, List.of(), "OPEN", created, 0, null, null, session);
	}

	@Test
	@tau.ui.OnEventThread
	void aTurnHeldUpByAQuestionLeadsToIt() {
		ThinkingBubble b = bubble(0, false);
		int before = b.getPreferredSize().height;
		int[] opened = { 0 };
		b.setAsked(() -> opened[0]++);
		assertTrue(b.askedRow.isVisible());
		for (Component c : b.askedRow.getComponents()) if (c instanceof javax.swing.AbstractButton button) button.doClick(0);
		assertTrue(opened[0] == 1, "its button opens the question");
		b.setAsked(null);
		assertTrue(!b.askedRow.isVisible(), "answered: the row goes");
		assertEquals(before, b.getPreferredSize().height, "and leaves no gap");
	}

	private static void laidOut(JComponent c, int width) {
		for (int pass = 0; pass < 3; pass++) {
			c.setSize(width, c.getPreferredSize().height);
			layout(c);
		}
	}

	private static void layout(Component c) {
		c.invalidate();
		c.validate();
		if (c instanceof Container k) {
			k.doLayout();
			for (Component child : k.getComponents()) layout(child);
		}
	}

	/** None of {@code parts} overlaps another, and each lies inside the bubble. */
	private static void apart(String name, JComponent bubble, List<? extends Component> parts, List<String> problems) {
		List<java.awt.Rectangle> boxes = new ArrayList<>();
		for (Component p : parts) {
			if (!p.isVisible()) continue;
			java.awt.Rectangle r = SwingUtilities.convertRectangle(p.getParent(), p.getBounds(), bubble);
			if (r.x < 0 || r.x + r.width > bubble.getWidth()) problems.add(name + ": " + text(p) + " runs off the bubble");
			for (java.awt.Rectangle o : boxes) {
				if (o.intersects(r)) problems.add(name + ": " + text(p) + " overlaps the part before it");
			}
			boxes.add(r);
		}
	}

	private static String text(Component c) {
		return c instanceof JLabel l ? "'" + l.getText() + "'" : c instanceof AbstractButton b ? "'" + b.getText() + "'" : c.toString();
	}

	private static void whole(String name, Component c, List<String> problems) {
		if (!c.isVisible()) {
			problems.add(name + ": " + c.getClass().getSimpleName() + " hidden");
			return;
		}
		String text = c instanceof JLabel l ? l.getText() : c instanceof AbstractButton b ? b.getText() : null;
		if (c.getWidth() + 1 < c.getPreferredSize().width) {
			problems.add(name + ": cut short '" + text + "' (" + c.getWidth() + " of " + c.getPreferredSize().width + ")");
		}
	}
}
