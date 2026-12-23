package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.chat.LiveTurn;
import tau.ui.ReadsLook;

/**
 * The reply's progress bubble and a long-running step: the step's own row,
 * its name shown once, its time beside the turn's, and Stop step offered only
 * for a call whose id is known. Driven tick by tick on a clock of its own.
 */
@ReadsLook
class ThinkingBubbleStepTest {

	private static final LiveTurn.Running SEARCH = new LiveTurn.Running("Searching the web", 74_000);

	@Test
	void aStepTheSummaryAlreadyNamesIsThisStep() {
		assertEquals(ThinkingBubble.THIS_STEP, ThinkingBubble.stepName(SEARCH, "Searching the web…"));
		assertEquals("· 1:14", ThinkingBubble.stepTime(SEARCH));
	}

	@Test
	void anotherStepIsNamedAndCutToFit() {
		assertEquals("Searching the web", ThinkingBubble.stepName(SEARCH, "Reading notes.md…"));
		assertEquals("Searching the web", ThinkingBubble.stepName(SEARCH, null));
		String name = ThinkingBubble.stepName(new LiveTurn.Running("x".repeat(80), 0), null);
		assertEquals(ThinkingBubble.STEP_LABEL_CHARS, name.length());
		assertTrue(name.endsWith("…"));
		assertEquals(ThinkingBubble.A_STEP, ThinkingBubble.stepName(new LiveTurn.Running(null, 0), null));
	}

	@Test
	void aLongStepGetsItsRowWhileTheTopLineKeepsTheTurnsTime() throws Exception {
		Fixture f = new Fixture();
		on(() -> {
			f.step.set(new LiveTurn.Running("a", "Searching the web", "web_search", 9_000));
			f.at(9_000);
			assertFalse(f.bubble.stepRow.isVisible(), "a step under ten seconds has no row");
			assertEquals("0:09", f.bubble.elapsed.getText(), "the turn's time after eight seconds");

			f.step.set(new LiveTurn.Running("a", "Searching the web", "web_search", ThinkingBubble.LONG_STEP_MS));
			f.at(12_000);
			assertTrue(f.bubble.stepRow.isVisible());
			assertEquals("Searching the web", f.bubble.stepName.getText());
			assertEquals("web_search", f.bubble.stepName.getToolTipText(), "the tool's own name in the tooltip");
			assertEquals("· 0:10", f.bubble.stepTime.getText());
			assertEquals("0:12", f.bubble.elapsed.getText(), "the top line keeps the turn's time");
			assertEquals(ThinkingBubble.TURN_TIME_TIP, f.bubble.elapsed.getToolTipText());
			assertTrue(f.bubble.stop.isVisible(), "the reply's stop shows for a long step, as before");
			assertFalse(f.bubble.stopStep.isVisible(), "no Stop step without a handler");

			f.step.set(null);
			f.at(13_000);
			assertFalse(f.bubble.stepRow.isVisible(), "the row goes when the call returns");
			assertTrue(f.bubble.stop.isVisible());
		});
	}

	@Test
	void stopStepIsOfferedOnlyWithTheCallsIdAndAHandler() throws Exception {
		Fixture f = new Fixture();
		on(() -> {
			f.step.set(new LiveTurn.Running("a", "Searching the web", "web_search", 11_000));
			f.at(11_000);
			assertFalse(f.bubble.stopStep.isVisible(), "the owner has no way to stop a step yet");

			List<LiveTurn.Running> asked = new ArrayList<>();
			f.bubble.onStopStep(asked::add);
			assertTrue(f.bubble.stopStep.isVisible());
			assertEquals(ThinkingBubble.STOP_STEP, f.bubble.stopStep.getText());

			f.step.set(new LiveTurn.Running(null, "Searching the web", "web_search", 12_000));
			f.at(12_000);
			assertFalse(f.bubble.stopStep.isVisible(), "no Stop step for a call without an id");
			f.step.set(new LiveTurn.Running("a", "Searching the web", "web_search", 13_000));
			f.at(13_000);
			assertTrue(f.bubble.stopStep.isVisible());

			f.bubble.onStopStep(null);
			assertFalse(f.bubble.stopStep.isVisible());
		});
	}

	@Test
	void pressingStopStepWaitsAsStoppingUntilTheCallReturnsOrTheStopFails() throws Exception {
		Fixture f = new Fixture();
		on(() -> {
			List<LiveTurn.Running> asked = new ArrayList<>();
			f.bubble.onStopStep(asked::add);
			f.step.set(new LiveTurn.Running("a", "Searching the web", "web_search", 11_000));
			f.at(11_000);

			f.bubble.stopStep.doClick(0);
			assertEquals(1, asked.size());
			assertEquals("a", asked.get(0).id());
			assertEquals(ThinkingBubble.STOPPING, f.bubble.stopStep.getText());
			assertFalse(f.bubble.stopStep.isEnabled());
			f.bubble.stopStep.doClick(0);
			assertEquals(1, asked.size(), "one press while stopping");

			f.at(12_000);
			assertEquals(ThinkingBubble.STOPPING, f.bubble.stopStep.getText(), "still stopping on the next tick");

			f.bubble.stepNotStopped("a");
			assertEquals(ThinkingBubble.STOP_STEP, f.bubble.stopStep.getText(), "a failed stop gives the button back");
			assertTrue(f.bubble.stopStep.isEnabled());

			f.bubble.stopStep.doClick(0);
			f.step.set(new LiveTurn.Running("b", "Reading a file", "file_read", 10_500));
			f.at(13_000);
			assertEquals("Reading a file", f.bubble.stepName.getText());
			assertEquals(ThinkingBubble.STOP_STEP, f.bubble.stopStep.getText(), "another call gets its own Stop step");
			assertTrue(f.bubble.stopStep.isEnabled());

			f.step.set(null);
			f.at(14_000);
			assertFalse(f.bubble.stepRow.isVisible());
		});
	}

	@Test
	void stopStepGoesToTheHostWhichGivesItBackIfTheStopFails() throws Exception {
		Fixture f = new Fixture();
		on(() -> {
			List<String> asked = new ArrayList<>();
			AtomicReference<Runnable> notStopped = new AtomicReference<>();
			ChatPanel.offerStopStep(f.bubble, new ChatPanel.Host() {
				@Override
				public void newConversation() {
				}

				@Override
				public void inspectConversation(String sessionId) {
				}

				@Override
				public void showInSessions(String sessionId) {
				}

				@Override
				public void stopReply(tau.chat.ChatSession session, boolean waiting) {
					throw new AssertionError("Stop step stops the step, not the reply");
				}

				@Override
				public void stopStep(tau.chat.ChatSession session, LiveTurn.Running step, Runnable failed) {
					asked.add(step.id() + " " + step.label());
					notStopped.set(failed);
				}
			}, null);
			f.step.set(new LiveTurn.Running("a", "Searching the web", "web_search", 11_000));
			f.at(11_000);
			f.bubble.stopStep.doClick(0);
			assertEquals(List.of("a Searching the web"), asked);
			assertEquals(ThinkingBubble.STOPPING, f.bubble.stopStep.getText());
			notStopped.get().run();
			assertEquals(ThinkingBubble.STOP_STEP, f.bubble.stopStep.getText());
		});
	}

	@Test
	void aSilentModelIsSaidSoAndCanBeStopped() throws Exception {
		Fixture f = new Fixture();
		on(() -> {
			long[] silent = { ThinkingBubble.QUIET_AFTER_MS - 1 };
			f.bubble.followSilence(() -> silent[0]);
			f.at(1_000);
			assertFalse(f.bubble.quiet.isVisible());
			silent[0] = ThinkingBubble.QUIET_AFTER_MS;
			f.at(2_000);
			assertTrue(f.bubble.quiet.isVisible());
			assertTrue(f.bubble.stop.isVisible());
			silent[0] = 0;
			f.at(3_000);
			assertFalse(f.bubble.quiet.isVisible(), "the line goes once something arrives");
		});
	}

	@Test
	void withNoHostThereIsNoStopStep() throws Exception {
		Fixture f = new Fixture();
		on(() -> {
			ChatPanel.offerStopStep(f.bubble, null, null);
			f.step.set(new LiveTurn.Running("a", "Searching the web", "web_search", 11_000));
			f.at(11_000);
			assertFalse(f.bubble.stopStep.isVisible());
		});
	}

	/** A bubble on a clock the test moves, reading the step the test sets. */
	private static final class Fixture {
		final long[] now = { 0 };
		final AtomicReference<LiveTurn.Running> step = new AtomicReference<>();
		ThinkingBubble bubble;

		Fixture() throws Exception {
			on(() -> {
				bubble = new ThinkingBubble("Searching…", () -> { }, () -> now[0]);
				bubble.followRunning(step::get);
				bubble.start();
				bubble.stop(); // the test ticks it
			});
		}

		void at(long ms) {
			now[0] = ms * 1_000_000;
			bubble.tick();
		}
	}

	private interface Body {
		void run() throws Exception;
	}

	private static void on(Body body) throws Exception {
		AtomicReference<Throwable> failed = new AtomicReference<>();
		SwingUtilities.invokeAndWait(() -> {
			try {
				body.run();
			} catch (Throwable t) {
				failed.set(t);
			}
		});
		if (failed.get() instanceof Error e) throw e;
		if (failed.get() instanceof Exception e) throw e;
		assertNull(failed.get());
	}
}
