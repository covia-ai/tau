package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Turning a page into text takes time in step with the page, whatever its
 * markup: a page of opening tags that never close finishes as fast as a
 * normal one. A normal page reads exactly as the regular expressions Tau used
 * before read it, which this class keeps as the reference.
 */
class WebPagesTest {

	static final URI BASE = URI.create("https://example.com/dir/page.html");

	/** Pages as they come, and the odd corners of HTML the readers must agree on. */
	static final List<String> PAGES = List.of(
		"<!doctype html><html><head><title>A &amp; B</title><style>p{color:red}</style></head><body>"
			+ "<h1>Heading</h1><p>One <b>bold</b> line.<br>Next line</p><ul><li>First</li><li>Second</li></ul>"
			+ "<script>if (a < b && c > d) { x = '</div>'; }</script><noscript>hidden</noscript>"
			+ "<p>See <a href=\"/other?x=1&amp;y=2\">the <i>other</i> page</a> and <a href='https://t.example/'>this</a>.</p>"
			+ "<!-- a comment <a href=\"/no\">no</a> --><table><tr><td>cell</td></tr></table>"
			+ "<svg viewBox=\"0 0 1 1\"><text>drawn</text></svg><template><p>later</p></template>"
			+ "<a href=\"mailto:me@example.com\">mail me</a> <a href=\"#top\"> </a><a name=\"x\">anchor</a>"
			+ "<hr/><blockquote>quoted</blockquote><pre>  pre  text  </pre>&#169; &#x263A; &nbsp;&hellip;</body></html>",
		"<HTML><HEAD><TITLE>Upper</TITLE></HEAD><BODY><P>Shouting<BR/>text</P><A HREF=\"/up\">UP</A>"
			+ "<SCRIPT>bad()</SCRIPT ><Script type=x>bad2()</sCrIpT></BODY></HTML>",
		"<p>Unclosed <script>never closed and <b>bold</b> after</p><a href=\"/x\">no close",
		"<p>an <!-- unclosed comment <b>x</b> and <a href=\"/a\">link</a> after</p>",
		"<a class=x href = \"/spaced\" id=y>spaced</a><a href=\"\">empty</a><a href=\"/q\" data-x='>'>gt in attr</a>"
			+ "<a href=\"/v>w\">gt in value</a><a  href=\"/a\"><a href=\"/b\">nested</a></a><abbr href=\"/no\">abbr</abbr>",
		"text with < and > and <<br>> and <li>item <li >item2 < li>spaced</li> <br >end <svgx>not svg</svgx>",
		"<title>first</title><title>second</title><p>body</p>",
		"<titlex>odd</titlex><p>no title</p>",
		"<head><title>in head</title></head><head>unclosed head <p>body</p>",
		"plain text, no markup at all",
		"");

	static final List<String> FEEDS = List.of(
		"<?xml version=\"1.0\"?><rss><channel><title>Feed</title><item><title>One &amp; all</title>"
			+ "<link>https://a.example/1</link><description><![CDATA[<p>First <b>item</b></p>]]></description></item>"
			+ "<item><title>Two</title><description>Second</description></item></channel></rss>",
		"<feed><entry><title type=\"text\">Atom</title><link rel=\"alternate\" href=\"https://a.example/atom\"/>"
			+ "<summary>Sum</summary></entry><entry><title>B</title><link href='https://b.example/' rel=x href=\"https://c.example/\">"
			+ "<content>Body <i>here</i></content></entry></feed>",
		"<rss><item><title>unclosed item",
		"<rss><item><title>no link</title><content><![CDATA[a]]> and <![CDATA[b]]></content></item></rss>",
		"<rss>no items at all <b>x</b></rss>");

	@Test
	void aNormalPageReadsAsItDidBefore() {
		for (String page : PAGES) {
			assertEquals(Reference.text(page, BASE), WebPages.text(page, BASE), page);
			assertEquals(Reference.title(page), WebPages.title(page), page);
		}
		for (String feed : FEEDS) assertEquals(Reference.feedText(feed), WebPages.feedText(feed), feed);
	}

	@Test
	void markupMadeOfOddPiecesReadsAsItDidBefore() {
		String[] pieces = { "<", ">", "</", "<a", "<a ", "href", "href=", "=\"", "\"", "'", " ", "\n", "x", "<!--", "-->",
			"<svg", "</svg>", "<script>", "</script >", "<head", "</head>", "<br", "<li", "</li>", "<title>", "</title>",
			"</a>", "<A HREF=", "/p", "<item>", "</item>", "<entry", "</entry>", "<link", "<link>", "</link>",
			"<description>", "</description>", "<![CDATA[", "]]>", "&amp;", "&#65;", "https://e.example/", "<b>", "</b>",
			"<summary>", "</summary>", "<content>", "</content>", "\u00e9", "\u4e2d", "\u0301", "\u017f", "\u212a", "_", "1" };
		java.util.Random r = new java.util.Random(20261213);
		for (int k = 0; k < 6000; k++) {
			StringBuilder sb = new StringBuilder();
			for (int t = r.nextInt(40); t > 0; t--) sb.append(pieces[r.nextInt(pieces.length)]);
			String page = sb.toString();
			assertEquals(Reference.text(page, BASE), WebPages.text(page, BASE), page);
			assertEquals(Reference.title(page), WebPages.title(page), page);
			assertEquals(Reference.feedText(page), WebPages.feedText(page), page);
		}
	}

	/** Each page has its own limit, in {@link #within}; together they can pass a minute on a slow computer. */
	@Test
	@Timeout(value = 5, unit = TimeUnit.MINUTES)
	void openingTagsThatNeverCloseTakeTimeInStepWithThePage() throws Exception {
		int n = WebPages.DEFAULT_BYTES;
		List<String> openers = List.of("<svg ", "<script ", "<head ", "<!--", "<a ", "<a href=\"x\">", "<a <", "<",
			"<br ", "<li ", "< ", "<title", "<title>", "<item ", "<entry>", "<link ", "<![CDATA[", "<a href=\"",
			"<a href=x ");
		for (String opener : openers) {
			String page = opener.repeat(n / opener.length());
			within(() -> WebPages.text(page, BASE), opener);
			within(() -> WebPages.title(page), opener);
			within(() -> WebPages.feedText("<rss><item><title>" + page), opener);
			within(() -> WebPages.feedText(page), opener);
		}
	}

	/**
	 * Runs {@code work}, failing when it hasn't finished in half a minute. A page takes well under a second here, and
	 * takes many minutes where the time grows with the square of its length, so a busy, slow computer passes.
	 */
	private static void within(Supplier<?> work, String what) throws Exception {
		CompletableFuture<Object> f = new CompletableFuture<>();
		Thread t = Thread.ofPlatform().daemon().start(() -> {
			try {
				f.complete(work.get());
			} catch (Throwable e) {
				f.completeExceptionally(e);
			}
		});
		try {
			f.get(30, TimeUnit.SECONDS);
		} catch (java.util.concurrent.TimeoutException e) {
			t.interrupt();
			throw new AssertionError("still reading a page of '" + what + "' after half a minute", e);
		}
	}

	/** The regular expressions WebPages read pages with before it read them in one pass: the reference for a normal page. */
	static final class Reference {
		private static final Pattern DROP = Pattern.compile(
			"(?is)<!--.*?-->|<(script|style|noscript|template|svg|head)\\b.*?</\\1\\s*>");
		private static final Pattern TITLE = Pattern.compile("(?is)<title[^>]*>(.*?)</title>");
		private static final Pattern LINK = Pattern.compile("(?is)<a\\b[^>]*?href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>");
		private static final Pattern BREAK = Pattern.compile(
			"(?i)<\\s*(br|/p|/div|/li|/h[1-6]|/tr|/section|/article|/header|/footer|/blockquote|/pre|/table|hr)\\b[^>]*>");
		private static final Pattern ITEM = Pattern.compile("(?i)<\\s*li\\b[^>]*>");
		private static final Pattern TAG = Pattern.compile("(?s)<[^>]*>");

		static String title(String html) {
			Matcher m = TITLE.matcher(html);
			if (!m.find()) return null;
			String t = squash(WebPages.entities(TAG.matcher(m.group(1)).replaceAll(" ")));
			return t.isBlank() ? null : t;
		}

		static String text(String html, URI base) {
			String s = DROP.matcher(html).replaceAll(" ");
			Matcher links = LINK.matcher(s);
			StringBuilder sb = new StringBuilder();
			while (links.find()) {
				String words = squash(WebPages.entities(TAG.matcher(links.group(2)).replaceAll(" ")));
				String href = WebPages.entities(links.group(1)).strip();
				String abs = absolute(base, href);
				String shown = (abs == null || words.isBlank()) ? words : words + " [" + abs + "]";
				links.appendReplacement(sb, Matcher.quoteReplacement(shown));
			}
			links.appendTail(sb);
			s = BREAK.matcher(sb).replaceAll("\n");
			s = ITEM.matcher(s).replaceAll("\n- ");
			s = TAG.matcher(s).replaceAll(" ");
			s = WebPages.entities(s);
			return WebPages.lines(s);
		}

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
					if (href.find()) link = WebPages.entities(href.group(1));
				}
				String summary = field(item, "description");
				if (summary == null) summary = field(item, "summary");
				if (summary == null) summary = field(item, "content");
				sb.append(++n).append(". ").append(title == null ? "(untitled)" : title).append('\n');
				if (link != null) sb.append("   ").append(link).append('\n');
				if (summary != null) sb.append("   ").append(summary).append('\n');
			}
			return (n == 0) ? WebPages.lines(WebPages.entities(TAG.matcher(xml).replaceAll(" "))) : sb.toString().strip();
		}

		private static String field(String item, String name) {
			Matcher m = Pattern.compile("(?is)<" + name + "\\b[^>]*>(.*?)</" + name + "\\s*>").matcher(item);
			if (!m.find()) return null;
			String v = m.group(1).replaceAll("(?s)<!\\[CDATA\\[(.*?)]]>", "$1");
			v = squash(WebPages.entities(TAG.matcher(WebPages.entities(v)).replaceAll(" ")));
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

		private static String squash(String s) {
			return s.replace('\u00a0', ' ').replaceAll("[ \\t\\x0B\\f\\r]+", " ").strip();
		}
	}
}
