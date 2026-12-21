package tau.ui.character;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The data folder's character pack: found when nothing names another, a named
 * one winning even when broken and a name that is no path naming nothing, and
 * Add character pack copying a folder or a zip in only when it is a readable
 * pack, never anything outside it, and keeping the old pack when anything
 * fails, and that this repository's own pack is one Tau can play. Stand-in
 * shapes everywhere else.
 */
class CharacterPacksTest {

	@TempDir
	Path dir;

	@Test
	void theDataFolderPackIsUsedWhenNothingNamesOne() throws IOException {
		Path home = dir.resolve("home");
		assertSame(CharacterArt.NONE, CharacterArt.find(null, null, null), "no data folder");
		assertSame(CharacterArt.NONE, CharacterArt.find(null, "", home), "no pack in the data folder");
		pack(CharacterArt.folderIn(home));
		assertTrue(CharacterArt.find(null, null, home).present(), "the data folder's pack");
		assertTrue(CharacterArt.find(" ", "", home).present(), "a blank name names nothing");

		Path named = dir.resolve("named");
		pack(named);
		assertTrue(CharacterArt.find(named.toString(), null, home).present(), "the property's pack");
		assertSame(CharacterArt.NONE, CharacterArt.find(dir.resolve("absent").toString(), null, home),
			"a named pack wins over the data folder's even when it is missing");
		assertSame(CharacterArt.NONE, CharacterArt.find(null, dir.resolve("absent").toString(), home),
			"so does one the environment names");

		Files.writeString(CharacterArt.folderIn(home).resolve(CharacterArt.INDEX), "{ not json");
		try (var logs = tau.ExpectedLogs.warn(CharacterArt.class, "Could not read the character pack")) {
			assertSame(CharacterArt.NONE, CharacterArt.find(null, null, home), "a broken pack: the glyph");
		}
	}

	@Test
	void thePackBesideTheJarIsUsedLast() throws IOException {
		Path home = dir.resolve("home");
		Path bundled = dir.resolve("app").resolve(CharacterArt.FOLDER);
		assertSame(CharacterArt.NONE, CharacterArt.find(null, null, home, bundled), "no pack beside the jar: the glyph");
		pack(bundled);
		assertTrue(CharacterArt.find(null, null, home, bundled).present(), "the pack beside the jar");
		assertTrue(CharacterArt.find(null, null, null, bundled).present(), "with no data folder too");

		Path named = dir.resolve("named");
		assertSame(CharacterArt.NONE, CharacterArt.find(named.toString(), null, home, bundled),
			"a named pack wins over the bundled one even when it is missing");
		assertSame(CharacterArt.NONE, CharacterArt.find(null, named.toString(), home, bundled),
			"so does one the environment names");
		pack(CharacterArt.folderIn(home));
		assertEquals(CharacterArt.folderIn(home), CharacterArt.find(null, null, home, bundled).dir(),
			"a pack added to the data folder wins over the bundled one");
		assertEquals(bundled, CharacterArt.find(null, null, null, bundled).dir());

		// The jar's own folder holds the bundled pack; a classes directory, as in a build or a test, has none.
		Path jar = dir.resolve("app").resolve("tau.jar");
		Files.writeString(jar, "");
		assertEquals(bundled, CharacterArt.besideJar(jar));
		assertNull(CharacterArt.besideJar(Files.createDirectories(dir.resolve("classes"))), "not a jar");
		assertNull(CharacterArt.besideJar(null), "no code source");
	}

	/** The pack every build lays beside the jar: every pose there, and every image decodes within the size limit. */
	@Test
	void theRepositorysOwnPackHasEveryPoseAndDecodes() throws IOException {
		Path own = Path.of(CharacterArt.FOLDER);
		CharacterArt art = CharacterArt.load(own);
		assertTrue(art.present(), "character/ holds a pack Tau can read");
		for (String pose : Presence.POSES) assertTrue(art.has(pose), "the pack has the " + pose + " pose");
		assertEquals(Presence.POSES, art.decodeEvery(), "every pose decodes");
	}

	@Test
	void everyPoseIsDecodedOrTheFirstThatIsNotIsNamed() throws IOException {
		Path p = dir.resolve("pack");
		pack(p);
		assertEquals(List.of("rest", "thinking"), CharacterArt.load(p).decodeEvery());
		assertEquals(List.of(), CharacterArt.NONE.decodeEvery(), "no pack, nothing to decode");
		Files.writeString(p.resolve("thinking.png"), "not an image");
		IOException e = assertThrows(IOException.class, () -> CharacterArt.load(p).decodeEvery());
		assertTrue(e.getMessage().contains("thinking"), e.getMessage());
	}

	@Test
	void addingAFolderOrAZipCopiesThePackIn() throws IOException {
		Path home = dir.resolve("home");
		Path folder = dir.resolve("pack");
		pack(folder);
		Files.writeString(folder.resolve(".DS_Store"), "x");
		Files.createDirectories(folder.resolve("extra"));
		CharacterArt art = CharacterPacks.install(folder, home);
		assertTrue(art.present() && art.has("thinking"));
		Path target = CharacterArt.folderIn(home);
		assertTrue(Files.isRegularFile(target.resolve(CharacterArt.INDEX)));
		assertFalse(Files.exists(target.resolve(".DS_Store")), "hidden files stay behind");
		assertFalse(Files.exists(target.resolve("extra")), "subdirectories stay behind");

		// A folder holding the pack one level down, as an unzipped download is.
		Path outer = dir.resolve("download");
		pack(outer.resolve("tau-character"));
		assertTrue(CharacterPacks.install(outer, home).present());

		// A zip whose pack sits in a directory, replacing the pack there.
		Path zip = dir.resolve("pack.zip");
		zip(folder, "tau-character/", zip, null);
		assertTrue(CharacterPacks.install(zip, home).present());
		assertTrue(CharacterArt.find(null, null, home).present());
		assertNothingAside(home);
	}

	@Test
	void whatIsNotAReadablePackLeavesTheOldOneInPlace() throws IOException {
		Path home = dir.resolve("home");
		Path good = dir.resolve("good");
		pack(good);
		CharacterPacks.install(good, home);
		Path index = CharacterArt.folderIn(home).resolve(CharacterArt.INDEX);
		String before = Files.readString(index);

		Path empty = Files.createDirectories(dir.resolve("empty"));
		assertThrows(CharacterPacks.NotAPack.class, () -> CharacterPacks.install(empty, home), "no index");
		assertThrows(CharacterPacks.NotAPack.class, () -> CharacterPacks.install(dir.resolve("absent"), home), "nothing there");
		Path text = Files.writeString(dir.resolve("notes.zip"), "not a zip");
		assertThrows(CharacterPacks.NotAPack.class, () -> CharacterPacks.install(text, home), "not a zip");

		Path noRest = dir.resolve("no-rest");
		pack(noRest);
		Files.writeString(noRest.resolve(CharacterArt.INDEX), "{\"poses\": {\"thinking\": {\"base\": \"thinking.png\"}}}");
		assertThrows(CharacterPacks.NotAPack.class, () -> CharacterPacks.install(noRest, home));

		Path badImage = dir.resolve("bad-image");
		pack(badImage);
		Files.writeString(badImage.resolve("thinking.png"), "not a png");
		assertThrows(CharacterPacks.NotAPack.class, () -> CharacterPacks.install(badImage, home), "every pose is decoded first");

		// A zip that tries to write outside the pack: the stray entry is never written.
		Path evil = dir.resolve("evil.zip");
		zip(good, "", evil, "../escaped.txt");
		CharacterPacks.install(evil, home);
		assertFalse(Files.exists(home.resolve("escaped.txt")));
		assertFalse(Files.exists(dir.resolve("escaped.txt")));

		// A name Windows can't hold is a bad pack there, never an unchecked failure; elsewhere it is a file like any.
		Path oddName = dir.resolve("odd-name.zip");
		zip(good, "", oddName, "rest?.png");
		boolean refused = false;
		try {
			CharacterPacks.install(oddName, home);
		} catch (CharacterPacks.NotAPack e) {
			refused = true;
		}
		if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) assertTrue(refused);
		CharacterPacks.install(good, home);

		assertEquals(before, Files.readString(index), "the pack there is untouched");
		assertNothingAside(home);
	}

	@Test
	void aPackNamingAFileOutsideItselfIsRefused() throws IOException {
		Path home = dir.resolve("home");
		Path good = dir.resolve("good");
		pack(good);
		CharacterPacks.install(good, home);
		Path index = CharacterArt.folderIn(home).resolve(CharacterArt.INDEX);
		String before = Files.readString(index);

		// A real image outside the pack, so only the refusal keeps it from being read.
		Path outside = dir.resolve("outside");
		pack(outside);
		Path image = outside.resolve("rest.png").toAbsolutePath();
		assertNotNull(CharacterArt.decodeImage(image), "the image outside is a readable one");
		for (String name : List.of(image.toString(), "../outside/rest.png", "..\\outside\\rest.png", "..")) {
			for (boolean asEye : List.of(false, true)) {
				Path evil = dir.resolve("evil");
				pack(evil);
				String n = json(name);
				Files.writeString(evil.resolve(CharacterArt.INDEX), asEye
					? "{\"poses\": {\"rest\": {\"base\": \"rest.png\", \"eyes\": [{\"box\": [0, 0, 1, 1], \"sprite\": " + n + "}]}}}"
					: "{\"poses\": {\"rest\": {\"base\": " + n + "}}}");
				try (var logs = tau.ExpectedLogs.warn(CharacterArt.class, "Could not read the character pack")) {
					assertSame(CharacterArt.NONE, CharacterArt.load(evil), name + " is refused when the pack loads");
				}
				assertThrows(CharacterPacks.NotAPack.class, () -> CharacterPacks.install(evil, home), name + " is refused when it is added");
			}
		}
		assertEquals(before, Files.readString(index), "the pack there is untouched");
		assertNothingAside(home);

		// Network and drive names are refused from the name alone, before anything is opened.
		for (String name : List.of("\\\\server\\share\\rest.png", "//server/share/rest.png", "C:rest.png", "C:\\rest.png",
			"/rest.png", "rest.png:hidden", "sub/rest.png", ".", "", " ")) {
			assertNull(CharacterArt.fileIn(dir, name), name);
		}
		assertEquals(dir.toAbsolutePath().normalize().resolve("rest.png"), CharacterArt.fileIn(dir, "rest.png"));
	}

	@Test
	void anImageLargerThanTheCapIsRefused() throws IOException {
		Path home = dir.resolve("home");
		Path fits = dir.resolve("fits");
		pack(fits);
		strip(fits.resolve("rest.png"), CharacterArt.MAX_SIDE);
		assertTrue(CharacterPacks.install(fits, home).present(), "an image at the cap is taken");
		String before = Files.readString(CharacterArt.folderIn(home).resolve(CharacterArt.INDEX));

		// One pixel more decodes as easily, so only the size read from its header refuses it.
		Path large = dir.resolve("large");
		pack(large);
		Files.writeString(large.resolve(CharacterArt.INDEX), "{\"poses\": {\"rest\": {\"base\": \"wide.png\"}}}");
		strip(large.resolve("wide.png"), CharacterArt.MAX_SIDE + 1);
		assertThrows(CharacterPacks.NotAPack.class, () -> CharacterPacks.install(large, home));
		try (var logs = tau.ExpectedLogs.warn(CharacterArt.class, "Could not read the rest pose")) {
			assertNull(CharacterArt.load(large).pose("rest"), "and a named pack shows the glyph for it");
		}
		assertEquals(before, Files.readString(CharacterArt.folderIn(home).resolve(CharacterArt.INDEX)));
	}

	@Test
	void aValueThatIsNoUsablePathNamesNoPack() throws IOException {
		Path home = dir.resolve("home");
		pack(CharacterArt.folderIn(home));
		Path named = dir.resolve("named");
		pack(named);
		// A NUL is no path on any system, as a quoted path is none on Windows.
		try (var p = tau.ExpectedLogs.warn(CharacterArt.class, CharacterArt.PROPERTY);
			var e = tau.ExpectedLogs.warn(CharacterArt.class, CharacterArt.ENV)) {
			assertSame(CharacterArt.NONE, CharacterArt.find("bad\0", null, null), "nothing named, and no data folder");
			assertTrue(CharacterArt.find(null, "bad\0", home).present(), "the data folder's pack, as when nothing is named");
			assertTrue(CharacterArt.find("bad\0", named.toString(), home).present(), "the environment's pack");
		}
	}

	@Test
	void aFailedReplaceKeepsTheOldPack() throws IOException {
		Path home = dir.resolve("home");
		Path first = dir.resolve("first");
		pack(first);
		CharacterPacks.install(first, home);
		Path index = CharacterArt.folderIn(home).resolve(CharacterArt.INDEX);
		String before = Files.readString(index);

		Path second = dir.resolve("second");
		pack(second);
		Files.writeString(second.resolve(CharacterArt.INDEX), "{\"version\": 2, \"poses\": {\"rest\": {\"base\": \"rest.png\"}}}");
		assertThrows(IOException.class, () -> CharacterPacks.install(second, home, (from, to) -> {
			throw new IOException("the disk is full");
		}));
		assertEquals(before, Files.readString(index), "the old pack is back in place");
		assertTrue(CharacterArt.find(null, null, home).present());
		assertNothingAside(home);
	}

	@Test
	void aLinkedFolderIsNotFollowed() throws IOException {
		Path home = dir.resolve("home");
		Path elsewhere = dir.resolve("elsewhere");
		pack(elsewhere);
		Path download = Files.createDirectories(dir.resolve("download"));
		Path link = download.resolve("tau-character");
		linkFolder(link, elsewhere);
		try {
			assertThrows(CharacterPacks.NotAPack.class, () -> CharacterPacks.install(download, home),
				"the pack behind the link is not taken");
			assertFalse(Files.exists(CharacterArt.folderIn(home)));
		} finally {
			Files.delete(link);
		}
	}

	/** The pack is alone in the data folder: no staging and no set-aside copy left. */
	private static void assertNothingAside(Path home) {
		assertFalse(Files.exists(home.resolve("." + CharacterArt.FOLDER + "-new")), "no staging left behind");
		assertFalse(Files.exists(home.resolve("." + CharacterArt.FOLDER + "-old")), "no old pack left aside");
	}

	/** {@code s} as a JSON string. */
	private static String json(String s) {
		return "\"" + s.replace("\\", "\\\\") + "\"";
	}

	/** A plain image {@code width} px wide and one high: small to write, quick to decode. */
	private static void strip(Path to, int width) throws IOException {
		BufferedImage b = new BufferedImage(width, 1, BufferedImage.TYPE_INT_ARGB);
		ImageIO.write(b, "png", to.toFile());
	}

	/** A link to the folder {@code target}: a symbolic link, or on Windows without the right to make one, a junction. */
	private static void linkFolder(Path link, Path target) throws IOException {
		try {
			Files.createSymbolicLink(link, target.toAbsolutePath());
			return;
		} catch (IOException | UnsupportedOperationException e) {
			if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) throw e;
		}
		Process p = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toAbsolutePath().toString())
			.redirectErrorStream(true).start();
		p.getInputStream().transferTo(OutputStream.nullOutputStream());
		try {
			assertEquals(0, p.waitFor(), "the junction is made");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException(e);
		}
	}

	/** A stand-in pack of plain shapes in {@code to}. */
	static void pack(Path to) throws IOException {
		Files.createDirectories(to);
		for (String pose : new String[] { "rest", "thinking" }) {
			BufferedImage b = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = b.createGraphics();
			g.setColor(new Color(0x6B, 0x46, 0xC1));
			g.fillRect(8, 4, 16, 24);
			g.dispose();
			ImageIO.write(b, "png", to.resolve(pose + ".png").toFile());
		}
		Files.writeString(to.resolve(CharacterArt.INDEX), "{\"version\": 1, \"size\": 32, \"poses\": {"
			+ "\"rest\": {\"base\": \"rest.png\"}, \"thinking\": {\"base\": \"thinking.png\"}}}");
	}

	private static void zip(Path folder, String prefix, Path zip, String stray) throws IOException {
		try (OutputStream os = Files.newOutputStream(zip); ZipOutputStream z = new ZipOutputStream(os)) {
			if (!prefix.isEmpty()) {
				z.putNextEntry(new ZipEntry(prefix));
				z.closeEntry();
			}
			try (var files = Files.list(folder)) {
				for (Path p : files.filter(Files::isRegularFile).toList()) {
					z.putNextEntry(new ZipEntry(prefix + p.getFileName()));
					Files.copy(p, z);
					z.closeEntry();
				}
			}
			if (stray != null) {
				z.putNextEntry(new ZipEntry(stray));
				z.write("outside".getBytes());
				z.closeEntry();
			}
		}
	}
}
