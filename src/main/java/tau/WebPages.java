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

	private record Body(byte[] bytes, boolean cut) {
	}

	/** Reads at most {@code max} bytes before {@code deadline}, closing the stream at the deadline. */
	private static Body read(InputStream in, int max, long deadline) {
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

	private static final Pattern DROP = Pattern.compile(
		"(?is)<!--.*?-->|<(script|style|noscript|template|svg|head)\\b.*?</\\1\\s*>");
	private static final Pattern TITLE = Pattern.compile("(?is)<title[^>]*>(.*?)</title>");
	private static final Pattern LINK = Pattern.compile("(?is)<a\\b[^>]*?href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>");
	private static final Pattern BREAK = Pattern.compile(
		"(?i)<\\s*(br|/p|/div|/li|/h[1-6]|/tr|/section|/article|/header|/footer|/blockquote|/pre|/table|hr)\\b[^>]*>");
	private static final Pattern ITEM = Pattern.compile("(?i)<\\s*li\\b[^>]*>");
	private static final Pattern TAG = Pattern.compile("(?s)<[^>]*>");

	/** The page's title, as text, or null. */
	static String title(String html) {
		Matcher m = TITLE.matcher(html);
		if (!m.find()) return null;
		String t = squash(entities(TAG.matcher(m.group(1)).replaceAll(" ")));
		return t.isBlank() ? null : t;
	}

	/** An HTML page as readable text: no scripts, styles or markup, links written out after their words. */
	static String text(String html, URI base) {
		String s = DROP.matcher(html).replaceAll(" ");
		Matcher links = LINK.matcher(s);
		StringBuilder sb = new StringBuilder();
		while (links.find()) {
			String words = squash(entities(TAG.matcher(links.group(2)).replaceAll(" ")));
			String href = entities(links.group(1)).strip();
			String abs = absolute(base, href);
			String shown = (abs == null || words.isBlank()) ? words : words + " [" + abs + "]";
			links.appendReplacement(sb, Matcher.quoteReplacement(shown));
		}
		links.appendTail(sb);
		s = BREAK.matcher(sb).replaceAll("\n");
		s = ITEM.matcher(s).replaceAll("\n- ");
		s = TAG.matcher(s).replaceAll(" ");
		s = entities(s);
		return lines(s);
	}

	/** A feed's items (title, link, summary) as text, one after another. */
	static String feedText(String xml) {
		StringBuilder sb = new StringBuilder();
		Matcher items = Pattern.compile("(?is)<(item|entry)\\b.*?</\\1\\s*>").matcher(xml);
		int n = 0;
		while (items.find()) {
			String item = items.group();
			String title = field(item, "title");
			String link = field(item, "link");
			if (link == null) {
				Matcher href = Pattern.compile("(?is)<link\\b[^>]*href\\s*=\\s*[\"']([^\"']+)[\"']").matcher(item);
				if (href.find()) link = entities(href.group(1));
			}
			String summary = field(item, "description");
			if (summary == null) summary = field(item, "summary");
			if (summary == null) summary = field(item, "content");
			sb.append(++n).append(". ").append(title == null ? "(untitled)" : title).append('\n');
			if (link != null) sb.append("   ").append(link).append('\n');
			if (summary != null) sb.append("   ").append(summary).append('\n');
		}
		return (n == 0) ? lines(entities(TAG.matcher(xml).replaceAll(" "))) : sb.toString().strip();
	}

	private static String field(String item, String name) {
		Matcher m = Pattern.compile("(?is)<" + name + "\\b[^>]*>(.*?)</" + name + "\\s*>").matcher(item);
		if (!m.find()) return null;
		String v = m.group(1).replaceAll("(?s)<!\\[CDATA\\[(.*?)]]>", "$1");
		v = squash(entities(TAG.matcher(entities(v)).replaceAll(" ")));
		return v.isBlank() ? null : v;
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
