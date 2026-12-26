package tau;

import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Where this process's classes come from. Ask here, never a class's code
 * source: one from Java's start-up cache, which an installed Tau has, names
 * the jar where the installer was built.
 */
public final class ProgramFile {

	private ProgramFile() {
	}

	/** The jar, or the directory of classes, that {@code c} runs from. */
	public static Path of(Class<?> c) throws URISyntaxException {
		return of(c, System.getProperty("java.class.path", ""));
	}

	static Path of(Class<?> c, String classPath) throws URISyntaxException {
		// An installed Tau's class path is its one jar.
		if (c.getClassLoader() == ClassLoader.getSystemClassLoader() && classPath.endsWith(".jar")
				&& !classPath.contains(java.io.File.pathSeparator)) {
			Path jar = Path.of(classPath).toAbsolutePath().normalize();
			if (Files.isRegularFile(jar)) return jar;
		}
		return Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI());
	}
}
