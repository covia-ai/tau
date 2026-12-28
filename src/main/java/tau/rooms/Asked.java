package tau.rooms;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tau.Ids;

/**
 * Who was asked something by {@code @name} in a room and has not posted
 * since: worked out from the posts on every read, never stored
 * (docs/ROOMS.md, Asked by name). It says nothing about whether a post
 * answers; only that the one asked has or has not posted since.
 *
 * <p>Names resolve against one account, the one that owns the room: its
 * owner in person by user name, its agents by id, and its access tokens by
 * name, case ignored. A name that is none of these is unknown, and one that
 * is more than one is ambiguous; neither can ever be answered, so both are
 * told to whoever wrote them, in the post's own answer, and never counted as
 * waiting. A visitor is never named, so no name can match one.</p>
 */
public final class Asked {

	/** What an {@code @name} resolved to. */
	public enum Kind {
		OWNER("owner"), AGENT("agent"), OUTSIDE("outside"), UNKNOWN("unknown"), AMBIGUOUS("ambiguous");

		/** How the kind is written in an operation's output. */
		public final String word;

		Kind(String word) {
			this.word = word;
		}

		/** The kind written {@code word}; null when it is none. */
		public static Kind of(String word) {
			for (Kind k : values()) if (k.word.equals(word)) return k;
			return null;
		}

		/** Whether a post can ever answer to this name. */
		public boolean answerable() {
			return this == OWNER || this == AGENT || this == OUTSIDE;
		}
	}

	/** One name asked: as it resolved (its own spelling, or as written when it did not), the post that asked it, and what it is. */
	public record Ask(String name, long post, Kind kind) {
	}

	/**
	 * An {@code @}: at the start of the text or after whitespace or "(", so an
	 * email address asks nobody; the name ends at any character a name cannot
	 * hold, such as ".", ":" or ",".
	 */
	private static final Pattern MENTION = Pattern.compile("(?:^|(?<=[\\s(]))@([A-Za-z0-9_-]+)");

	/** The names one account answers to, by their lower-case form. */
	public static final class Names {
		private final String account;
		private final Map<String, List<Ask>> byName = new HashMap<>();

		private Names(String account) {
			this.account = account;
		}

		/**
		 * @param account the account's DID, such as {@code did:…:u:mike}
		 * @param agents  its agents' ids
		 * @param tokens  its access tokens' names
		 */
		public static Names of(String account, Collection<String> agents, Collection<String> tokens) {
			Names n = new Names(account);
			int u = account.lastIndexOf(":u:");
			if (u >= 0) n.add(account.substring(u + 3), Kind.OWNER);
			for (String a : agents) n.add(a, Kind.AGENT);
			for (String t : tokens) n.add(t, Kind.OUTSIDE);
			return n;
		}

		private void add(String name, Kind kind) {
			byName.computeIfAbsent(name.toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(new Ask(name, -1, kind));
		}

		/** What {@code written}, without its {@code @}, names, asked in post {@code n}. */
		Ask resolve(String written, long n) {
			List<Ask> found = byName.getOrDefault(written.toLowerCase(Locale.ROOT), List.of());
			if (found.isEmpty()) return new Ask(written, n, Kind.UNKNOWN);
			if (found.size() > 1) return new Ask(written, n, Kind.AMBIGUOUS);
			return new Ask(found.get(0).name(), n, found.get(0).kind());
		}

		/** Whether {@code p} was made by the one {@code a} names. */
		boolean madeBy(Rooms.Post p, Ask a) {
			String from = (p.from() == null) ? "" : p.from();
			return switch (a.kind()) {
				case OWNER -> p.via() == null && from.equals(account);
				case AGENT -> p.via() == null && a.name().equals(Ids.agentOf(account, from));
				// A token posts as whoever made it: the owner, or one of the owner's agents
				case OUTSIDE -> a.name().equals(p.via()) && (from.equals(account) || Ids.agentOf(account, from) != null);
				default -> false;
			};
		}
	}

	private Asked() {
	}

	/** The names {@code text} asks, without their {@code @}, each once, in the order written. */
	public static List<String> mentions(String text) {
		Set<String> out = new LinkedHashSet<>();
		if (text == null) return List.of();
		Matcher m = MENTION.matcher(text);
		// Taken as written: a stray character makes another name, which then shows as unknown
		while (m.find()) out.add(m.group(1));
		return List.copyOf(out);
	}

	/** What each name {@code post} asks resolves to, leaving out its own maker. */
	public static List<Ask> in(Rooms.Post post, Names names) {
		List<Ask> out = new ArrayList<>();
		for (String m : mentions(post.text())) {
			Ask a = names.resolve(m, post.n());
			if (!names.madeBy(post, a)) out.add(a);
		}
		return out;
	}

	/**
	 * Every name asked in {@code posts} (oldest first) that has not posted
	 * since it was first asked, with the post that asked it, oldest ask
	 * first. A name no post can answer to is left out: {@link #in} tells
	 * whoever wrote it, once.
	 */
	public static List<Ask> waiting(List<Rooms.Post> posts, Names names) {
		Map<String, Ask> open = new LinkedHashMap<>();
		for (Rooms.Post p : posts) {
			open.values().removeIf(a -> names.madeBy(p, a));
			for (Ask a : in(p, names)) {
				if (a.kind().answerable()) open.putIfAbsent(a.name().toLowerCase(Locale.ROOT), a);
			}
		}
		return List.copyOf(open.values());
	}
}
