package tau;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import convex.core.data.AString;
import convex.core.lang.RT;
import convex.core.util.JSON;
import tau.connections.WholeAnswer;

/**
 * Tau's published releases, as GitHub lists them: which is the latest, and
 * whether one version is newer than another. The question is a plain GET of a
 * fixed address, with no key, no cookie, and nothing about the owner, this
 * computer or the build asking. Only a version number is taken from the
 * answer; nothing is downloaded.
 */
final class Releases {

	/** GitHub's name for the newest full release: never a draft or a pre-release, and a 404 while there is none. */
	static final URI LATEST = URI.create("https://api.github.com/repos/covia-ai/tau/releases/latest");
	/** Where a person reads about a release and downloads it. */
	private static final String PAGE = "https://github.com/covia-ai/tau/releases/tag/v";

	/** The time for the whole answer. */
	private static final Duration WITHIN = Duration.ofSeconds(20);
	/** The most of an answer Tau reads: a release's record is some tens of kilobytes. */
	private static final int MAX_ANSWER = 1 << 20;

	/** A version, with what follows its three numbers, if anything ({@code 1.0.0-rc.1}). */
	private static final Pattern VERSION = Pattern.compile("(\\d{1,6})\\.(\\d{1,6})\\.(\\d{1,6})(-[0-9A-Za-z.-]+)?");
	private static final String DEVELOPMENT = "-SNAPSHOT";

	private final URI latest;
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
		.followRedirects(HttpClient.Redirect.NEVER).build();

	Releases() {
		this(LATEST);
	}

	/** Asking elsewhere than GitHub: for tests. */
	Releases(URI latest) {
		this.latest = latest;
	}

	/**
	 * The latest release's version, such as {@code 1.0.1}, or null while there
	 * is none. Fails when the answer can't be had or isn't a release of Tau's.
	 */
	String latest() throws IOException, InterruptedException {
		HttpResponse<byte[]> answer = get(latest);
		if (answer.statusCode() / 100 == 3) {
			// A renamed repository answers with its new address. Followed once, and never to another host.
			URI moved = answer.headers().firstValue("Location").map(latest::resolve).orElse(null);
			if (moved == null || !latest.getScheme().equals(moved.getScheme())
				|| !latest.getAuthority().equals(moved.getAuthority())) throw new IOException("sent elsewhere");
			answer = get(moved);
		}
		if (answer.statusCode() == 404) return null;
		if (answer.statusCode() != 200) throw new IOException("HTTP " + answer.statusCode());
		AString tag;
		try {
			tag = RT.ensureString(RT.getIn(JSON.parse(new String(answer.body(), StandardCharsets.UTF_8)), "tag_name"));
		} catch (RuntimeException | StackOverflowError e) { // too deeply nested to be one, too
			throw new IOException("not a release");
		}
		String version = (tag == null) ? "" : tag.toString();
		if (version.startsWith("v")) version = version.substring(1);
		Matcher m = VERSION.matcher(version);
		if (!m.matches() || m.group(4) != null) throw new IOException("not a release");
		return version;
	}

	private HttpResponse<byte[]> get(URI uri) throws IOException, InterruptedException {
		// GitHub refuses a request that names no client: Tau, and not which one.
		return WholeAnswer.send(http, HttpRequest.newBuilder(uri).timeout(WITHIN)
			.header("Accept", "application/vnd.github+json").header("User-Agent", "Tau").build(), MAX_ANSWER, WITHIN);
	}

	/** The page of release {@code version}. */
	static String page(String version) {
		return PAGE + version;
	}

	/** Whether {@code version} was built to be given out: a release or a candidate, not a development build. */
	static boolean published(String version) {
		return VERSION.matcher(version).matches() && !version.endsWith(DEVELOPMENT);
	}

	/**
	 * Whether release {@code release} is newer than {@code version}. A
	 * candidate or a development build comes before the release it is named for.
	 */
	static boolean newer(String release, String version) {
		Matcher a = VERSION.matcher(release), b = VERSION.matcher(version);
		if (!a.matches() || !b.matches()) return false;
		for (int i = 1; i <= 3; i++) {
			int by = Integer.compare(Integer.parseInt(a.group(i)), Integer.parseInt(b.group(i)));
			if (by != 0) return by > 0;
		}
		return a.group(4) == null && b.group(4) != null;
	}
}
