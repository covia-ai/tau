package tau.rooms;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;

import convex.core.data.ACell;
import convex.core.data.Blob;
import convex.core.data.Index;
import convex.core.lang.RT;

/**
 * Which new posts are worth a notification, and when: only in rooms you or your
 * agents own or you have posted in yourself, never your own posts, and for each
 * room at most once a minute, grouped ("12 new posts in standup"). What a
 * minute holds back falls due at its end ({@link #heldUntil}), so its owner
 * releases it then without waiting for another post.
 */
public final class Notices {

	/** At most one notification per room in this long. */
	public static final long EVERY_MILLIS = 60_000;

	/** A grouped notification: how many new posts in a room, and who made them, by name. */
	public record Notice(String room, String name, int posts, List<String> from) {

		/** The notification's text, plain: "3 new posts in release · from relay (via release-bot) and scout". */
		public String text() {
			String count = posts == 1 ? "1 new post" : posts + " new posts";
			return count + " in " + name + (from.isEmpty() ? "" : " · from " + names(from));
		}

		private static String names(List<String> from) {
			if (from.size() == 1) return from.get(0);
			if (from.size() == 2) return from.get(0) + " and " + from.get(1);
			return String.join(", ", from.subList(0, from.size() - 1)) + ", and " + from.get(from.size() - 1);
		}
	}

	private final String you;
	private final String venue;
	private final Map<String, Index<Blob, ACell>> seen = new HashMap<>();
	/** New posts waiting to be told, by room. */
	private final Map<String, Pending> pending = new LinkedHashMap<>();
	/** When each room was last told. */
	private final Map<String, Long> told = new HashMap<>();
	private boolean primed;

	private static final class Pending {
		String name;
		int posts;
		final Set<String> from = new LinkedHashSet<>();
	}

	public Notices(String you, String venue) {
		this.you = you;
		this.venue = venue;
	}

	/**
	 * Takes the rooms view as it now stands and returns the notifications due
	 * at {@code now}. The first view only marks where each room is, so posts
	 * already there are never news, and a view older than one already taken
	 * moves nothing back, so no post is news twice.
	 */
	public List<Notice> offer(ACell view, long now) {
		if (view == null) return List.of();
		var active = new java.util.HashSet<String>();
		for (Rooms.Room r : Rooms.rooms(view)) {
			String id = r.id();
			active.add(id);
			var posts = Rooms.posts(view, id);
			var last = seen.getOrDefault(id, Index.none());
			if (pending.containsKey(id)) pending.get(id).name = r.name();
			if (posts.count() < last.count()) continue;
			seen.put(id, posts);
			if (!primed || last.equals(posts)) continue;
			if (!r.belongsTo(you) && posts.values().stream().noneMatch(p ->
				you.equals(String.valueOf(RT.getIn(p, "from"))) && RT.getIn(p, "via") == null)) continue;
			last.visitDifferences(posts, null, (old, added) -> {
				if (old != null || added == null) return;
				Rooms.Post p = Rooms.post(RT.ensureMap(added.getValue()));
				Who w = Who.of(p, you, venue);
				if (w.kind() == Who.Kind.YOU) return;
				Pending q = pending.computeIfAbsent(id, k -> new Pending());
				q.name = r.name();
				q.posts++;
				q.from.add(w.name());
			});
		}
		seen.keySet().retainAll(active);
		pending.keySet().retainAll(active);
		told.keySet().retainAll(active);
		primed = true;
		return due(now);
	}

	/** The notifications due at {@code now}: each room with news, if it was not told in the last minute. */
	public List<Notice> due(long now) {
		List<Notice> out = new ArrayList<>();
		for (var it = pending.entrySet().iterator(); it.hasNext();) {
			var e = it.next();
			Long last = told.get(e.getKey());
			if (last != null && now - last < EVERY_MILLIS) continue;
			out.add(new Notice(e.getKey(), e.getValue().name, e.getValue().posts, List.copyOf(e.getValue().from)));
			told.put(e.getKey(), now);
			it.remove();
		}
		return out;
	}

	/**
	 * When the next held notification falls due, for a release that needs no
	 * further post: the earliest end of a minute among rooms with news not yet
	 * told; empty when nothing is held.
	 */
	public OptionalLong heldUntil() {
		OptionalLong at = OptionalLong.empty();
		for (String room : pending.keySet()) {
			Long last = told.get(room);
			long due = (last == null) ? 0 : last + EVERY_MILLIS;
			if (at.isEmpty() || due < at.getAsLong()) at = OptionalLong.of(due);
		}
		return at;
	}
}
