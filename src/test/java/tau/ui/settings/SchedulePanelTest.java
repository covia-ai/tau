package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

	/** Following reads again in silence: the page changes only for a reading that differs, and never for a failure. */
	@Test
	void followingChangesThePageOnlyWhenTheScheduleDiffers() {
		panel.bind();
		reads.get(0).accept(List.of(event("one")), null);
		List<AbstractButton> shown = links(panel);
		assertFalse(shown.isEmpty());

		panel.follow();
		reads.get(1).accept(List.of(event("one")), null);
		assertEquals(shown, links(panel), "the same reading leaves the rows that were there");

		panel.follow();
		reads.get(2).accept(null, "no venue");
		assertEquals(shown, links(panel), "a reading that failed leaves the page as it was");

		panel.follow();
		reads.get(3).accept(List.of(event("two")), null);
		links(panel).forEach(b -> b.doClick(0));
		assertEquals(List.of("two", "scout/0123"), opened);

		panel.clear();
		panel.follow();
		reads.get(4).accept(List.of(event("late")), null);
		panel.clear();
		assertTrue(links(panel).isEmpty());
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
