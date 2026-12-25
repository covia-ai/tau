package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

import javax.swing.AbstractButton;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import tau.Schedule;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;
import tau.ui.components.EntityLink;
import tau.ui.jobs.JobStatus;
import tau.ui.settings.SchedulePanel.Result;

@ReadsLook
@OnEventThread
class SchedulePanelTest {
	private final List<BiConsumer<List<Schedule.Event>, String>> reads = new ArrayList<>();
	private final List<String> opened = new ArrayList<>();
	private final SchedulePanel panel = new SchedulePanel(new SchedulePanel.Host() {
		@Override public void refresh(BiConsumer<List<Schedule.Event>, String> done) { reads.add(done); }
		@Override public void openInJobs(String job) { opened.add(job); }
		@Override public void openConversation(String agent, String session) { opened.add(agent + "/" + session); }
		@Override public void runNow(Schedule.Event e, Result done) { throw new AssertionError(); }
		@Override public void cancel(Schedule.Event e, Result done) { throw new AssertionError(); }
		@Override public void schedule(String op, ACell input, long after, long every, boolean track, Result done) {
			throw new AssertionError();
		}
	});

	private static Schedule.Event event(String job) {
		return new Schedule.Event("handle", "v/ops/agent/request", "Request", 2000, 1000, 1000,
			job, "PENDING", null, true, null, null, "scout", "0123");
	}

	private static List<AbstractButton> links(Container parent) {
		List<AbstractButton> links = new ArrayList<>();
		for (var c : parent.getComponents()) {
			if (c instanceof AbstractButton b && b.getAction() instanceof EntityLink) links.add(b);
			else if (c instanceof Container p) links.addAll(links(p));
		}
		return links;
	}

	@Test
	void aTrackedRunsDetailsAndMenuShareBothActions() {
		var row = panel.new Row(event("ab12"));
		assertInstanceOf(JobStatus.class, row.outcome);
		var buttons = links(row.details);
		var items = links(row.menu());
		assertEquals(buttons.stream().map(AbstractButton::getAction).toList(), items.stream().map(AbstractButton::getAction).toList());
		buttons.forEach(b -> b.doClick(0));
		items.forEach(b -> b.doClick(0));
		assertEquals(List.of("ab12", "scout/0123", "ab12", "scout/0123"), opened);
	}

	private static Schedule.Event event(String handle, String job, String status) {
		return new Schedule.Event(handle, "v/ops/agent/request", "Request", 2000, 1000, 1000,
			job, status, null, true, null, null, "scout", "0123");
	}

	/** A quiet read changes the page only where the schedule differs, and never for a failure. */
	@Test
	void followingReplacesOnlyTheRowsThatChanged() {
		panel.bind();
		reads.get(0).accept(List.of(event("a", "j1", "STARTED"), event("b", "j2", "COMPLETE")), null);
		var first = panel.cards();
		assertEquals(2, first.size());

		panel.follow();
		reads.get(1).accept(List.of(event("a", "j1", "STARTED"), event("b", "j2", "COMPLETE")), null);
		assertEquals(first, panel.cards(), "the same reading leaves every row that was there");

		panel.follow();
		reads.get(2).accept(null, "no venue");
		assertEquals(first, panel.cards(), "a reading that failed leaves the page as it was");

		panel.follow();
		reads.get(3).accept(List.of(event("a", "j1", "COMPLETE"), event("b", "j2", "COMPLETE")), null);
		var second = panel.cards();
		assertNotSame(first.get(0), second.get(0), "the run that ended is shown");
		assertSame(first.get(1), second.get(1), "and the row beside it is left alone");

		panel.follow();
		reads.get(4).accept(List.of(event("b", "j2", "COMPLETE")), null);
		assertEquals(1, panel.cards().size(), "an event that has gone takes its row with it");
	}

	/** A change during a read is not dropped: the reading is shown, then the page reads once more. */
	@Test
	void aChangeDuringAReadIsReadAfterIt() {
		panel.bind();
		panel.follow();
		assertEquals(1, reads.size(), "one read at a time");
		reads.get(0).accept(List.of(event("a", "j1", "STARTED")), null);
		assertEquals(1, panel.cards().size(), "the reading that was under way is shown");
		assertEquals(2, reads.size(), "and what changed meanwhile is read");
		reads.get(1).accept(List.of(event("a", "j1", "STARTED")), null);
		assertEquals(2, reads.size(), "with nothing more asked for, nothing more is read");
	}

	/** A refresh asked for during a quiet read gets a reading of its own, begun after it was asked for. */
	@Test
	void aRefreshDuringAQuietReadIsReadAfresh() {
		panel.bind();
		reads.get(0).accept(List.of(event("a", "j1", "STARTED")), null);
		var before = panel.cards();
		panel.follow();
		panel.refresh();
		assertEquals(2, reads.size());
		reads.get(1).accept(List.of(event("a", "j1", "COMPLETE")), null);
		assertEquals(before, panel.cards(), "the reading from before the refresh is not the one shown");
		assertEquals(3, reads.size());
		reads.get(2).accept(List.of(event("a", "j2", "COMPLETE")), null);
		assertNotSame(before.get(0), panel.cards().get(0));
		assertEquals(3, reads.size());
	}

	/** A page that says the schedule could not be read is put right by the next reading that can, even an empty one. */
	@Test
	void aReadingThatWorksReplacesOneThatFailed() {
		panel.bind();
		reads.get(0).accept(null, "no venue");
		assertTrue(panel.showsFailure());
		panel.follow();
		reads.get(1).accept(List.of(), null);
		assertFalse(panel.showsFailure(), "nothing scheduled is not the same as unreadable");
	}

	/** While Run now is in flight its row is not replaced under it; the action's own read follows. */
	@Test
	void nothingIsReadUnderAnActionInFlight() {
		panel.bind();
		reads.get(0).accept(List.of(event("a", "j1", "COMPLETE")), null);
		var row = panel.rowAt(0);
		row.busy(true, "Running…");
		panel.follow();
		assertEquals(1, reads.size(), "no read while the action runs");
		row.finished("Ran it.", false);
		assertEquals(2, reads.size(), "the action reads when it ends");
	}

	@Test
	void aLateScheduleCannotRestoreAnotherPrincipalsLinks() {
		panel.refresh();
		panel.clear();
		panel.refresh();
		reads.getFirst().accept(List.of(event("old")), null);
		assertTrue(links(panel).isEmpty());
		reads.get(1).accept(List.of(event("new")), null);
		links(panel).forEach(b -> b.doClick(0));
		assertEquals(List.of("new", "scout/0123"), opened);
		panel.clear();
		assertTrue(links(panel).isEmpty());
	}
}
