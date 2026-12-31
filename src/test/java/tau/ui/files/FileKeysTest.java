package tau.ui.files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.MouseEvent;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuItem;

import org.junit.jupiter.api.Test;

import tau.files.DirectoryCache.Location;
import tau.files.FileChanges.Item;
import tau.files.FileSource;
import tau.ui.EventThread;
import tau.ui.ReadsLook;

/** What the keys do in Files: Enter on a drive's file previews it, and a change in a read-only place says why not. Headless. */
@ReadsLook
class FileKeysTest {

	private static final FileSource.Root DRIVE = new FileSource.Root("dlfs:personal", "personal", "Personal drive"),
		LOGS = new FileSource.Root("file:logs", "logs", "Folder", true, null);

	private static final class Source implements FileSource {
		@Override public List<Root> roots() { return List.of(DRIVE, LOGS); }
		@Override public Listing list(Root root, String path) { return new Listing(List.of(new Entry("note.txt", "file", 5, 1)), ""); }
		@Override public InputStream open(Root root, String path) { return new ByteArrayInputStream("hello".getBytes()); }
		@Override public void createFolder(Root root, String path) { throw new UnsupportedOperationException(); }
		@Override public void move(Root root, String from, String to) { throw new UnsupportedOperationException(); }
		@Override public void copyFile(Root from, String path, Root to, String target) { throw new UnsupportedOperationException(); }
		@Override public void delete(Root root, String path) { throw new UnsupportedOperationException(); }
		@Override public void add(Root root, String path, InputStream content) { throw new UnsupportedOperationException(); }
	}

	private static final Places NONE = new Places() {
		@Override public Map<String, Boolean> savedFolders() { return Map.of(); }
		@Override public void addFolder(String name, Path folder, boolean readOnly) { }
		@Override public void setReadOnly(String name, boolean readOnly) { }
		@Override public void removeFolder(String name) { }
		@Override public Drives drives() { return null; }
		@Override public boolean driveKeepsName(String name) { return false; }
		@Override public String folderNameProblem(String name) { return null; }
		@Override public String driveNameProblem(String name) { return null; }
		@Override public String suggestFolderName(Path folder) { return "folder"; }
	};

	private final List<String> said = new ArrayList<>();
	private FileBrowser files;
	private JList<?> list;

	/** Files open on {@code root}, its one file selected. */
	private void open(FileSource.Root root) throws Exception {
		files = EventThread.get(() -> {
			FileBrowser f = new FileBrowser(NONE);
			f.refuse = said::add;
			f.bind(new Source());
			f.refresh();
			return f;
		});
		list = EventThread.get(() -> named(files, "Folder contents"));
		until(() -> files.current() != null);
		EventThread.get(() -> {
			files.open(new Location(root, ""));
			return null;
		});
		until(() -> files.current().root().equals(root) && list.getModel().getSize() == 1 && !files.namesIn(files.current()).isEmpty());
		EventThread.get(() -> {
			list.setSelectedIndex(0);
			return null;
		});
	}

	private static void until(java.util.function.Supplier<Boolean> done) throws Exception {
		long end = System.nanoTime() + 20_000_000_000L;
		while (!EventThread.get(done)) {
			assertTrue(System.nanoTime() < end, "in time");
			Thread.sleep(5);
		}
	}

	private void press(JComponent c, String action) throws Exception {
		EventThread.get(() -> {
			c.getActionMap().get(action).actionPerformed(new java.awt.event.ActionEvent(c, 0, action));
			return null;
		});
	}

	@Test
	void enterOnADrivesFileOpensItsPreview() throws Exception {
		open(DRIVE);
		EventThread.get(() -> {
			tipped(files, "Hide file preview").doClick(0);
			return null;
		});
		assertNotNull(EventThread.get(() -> tipped(files, "Show file preview")));
		press(list, "open");
		assertNotNull(EventThread.get(() -> tipped(files, "Hide file preview")), "its preview is open");
		press(list, "open");
		assertNotNull(EventThread.get(() -> tipped(files, "Hide file preview")), "and stays open");
		assertEquals("Double-click or press Enter to preview", tip());
		assertEquals("Preview", EventThread.get(() -> ((JMenuItem) new FileActions(files).itemsMenu(
			List.of(new Item(new Location(DRIVE, "note.txt"), false))).getComponent(0)).getText()));
	}

	@Test
	void aChangeInAReadOnlyPlaceSaysWhyNot() throws Exception {
		open(LOGS);
		assertNotNull(EventThread.get(() -> label(files, "1 item  \u00b7  Read-only")), "said under the list");
		press(list, "rename");
		press(list, "delete");
		press(files, "newFolder");
		assertEquals(List.of("\u201clogs\u201d is read-only", "\u201clogs\u201d is read-only", "\u201clogs\u201d is read-only"), said);
		said.clear();
		open(DRIVE);
		assertNull(EventThread.get(() -> label(files, "1 item  \u00b7  Read-only")));
		assertEquals(List.of(), said);
	}

	/** Enter would press the eye again if it kept the keyboard, and not open the file. */
	@Test
	void hidingThePreviewGivesTheKeyboardBackToTheList() throws Exception {
		open(DRIVE);
		List<String> focused = new ArrayList<>();
		EventThread.get(() -> {
			files.focusList = () -> focused.add("list");
			tipped(files, "Hide file preview").doClick(0);
			assertEquals(List.of("list"), focused);
			tipped(files, "Show file preview").doClick(0);
			assertEquals(List.of("list"), focused, "showing it leaves the keyboard on the button");
			return null;
		});
	}

	/** A Mac's delete key is Backspace. Elsewhere Backspace deletes nothing. */
	@Test
	void theDeleteKeyOfThisComputerDeletes() throws Exception {
		open(LOGS);
		boolean mac = com.formdev.flatlaf.util.SystemInfo.isMacOS;
		EventThread.get(() -> {
			assertEquals("delete", bound("DELETE"));
			assertEquals(mac ? "delete" : null, bound("BACK_SPACE"));
			assertEquals(mac ? "delete" : null, bound("meta BACK_SPACE"));
			var menu = new FileActions(files).itemsMenu(List.of(new Item(new Location(LOGS, "note.txt"), false)));
			for (Component c : menu.getComponents()) {
				if (c instanceof JMenuItem m && "Delete".equals(m.getText())) {
					assertEquals(javax.swing.KeyStroke.getKeyStroke(mac ? "BACK_SPACE" : "DELETE"), m.getAccelerator());
				}
			}
			return null;
		});
	}

	private Object bound(String key) {
		return list.getInputMap().get(javax.swing.KeyStroke.getKeyStroke(key));
	}

	private String tip() throws Exception {
		return EventThread.get(() -> {
			list.setSize(400, 200);
			var row = list.getCellBounds(0, 0);
			return list.getToolTipText(new MouseEvent(list, MouseEvent.MOUSE_MOVED, 0, 0, row.x + 4, row.y + 4, 0, false));
		});
	}

	private static JList<?> named(Container in, String name) {
		for (Component c : in.getComponents()) {
			if (c instanceof JList<?> l && name.equals(l.getAccessibleContext().getAccessibleName())) return l;
			if (c instanceof Container inner && named(inner, name) != null) return named(inner, name);
		}
		return null;
	}

	private static JButton tipped(Container in, String tip) {
		for (Component c : in.getComponents()) {
			if (c instanceof JButton b && tip.equals(b.getToolTipText())) return b;
			if (c instanceof Container inner && tipped(inner, tip) != null) return tipped(inner, tip);
		}
		return null;
	}

	private static JLabel label(Container in, String text) {
		for (Component c : in.getComponents()) {
			if (c instanceof JLabel l && text.equals(l.getText())) return l;
			if (c instanceof Container inner && label(inner, text) != null) return label(inner, text);
		}
		return null;
	}
}
