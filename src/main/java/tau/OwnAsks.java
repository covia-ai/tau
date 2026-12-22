package tau;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Blob;
import convex.core.data.Index;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.grid.hitl.Hitl;
import covia.venue.Engine;
import covia.venue.User;

/**
 * Tau's own Inbox asks, whose answer something in the running app waits on
 * (docs/INBOX.md, "After a restart"): the web gateway's cards, the change
 * gate's and the gods' bridge approvals, and sign-in's "Sign in again"
 * notice. Each is marked in its request's input with which it is, so a later
 * launch can tell them from the asks agents make themselves, whose answers
 * Covia carries back to their sessions on its own.
 *
 * <p>The venue keeps an open request and its job across a restart, but the
 * waiter is gone with the process that raised it. A launch therefore closes
 * the leftovers whose waiting call has ended, keeping the record with a line
 * saying why ({@link #closeLeftovers}), and sign-in takes its notices up again
 * from what they record ({@code tau.connections.signin.Notices}).</p>
 */
public final class OwnAsks {

	private static final Logger log = LoggerFactory.getLogger(OwnAsks.class);

	/** The field of a request's input that marks it as one of Tau's own asks. */
	public static final AString MARK = Strings.intern("tau");
	static final AString KIND = Strings.intern("kind");
	/** Beside the kind: true when only the owner's own yes in Tau's window counts ({@link Approvals}). */
	static final AString IN_TAU = Strings.intern("inTau");

	/** Which of Tau's own asks a request is. */
	public static final String WEB = "web", CHANGE = "change", APPROVAL = "approval", SIGNIN = "signin";
	/** A notice of something done for the owner without asking ({@link #tell}): nothing waits on it, so it outlives a restart. */
	public static final String SECURITY = "security";

	/**
	 * The second, optional question of a change's card: whether the agent may
	 * make such changes in that place from now on without asking.
	 */
	public static final String ALWAYS = "always";

	/** The line a leftover ask is closed with when the call waiting on it ended with the last run. */
	public static final String RESTARTED = "No longer needed: Tau restarted after this was asked, so the request "
		+ "waiting for the answer has ended and nothing was done. If it is still wanted, it will be asked again.";

	/** The words that end the change gate's and the bridge's descriptions, for asks raised before they were marked. */
	static final String APPROVE_ENDING = "Nothing changes until you approve.";

	private OwnAsks() {
	}

	/** {@code request} marked as Tau's own ask of {@code kind}, with {@code extra} key and value pairs. */
	public static ACell mark(ACell request, String kind, String... extra) {
		AMap<AString, ACell> m = Maps.of(KIND, Strings.create(kind));
		for (int i = 0; i + 1 < extra.length; i += 2) {
			if (extra[i + 1] != null) m = m.assoc(Strings.create(extra[i]), Strings.create(extra[i + 1]));
		}
		return RT.assocIn(request, m, MARK);
	}

	/** {@code request} marked as Tau's own approval card of {@code kind}, one the owner approves in Tau's window when {@code inTau}. */
	static ACell mark(ACell request, String kind, boolean inTau) {
		ACell marked = mark(request, kind);
		return inTau ? RT.assocIn(marked, convex.core.data.prim.CVMBool.TRUE, MARK, IN_TAU) : marked;
	}

	/**
	 * One open request in an inbox: whose inbox, its id, its record, and its
	 * job's data (null when the job is not there).
	 */
	public record Open(AString inbox, Blob id, AMap<AString, ACell> record, AMap<AString, ACell> job) {

		/** Which of Tau's own asks this is, or null for anyone else's. */
		public String kind() {
			String k = marked(KIND.toString());
			return (k != null) ? k : unmarked(record);
		}

		/** A value the mark records, or null. */
		public String marked(String key) {
			ACell v = RT.getIn(job, Fields.INPUT, MARK, key);
			return (v instanceof AString s) ? s.toString() : null;
		}

		public String title() {
			ACell t = record.get(Hitl.TITLE);
			return (t instanceof AString s) ? s.toString() : null;
		}
	}

	/**
	 * Which of Tau's own asks an unmarked record is, from its shape alone, or
	 * null: one made before asks carried the mark, or a web card, which is
	 * known by its question. Only shapes no agent's own ask takes count: an
	 * agent asks from a session, which these never do.
	 */
	static String unmarked(AMap<AString, ACell> record) {
		AVector<ACell> asks = RT.ensureVector(record.get(Hitl.ASKS));
		if (asks == null || asks.count() != 1) return null;
		ACell ask = asks.get(0);
		String id = str(RT.getIn(ask, Hitl.ID));
		if (WebGateway.ASK.equals(id)) {
			AVector<ACell> options = RT.ensureVector(RT.getIn(ask, Hitl.OPTIONS));
			if (options == null) return null;
			for (ACell o : options) if (WebGateway.ONCE.equals(str(RT.getIn(o, Hitl.ID)))) return WEB;
			return null; // a note: "Got it" needs nothing to wait on it
		}
		if (record.get(Fields.SESSION_ID) != null || !Hitl.APPROVAL.equals(RT.getIn(ask, Hitl.TYPE))) return null;
		if ("signin".equals(id)) return SIGNIN;
		String description = str(record.get(Hitl.DESCRIPTION));
		if ("ok".equals(id) && description != null && description.endsWith(APPROVE_ENDING)) return CHANGE;
		return null;
	}

	/** The open requests in {@code did}'s inbox, oldest first. */
	public static List<Open> open(Engine engine, AString did) {
		List<Open> out = new ArrayList<>();
		User user = engine.getVenueState().users().user(did);
		if (user == null) return out;
		Index<Blob, AMap<AString, ACell>> all = user.inbox().getAll();
		for (long i = 0; i < all.count(); i++) {
			var e = all.entryAt(i);
			AMap<AString, ACell> record = e.getValue();
			if (record == null || !Hitl.OPEN.equals(record.get(Hitl.STATUS))) continue;
			Blob id = e.getKey();
			out.add(new Open(did, id, record, job(engine, user, id)));
		}
		return out;
	}

	/**
	 * Request {@code id}'s job: the live one, else its stored record, which
	 * Tau's own asks keep in the account whose inbox they are in (the owner
	 * asking, or an agent asking its own user). Null when neither is there.
	 */
	private static AMap<AString, ACell> job(Engine engine, User inbox, Blob id) {
		AMap<AString, ACell> live = engine.jobs().getJobData(id);
		if (live != null) return live;
		try {
			return inbox.jobs().getRecord(id);
		} catch (RuntimeException e) {
			return null;
		}
	}

	/** Every open request that is one of Tau's own asks of a kind in {@code kinds}, in every inbox on the venue. */
	public static List<Open> own(Engine engine, String... kinds) {
		List<Open> out = new ArrayList<>();
		AMap<AString, ACell> users = engine.getVenueState().users().getAll();
		if (users == null) return out;
		for (long i = 0; i < users.count(); i++) {
			if (!(users.entryAt(i).getKey() instanceof AString did)) continue;
			for (Open o : open(engine, did)) {
				String k = o.kind();
				for (String want : kinds) if (want.equals(k)) out.add(o);
			}
		}
		return out;
	}

	/**
	 * The leftovers a launch closes: Tau's own asks open before this launch
	 * whose waiting call cannot outlive the process that raised it. Read in
	 * Covia's pre-start hook, before the venue restores any job or agent, so
	 * nothing raised by this launch is among them.
	 */
	static List<Open> leftovers(Engine engine) {
		return own(engine, WEB, CHANGE, APPROVAL);
	}

	/** Closes each of {@code leftovers} that is still open, keeping its record with {@link #RESTARTED}. */
	static int closeLeftovers(Engine engine, List<Open> leftovers) {
		int n = 0;
		for (Open o : leftovers) {
			try {
				if (close(engine, o.inbox(), o.id(), RESTARTED)) n++;
			} catch (RuntimeException e) {
				log.warn("Couldn't close the leftover Inbox request {}: {}", o.id().toHexString(), e.toString());
			}
		}
		if (n > 0) log.info("Closed {} Inbox request(s) left waiting by the last run", n);
		return n;
	}

	/** How long a notice stands unanswered, in seconds: 30 days, as the owner may be away. */
	static final long NOTICE_SECONDS = 30L * 24 * 3600;

	/**
	 * Puts a notice of something done for {@code owner} without asking in their
	 * Inbox, with nothing to answer but that they have seen it. What it tells of
	 * is already done, so a notice that can't be raised is logged, and false
	 * says so.
	 */
	static boolean tell(Engine engine, AString owner, String title, String description) {
		ACell notice = mark(Hitl.request(title).description(description)
			.ask(Hitl.choice(WebGateway.ASK, "Nothing is waiting on you.").option(WebGateway.SEEN, "Got it"))
			.timeout(NOTICE_SECONDS).build(), SECURITY);
		try {
			covia.grid.Job job = engine.jobs().invokeOperation(ChangeGate.OP_HITL_REQUEST, notice, covia.venue.RequestContext.of(owner));
			return !job.isFinished() || job.isComplete();
		} catch (RuntimeException e) {
			log.warn("Could not tell the owner \"{}\": {}", title, e.toString());
			return false;
		}
	}

	/**
	 * Closes one of Tau's own open asks as no longer needed: its record is
	 * resolved as withdrawn with {@code reason} as the line it keeps, and its
	 * job, when there is one, is cancelled with the same reason. True when it
	 * was open.
	 */
	public static boolean close(Engine engine, AString inbox, Blob id, String reason) {
		User user = engine.getVenueState().users().user(inbox);
		boolean closed = user != null
			&& user.inbox().request(id).resolve(Hitl.CANCELLED, Maps.of(Hitl.COMMENT, Strings.create(reason)));
		engine.jobs().cancelJob(id, reason);
		return closed;
	}

	private static String str(ACell c) {
		return (c instanceof AString s) ? s.toString() : null;
	}
}
