package tau;

import java.net.IDN;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collection;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import covia.exception.InvalidInputException;

/**
 * The rules Tau's web reading applies to an address (docs/SKILLS.md, "Reading
 * the web"), with no state of their own: what an address is allowed to be,
 * which site it is on, whether it looks long or encoded, and whether a fetch
 * in a chat that has used private data needs the owner's word first.
 */
public final class WebRules {

	/** A query or a path longer than this asks in a private chat, whatever the site. */
	public static final int LONG = 100;
	/** This many percent-escapes or more in the path and query look encoded. */
	public static final int ESCAPES = 6;

	/** A base64-like run: long, with upper case, lower case and digits mixed. */
	private static final Pattern BASE64_RUN = Pattern.compile("[A-Za-z0-9+/_=-]{24,}");
	/** A hex-like run. */
	private static final Pattern HEX_RUN = Pattern.compile("[0-9a-fA-F]{24,}");
	private static final Pattern ESCAPE = Pattern.compile("%[0-9a-fA-F]{2}");

	private WebRules() {
	}

	/**
	 * {@code url} as it will be sent: http or https only, a host, no user
	 * name or password, no fragment, the host in plain ASCII. Throws when it
	 * is none of those.
	 */
	public static URI address(String url) {
		if (url == null || url.isBlank()) throw new InvalidInputException("Give the address of the page to open.");
		URI uri;
		try {
			uri = new URI(escapeUnsafe(url.strip()));
		} catch (URISyntaxException e) {
			throw new InvalidInputException("That is not a web address Tau can open: " + e.getReason() + ".");
		}
		String scheme = (uri.getScheme() == null) ? null : uri.getScheme().toLowerCase(Locale.ROOT);
		if (!"http".equals(scheme) && !"https".equals(scheme)) {
			throw new InvalidInputException("Tau opens only http and https addresses.");
		}
		String authority = uri.getRawAuthority();
		if (uri.getRawUserInfo() != null || (authority != null && authority.contains("@"))) {
			throw new InvalidInputException("Tau does not open an address with a user name or password in it.");
		}
		String host = uri.getHost();
		int port = uri.getPort();
		if (host == null && authority != null) {
			// A name Java's URI won't parse as a server (one with non-ASCII letters, say): read it here.
			String a = java.net.URLDecoder.decode(authority, java.nio.charset.StandardCharsets.UTF_8);
			int colon = a.lastIndexOf(':');
			if (colon > 0 && !a.endsWith("]") && a.substring(colon + 1).matches("[0-9]{1,5}")) {
				port = Integer.parseInt(a.substring(colon + 1));
				a = a.substring(0, colon);
			}
			host = a;
		}
		if (host == null || host.isBlank()) throw new InvalidInputException("That address names no site.");
		String ascii;
		try {
			ascii = host.startsWith("[") ? host : IDN.toASCII(host, IDN.ALLOW_UNASSIGNED);
		} catch (IllegalArgumentException e) {
			throw new InvalidInputException("That address names a site Tau cannot read.");
		}
		ascii = ascii.toLowerCase(Locale.ROOT);
		try {
			URI out = new URI(scheme, null, ascii, port, null, null, null);
			StringBuilder sb = new StringBuilder(out.toASCIIString());
			String path = uri.getRawPath();
			sb.append((path == null || path.isEmpty()) ? "/" : path);
			if (uri.getRawQuery() != null) sb.append('?').append(uri.getRawQuery());
			return new URI(asciiOnly(sb.toString()));
		} catch (URISyntaxException e) {
			throw new InvalidInputException("That is not a web address Tau can open: " + e.getReason() + ".");
		}
	}

	/** Characters an address may not hold as they are (spaces, braces, non-ASCII letters) percent-encoded, as a browser would. */
	static String escapeUnsafe(String s) {
		StringBuilder sb = new StringBuilder(s.length());
		for (byte b : s.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
			int c = b & 0xff;
			boolean unsafe = c <= 0x20 || c >= 0x7f || "\"<>\\^`{|}".indexOf(c) >= 0;
			if (unsafe) sb.append('%').append(String.format(Locale.ROOT, "%02X", c));
			else sb.append((char) c);
		}
		return sb.toString();
	}

	/** Non-ASCII characters percent-encoded as UTF-8, so what is shown is what is sent. */
	static String asciiOnly(String s) {
		StringBuilder sb = new StringBuilder(s.length());
		for (byte b : s.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
			int c = b & 0xff;
			if (c > 0x20 && c < 0x7f) sb.append((char) c);
			else sb.append('%').append(String.format(Locale.ROOT, "%02X", c));
		}
		return sb.toString();
	}

	/** The site an address is on: its host, with its port when it names one. */
	public static String site(URI uri) {
		String host = uri.getHost().toLowerCase(Locale.ROOT);
		return (uri.getPort() >= 0) ? host + ":" + uri.getPort() : host;
	}

	/**
	 * Why an address looks like it could carry data out, or null when it
	 * does not: a path or query over {@link #LONG} characters, a base64-like
	 * or hex-like run, or many percent-escapes.
	 */
	public static String suspicious(URI uri) {
		String path = (uri.getRawPath() == null) ? "" : uri.getRawPath();
		String query = (uri.getRawQuery() == null) ? "" : uri.getRawQuery();
		if (path.length() > LONG) return "its path is long";
		if (query.length() > LONG) return "its query is long";
		String rest = path + "?" + query;
		Matcher m = ESCAPE.matcher(rest);
		int escapes = 0;
		while (m.find()) escapes++;
		if (escapes >= ESCAPES) return "it has many encoded characters";
		if (HEX_RUN.matcher(rest).find()) return "it has a long run of hex characters";
		Matcher b = BASE64_RUN.matcher(rest);
		while (b.find()) {
			String run = b.group();
			if (run.chars().anyMatch(Character::isUpperCase) && run.chars().anyMatch(Character::isLowerCase)
				&& run.chars().anyMatch(Character::isDigit)) {
				return "it has a long run that looks encoded";
			}
		}
		return null;
	}

	/**
	 * Whether {@code site} is on the owner's trusted list: the same site, or
	 * a subdomain of one listed without a port.
	 */
	public static boolean trusted(String site, Collection<String> trustedSites) {
		if (site == null || trustedSites == null) return false;
		for (String t : trustedSites) {
			String entry = trustedEntry(t);
			if (entry == null) continue;
			if (site.equals(entry)) return true;
			if (!entry.contains(":") && !site.contains(":") && site.endsWith("." + entry)) return true;
		}
		return false;
	}

	/** A trusted-site entry as config.json may write it ("example.com", "https://example.com/"), as a site; null if blank. */
	static String trustedEntry(String t) {
		if (t == null || t.isBlank()) return null;
		String e = t.strip().toLowerCase(Locale.ROOT);
		e = e.replaceFirst("^[a-z][a-z0-9+.-]*://", "");
		int slash = e.indexOf('/');
		if (slash >= 0) e = e.substring(0, slash);
		if (e.startsWith("*.")) e = e.substring(2);
		return e.isEmpty() ? null : e;
	}

	/**
	 * Why a fetch in a chat must ask the owner first, or null when it may go
	 * ahead: never in a clean chat; in a private chat, an address that looks
	 * long or encoded always asks, and any other asks unless its site is
	 * trusted or already used in this chat.
	 */
	public static String mustAsk(boolean privateChat, URI uri, boolean trustedSite, boolean usedInChat) {
		if (!privateChat) return null;
		String odd = suspicious(uri);
		if (odd != null) return odd;
		if (trustedSite || usedInChat) return null;
		return "it is a site this chat has not used";
	}

	/**
	 * Text as the card shows it: what will be sent, with every character
	 * that does not print, and every one that reorders text, written out
	 * as a code, so nothing in it can hide.
	 */
	public static String visible(String s) {
		if (s == null) return "";
		StringBuilder sb = new StringBuilder(s.length());
		s.codePoints().forEach(cp -> {
			boolean hidden = Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT
				|| Character.getType(cp) == Character.UNASSIGNED || Character.isWhitespace(cp) && cp != ' '
				|| (cp >= 0x202A && cp <= 0x202E) || (cp >= 0x2066 && cp <= 0x2069);
			if (hidden) sb.append(String.format(Locale.ROOT, "\\u{%X}", cp));
			else sb.appendCodePoint(cp);
		});
		return sb.toString();
	}
}
