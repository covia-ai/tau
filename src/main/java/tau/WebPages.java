package tau;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import covia.exception.InvalidInputException;

/**
 * How Tau reads a public web page for an agent: a plain GET with no keys,
 * cookies or sign-in of any kind, each redirect followed by hand and checked
 * again before it is sent, the response capped in size and time, and the page
 * reduced to readable text. What may be sent is decided by the caller, through
 * the check it passes, before every request including each redirect.
 */
final class WebPages {

	/** The most a page may be, by default and at most. */
	static final int DEFAULT_BYTES = 1_000_000, MAX_BYTES = 4_000_000;
	/** The most text handed back. */
	static final int MAX_TEXT = 60_000;
	/** How many redirects a fetch follows. */
	static final int MAX_REDIRECTS = 5;
	/** How long one fetch may take, every redirect included. */
	static volatile long deadlineMillis = 20_000;

	/** What the client sends, and all it sends: no cookie, key or sign-in header ever. */
	static final String USER_AGENT = "Tau web reader (+https://covia.ai)";
	static final String ACCEPT = "text/html,application/xhtml+xml,text/plain,application/json,application/xml;q=0.9,"
		+ "application/rss+xml;q=0.9,application/atom+xml;q=0.9,*/*;q=0.5";

	/** No cookie store, no authenticator, no redirects of its own. */
	private static final HttpClient HTTP = HttpClient.newBuilder()
		.followRedirects(HttpClient.Redirect.NEVER)
		.connectTimeout(Duration.ofSeconds(10))
		.build();

	private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "tau-web-deadline");
		t.setDaemon(true);
		return t;
	});

	/** Decides, before each request, whether it may be sent; throws to stop it. */
	interface Check {
		void before(URI uri, boolean redirect);
	}

	/** A page as read: where it ended up, its status and type, and its body. */
	record Page(URI url, int status, String type, byte[] body, boolean cut) {
	}

	private WebPages() {
	}

	/** GETs {@code start}, following redirects by hand, each passed to {@code check} first. */
	static Page get(URI start, int maxBytes, Check check) {
		long deadline = System.currentTimeMillis() + deadlineMillis;
		URI url = start;
		for (int hop = 0;; hop++) {
			check.before(url, hop > 0);
			long left = deadline - System.currentTimeMillis();
			if (left <= 0) throw new InvalidInputException("The site took too long to answer.");
			HttpRequest request = HttpRequest.newBuilder(url).GET()
				.timeout(Duration.ofMillis(left))
				.header("User-Agent", USER_AGENT)
				.header("Accept", ACCEPT)
				.build();
			HttpResponse<InputStream> response;
			try {
				response = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
			} catch (java.net.http.HttpTimeoutException e) {
				throw new InvalidInputException("The site took too long to answer.");
			} catch (IOException e) {
				throw new InvalidInputException("The site could not be reached: " + e.getClass().getSimpleName() + ".");
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new InvalidInputException("The fetch was stopped.");
			}
			int status = response.statusCode();
			if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
				close(response.body());
				String location = response.headers().firstValue("Location").orElse(null);
				if (location == null) throw new InvalidInputException("The site redirected without saying where.");
				if (hop >= MAX_REDIRECTS) throw new InvalidInputException("The site redirected too many times.");
				URI next;
				try {
					next = url.resolve(location.strip());
				} catch (IllegalArgumentException e) {
					throw new InvalidInputException("The site redirected to an address Tau cannot read.");
				}
				url = WebRules.address(next.toString());
				continue;
			}
			String type = response.headers().firstValue("Content-Type").orElse("");
			Body body = read(response.body(), maxBytes, deadline);
			return new Page(url, status, type, body.bytes(), body.cut());
		}
	}

	record Body(byte[] bytes, boolean cut) {
	}

	/** Reads at most {@code max} bytes before {@code deadline}, closing the stream at the deadline. */
	static Body read(InputStream in, int max, long deadline) {
		long left = Math.max(1, deadline - System.currentTimeMillis());
		ScheduledFuture<?> stop = WATCHDOG.schedule(() -> close(in), left, TimeUnit.MILLISECONDS);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		boolean cut = false;
		try (in) {
			byte[] buf = new byte[16_384];
			int n;
			while ((n = in.read(buf)) > 0) {
				int room = max - out.size();
				if (n > room) {
					out.write(buf, 0, room);
					cut = true;
					break;
				}
				out.write(buf, 0, n);
			}
		} catch (IOException e) {
			if (System.currentTimeMillis() >= deadline) throw new InvalidInputException("The site took too long to send the page.");
			throw new InvalidInputException("The page could not be read: " + e.getClass().getSimpleName() + ".");
		} finally {
			stop.cancel(false);
		}
		return new Body(out.toByteArray(), cut);
	}

	private static void close(InputStream in) {
		try {
			in.close();
		} catch (IOException e) {
			// closing only
		}
	}

	// ------------------------------------------------------------------
	// Reading a page as text
	// ------------------------------------------------------------------

	/** Whether a content type is text Tau can read. */
	static boolean readable(String type) {
		String t = mime(type);
		if (t.isEmpty()) return true;
		return t.startsWith("text/") || t.equals("application/json") || t.equals("application/xml")
			|| t.endsWith("+json") || t.endsWith("+xml") || t.equals("application/javascript");
	}

	static boolean html(String type, String body) {
		String t = mime(type);
		if (t.equals("text/html") || t.equals("application/xhtml+xml")) return true;
		if (!t.isEmpty()) return false;
		String head = body.substring(0, Math.min(body.length(), 512)).toLowerCase(Locale.ROOT);
		return head.contains("<html") || head.contains("<!doctype html");
	}

	static boolean feed(String type, String body) {
		String t = mime(type);
		String head = body.substring(0, Math.min(body.length(), 1024)).toLowerCase(Locale.ROOT);
		return t.contains("rss") || t.contains("atom") || ((t.endsWith("xml") || t.isEmpty())
			&& (head.contains("<rss") || head.contains("<feed")));
	}

	static String mime(String type) {
		if (type == null) return "";
		int semi = type.indexOf(';');
		return (semi >= 0 ? type.substring(0, semi) : type).strip().toLowerCase(Locale.ROOT);
	}

	static String decode(byte[] body, String type) {
		Charset cs = StandardCharsets.UTF_8;
		Matcher m = Pattern.compile("charset=\"?([A-Za-z0-9._-]+)", Pattern.CASE_INSENSITIVE).matcher(type == null ? "" : type);
		if (m.find()) {
			try {
				cs = Charset.forName(m.group(1));
			} catch (RuntimeException e) {
				cs = StandardCharsets.UTF_8;
			}
		}
		return new String(body, cs);
	}

	// ------------------------------------------------------------------
	// Reading markup in one pass
	// ------------------------------------------------------------------
	//
	// Each reader below finds what the regular expression in its comment
	// finds, in time in step with the text. The expressions searched again from
	// every later '<' for a closing tag that isn't there, so a page of opening
	// tags that never close (4 MB of "<svg ") took time in the square of its
	// length; these remember each search instead ({@link Next}), and a search
	// that found nothing from one place finds nothing from any later one.

	/** Dropped whole with what they hold: {@code <(script|style|noscript|template|svg|head)\b.*?</\1\s*>}. */
	private static final String[] DROPPED = { "script", "style", "noscript", "template", "svg", "head" };
	/** A line break: {@code <\s*(br|/p|/div|/li|/h[1-6]|/tr|…|hr)\b[^>]*>}. */
	private static final String[] BREAKS = { "br", "/p", "/div", "/li", "/h1", "/h2", "/h3", "/h4", "/h5", "/h6", "/tr",
		"/section", "/article", "/header", "/footer", "/blockquote", "/pre", "/table", "hr" };
	/** A list item: {@code <\s*li\b[^>]*>}. */
	private static final String[] ITEMS = { "li" };
	private static final Pattern TITLE_OPEN = Pattern.compile("(?i)<title"), TITLE_CLOSE = Pattern.compile("(?i)</title>");
	private static final Pattern HREF = Pattern.compile("(?i)href"), QUOTE = Pattern.compile("[\"']"),
		GT = Pattern.compile(">"), A_CLOSE = Pattern.compile("(?i)</a>"), COMMENT_CLOSE = Pattern.compile("-->"),
		LINK_OPEN = Pattern.compile("(?i)<link\\b");

	/** The first match of a pattern at or after a place, remembered while the places asked about move forward. */
	private static final class Next {
		private final Matcher m;
		private final int length;
		private int asked = -1, at = -1, end = -1;

		Next(Pattern p, CharSequence s) {
			m = p.matcher(s);
			length = s.length();
		}

		/** Where the first match at or after {@code from} starts, or -1. */
		int find(int from) {
			if (asked < 0 || from < asked || (at >= 0 && at < from)) {
				asked = from;
				if (from <= length && m.find(from)) {
					at = m.start();
					end = m.end();
				} else {
					at = -1;
				}
			}
			return at;
		}

		/** Where the match {@link #find} last gave ends. */
		int end() {
			return end;
		}
	}

	/** Whether {@code s} has {@code name} (lower case) at {@code i}, in either case, with no word going on after it, as {@code (?i)name\b}. */
	private static boolean named(String s, int i, String name) {
		int e = i + name.length();
		if (i < 0 || e > s.length()) return false;
		for (int k = 0; k < name.length(); k++) {
			char c = s.charAt(i + k);
			if (c >= 'A' && c <= 'Z') c = (char) (c + 32);
			if (c != name.charAt(k)) return false;
		}
		if (e == s.length()) return true;
		// As \b reads it: a word goes on with an ASCII letter, digit or '_', or a mark combining with the last letter.
		int cp = s.codePointAt(e);
		boolean wordChar = (cp >= 'a' && cp <= 'z') || (cp >= 'A' && cp <= 'Z') || (cp >= '0' && cp <= '9') || cp == '_';
		return !(wordChar || Character.getType(cp) == Character.NON_SPACING_MARK);
	}

	/** Whether {@code c} is what {@code \s} matches. */
	private static boolean space(char c) {
		return c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r';
	}

	private static int skipSpace(String s, int i) {
		while (i < s.length() && space(s.charAt(i))) i++;
		return i;
	}

	/**
	 * Where {@code s} has one of {@code names} as an element, start and end,
	 * leftmost first and not overlapping, as
	 * {@code (?is)<!--.*?-->|<(names)\b.*?</\1\s*>} finds them (the comment
	 * only with {@code comments}).
	 */
	private static List<int[]> elements(String s, String[] names, boolean comments) {
		List<int[]> out = new ArrayList<>();
		Next comment = comments ? new Next(COMMENT_CLOSE, s) : null;
		Map<String, Next> closers = new HashMap<>();
		int i = s.indexOf('<');
		while (i >= 0) {
			int end = -1;
			if (comment != null && s.startsWith("<!--", i)) {
				if (comment.find(i + 4) >= 0) end = comment.end();
			} else {
				for (String n : names) {
					if (!named(s, i + 1, n)) continue;
					Next close = closers.computeIfAbsent(n, k -> new Next(Pattern.compile("(?i)</" + k + "\\s*>"), s));
					if (close.find(i + 1 + n.length()) >= 0) end = close.end();
					break;
				}
			}
			if (end >= 0) out.add(new int[] { i, end });
			i = s.indexOf('<', (end >= 0) ? end : i + 1);
		}
		return out;
	}

	/** {@code s} with each of {@code ranges} put back as {@code with}. */
	private static String replace(String s, List<int[]> ranges, String with) {
		if (ranges.isEmpty()) return s;
		StringBuilder sb = new StringBuilder(s.length());
		int from = 0;
		for (int[] r : ranges) {
			sb.append(s, from, r[0]).append(with);
			from = r[1];
		}
		return sb.append(s, from, s.length()).toString();
	}

	/** Every tag in {@code s} put back as {@code with}, as {@code (?s)<[^>]*>} does. */
	static String strip(String s, String with) {
		List<int[]> ranges = new ArrayList<>();
		int i = s.indexOf('<');
		while (i >= 0) {
			int gt = s.indexOf('>', i + 1);
			if (gt < 0) break; // no '>' after this '<', so none after any later one
			ranges.add(new int[] { i, gt + 1 });
			i = s.indexOf('<', gt + 1);
		}
		return replace(s, ranges, with);
	}

	/** Each tag in {@code s} that opens with one of {@code names} put back as {@code with}, as {@code (?i)<\s*(names)\b[^>]*>} does. */
	private static String tags(String s, String[] names, String with) {
		List<int[]> ranges = new ArrayList<>();
		Next gt = new Next(GT, s);
		int i = s.indexOf('<');
		while (i >= 0) {
			int j = skipSpace(s, i + 1), end = -1;
			for (String n : names) {
				if (named(s, j, n)) {
					end = j + n.length();
					break;
				}
			}
			if (end >= 0) {
				int g = gt.find(end);
				if (g < 0) break; // no '>' from here on
				ranges.add(new int[] { i, g + 1 });
				i = s.indexOf('<', g + 1);
			} else {
				i = s.indexOf('<', i + 1);
			}
		}
		return replace(s, ranges, with);
	}

	/**
	 * Each link in {@code s} written as its words then its address, as
	 * {@code (?is)<a\b[^>]*?href\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>}
	 * finds them.
	 */
	private static String links(String s, URI base) {
		StringBuilder sb = new StringBuilder(s.length());
		Next open = new Next(GT, s), after = new Next(GT, s), href = new Next(HREF, s), quote = new Next(QUOTE, s),
			close = new Next(A_CLOSE, s);
		int from = 0, failedBefore = -1;
		int i = s.indexOf('<');
		while (i >= 0) {
			int next = i + 1;
			if (i >= failedBefore && named(s, i + 1, "a")) {
				int gt = open.find(i + 2);
				if (gt < 0) break; // no '>' from here on, so no link either
				int[] m = null;
				for (int h = href.find(i + 2); m == null && h >= 0 && h < gt; h = href.find(h + 1)) {
					m = link(s, h, after, quote, close);
				}
				if (m != null) {
					String words = squash(entities(strip(s.substring(m[2], m[3]), " ")));
					String abs = absolute(base, entities(s.substring(m[0], m[1])).strip());
					sb.append(s, from, i).append((abs == null || words.isBlank()) ? words : words + " [" + abs + "]");
					from = next = m[4];
				} else {
					// Whether a link starts at an href doesn't depend on where its <a began: every <a before this
					// '>' tries only hrefs this one tried.
					failedBefore = gt;
				}
			}
			i = s.indexOf('<', next);
		}
		return sb.append(s, from, s.length()).toString();
	}

	/** The link whose href is at {@code h}: its address's start and end, its words' start and end, and its end; or null. */
	private static int[] link(String s, int h, Next gt, Next quote, Next close) {
		int k = skipSpace(s, h + 4);
		if (k >= s.length() || s.charAt(k) != '=') return null;
		k = skipSpace(s, k + 1);
		if (k >= s.length() || (s.charAt(k) != '"' && s.charAt(k) != '\'')) return null;
		int v0 = k + 1, v1 = quote.find(v0);
		if (v1 <= v0) return null; // no closing quote, or nothing between
		int g = gt.find(v1 + 1);
		if (g < 0) return null;
		int c = close.find(g + 1);
		if (c < 0) return null;
		return new int[] { v0, v1, g + 1, c, close.end() };
	}

	/** The page's title, as text, or null: {@code (?is)<title[^>]*>(.*?)</title>}. */
	static String title(String html) {
		Matcher open = TITLE_OPEN.matcher(html);
		if (!open.find()) return null;
		// Only the first can match: a later one has no '>' or closing tag after it that the first hadn't.
		int gt = html.indexOf('>', open.end());
		if (gt < 0) return null;
		Matcher close = TITLE_CLOSE.matcher(html);
		if (!close.find(gt + 1)) return null;
		String t = squash(entities(strip(html.substring(gt + 1, close.start()), " ")));
		return t.isBlank() ? null : t;
	}

	/** An HTML page as readable text: no scripts, styles or markup, links written out after their words. */
	static String text(String html, URI base) {
		String s = replace(html, elements(html, DROPPED, true), " ");
		s = links(s, base);
		s = tags(s, BREAKS, "\n");
		s = tags(s, ITEMS, "\n- ");
		s = strip(s, " ");
		s = entities(s);
		return lines(s);
	}

	/** A feed's items (title, link, summary) as text, one after another. */
	static String feedText(String xml) {
		StringBuilder sb = new StringBuilder();
		int n = 0;
		for (int[] r : elements(xml, new String[] { "item", "entry" }, false)) {
			String item = xml.substring(r[0], r[1]);
			String title = field(item, "title");
			String link = field(item, "link");
			if (link == null) link = linkHref(item);
			String summary = field(item, "description");
			if (summary == null) summary = field(item, "summary");
			if (summary == null) summary = field(item, "content");
			sb.append(++n).append(". ").append(title == null ? "(untitled)" : title).append('\n');
			if (link != null) sb.append("   ").append(link).append('\n');
			if (summary != null) sb.append("   ").append(summary).append('\n');
		}
		return (n == 0) ? lines(entities(strip(xml, " "))) : sb.toString().strip();
	}

	/** The text of {@code item}'s first {@code name} element, or null: {@code (?is)<name\b[^>]*>(.*?)</name\s*>}. */
	private static String field(String item, String name) {
		Matcher open = Pattern.compile("(?i)<" + name + "\\b").matcher(item);
		if (!open.find()) return null;
		// As for the title, only the first can match.
		int gt = item.indexOf('>', open.end());
		if (gt < 0) return null;
		Matcher close = Pattern.compile("(?i)</" + name + "\\s*>").matcher(item);
		if (!close.find(gt + 1)) return null;
		String v = cdata(item.substring(gt + 1, close.start()));
		v = squash(entities(strip(entities(v), " ")));
		return v.isBlank() ? null : v;
	}

	/** {@code v} with each CDATA section's content in its place: {@code (?s)<!\[CDATA\[(.*?)]]>} to {@code $1}. */
	private static String cdata(String v) {
		StringBuilder sb = new StringBuilder(v.length());
		int from = 0, i = v.indexOf("<![CDATA[");
		while (i >= 0) {
			int c = v.indexOf("]]>", i + 9);
			if (c < 0) break; // no end after this one, so none after any later one
			sb.append(v, from, i).append(v, i + 9, c);
			from = c + 3;
			i = v.indexOf("<![CDATA[", from);
		}
		return sb.append(v, from, v.length()).toString();
	}

	/** An Atom link's address: {@code (?is)<link\b[^>]*href\s*=\s*["']([^"']+)["']}, the last href in the tag that fits. */
	private static String linkHref(String item) {
		Matcher open = LINK_OPEN.matcher(item);
		Next href = new Next(HREF, item);
		int from = 0;
		while (from <= item.length() && open.find(from)) {
			int p = open.end(), r = item.indexOf('>', p);
			if (r < 0) r = item.length();
			List<Integer> hs = new ArrayList<>();
			for (int h = href.find(p); h >= 0 && h < r; h = href.find(h + 1)) hs.add(h);
			for (int k = hs.size() - 1; k >= 0; k--) {
				int[] v = value(item, hs.get(k));
				if (v != null) return entities(item.substring(v[0], v[1]));
			}
			// A later <link before this '>' would try only hrefs this one tried.
			if (r >= item.length()) break;
			from = r;
		}
		return null;
	}

	/** The quoted value after the href at {@code h}, start and end, or null. */
	private static int[] value(String s, int h) {
		int k = skipSpace(s, h + 4);
		if (k >= s.length() || s.charAt(k) != '=') return null;
		k = skipSpace(s, k + 1);
		if (k >= s.length() || (s.charAt(k) != '"' && s.charAt(k) != '\'')) return null;
		int v0 = k + 1, v1 = v0;
		while (v1 < s.length() && s.charAt(v1) != '"' && s.charAt(v1) != '\'') v1++;
		return (v1 > v0 && v1 < s.length()) ? new int[] { v0, v1 } : null;
	}

	private static String absolute(URI base, String href) {
		try {
			URI u = (base == null) ? new URI(href) : base.resolve(href);
			String scheme = u.getScheme();
			return ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) ? u.toString() : null;
		} catch (Exception e) {
			return null;
		}
	}

	/** Collapses runs of spaces within lines and blank lines between them. */
	static String lines(String s) {
		StringBuilder sb = new StringBuilder();
		int blank = 0;
		for (String line : s.split("\\R")) {
			String l = squash(line);
			if (l.isEmpty()) {
				if (sb.length() > 0 && blank++ == 0) sb.append('\n');
				continue;
			}
			blank = 0;
			sb.append(l).append('\n');
		}
		return sb.toString().strip();
	}

	private static String squash(String s) {
		return s.replace('\u00a0', ' ').replaceAll("[ \\t\\x0B\\f\\r]+", " ").strip();
	}

	private static final Map<String, String> NAMED = Map.ofEntries(Map.entry("amp", "&"), Map.entry("lt", "<"),
		Map.entry("gt", ">"), Map.entry("quot", "\""), Map.entry("apos", "'"), Map.entry("nbsp", " "),
		Map.entry("ndash", "-"), Map.entry("mdash", "-"), Map.entry("hellip", "..."), Map.entry("copy", "(c)"),
		Map.entry("rsquo", "'"), Map.entry("lsquo", "'"), Map.entry("rdquo", "\""), Map.entry("ldquo", "\""),
		Map.entry("pound", "£"), Map.entry("euro", "€"));
	private static final Pattern ENTITY = Pattern.compile("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});");

	static String entities(String s) {
		Matcher m = ENTITY.matcher(s);
		StringBuilder sb = new StringBuilder();
		while (m.find()) {
			String e = m.group(1);
			String r;
			try {
				if (e.startsWith("#x") || e.startsWith("#X")) r = new String(Character.toChars(Integer.parseInt(e.substring(2), 16)));
				else if (e.startsWith("#")) r = new String(Character.toChars(Integer.parseInt(e.substring(1))));
				else r = NAMED.getOrDefault(e.toLowerCase(Locale.ROOT), m.group());
			} catch (RuntimeException ex) {
				r = m.group();
			}
			m.appendReplacement(sb, Matcher.quoteReplacement(r));
		}
		m.appendTail(sb);
		return sb.toString();
	}
}
