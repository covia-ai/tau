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
 * open a web link in their browser or a new email in their mail app
 * ({@code v/ops/tau/open-link}), put text
 * on their clipboard ({@code v/ops/tau/copy-text}), and change the name Tau
 * calls them ({@code v/ops/tau/change-name}). Each raises a card in
 * their Inbox showing the exact link, text or name, and is done the moment they
 * approve it in Tau's window ({@link ChangeGate#onApproval}), never before
 * and never by a yes given anywhere else. The call answers once the card is
 * up. The clipboard is never read, and a file is never opened, since that can
 * run a program.
 */
final class DesktopOperations {

	static final String OPEN_LINK = "open-link", COPY_TEXT = "copy-text", CHANGE_NAME = "change-name";
	/** The longest link and text a card shows in full. */
	static final int MAX_LINK = 2000, MAX_TEXT = 4000;
	/** The longest name an agent may ask for, which a card's title shows whole, and its most words. */
	static final int MAX_NAME = 40, MAX_NAME_WORDS = 5;
	/**
	 * What a name an agent asks for is made of. Every agent is told it as the
	 * owner's own word, so it can hold no markup and no room for a sentence. The
	 * owner can still choose any name in Settings.
	 */
	private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{M}\\p{Nd} .'\u2019-]+");

	static final AString K_URL = Strings.intern("url");
	static final AString K_TEXT = Strings.intern("text");
	static final AString K_NAME = Strings.intern("name");
	static final AString K_ASKED = Strings.intern("asked");
	static final AString K_REQUEST = Strings.intern("request");
	private static final AString ASKED = Strings.intern("In the owner's Inbox. It happens if and when they approve it there; "
		+ "nothing has been done yet, and you are not told when they answer");

	private static final int MAX_TITLE_SITE = 40;

	/**
	 * Characters that don't show, so the card could not either: controls other
	 * than a tab or a line break, formatting characters, separators, private
	 * and unassigned ones, and those Unicode says a font may leave out or draw
	 * as nothing. The two joiners count unless between characters that aren't
	 * plain ASCII, since some scripts and emoji are written with them, and an
	 * emoji's own selector unless it follows one.
	 */
	private static final Pattern HIDDEN = Pattern.compile("[\\p{Cc}&&[^\\n\\t]]|[\\p{Cf}&&[^\\u200C\\u200D]]|[\\p{Zl}\\p{Zp}\\p{Cn}\\p{Co}\\p{Cs}]"
		+ "|[\\u034F\\u115F\\u1160\\u17B4\\u17B5\\u180B-\\u180F\\u2800\\u3164\\uFFA0\\uFE00-\\uFE0D\\x{E0100}-\\x{E01EF}]"
		+ "|(?<!\\p{IsEmoji})[\\uFE0E\\uFE0F]"
		+ "|(?<![^\\x00-\\x7F\\u200C\\u200D])[\\u200C\\u200D]|[\\u200C\\u200D](?![^\\x00-\\x7F\\u200C\\u200D])");
	/** A gap that could push what follows it out of sight. */
	private static final Pattern PADDING = Pattern.compile("[\\p{Zs}\\t]{60}|(?:\\n[\\p{Zs}\\t]{0,60}){6}");
	/**
	 * A Latin letter beside a Cyrillic or Greek one, many of which look the
	 * same, or a name with a letter beyond a to z before an ending such as
	 * {@code .com}. A best effort: look-alikes elsewhere are not told.
	 */
	private static final Pattern MIXED = Pattern.compile("\\p{IsLatin}[\\p{IsCyrillic}\\p{IsGreek}]|[\\p{IsCyrillic}\\p{IsGreek}]\\p{IsLatin}"
		+ "|[\\p{L}&&[^\\x00-\\x7F]][\\p{L}\\p{M}\\p{N}-]{0,63}\\.[A-Za-z]{2}");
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
		Ask ask = switch (op) {
			case OPEN_LINK -> open(agent, text(input, K_URL, MAX_LINK));
			case CHANGE_NAME -> name(agent, ctx.getUserDID().toString(), text(input, K_NAME, MAX_NAME));
			default -> copy(agent, copyable(text(input, K_TEXT, MAX_TEXT)));
		};
		return WindowOperation.read(app, ctx).thenApplyAsync(view -> {
			// Off the event thread, which answers for the window: raising a card reads the chat and writes the store.
			if (view.principal() == null) throw new ConflictException("Tau is locked, so nothing can be done on the owner's desktop");
			Job card = tau.changeGate().onApproval(ctx, "v/ops/tau/" + op, ask.card(), ask.act(), ask.failed());
			return Maps.of(K_ASKED, ASKED, K_REQUEST, Strings.create(Ids.text(card.getID())));
		}, r -> Thread.ofVirtual().start(r));
	}

	/** A card, what its yes does, and the notice's title when that fails. */
	private record Ask(Hitl.RequestBuilder card, Runnable act, String failed) {
	}

	private Ask open(String agent, String url) {
		return url.strip().regionMatches(true, 0, MailLink.SCHEME, 0, MailLink.SCHEME.length()) ? mail(agent, MailLink.of(url.strip()))
			: link(agent, link(url));
	}

	private Ask mail(String agent, MailLink mail) {
		Consumer<URI> app = app().mail();
		checkable(mail.link());
		return new Ask(card("Start an email to " + shortened(mail.to().getFirst()) + (mail.to().size() == 1 ? "" : " and others") + "?",
			agent + " wants to open the link below in your mail app: a new email with what it says filled in. Nothing is sent until you send it there."
				+ mixed(mail.words()),
			mail.words()), () -> app.accept(mail.link()), "An email you approved didn't open");
	}

	private Ask link(String agent, URI link) {
		Consumer<URI> browser = app().browser();
		String site = WebRules.site(link);
		String words = agent + " wants to open the link below in your web browser. " + (local(link.getHost())
			? "It goes to this computer or your own network, not to a website: approve it only if you know what is there."
			: "The site gets everything in the link, and sees you as signed in if you are.");
		return new Ask(card("Open a link to " + shortened(site) + "?", words, link.toString()), () -> browser.accept(link), "A link you approved didn't open");
	}

	private Ask copy(String agent, String text) {
		Consumer<String> clipboard = app().clipboard();
		long lines = text.lines().count();
		String words = agent + " wants to put the text below on your clipboard, in place of what is there. It is "
			+ (lines == 1 ? "1 line" : lines + " lines") + ", " + text.codePointCount(0, text.length()) + " characters."
			+ (lines == 1 ? " If it is a command, read it to the end before you run it." : " Pasted into a terminal, each line may run as a command.")
			+ mixed(text);
		return new Ask(card("Copy text to your clipboard?", words, text), () -> clipboard.accept(text), "Text you approved wasn't copied");
	}

	/** Asks to call the owner {@code given}: the display name alone, as they could change it in Settings. */
	private Ask name(String agent, String user, String given) {
		Consumer<String> rename = app().rename();
		Identity owner = Identity.fromCell(tau.owner());
		if (owner == null || !user.equals(owner.did())) throw new AuthException("Only the owner of this Tau has a name to change");
		String name;
		try {
			name = owner.withName(copyable(given)).name();
			if (!NAME.matcher(name).matches() || name.split(" ").length > MAX_NAME_WORDS) {
				throw new InvalidInputException("name must be a name alone: up to " + MAX_NAME_WORDS + " words, of letters, digits, full stops, hyphens and apostrophes");
			}
		} catch (IllegalArgumentException e) {
			throw new InvalidInputException("name needs a letter from a to z or a digit in it, as in Settings");
		}
		if (name.equals(owner.name())) throw new ConflictException("Tau already calls the owner " + name);
		return new Ask(card("Change your name to " + shortened(name) + "?",
			agent + " wants Tau to call you by the name below, instead of " + owner.name() + ". Your agents are all told it, and the window shows it."
				+ " Your account, chats and files stay as they are, and you can change it back in Settings, under General." + mixed(name),
			name), () -> rename.accept(name), "A name you approved wasn't changed");
	}

	/** The warning for {@code text} with look-alike letters in it, or nothing. */
	private static String mixed(String text) {
		return MIXED.matcher(text).find() ? " It has letters that can look like others, so a name or address in it may not be what it seems." : "";
	}

	/** A site as a title, which is cut at its end, has room for: the end of a long one, since that says whose it is. */
	static String shortened(String site) {
		return (site.length() <= MAX_TITLE_SITE) ? site : "…" + site.substring(site.length() - MAX_TITLE_SITE);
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
		if (hash < 0) return checkable(page);
		String fragment = WebRules.escapeUnsafe(url.substring(hash + 1).strip()).replace("#", "%23");
		try {
			return checkable(new URI(page + "#" + fragment));
		} catch (java.net.URISyntaxException e) {
			throw new InvalidInputException("That is not a web address Tau can open: " + e.getReason() + ".");
		}
	}

	/** {@code link}, when it is still short enough to check with its characters written out as codes. */
	private static URI checkable(URI link) {
		if (link.toString().length() > MAX_LINK) {
			throw new InvalidInputException("url is over " + MAX_LINK + " characters once written in plain ones, too long for the owner to check");
		}
		return link;
	}

	/** The text as it is copied: line breaks made plain, and none at the end, so one line pasted in a terminal waits for Enter. */
	static String copyable(String text) {
		String out = text.replace("\r\n", "\n").stripTrailing();
		if (HIDDEN.matcher(out).find()) {
			throw new InvalidInputException("text holds a character that doesn't show, so the owner couldn't check it. Write it out plainly");
		}
		if (PADDING.matcher(out).find()) {
			throw new InvalidInputException("text has a long gap of spaces or empty lines, which could push some of it out of the owner's sight. Close it up");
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
				boolean translated = b.length == 16 && b[0] == 0 && b[1] == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b;
				boolean shared = b.length == 4 && b[0] == 100 && (b[1] & 0xc0) == 64;
				return a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress()
					|| uniqueLocal || translated || shared;
			} catch (IllegalArgumentException e) {
				return true; // not an address a website would have
			}
		}
		return !h.contains(".") || h.matches(".*\\.(local|lan|home|internal|localdomain|fritz\\.box|home\\.arpa|ts\\.net)");
	}

	/** Text the card can show in full, and never a key: a card and its record stay in the Inbox. */
	private static String text(ACell input, AString field, int max) {
		if (!(RT.getIn(input, field) instanceof AString s) || s.toString().isBlank()) {
			throw new InvalidInputException(field + " is needed, as text");
		}
		String text = s.toString();
		if (text.length() > max) throw new InvalidInputException(field + " is over " + max + " characters, too long for the owner to check");
		noKey(text, field.toString());
		return text;
	}

	static void noKey(String text, String field) {
		if (KeyShapes.find(text) != null) {
			throw new InvalidInputException(field + " looks like it holds a key or token. Those stay in the secret store, where the owner copies them");
		}
	}
}
