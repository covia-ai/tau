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
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.grid.hitl.Hitl;
import covia.venue.Engine;
import covia.venue.RequestContext;
import covia.venue.RouteText;
import covia.venue.User;

/**
 * Tau's own Inbox asks, whose answer something in the running app waits on
 * (docs/INBOX.md, "After a restart"): the web gateway's cards, the change
 * gate's and the gods' bridge approvals. Each is marked in its request's
 * input with which it is, so a later launch can tell them from the asks agents
 * make themselves, whose answers Covia carries back to their sessions on its
 * own. News that needs no answer is a notice ({@link Notifications}).
 *
 * <p>The venue keeps an open request and its job across a restart, but the
 * waiter is gone with the process that raised it. A launch therefore closes
 * the leftovers whose waiting call has ended, keeping the record with a line
 * saying why ({@link #closeLeftovers}). Sign-in asked this way before it had
 * notices, and turns what it finds open into one
 * ({@code tau.connections.signin.Notices}).</p>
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

	/**
	 * The second, optional question of a change's card: whether the agent may
	 * make such changes in that place from now on without asking.
	 */
	public static final String ALWAYS = "always";

	/**
	 * The one question of a card that shows exactly what a yes does, a link or
	 * a text ({@link DesktopOperations}): its prompt is that, character for character.
	 */
	public static final String EXACT = "tau-exact";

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
			if (!raisedByTau(record)) return null;
			String k = marked(KIND.toString());
			return (k != null) ? k : unmarked(record);
		}

		/** A value the mark records, or null when there is none or Tau didn't raise the request. */
		public String marked(String key) {
			if (!raisedByTau(record)) return null;
			ACell v = RT.getIn(job, Fields.INPUT, MARK, key);
			return (v instanceof AString s) ? s.toString() : null;
		}

		public String title() {
			ACell t = record.get(Hitl.TITLE);
			return (t instanceof AString s) ? s.toString() : null;
		}
	}

	/** The adapter's name on a route step Tau writes, and the field of the one that says a request is Tau's own. */
	private static final AString TAU = Strings.intern("brightside"), OWN = Strings.intern("ownAsk");

	/**
	 * {@code as}, to raise one of Tau's own asks: the last step of its route
	 * says so. Covia keeps the route on the request and no caller writes it,
	 * where the {@link #MARK} is part of the input anyone gives.
	 */
	static RequestContext raising(RequestContext as) {
		return as.via(TAU, Maps.of(OWN, CVMBool.TRUE), RouteText.of("asked by Tau itself"));
	}

	/**
	 * Whether Tau raised the request {@code record} is of: its route says so
	 * ({@link #raising}), or, for one an earlier Tau left, it has no chat and
	 * nothing but a direct start in this process for a route, where whatever
	 * an agent, a token or a login asks for has a step that carried it.
	 */
	private static boolean raisedByTau(AMap<AString, ACell> record) {
		AVector<ACell> route = RT.ensureVector(record.get(Fields.ROUTE));
		if (route != null && !route.isEmpty()) {
			ACell last = route.get(route.count() - 1);
			if (TAU.equals(RT.getIn(last, Fields.VIA)) && CVMBool.TRUE.equals(RT.getIn(last, OWN))) return true;
			if (route.count() > 1 || !CVMBool.TRUE.equals(RT.getIn(last, RequestContext.ROUTE_DIRECT))) return false;
		}
		return record.get(Fields.SESSION_ID) == null;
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
			return null; // a note from before Tau had notices: nothing waits on its "Got it"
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
