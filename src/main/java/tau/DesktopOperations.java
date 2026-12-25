package tau;

import java.net.InetAddress;
import java.net.URI;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.exception.AuthException;
import covia.exception.ConflictException;
import covia.exception.InvalidInputException;
import covia.grid.Job;
import covia.grid.hitl.Hitl;
import covia.venue.RequestContext;
import tau.model.PrivateAgent;

/**
 * What an agent may ask Tau to do on the owner's desktop
 * ({@code docs/NAVIGATION.md}, "What an agent can ask to do on your desktop"):
 * open a web link in their browser ({@code v/ops/tau/open-link}) and put text
 * on their clipboard ({@code v/ops/tau/copy-text}). Each raises a card in
 * their Inbox showing the exact link or text, and is done the moment they
 * approve it in Tau's window ({@link ChangeGate#onApproval}), never before
 * and never by a yes given anywhere else. The call answers once the card is
 * up. The clipboard is never read, and a file is never opened, since that can
 * run a program.
 */
final class DesktopOperations {

	static final String OPEN_LINK = "open-link", COPY_TEXT = "copy-text";
	/** The longest link and text a card shows in full. */
	static final int MAX_LINK = 2000, MAX_TEXT = 4000;

	static final AString K_URL = Strings.intern("url");
	static final AString K_TEXT = Strings.intern("text");
	static final AString K_ASKED = Strings.intern("asked");
	static final AString K_REQUEST = Strings.intern("request");
	private static final AString ASKED = Strings.intern("In the owner's Inbox. It happens if and when they approve it there; "
		+ "nothing has been opened or copied yet, and you are not told when they answer");

	/**
	 * Characters that don't show, so the card could not either: controls other
	 * than a tab or a line break, formatting characters, and line separators.
	 * The two joiners count only beside plain ASCII, since some scripts and
	 * emoji are written with them.
	 */
	private static final Pattern HIDDEN = Pattern.compile("[\\p{Cc}&&[^\\n\\t]]|[\\p{Cf}&&[^\\u200C\\u200D]]|[\\p{Zl}\\p{Zp}]"
		+ "|(?<![^\\x00-\\x7F])[\\u200C\\u200D]|[\\u200C\\u200D](?![^\\x00-\\x7F])");
	/** A name, a plain IPv4 address or an IPv6 one. */
	private static final Pattern HOST = Pattern.compile("[a-z0-9._-]+|\\[[0-9a-f:.]+\\]");
	/** A host whose last part is a number, which a browser reads as an IPv4 address however it is written: 0x7f.1, say. */
	private static final Pattern NUMERIC = Pattern.compile("(?:.*\\.)?(?:[0-9]+|0x[0-9a-f]*)\\.?");
	private static final Pattern IPV4 = Pattern.compile("(?:(?:0|[1-9][0-9]{0,2})\\.){3}(?:0|[1-9][0-9]{0,2})");

	private final TauAdapter tau;
	private final TauAdapter.App app;

	DesktopOperations(TauAdapter tau, TauAdapter.App app) {
		this.tau = tau;
		this.app = app;
	}

	/** Checks the call and raises its card; the answer says it is there. */
	CompletableFuture<ACell> invoke(String op, RequestContext ctx, ACell input) {
		if (ctx == null || ctx.getAgentId() == null || ctx.getUserDID() == null) {
			throw new AuthException("Only one of the owner's own agents can ask for this, not an access token, a login or a god");
		}
		String agent = ctx.getAgentId().toString();
		if (tau.envoy(ctx.getUserDID(), agent) != null) {
			throw new AuthException("An envoy works for someone else's agent, so it can't ask for things on the owner's desktop");
		}
		// The input is checked before the window is read, so a wrong one is refused in the same words whatever is on screen.
		Ask ask = op.equals(OPEN_LINK) ? link(agent, link(text(input, K_URL, MAX_LINK))) : copy(agent, copyable(text(input, K_TEXT, MAX_TEXT)));
		return WindowOperation.read(app, ctx).thenApply(view -> {
			if (view.principal() == null) throw new ConflictException("Tau is locked, so nothing can be done on the owner's desktop");
			Job card = tau.changeGate().onApproval(ctx, "v/ops/tau/" + op, ask.card(), ask.act());
			return Maps.of(K_ASKED, ASKED, K_REQUEST, Strings.create(Ids.text(card.getID())));
		});
	}

	/** A card, and what its yes does. */
	private record Ask(Hitl.RequestBuilder card, Runnable act) {
	}

	private Ask link(String agent, URI link) {
		Consumer<URI> browser = app().browser();
		String site = WebRules.site(link);
		String words = agent + " wants to open the link below in your web browser. " + (local(link.getHost())
			? "It goes to this computer or your own network, not to a website: approve it only if you know what is there."
			: "The site gets everything in the link, and sees you as signed in if you are.");
		return new Ask(card("Open a link to " + site + "?", words, link.toString()), () -> browser.accept(link));
	}

	private Ask copy(String agent, String text) {
		Consumer<String> clipboard = app().clipboard();
		long lines = text.lines().count();
		String words = agent + " wants to put the text below on your clipboard, in place of what is there. It is "
			+ (lines == 1 ? "1 line" : lines + " lines") + ", " + text.codePointCount(0, text.length()) + " characters."
			+ (lines == 1 ? "" : " Pasted into a terminal, each line may run as a command.");
		return new Ask(card("Copy text to your clipboard?", words, text), () -> clipboard.accept(text));
	}

	private static Hitl.RequestBuilder card(String title, String words, String exact) {
		return Hitl.request(title).description(words).ask(Hitl.approval(OwnAsks.EXACT, exact).required());
	}

	private TauAdapter.App app() {
		if (app == null) throw new ConflictException("This Tau has no desktop");
		return app;
	}

	/**
	 * The link as the browser is given it and the card shows it: http or
	 * https, a host, no user name or password, all in plain ASCII, so a
	 * look-alike letter shows as its code ({@link WebRules#address}). Unlike a
	 * page Tau reads, it keeps its fragment.
	 */
	static URI link(String url) {
		int hash = url.indexOf('#');
		URI page = WebRules.address((hash < 0) ? url : url.substring(0, hash));
		String host = page.getHost();
		if (host == null || !HOST.matcher(host).matches() || (NUMERIC.matcher(host).matches() && !IPV4.matcher(host).matches())) {
			throw new InvalidInputException("That address names a site Tau cannot read.");
		}
		if (hash < 0) return page;
		String fragment = WebRules.escapeUnsafe(url.substring(hash + 1).strip()).replace("#", "%23");
		try {
			return new URI(page + "#" + fragment);
		} catch (java.net.URISyntaxException e) {
			throw new InvalidInputException("That is not a web address Tau can open: " + e.getReason() + ".");
		}
	}

	/** The text as it is copied: line breaks made plain, and none at the end, so one line pasted in a terminal waits for Enter. */
	static String copyable(String text) {
		String out = text.replace("\r\n", "\n").stripTrailing();
		if (HIDDEN.matcher(out).find()) {
			throw new InvalidInputException("text holds a character that doesn't show, so the owner couldn't check it. Write it out plainly");
		}
		return out;
	}

	/** Whether {@code host} is this computer or, by its form, on a network of the owner's. */
	static boolean local(String host) {
		String h = host.toLowerCase(java.util.Locale.ROOT);
		if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
		if (PrivateAgent.loopback("http://" + h + "/")) return true;
		if (h.startsWith("[") || h.matches("[0-9.]+")) {
			try {
				InetAddress a = InetAddress.ofLiteral(h.startsWith("[") ? h.substring(1, h.length() - 1) : h);
				byte[] b = a.getAddress();
				boolean uniqueLocal = b.length == 16 && (b[0] & 0xfe) == 0xfc;
				boolean shared = b.length == 4 && b[0] == 100 && (b[1] & 0xc0) == 64;
				return a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress()
					|| uniqueLocal || shared;
			} catch (IllegalArgumentException e) {
				return true; // not an address a website would have
			}
		}
		return !h.contains(".") || h.matches(".*\\.(local|lan|home|internal|localdomain|home\\.arpa|ts\\.net)");
	}

	/** Text the card can show in full, and never a key: a card and its record stay in the Inbox. */
	private static String text(ACell input, AString field, int max) {
		if (!(RT.getIn(input, field) instanceof AString s) || s.toString().isBlank()) {
			throw new InvalidInputException(field + " is needed, as text");
		}
		String text = s.toString();
		if (text.length() > max) throw new InvalidInputException(field + " is over " + max + " characters, too long for the owner to check");
		if (KeyShapes.find(text) != null) {
			throw new InvalidInputException(field + " looks like it holds a key or token. Those stay in the secret store, where the owner copies them");
		}
		return text;
	}
}
