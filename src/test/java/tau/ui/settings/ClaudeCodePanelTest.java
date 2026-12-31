package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import tau.ClaudeCode;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;
import tau.ui.components.SelectableText;

/** The folders on the Claude Code page have the room their paths need as soon as the page is laid out. */
@OnEventThread
@ReadsLook
class ClaudeCodePanelTest {

	private static final Path LONG = Path.of("/home/someone/a folder/" + "with a long name/".repeat(8) + "website");

	private static final class Folders implements ClaudeCodePanel.Host {
		final SortedMap<String, Path> chosen = new TreeMap<>(Map.of("covia", Path.of("/work/covia"), "site", LONG));

		@Override public boolean claudeCodeAvailable() { return true; }
		@Override public ClaudeCode.Choices claudeCodeChoices() { return new ClaudeCode.Choices(true, false, true, 5); }
		@Override public boolean claudeCodeDeclaresProjects() { return false; }
		@Override public void saveClaudeCodeChoices(ClaudeCode.Choices choices) { }
		@Override public Path claudeCodeFolder() { return LONG; }
		@Override public boolean claudeCodeFolderInConfig() { return false; }
		@Override public SortedMap<String, Path> claudeCodeFolders() { return chosen; }
		@Override public String saveClaudeCodeFolder(String name, Path folder, boolean adding) { return null; }
		@Override public CompletableFuture<Map<String, String>> checkClaudeCodeFolders() { return CompletableFuture.completedFuture(Map.of()); }
		@Override public String removeClaudeCodeFolder(String name) {
			chosen.remove(name);
			return null;
		}
	}

	@Test
	void removingAFolderAsksFirst() {
		Folders host = new Folders();
		ClaudeCodePanel page = new ClaudeCodePanel(host);
		page.refresh();
		List<String> asked = new ArrayList<>();
		page.confirmRemove = (name, path) -> !asked.add(name + " " + path);
		press(page, "Remove");
		assertEquals(List.of("covia /work/covia"), asked);
		assertTrue(host.chosen.containsKey("covia"), "declined: still there");
		page.confirmRemove = (name, path) -> true;
		press(page, "Remove");
		assertEquals(java.util.Set.of("site"), host.chosen.keySet());
	}

	/** Presses the first button reading {@code text}. */
	private static boolean press(Container in, String text) {
		for (Component c : in.getComponents()) {
			if (c instanceof javax.swing.JButton b && text.equals(b.getText())) {
				b.doClick(0);
				return true;
			}
			if (c instanceof Container inner && press(inner, text)) return true;
		}
		return false;
	}

	@Test
	void aLongPathShowsWholeAndNoRowIsTallerThanItNeeds() {
		ClaudeCodePanel page = new ClaudeCodePanel(new Folders());
		page.refresh();
		page.setSize(1000, 1300);
		layOut(page);

		List<SelectableText> lines = new ArrayList<>();
		collect(page, lines);
		assertEquals(3, lines.size(), "Tau's own, covia and site");
		for (SelectableText line : lines) {
			int height = line.getHeight(); // read first: a text that wraps at a fixed width resizes itself to answer its preferred size
			assertEquals(line.getPreferredSize().height, height, line.getText());
			int oneLine = line.getFontMetrics(line.getFont()).getHeight();
			assertEquals(line.getText().contains("website"), height > oneLine * 3 / 2, "only the long path wraps: " + line.getText());
			assertTrue(line.getParent().getHeight() < height + 100, "room for the text and its buttons alone: " + line.getText());
		}
	}

	private static void collect(Container in, List<SelectableText> lines) {
		for (Component c : in.getComponents()) {
			if (c instanceof SelectableText t && (t.getText().contains("website") || t.getText().startsWith("covia:"))) lines.add(t);
			if (c instanceof Container k) collect(k, lines);
		}
	}

	private static void layOut(Container c) {
		c.doLayout();
		for (Component child : c.getComponents()) {
			if (child instanceof Container k) layOut(k);
		}
	}
}
