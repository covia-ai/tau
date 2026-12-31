package tau.ui.record;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

import javax.swing.AbstractButton;
import javax.swing.JPanel;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tau.ui.ReadsLook;
import tau.ui.EventThread;
import tau.ui.OnEventThread;
import tau.ui.jobs.JobStatus;
import tau.ui.orbit.HourStrip;
import tau.ui.vault.VaultScreen;

/**
 * The Record is read-only: no button on it and no item in a row's menu
 * edits, removes, reverts, or undoes an entry; Export writes the rows shown; signing is shown
 * as coming, never claimed. "Left this computer" shows only the steps that sent something off it,
 * with where they went, and Export then writes those. The Vault holds Secrets, Access, and Passphrase.
 * Headless.
 */
@ReadsLook
class RecordScreenTest {

	private static final List<String> FORBIDDEN = List.of("undo", "revert", "delete", "edit", "remove", "rollback");
	private final List<String> calls = new ArrayList<>();
	private final RecordScreen screen = new RecordScreen(new RecordScreen.Host() {
		@Override public void openInJobs(String id) { calls.add("open " + id); }
		@Override public void copy(String text) { calls.add("copy " + text); }
	});
	private final RecordScreen.Row row = new RecordScreen.Row("0x01", 1_700_000_000_000L, "You", "Tau",
		"v/ops/llmagent/chat", "COMPLETE", "{\"id\":\"0x01\"}");

	@Test
	void nothingOnTheRecordUndoesOrChangesAnEntry() {
		screen.setRows(List.of(row));
		List<String> labels = new ArrayList<>();
		collect(screen, labels);
		for (var c : screen.menuFor(row).getComponents()) if (c instanceof AbstractButton b) labels.add(b.getText());
		for (String l : labels) {
			String lower = l.toLowerCase(Locale.ROOT);
			for (String word : FORBIDDEN) assertFalse(lower.contains(word), "\"" + l + "\" offers to " + word);
		}
		assertTrue(labels.contains("Open in Jobs"));
		assertTrue(labels.contains("Copy as JSON"));
	}

	@Test
	void signingIsComingNotClaimed() {
		AbstractButton verify = button(screen, "Verify signatures");
		assertFalse(verify.isEnabled());
		assertTrue(verify.getToolTipText().startsWith("Coming"));
	}

	@Test
	void exportWritesTheRowsShown(@TempDir Path dir) throws Exception {
		Path file = dir.resolve("record.json");
		List<String> notes = new ArrayList<>();
		RecordScreen.write(file, List.of(row, row), notes::add);
		String json = Files.readString(file);
		assertTrue(json.startsWith("[") && json.trim().endsWith("]"));
		assertEquals(2, json.split("0x01", -1).length - 1, "both rows written");
		assertEquals(List.of("Exported 2 entries to record.json"), notes);
	}

	// ---- the hour strip ----

	private static final long TODAY_16 = Instant.parse("2026-12-06T16:00:00Z").toEpochMilli(), HOUR = 3_600_000L;

	private static RecordScreen.Row at(String id, long time, String status) {
		return new RecordScreen.Row(id, time, "You", "Tau", "v/ops/llmagent/chat", status, "{\"id\":\"" + id + "\"}");
	}

	private final List<RecordScreen.Row> day = List.of(at("a", TODAY_16 - 2 * HOUR + 300_000, "COMPLETE"), // 14:05
		at("b", TODAY_16 - 2 * HOUR + 1_800_000, "FAILED"), // 14:30
		at("c", TODAY_16 - HOUR + 600_000, "REJECTED"), // 15:10
		at("d", TODAY_16 - HOUR + 900_000, "FAILED"), // 15:15
		at("e", TODAY_16 - 7 * HOUR, "COMPLETE"), // 09:00
		at("f", TODAY_16 - 26 * HOUR, "CANCELLED")); // yesterday, 14:00

	private RecordScreen today() {
		screen.setRows(day);
		screen.setClock(Clock.fixed(Instant.ofEpochMilli(TODAY_16), ZoneOffset.UTC));
		return screen;
	}

	@Test
	void eachHourCountsTheTablesRowsFromThatHour() {
		HourStrip.Model m = today().hours().model();
		assertEquals(2, m.entries()[14]);
		assertEquals(2, m.entries()[15]);
		assertEquals(1, m.entries()[9]);
		int total = 0;
		for (int n : m.entries()) total += n;
		assertEquals(5, total, "yesterday's row is in the table and not on today's strip");
		assertEquals(6, screen.rows().size());
	}

	@Test
	void theNotchCountsWhatEndedBadly() {
		HourStrip.Model m = today().hours().model();
		assertEquals(1, m.failed()[14], "failed");
		assertEquals(2, m.failed()[15], "refused and failed");
		assertEquals(0, m.failed()[9]);
		assertEquals("15:00 to 16:00 · 2 entries · 2 failed", HourStrip.words(m, 15));
	}

	@Test
	void choosingAnHourShowsOnlyItsRowsAndClearShowsAllAgain(@TempDir Path dir) throws Exception {
		today().hours().choose(14);
		assertEquals(List.of("a", "b"), screen.rows().stream().map(RecordScreen.Row::id).toList());
		assertEquals("Showing 14:00 to 15:00 only ·", screen.showingText());
		assertTrue(button(screen, "Clear").getParent().isVisible(), "the Clear bar shows");

		// Export writes the rows shown: only the chosen hour's.
		Path file = dir.resolve("hour.json");
		RecordScreen.write(file, screen.rows(), n -> {
		});
		String json = Files.readString(file);
		assertTrue(json.contains("\"a\"") && json.contains("\"b\"") && !json.contains("\"c\""), json);

		// New rows keep the hour chosen.
		screen.setRows(day);
		assertEquals(2, screen.rows().size());

		button(screen, "Clear").doClick(0);
		assertEquals(-1, screen.hours().selected());
		assertEquals(6, screen.rows().size());
		assertEquals("", screen.showingText());
	}

	@Test
	void theStripWaitsBehindItsRowAndClosingItShowsEveryEntry() {
		today();
		assertFalse(screen.byHour().isOpen(), "the list comes first; the strip starts closed");
		assertEquals("Show activity by hour", screen.byHour().getText());
		assertFalse(screen.byHour().body().isVisible());
		assertEquals(6, screen.rows().size(), "nothing the list shows is held back");
		screen.byHour().setOpen(true);
		assertTrue(screen.byHour().body().isVisible());
		screen.hours().choose(14);
		assertEquals(2, screen.rows().size(), "an hour chosen while open filters the list, as before");
		screen.byHour().toggle();
		assertEquals(-1, screen.hours().selected(), "closing the strip lets no hidden hour narrow the list");
		assertEquals(6, screen.rows().size());
	}

	@Test
	@org.junit.jupiter.api.parallel.ResourceLock("tau.ui.orbit.Orbit.names")
	void theAgentColumnNamesAnAgentAsTheSidebarDoes() {
		String me = "did:key:zMe";
		try {
			tau.ui.orbit.Orbit.setAgents(me, "Tau", List.of(new tau.model.AgentRef("Tau", "Tau"), new tau.model.AgentRef("named-scout", "Scout")));
			screen.setRows(List.of(new RecordScreen.Row("0x02", 1L, "You", "named-scout", "v/ops/llmagent/chat", "COMPLETE", "{\"agent\":\"named-scout\"}")));
			assertEquals("Scout", screen.table().getValueAt(0, 2), "the display name on screen");
			assertEquals("v/ops/llmagent/chat", screen.table().getValueAt(0, 3), "What stays technical");
			assertEquals("named-scout", screen.rows().get(0).agent(), "the row, and so its export, keeps the logged id");
		} finally {
			tau.ui.orbit.Orbit.setAgents(null, null, null);
		}
	}

	// ---- left this computer ----

	private static final tau.Departures.Step WEB = new tau.Departures.Step(TODAY_16 - 2 * HOUR + 60_000, "scout",
		tau.Departures.Kind.WEB, "api.example.com", "v/ops/http/get", null);
	private static final tau.Departures.Step MODEL = new tau.Departures.Step(TODAY_16 - HOUR + 60_000, "You",
		tau.Departures.Kind.MODEL, "Anthropic · Claude Opus 5.5", "v/ops/langchain/anthropic", "0x09");

	private RecordScreen leftScreen(List<tau.Departures.Step> steps) {
		RecordScreen s = new RecordScreen(new RecordScreen.Host() {
			@Override public void openInJobs(String id) { calls.add("open " + id); }
			@Override public void copy(String text) { calls.add("copy " + text); }
			@Override public java.util.concurrent.CompletableFuture<List<tau.Departures.Step>> departures() {
				return java.util.concurrent.CompletableFuture.completedFuture(steps);
			}
		});
		s.setClock(Clock.fixed(Instant.ofEpochMilli(TODAY_16), ZoneOffset.UTC));
		s.setRows(day);
		return s;
	}

	private static void settle() throws Exception {
		javax.swing.SwingUtilities.invokeAndWait(() -> {
		});
	}

	/**
	 * Runs {@code work} on the event thread and waits, as a click does: the
	 * filter reads what left asynchronously and hands it back on the event
	 * thread, so driving it from the test thread would race that hand-back.
	 */
	private static void onEdt(Runnable work) throws Exception {
		javax.swing.SwingUtilities.invokeAndWait(work);
	}

	@Test
	void theFilterShowsWhereEachStepWentAndExportWritesIt(@TempDir Path dir) throws Exception {
		RecordScreen s = leftScreen(List.of(MODEL, WEB));
		AbstractButton filter = button(s, RecordScreen.LEFT_FILTER);
		onEdt(filter::doClick);
		settle();
		assertTrue(s.showingLeft());
		assertEquals(List.of("Time", "Agent", "Destination", "Kind"), List.of(s.table().getColumnName(0),
			s.table().getColumnName(1), s.table().getColumnName(2), s.table().getColumnName(3)));
		assertEquals(2, s.table().getRowCount());
		assertEquals("Anthropic · Claude Opus 5.5", s.table().getValueAt(0, 2));
		assertEquals("Model call", s.table().getValueAt(0, 3));
		assertEquals("api.example.com", s.table().getValueAt(1, 2));
		assertTrue(s.stateText().startsWith("2 steps left this computer"), s.stateText());

		// A step's menu opens its job, if it has one, and copies it; nothing changes the record.
		List<String> labels = new ArrayList<>();
		for (var c : s.menuFor(MODEL).getComponents()) if (c instanceof AbstractButton b) labels.add(b.getText());
		assertEquals(List.of("Open in Jobs", "Copy as JSON"), labels);
		assertFalse(java.util.Arrays.stream(s.menuFor(WEB).getComponents())
			.anyMatch(c -> c instanceof AbstractButton b && "Open in Jobs".equals(b.getText())), "an agent's own call has no job");

		// The chosen hour narrows the steps too, and Export writes the steps shown with their destinations.
		onEdt(() -> s.hours().choose(14));
		assertEquals(List.of(WEB), s.leftRows());
		Path file = dir.resolve("left.json");
		RecordScreen.writeLeft(file, s.leftRows(), n -> {
		});
		String json = Files.readString(file);
		assertTrue(json.contains("\"destination\":\"api.example.com\"") && json.contains("\"kind\":\"Web or API call\""), json);
		assertFalse(json.contains("Anthropic"), json);

		onEdt(filter::doClick);
		assertFalse(s.showingLeft());
		assertEquals("Started by", s.table().getColumnName(1), "every job again");
	}

	@Test
	void clearingThePrincipalDropsBothKindsOfRowAndAnyLateRead() throws Exception {
		var pending = new CompletableFuture<List<tau.Departures.Step>>();
		RecordScreen s = EventThread.get(() -> new RecordScreen(new RecordScreen.Host() {
			@Override public void openInJobs(String id) { calls.add(id); }
			@Override public void copy(String text) { calls.add(text); }
			@Override public CompletableFuture<List<tau.Departures.Step>> departures() { return pending; }
		}));
		onEdt(() -> {
			s.setRows(day);
			s.setLeft(List.of(MODEL));
			s.showLeft(true);
			assertEquals(1, s.table().getRowCount());
			s.clear();
			assertTrue(s.rows().isEmpty() && s.leftRows().isEmpty());
		});
		pending.complete(List.of(MODEL));
		onEdt(() -> assertTrue(s.leftRows().isEmpty()));
	}

	@Test
	@OnEventThread
	void aDoubleClickFollowsOnlyTheJobUnderThePointer() {
		screen.setRows(day);
		var table = screen.table();
		table.setSize(700, 500);
		table.setRowSelectionInterval(0, 0);
		for (int r : new int[] { 1, day.size() }) {
			table.dispatchEvent(new java.awt.event.MouseEvent(table, java.awt.event.MouseEvent.MOUSE_CLICKED,
				0, 0, 10, r * table.getRowHeight() + 1, 2, false, java.awt.event.MouseEvent.BUTTON1));
		}
		assertEquals(List.of("open " + day.get(1).id()), calls);
	}

	@Test
	void whenNothingLeftItSaysSo() throws Exception {
		RecordScreen s = leftScreen(List.of());
		onEdt(() -> s.showLeft(true));
		settle();
		assertEquals(0, s.table().getRowCount());
		assertEquals(RecordScreen.NOTHING_LEFT, s.stateText());
		assertEquals("Nothing has left this computer in this period.", RecordScreen.NOTHING_LEFT);
	}

	@Test
	void nothingIsSaidToHaveLeftOrNotUntilItHasLooked() throws Exception {
		List<CompletableFuture<List<tau.Departures.Step>>> reads = new ArrayList<>();
		RecordScreen[] s = new RecordScreen[1];
		onEdt(() -> {
			s[0] = new RecordScreen(new RecordScreen.Host() {
				@Override public void openInJobs(String id) { }
				@Override public void copy(String text) { }
				@Override public CompletableFuture<List<tau.Departures.Step>> departures() {
					reads.add(new CompletableFuture<>());
					return reads.getLast();
				}
			});
			s[0].showLeft(true);
			s[0].setRows(day); // the jobs arrive meanwhile
		});
		assertEquals("Reading what has left this computer…", s[0].stateText());
		reads.getLast().completeExceptionally(new java.io.IOException("not now"));
		settle();
		onEdt(() -> s[0].setRows(day));
		assertTrue(s[0].stateText().startsWith("Couldn't read what left"), "a failed look isn't an empty one: " + s[0].stateText());
		onEdt(s[0]::shown);
		reads.getLast().complete(List.of());
		settle();
		assertEquals(RecordScreen.NOTHING_LEFT, s[0].stateText(), "said once it has looked");
	}

	@Test
	@OnEventThread
	void theRecordFollowsTheJobsStatusAndKeepsTheOriginalCode() {
		var table = screen.table();
		for (String code : List.of("PENDING", "STARTED", "REJECTED", "COMPLETE", "INPUT_REQUIRED", "")) {
			screen.setRows(List.of(at("a", TODAY_16, code)));
			JobStatus cell = (JobStatus) table.prepareRenderer(table.getCellRenderer(0, 4), 0, 4);
			assertEquals(JobStatus.text(code), table.getValueAt(0, 4));
			assertEquals(new JobStatus(code).tone(), cell.tone());
			assertEquals(code, screen.rows().getFirst().status());
		}
		assertFalse(JobStatus.text("PENDING").equals(JobStatus.text("STARTED")));
	}

	@Test
	void theVaultHoldsSecretsAccessAndPassphrase() {
		VaultScreen vault = new VaultScreen();
		vault.adopt(new JPanel(), new JPanel(), new JPanel());
		for (VaultScreen.Page p : VaultScreen.Page.values()) {
			vault.select(p);
			assertEquals(p, vault.selected());
		}
	}

	private static void collect(Component c, List<String> out) {
		if (c instanceof AbstractButton b && b.getText() != null) out.add(b.getText());
		if (c instanceof Container k) for (Component child : k.getComponents()) collect(child, out);
	}

	private static AbstractButton button(Component c, String text) {
		if (c instanceof AbstractButton b && text.equals(b.getText())) return b;
		if (c instanceof Container k) {
			for (Component child : k.getComponents()) {
				AbstractButton found = button(child, text);
				if (found != null) return found;
			}
		}
		return null;
	}

	@Test
	void aJobRecordIsCopiedAndExportedAsJson() {
		convex.core.data.ACell record = convex.core.data.Maps.of("status", "COMPLETE", "id",
			convex.core.data.Blob.fromHex("0a0b"));
		convex.core.data.ACell back = convex.core.util.JSON.parse(RecordScreen.json(record));
		assertEquals("COMPLETE", convex.core.lang.RT.getIn(back, "status").toString());
		assertEquals("{}", RecordScreen.json(null));
	}

	@Test
	void comingBackToTheRecordReadsWhatLeftAgain() throws Exception {
		var reads = new java.util.concurrent.atomic.AtomicInteger();
		onEdt(() -> {
			var s = new RecordScreen(new RecordScreen.Host() {
				@Override public void openInJobs(String id) {}
				@Override public void copy(String text) {}
				@Override public CompletableFuture<List<tau.Departures.Step>> departures() {
					reads.incrementAndGet();
					return new CompletableFuture<>();
				}
			});
			s.shown();
			assertEquals(0, reads.get(), "nothing to read while the filter is off");
			s.showLeft(true);
			s.shown();
		});
		assertEquals(2, reads.get());
	}
}
