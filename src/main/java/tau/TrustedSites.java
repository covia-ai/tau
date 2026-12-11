package tau;

import java.io.IOException;
import java.net.IDN;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.venue.Config;

/**
 * The owner's trusted sites for web reading (docs/CONFIGURATION.md, "Reading
 * the web"): the one list {@code venue.adapters.tauweb.trustedSites} in
 * config.json names, with the changes made on <i>Settings → Connections → Web
 * reading</i> kept beside it in {@value #FILE}, so the hand-edited file and its
 * comments stay as they are. A site added on screen is listed under
 * {@code added}; a config.json site removed on screen under {@code removed}.
 * The list in force is config.json's, less what was removed, plus what was
 * added. Read at launch ({@link #apply}) and handed to the running gateway at
 * once on every change.
 *
 * <p>Only the owner's screen changes it, through {@link WebGateway#changeAsOwner}:
 * no agent operation writes this file or the list the gateway holds.</p>
 */
public final class TrustedSites {

	private static final Logger log = LoggerFactory.getLogger(TrustedSites.class);

	/** The file beside config.json that holds the changes made on screen. */
	public static final String FILE = "trusted-sites.json";
	private static final String KEY = "trustedSites";
	private static final Object LOCK = new Object();

	/** The refusals of a site typed on screen, one per kind of mistake. */
	public static final String EMPTY = "Type a site name, such as docs.python.org.";
	public static final String NOT_A_NAME = "Type the site name only, such as docs.python.org, without https:// or a path.";
	public static final String CREDENTIALS = "Type the site name only, without a user name or password.";
	public static final String WILDCARD = "Leave out the *: a site already covers its subdomains.";
	public static final String PORT = "Leave out the port: type the site name only.";
	public static final String IP = "Use the site's name, not an IP address.";
	public static final String SHORT = "Type the full site name, such as docs.python.org.";
	public static final String INVALID = "That isn't a site name Tau can use.";

	private final Path home;
	private final List<String> configured;

	/** The changes kept in {@code home}, over the list in {@code venueConfig} (config.json's). */
	public TrustedSites(Path home, AMap<AString, ACell> venueConfig) {
		this.home = home;
		this.configured = listOf(venueConfig);
	}

	// ------------------------------------------------------------------
	// A site typed on screen
	// ------------------------------------------------------------------

	/**
	 * Why {@code typed} can't be added as a trusted site, or null when it can:
	 * a site name alone, with no scheme, path, user name, password, wildcard
	 * or port, and not an IP address.
	 */
	public static String problem(String typed) {
		if (typed == null || typed.isBlank()) return EMPTY;
		String s = typed.strip();
		if (s.contains("@")) return CREDENTIALS;
		if (s.contains("://") || s.contains("/") || s.contains("\\") || s.contains("?") || s.contains("#")) return NOT_A_NAME;
		if (s.contains("*")) return WILDCARD;
		if (s.startsWith("[") || s.chars().filter(c -> c == ':').count() > 1) return IP;
		if (s.contains(":")) return PORT;
		if (s.chars().anyMatch(Character::isWhitespace)) return NOT_A_NAME;
		String ascii;
		try {
			ascii = IDN.toASCII(s, IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT);
		} catch (IllegalArgumentException e) {
			return INVALID;
		}
		if (ascii.endsWith(".")) ascii = ascii.substring(0, ascii.length() - 1);
		if (ascii.isEmpty() || ascii.length() > 253) return INVALID;
		String[] labels = ascii.split("\\.", -1);
		boolean numeric = true;
		for (String label : labels) {
			if (label.isEmpty() || label.length() > 63) return INVALID;
			if (!label.matches("[a-z0-9]([a-z0-9-]*[a-z0-9])?")) return INVALID;
			if (!label.matches("[0-9]+|0x[0-9a-f]*")) numeric = false;
		}
		// 127.0.0.1, 2130706433, 0x7f.1: a number in any form the resolver reads as an address.
		if (numeric || labels[labels.length - 1].matches("[0-9]+|0x[0-9a-f]*")) return IP;
		if (labels.length < 2) return SHORT;
		return null;
	}

	/** {@code typed} as the list keeps it: lower case, in ASCII, with no trailing dot. Call after {@link #problem}. */
	public static String normalise(String typed) {
		String ascii = IDN.toASCII(typed.strip(), IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT);
		return ascii.endsWith(".") ? ascii.substring(0, ascii.length() - 1) : ascii;
	}

	// ------------------------------------------------------------------
	// The list
	// ------------------------------------------------------------------

	/** The list in force: config.json's, less what was removed on screen, plus what was added. */
	public List<String> list() throws IOException {
		synchronized (LOCK) {
			return effective(configured, read(home));
		}
	}

	/** Adds {@code site} (already checked and normalised); the list in force afterwards. */
	public List<String> add(String site) throws IOException {
		synchronized (LOCK) {
			Changes c = read(home);
			Set<String> added = new LinkedHashSet<>(c.added());
			Set<String> removed = new LinkedHashSet<>(c.removed());
			removed.remove(site);
			if (!configured.contains(site)) added.add(site);
			Changes next = new Changes(List.copyOf(added), List.copyOf(removed));
			write(next);
			return effective(configured, next);
		}
	}

	/** Removes {@code site}; the list in force afterwards. */
	public List<String> remove(String site) throws IOException {
		synchronized (LOCK) {
			Changes c = read(home);
			Set<String> added = new LinkedHashSet<>(c.added());
			Set<String> removed = new LinkedHashSet<>(c.removed());
			added.remove(site);
			if (configured.contains(site)) removed.add(site);
			Changes next = new Changes(List.copyOf(added), List.copyOf(removed));
			write(next);
			return effective(configured, next);
		}
	}

	/**
	 * {@code venueConfig} with the list in force as
	 * {@code adapters.tauweb.trustedSites}, for the venue's launch. A file Tau
	 * can't read trusts nothing rather than guessing, so every site asks.
	 */
	public static AMap<AString, ACell> apply(AMap<AString, ACell> venueConfig, Path home) {
		if (home == null || Files.notExists(home.resolve(FILE))) return venueConfig;
		List<String> sites;
		try {
			sites = effective(listOf(venueConfig), read(home));
		} catch (IOException | RuntimeException e) {
			log.warn("Couldn't read {}, so no site is trusted this run: {}", home.resolve(FILE), e.getMessage());
			sites = List.of();
		}
		AMap<AString, ACell> adapters = RT.ensureMap(venueConfig.get(Config.ADAPTERS));
		if (adapters == null) adapters = Maps.empty();
		AMap<AString, ACell> web = RT.ensureMap(adapters.get(Strings.create(WebGateway.NAME)));
		if (web == null) web = Maps.empty();
		AVector<ACell> v = Vectors.empty();
		for (String s : sites) v = v.conj(Strings.create(s));
		return venueConfig.assoc(Config.ADAPTERS, adapters.assoc(Strings.create(WebGateway.NAME),
			web.assoc(Strings.create(KEY), v)));
	}

	// ------------------------------------------------------------------
	// The file
	// ------------------------------------------------------------------

	private record Changes(List<String> added, List<String> removed) {
		static final Changes NONE = new Changes(List.of(), List.of());
	}

	private static List<String> effective(List<String> configured, Changes c) {
		Set<String> out = new LinkedHashSet<>();
		for (String s : configured) if (!c.removed().contains(s)) out.add(s);
		out.addAll(c.added());
		return List.copyOf(out);
	}

	/** config.json's list, each entry as written (an old entry may carry a scheme or port: kept as it is). */
	static List<String> listOf(AMap<AString, ACell> venueConfig) {
		List<String> out = new ArrayList<>();
		AVector<ACell> list = RT.ensureVector(RT.getIn(venueConfig, Config.ADAPTERS, WebGateway.NAME, KEY));
		if (list != null) for (ACell c : list) if (c instanceof AString s && !s.toString().isBlank()) out.add(s.toString().strip());
		return out;
	}

	private static Changes read(Path home) throws IOException {
		Path file = home.resolve(FILE);
		if (Files.notExists(file)) return Changes.NONE;
		AMap<AString, ACell> m = RT.ensureMap(JSON.parseJSON5(Files.readString(file)));
		if (m == null) throw new IOException(FILE + " must contain an object.");
		return new Changes(strings(m.get(Strings.create("added"))), strings(m.get(Strings.create("removed"))));
	}

	private static List<String> strings(ACell c) {
		List<String> out = new ArrayList<>();
		AVector<ACell> v = RT.ensureVector(c);
		if (v != null) for (ACell x : v) if (x instanceof AString s && !s.toString().isBlank()) out.add(s.toString().strip());
		return out;
	}

	private void write(Changes c) throws IOException {
		AVector<ACell> added = Vectors.empty(), removed = Vectors.empty();
		for (String s : c.added()) added = added.conj(Strings.create(s));
		for (String s : c.removed()) removed = removed.conj(Strings.create(s));
		Files.createDirectories(home);
		Path temporary = Files.createTempFile(home, "trusted-sites-", ".tmp");
		try {
			Files.writeString(temporary, JSON.toStringPretty(Maps.of("added", added, "removed", removed)) + "\n");
			Files.move(temporary, home.resolve(FILE), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		} finally {
			Files.deleteIfExists(temporary);
		}
	}
}
