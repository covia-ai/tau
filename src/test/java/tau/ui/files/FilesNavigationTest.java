package tau.ui.files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import tau.files.DirectoryCache.Location;
import tau.files.FileChanges.Outcome;
import tau.files.FileSource;
import tau.ui.EventThread;
import tau.ui.ReadsLook;
import tau.ui.nav.NavPoint;
import tau.ui.nav.TestWindow;

/** Each folder is a place in the window: Back returns to the last one, and an address opens one from anywhere. */
@ReadsLook
class FilesNavigationTest {

	private static final FileSource.Root DRIVE = new FileSource.Root("dlfs:personal", "personal", "Personal drive"),
		WORK = new FileSource.Root("file:work", "work", "Folder");
	private static final NavPoint FILES = NavPoint.of(NavPoint.FILES), TOP = FILES.to(DRIVE.id()), NOTES = TOP.to("notes"),
		JUNE = NOTES.to("june");

	/** Two places of empty folders, listed when {@link #roots} says. */
	private static final class Source implements FileSource {
		volatile CompletableFuture<List<Root>> roots = CompletableFuture.completedFuture(List.of(DRIVE, WORK));

		@Override public List<Root> roots() throws Exception { return roots.get(30, TimeUnit.SECONDS); }
		@Override public Listing list(Root root, String path) { return new Listing(List.of(), ""); }
		@Override public InputStream open(Root root, String path) { throw new UnsupportedOperationException(); }
		@Override public void createFolder(Root root, String path) { throw new UnsupportedOperationException(); }
		@Override public void move(Root root, String from, String to) { throw new UnsupportedOperationException(); }
		@Override public void copyFile(Root from, String path, Root to, String target) { throw new UnsupportedOperationException(); }
		@Override public void delete(Root root, String path) { throw new UnsupportedOperationException(); }
		@Override public void add(Root root, String path, InputStream content) { throw new UnsupportedOperationException(); }
	}

	/** Nowhere to add a place: these tests only browse. */
	private static final Places NONE = new Places() {
		@Override public Map<String, Boolean> savedFolders() { return Map.of(); }
		@Override public void addFolder(String name, Path folder, boolean readOnly) { }
		@Override public void setReadOnly(String name, boolean readOnly) { }
		@Override public void removeFolder(String name) { }
		@Override public void createDrive(String name) { }
		@Override public void renameDrive(String from, String to) { }
		@Override public void deleteDrive(String name) { }
		@Override public boolean driveKeepsName(String name) { return name.equals("vault"); }
		@Override public String folderNameProblem(String name) { return null; }
		@Override public String driveNameProblem(String name) { return null; }
		@Override public String suggestFolderName(Path folder) { return "folder"; }
	};

	private final Source source = new Source();
	private final FileBrowser files;
	private final TestWindow window;

	FilesNavigationTest() throws Exception {
		files = edt(() -> new FileBrowser(NONE));
		window = edt(() -> new TestWindow(NavPoint.FILES, files));
		edt(() -> {
			files.bind(source);
			window.nav.go(FILES);
			return null;
		});
		read();
	}

	@Test
	void aDriveCanBeRenamedUnlessTauFindsItByItsName() throws Exception {
		PlaceActions actions = new PlaceActions(files, NONE);
		assertEquals(2, edt(() -> items(actions, "dlfs:personal")), "renamed or deleted");
		assertEquals(1, edt(() -> items(actions, "dlfs:vault")), "only deleted");
		assertEquals(0, edt(() -> items(actions, "file:files")), "a folder Tau did not add has nothing to change");
	}

	private static long items(PlaceActions actions, String root) {
		var menu = new javax.swing.JPopupMenu();
		actions.extend(menu, new FileSource.Root(root, root.substring(5), ""));
		return java.util.Arrays.stream(menu.getComponents()).filter(javax.swing.JMenuItem.class::isInstance).count();
	}

	@Test
	void theFirstPlaceListedIsWhereFilesOpensAndNoStep() throws Exception {
		assertEquals(TOP, at());
		assertEquals(List.of("files", "personal"), edt(window::names));
		assertEquals(TestWindow.HOME, back());
	}

	@Test
	void backReturnsToTheLastFolderAndThenTheLastScreen() throws Exception {
		edt(() -> {
			files.open(folder("notes/june"));
			files.open(folder("notes"));
			return null;
		});
		assertEquals(NOTES, at());
		assertEquals(JUNE, back());
		assertEquals(TOP, back());
		assertEquals(TestWindow.HOME, back());
	}

	@Test
	void anAddressOpensAFolderEvenWhileThePlacesAreBeingRead() throws Exception {
		CompletableFuture<List<FileSource.Root>> roots = new CompletableFuture<>();
		source.roots = roots;
		edt(() -> {
			files.refresh();
			window.nav.go(TestWindow.HOME);
			window.nav.go(JUNE);
			return null;
		});
		assertEquals(JUNE, at());
		CompletableFuture<Void> shown = settled();
		roots.complete(List.of(DRIVE, WORK));
		shown.get(30, TimeUnit.SECONDS);
		assertEquals(JUNE, at());
		assertEquals("notes/june", edt(() -> files.current().path()));
	}

	@Test
	void aPlaceWhoseAccessChangedIsStillOpenAndOneRemovedIsNot() throws Exception {
		edt(() -> {
			window.nav.go(JUNE);
			return null;
		});
		source.roots = CompletableFuture.completedFuture(List.of(new FileSource.Root(DRIVE.id(), DRIVE.name(), DRIVE.kind(), true, null), WORK));
		read();
		assertEquals(JUNE, at());
		source.roots = CompletableFuture.completedFuture(List.of(WORK));
		read();
		assertEquals(FILES.to(WORK.id()), at());
		assertEquals(TestWindow.HOME, back(), "past the folders that went with it");
	}

	@Test
	void aDeletedFolderLeavesItsParentOpenAndIsNotReturnedTo() throws Exception {
		edt(() -> {
			files.open(folder("notes"));
			files.open(folder("notes/june"));
			files.apply(new Outcome(List.of(), List.of(), Set.of(folder("")), Set.of(folder("notes"))), null);
			return null;
		});
		assertEquals(TOP, at());
		assertEquals(TestWindow.HOME, back());
		assertFalse(edt(() -> window.nav.canGoBack()));
	}

	private static Location folder(String path) {
		return new Location(DRIVE, path);
	}

	private NavPoint at() throws Exception {
		return edt(() -> window.nav.current());
	}

	private NavPoint back() throws Exception {
		return edt(() -> {
			window.nav.back();
			return window.nav.current();
		});
	}

	/** Reads the places, and returns once the screen shows them. */
	private void read() throws Exception {
		CompletableFuture<Void> shown = settled();
		edt(() -> {
			files.refresh();
			return null;
		});
		shown.get(30, TimeUnit.SECONDS);
	}

	/** Done the next time the window is told that what Files shows has changed. */
	private CompletableFuture<Void> settled() throws Exception {
		CompletableFuture<Void> told = new CompletableFuture<>();
		edt(() -> {
			window.nav.addListener(() -> told.complete(null));
			return null;
		});
		return told;
	}

	private static <T> T edt(Supplier<T> work) {
		return EventThread.get(work);
	}
}
