package tau;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * Which build this is: Tau's version and the Covia line it was built on, as
 * Maven wrote them into {@code tau/build.properties}. Shown in the About box so
 * a bug report can name the build; also right when run from source, unlike the
 * jar manifest.
 */
public final class BuildInfo {

	private static final Properties PROPERTIES = load();

	private BuildInfo() {}

	/** Tau's version, for example {@code 1.0.0-SNAPSHOT}. */
	public static String version() {
		return value("version");
	}

	/** The Covia version Tau was built against. */
	public static String coviaVersion() {
		return value("covia");
	}

	/**
	 * When this build was made, which tells two builds of one version apart;
	 * a copy of the same jar keeps it.
	 */
	public static String built() {
		return value("built");
	}

	/**
	 * The commits this build was made from, by whole id, such
	 * as {@code Tau <id>, Covia <id>, Convex <id>}, or null when it was not
	 * told: only the Installers workflow tells it.
	 */
	public static String commits() {
		return commits(value("commit"), value("covia.commit"), value("convex.commit"));
	}

	static String commits(String tau, String covia, String convex) {
		StringBuilder sb = new StringBuilder();
		String[][] each = { { "Tau", tau }, { "Covia", covia }, { "Convex", convex } };
		for (String[] e : each) {
			if ("unknown".equals(e[1])) continue; // a released Covia or Convex is named by its version
			if (!sb.isEmpty()) sb.append(", ");
			sb.append(e[0]).append(' ').append(e[1]);
		}
		return sb.isEmpty() ? null : sb.toString();
	}

	private static String value(String key) {
		String v = PROPERTIES.getProperty(key);
		// An unfiltered placeholder means the resource was not processed by Maven.
		return (v == null || v.isBlank() || v.startsWith("${")) ? "unknown" : v;
	}

	private static Properties load() {
		Properties p = new Properties();
		try (InputStream in = BuildInfo.class.getResourceAsStream("build.properties")) {
			if (in != null) p.load(in);
		} catch (IOException e) {
			// Leave it empty: every value reads as "unknown".
		}
		return p;
	}
}
