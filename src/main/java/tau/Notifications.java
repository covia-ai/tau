package tau;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import covia.adapter.HITLAdapter;
import covia.adapter.notify.NotificationAdapter;
import covia.api.Fields;
import covia.grid.Principals;
import covia.venue.Engine;
import covia.venue.RequestContext;
import covia.venue.VenueState;

/**
 * The owner's notices (docs/NOTIFICATIONS.md): news that nothing waits on, as
 * Covia's {@code notify} adapter keeps it. An agent of the owner's sends its
 * own with {@code notify:send}; Tau raises the ones here, whose {@link Kind}
 * says how loudly the owner is told and how the notice ends. A request put to
 * the owner is the {@link Inbox}'s, and the notification Covia sends about one
 * is read here only for whether the owner has seen it.
 */
public final class Notifications {

	private static final Logger log = LoggerFactory.getLogger(Notifications.class);

	/** What a notice is, which decides the alert and how it ends. Only Tau's own notices are anything but {@link #NEWS}. */
	public enum Kind {
		/** Something was done, or found, for the owner's security: told at once, and pinned until they press Seen. */
		SECURITY("tau.security"),
		/** Something is stopped until the owner puts it right: told once, and withdrawn by whatever raised it. */
		FIX("tau.fix"),
		/** Ordinary news. */
		NEWS("tau.news"),
		/** Something small the owner may want to know: it waits in the Inbox and is never announced. */
		QUIET("tau.quiet");

		final AString type;

		Kind(String type) {
			this.type = Strings.intern(type);
		}

		static Kind of(String type) {
			for (Kind k : values()) if (k.type.toString().equals(type)) return k;
			return NEWS;
		}
	}

	/** Who a notice is from, by the principal the venue recorded and never by what it says. */
	public enum Sender {
		/** Tau itself, about something it did or found. */
		TAU,
		/** One of the gods, in its own words. */
		GOD,
		/** An agent of the account whose inbox it is in. */
		AGENT,
		/**
		 * That account itself, though not in Tau's window, which sends none:
		 * through an access token, a login or a schedule. The venue doesn't
		 * record which.
		 */
		OWNER,
		/** Anything else the owner follows. */
		OTHER
	}

	/** In a notice's data: the place in Tau it is about, as an address (docs/NAVIGATION.md). */
	public static final AString PLACE = Strings.intern("place");
	/** In a notice's data: the words on the button that opens {@link #PLACE}. */
	public static final AString ACTION = Strings.intern("action");
	/** In a notice's data: an agent's reason, quoted as its own words apart from the facts. */
	public static final AString REASON = Strings.intern("reason");
	/** In a notice's data: the connection whose sign-in its button starts. */
	public static final AString CONNECTION = Strings.intern("connection");
	/** In a notice's data: the web page its button opens in the browser. */
	public static final AString LINK = Strings.intern("link");

	/** How long a notice stays after the owner has read it. */
	static final long KEEP_READ_MILLIS = TimeUnit.DAYS.toMillis(30);

	private static final String OP_READ = "v/ops/notify/mark-read", OP_ARCHIVE = "v/ops/notify/archive";
	private static final AString IDS = Strings.intern("ids");
	/** Covia's field for when a notification's event happened, where that is not when it was published. */
	private static final AString OCCURRED = Strings.intern("occurredAt");
	/** The most bytes a notification's key and description take. */
	private static final int MAX_KEY = 256, MAX_TEXT = 4096;
	/** The most ids one call takes. */
	private static final int PAGE = 100;

	/**
	 * One notice in an inbox. {@code from} is the DID of whoever's words it
	 * holds, and {@code sender} what that is; {@code place}, {@code action},
	 * {@code connection} and {@code link} are Tau's alone, since nobody else's say-so opens
	 * anything. {@code owner} is the DID whose inbox holds it. {@code created}
	 * is when it arrived, and {@code occurred} when its sender says what it
	 * tells of happened or was due, or 0 when they gave no other time.
	 */
	public record Notice(String id, String owner, Sender sender, String from, Kind kind, String title, String text, String reason,
			String place, String action, String connection, String link, long created, boolean read, long occurred) {

		/** How much earlier than its arrival a notice's own time must be to be worth showing. */
		static final long LATE_MILLIS = TimeUnit.MINUTES.toMillis(1);

		/** A notice with no time of its own but its arrival. */
		public Notice(String id, String owner, Sender sender, String from, Kind kind, String title, String text, String reason,
				String place, String action, String connection, String link, long created, boolean read) {
			this(id, owner, sender, from, kind, title, text, reason, place, action, connection, link, created, read, 0);
		}

		/**
		 * When what it tells of happened or was due, where that is well before it
		 * arrived, as a reminder's is that came due while Tau was closed; else 0.
		 * A time after its arrival is the sender's mistake and tells nothing.
		 */
		public long earlier() {
			return (occurred > 0 && created - occurred >= LATE_MILLIS) ? occurred : 0;
		}

		/** The id of the agent or god it is from, or null for anything else. */
		public String agent() {
			return (sender == Sender.AGENT || sender == Sender.GOD) ? Principals.agentIdOf(Strings.create(from)).toString() : null;
		}

		/** Still to be dealt with: a security notice until it is marked as seen, any other until it is read. */
		public boolean unread() {
			return !read;
		}
	}

	/**
	 * What the inboxes hold: the notices, and the unread notifications Covia
	 * sent about requests: the ids of requests that expired unanswered, and the
	 * notifications to mark as read once the requests have been on view.
	 */
	public record Snapshot(List<Notice> notices, Set<String> expired, List<Told> requests) {
		public static final Snapshot NONE = new Snapshot(List.of(), Set.of(), List.of());

		/** Unread notices of {@code kind}, or of any kind when null. */
		public int unread(Kind kind) {
			return (int) notices.stream().filter(n -> n.unread() && (kind == null || n.kind() == kind)).count();
		}
	}

	/** A notification in the inbox of {@code owner}. */
	public record Told(String id, String owner) {
	}

	private Notifications() {
	}

	/**
	 * The notices of one owner's view: theirs and the operator's. {@link #read}
	 * is the adapter's stored value, which changes when any notification does
	 * and costs nothing to compare; {@link #project} reads what each principal
	 * may see of it.
	 */
	public static final class Source {
		private final Engine engine;
		private final String owner, operator;

		public Source(Engine engine, String owner, String operator) {
			this.engine = java.util.Objects.requireNonNull(engine);
			this.owner = java.util.Objects.requireNonNull(owner);
			this.operator = java.util.Objects.requireNonNull(operator);
		}

		public ACell read() {
			return adapter(engine) == null ? null : engine.adapterState(NotificationAdapter.ADAPTER).get();
		}

		public Snapshot project() {
			NotificationAdapter adapter = adapter(engine);
			if (adapter == null) return Snapshot.NONE;
			List<Notice> notices = new ArrayList<>();
			Set<String> expired = new java.util.HashSet<>();
			List<Told> requests = new ArrayList<>();
			for (String did : owners()) {
				String tau = tau(engine).principal().toString();
				String hitl = engine.getAdapter(HITLAdapter.NAME).principal().toString();
				for (ACell item : adapter.outstanding(Strings.create(did))) {
					String source = str(RT.getIn(item, Fields.SOURCE, Fields.PRINCIPAL));
					if (!hitl.equals(source)) {
						notices.add(notice(engine, item, did, source, tau.equals(source)));
					} else if (!isRead(item)) {
						requests.add(new Told(str(RT.getIn(item, Fields.ID)), did));
						if (HITLAdapter.NOTIFY_EXPIRED.equals(RT.getIn(item, Fields.TYPE))) {
							expired.add(did + "/" + str(RT.getIn(item, Fields.DATA, Fields.ID)));
						}
					}
				}
			}
			// Within a millisecond the id decides: the venue counts up in it.
			notices.sort(Comparator.comparingLong(Notice::created).thenComparing(Notice::id).reversed());
			return new Snapshot(List.copyOf(notices), Set.copyOf(expired), List.copyOf(requests));
		}

		private List<String> owners() {
			return owner.equals(operator) ? List.of(owner) : List.of(owner, operator);
		}

		/**
		 * Clears the news read more than {@link #KEEP_READ_MILLIS} before
		 * {@code now}. A security notice stays as the record of what was done,
		 * and one about something to fix until it is fixed.
		 */
		public CompletableFuture<Void> tidy(long now) {
			NotificationAdapter adapter = adapter(engine);
			if (adapter == null) return CompletableFuture.completedFuture(null);
			String tau = tau(engine).principal().toString();
			List<Told> old = new ArrayList<>();
			for (String did : owners()) {
				for (ACell item : adapter.outstanding(Strings.create(did))) {
					Kind kind = tau.equals(str(RT.getIn(item, Fields.SOURCE, Fields.PRINCIPAL)))
						? Kind.of(str(RT.getIn(item, Fields.TYPE))) : Kind.NEWS;
					if (kind != Kind.SECURITY && kind != Kind.FIX && RT.getIn(item, "delivery", "readAt") instanceof CVMLong at
						&& now - at.longValue() > KEEP_READ_MILLIS) old.add(new Told(str(RT.getIn(item, Fields.ID)), did));
				}
			}
			return each(engine, OP_ARCHIVE, old);
		}
	}

	private static Notice notice(Engine engine, ACell item, String owner, String source, boolean ours) {
		ACell data = RT.getIn(item, Fields.DATA);
		Kind kind = ours ? Kind.of(str(RT.getIn(item, Fields.TYPE))) : Kind.NEWS;
		// Tau's own notice names someone else only when it holds their words, as Thor's warnings do.
		String by = ours ? str(RT.getIn(item, NotificationAdapter.ACTOR)) : source;
		return new Notice(str(RT.getIn(item, Fields.ID)), owner,
			(by == null) ? Sender.TAU : sender(engine, by, owner), (by == null) ? source : by, kind,
			str(RT.getIn(item, Fields.NAME)), str(RT.getIn(item, Fields.DESCRIPTION)),
			ours ? str(RT.getIn(data, REASON)) : null, ours ? str(RT.getIn(data, PLACE)) : null,
			ours ? str(RT.getIn(data, ACTION)) : null, ours ? str(RT.getIn(data, CONNECTION)) : null,
			ours ? str(RT.getIn(data, LINK)) : null,
			RT.getIn(item, Fields.CREATED) instanceof CVMLong at ? at.longValue() : 0, isRead(item),
			RT.getIn(item, OCCURRED) instanceof CVMLong then ? then.longValue() : 0);
	}

	/** What {@code from}, which is not Tau, is to the account {@code owner}. */
	private static Sender sender(Engine engine, String from, String owner) {
		AString did = Strings.create(from);
		if (!Principals.isAgentDID(did)) return from.equals(owner) ? Sender.OWNER : Sender.OTHER;
		String whose = Principals.userOf(did).toString();
		if (whose.equals(engine.getDIDString().toString()) && Gods.byId(Principals.agentIdOf(did).toString()) != null) return Sender.GOD;
		return whose.equals(owner) ? Sender.AGENT : Sender.OTHER;
	}

	private static boolean isRead(ACell item) {
		return RT.getIn(item, "delivery", "readAt") != null;
	}

	// ------------------------------------------------------------------
	// Raising and withdrawing: Tau's own notices
	// ------------------------------------------------------------------

	/**
	 * One of Tau's own notices. Newer news of the same matter takes over its
	 * {@code key}; one with no key stands by itself, as each act taken for the
	 * owner does. {@code by} is the agent whose words it holds, or null.
	 */
	public record Raise(Kind kind, String key, String title, String text, AMap<AString, ACell> data, AString by) {
		public Raise(Kind kind, String key, String title, String text) {
			this(kind, key, title, text, Maps.empty(), null);
		}

		public Raise with(AString field, String value) {
			return (value == null) ? this : new Raise(kind, key, title, text, data.assoc(field, Strings.create(value)), by);
		}

		public Raise by(AString agent) {
			return new Raise(kind, key, title, text, data, agent);
		}
	}

	/**
	 * Tells {@code did}, in {@code venue}'s transaction. The same news again is
	 * the same notice; newer news under the same key takes its place, unread.
	 * Returns false on a venue without notifications, or for a principal that
	 * can have none.
	 */
	public static boolean raise(Engine engine, VenueState venue, String did, Raise notice) {
		NotificationAdapter adapter = adapter(engine);
		TauAdapter tau = tau(engine);
		AString to = Strings.create(did);
		if (adapter == null || tau == null || !adapter.mayReceive(to, tau, null, to)) return false;
		AMap<AString, ACell> fields = Maps.of(
			Fields.TYPE, notice.kind().type,
			Fields.NAME, NotificationAdapter.fitName(Strings.create(notice.title())));
		if (notice.key() != null) fields = fields.assoc(Fields.KEY, key(notice.key()));
		if (notice.by() != null) fields = fields.assoc(NotificationAdapter.ACTOR, notice.by());
		if (notice.text() != null) fields = fields.assoc(Fields.DESCRIPTION, Strings.create(fit(notice.text())));
		if (!notice.data().isEmpty()) fields = fields.assoc(Fields.DATA, notice.data());
		adapter.publish(venue, tau, null, to, fields, Set.of(to), notice.key() != null);
		return true;
	}

	/** As above, in a transaction of its own. */
	public static boolean raise(Engine engine, String did, Raise notice) {
		return engine.getVenueState().transact(venue -> raise(engine, venue, did, notice));
	}

	/**
	 * Tells {@code owner} of something already done without asking them, so a
	 * notice that can't be raised undoes nothing: it is logged, and false says so.
	 */
	static boolean told(Engine engine, AString owner, Raise notice) {
		try {
			return raise(engine, owner.toString(), notice);
		} catch (RuntimeException e) {
			log.warn("Could not tell the owner \"{}\": {}", notice.title(), e.toString());
			return false;
		}
	}

	/** Takes back Tau's notice under {@code key}, when what it said has been put right. True when there was one. */
	public static boolean withdraw(Engine engine, String did, String key) {
		NotificationAdapter adapter = adapter(engine);
		TauAdapter tau = tau(engine);
		if (adapter == null || tau == null) return false;
		return engine.getVenueState().transact(venue ->
			adapter.withdraw(venue, tau, null, Strings.create(did), key(key)) != null);
	}

	/** {@code key} as the adapter takes it: one too long, as when it names something an agent chose, by its hash. */
	private static AString key(String key) {
		AString k = Strings.create(key);
		return (k.count() <= MAX_KEY) ? k : Strings.create(k.getHash().toHexString());
	}

	/** {@code text} within what a notification holds, cut with an ellipsis when it is longer. */
	private static String fit(String text) {
		byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
		if (utf8.length <= MAX_TEXT) return text;
		int end = MAX_TEXT - 3; // the ellipsis takes three
		while ((utf8[end] & 0xC0) == 0x80) end--; // never inside a character
		return new String(utf8, 0, end, StandardCharsets.UTF_8) + "…";
	}

	// ------------------------------------------------------------------
	// Reading: the owner's own acts, through Covia's operations
	// ------------------------------------------------------------------

	/** Marks notifications as read, each as the principal whose inbox it is in. */
	public static CompletableFuture<Void> markRead(Engine engine, List<Told> told) {
		return each(engine, OP_READ, told);
	}

	/** Covia's operation, as the inbox's owner, with no job kept: reading leaves no trace in their Jobs. */
	private static CompletableFuture<Void> each(Engine engine, String operation, List<Told> told) {
		List<CompletableFuture<?>> calls = new ArrayList<>();
		java.util.Map<String, AVector<ACell>> byOwner = new java.util.LinkedHashMap<>();
		for (Told t : told) byOwner.merge(t.owner(), Vectors.of(Strings.create(t.id())), AVector::concat);
		byOwner.forEach((did, ids) -> {
			for (long from = 0; from < ids.count(); from += PAGE) {
				ACell input = Maps.of(IDS, ids.slice(from, Math.min(from + PAGE, ids.count())));
				calls.add(engine.jobs().invokeInternal(operation, input, RequestContext.of(Strings.create(did)))
					.whenComplete((done, failed) -> {
						if (failed != null) log.warn("Couldn't run {} on the Inbox: {}", operation, failed.toString());
					}));
			}
		});
		return CompletableFuture.allOf(calls.toArray(CompletableFuture[]::new));
	}

	private static NotificationAdapter adapter(Engine engine) {
		return engine.getAdapter(NotificationAdapter.ADAPTER) instanceof NotificationAdapter a
			&& engine.adapterFailure(NotificationAdapter.ADAPTER) == null && tau(engine) != null ? a : null;
	}

	private static TauAdapter tau(Engine engine) {
		return engine.getAdapter(TauAdapter.NAME) instanceof TauAdapter a ? a : null;
	}

	private static String str(ACell cell) {
		return (cell instanceof AString s) ? s.toString() : null;
	}
}
