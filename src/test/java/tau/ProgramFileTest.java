package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProgramFileTest {

	@TempDir
	Path folder;

	@Test
	void aClassPathOfOneJarSaysWhereTauIs() throws Exception {
		Path jar = Files.createFile(folder.resolve("tau.jar"));
		Path classes = ProgramFile.of(Main.class);
		assertTrue(Files.isDirectory(classes) || Files.isRegularFile(classes));
		assertEquals(jar.toAbsolutePath().normalize(), ProgramFile.of(Main.class, jar.toString()));
		assertEquals(classes, ProgramFile.of(Main.class, jar + File.pathSeparator + classes), "several entries");
		assertEquals(classes, ProgramFile.of(Main.class, folder.resolve("gone.jar").toString()));
	}
}
