package tau;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.exception.AuthException;
import covia.grid.Job;
import covia.grid.hitl.Hitl;
import covia.venue.Engine;
import covia.venue.RequestContext;

/**
 * The owner's yes before a god's bridge runs a call that widens access
 * (tau#28, F36): adding a user, or issuing a grant signed as the venue. The
 * god raises an approval in the owner's Inbox and the call waits for the
 * answer. Approved, it runs; declined, withdrawn or expired, it is refused
 * and nothing is created. Enforced in the bridge, so no prompt can talk past
 * it. Covia's administration check doesn't yet run a gate on a gated admin
 * cap (covia#744), which is why the bridge asks rather than the cap.
 */
final class OwnerApproval {

	private static final Logger log = LoggerFactory.getLogger(OwnerApproval.class);

	static final String OP_HITL_REQUEST = "v/ops/hitl/request";

	/** How long a request stands unanswered before it expires and the call is refused. */
	static final long EXPIRES_SECONDS = 24L * 3600;

	private OwnerApproval() {
	}

	/**
	 * Asks the owner, as {@code asker}, whether {@code operation} may run with
	 * {@code input}; completes once they answer yes, and fails otherwise.
	 */
	static CompletableFuture<Void> ask(Engine engine, RequestContext asker, String who, String operation, ACell input) {
		String title = title(operation, input);
		ACell request = Hitl.request(title)
			.description(who + " wants to " + lower(title) + " (" + operation + ")." + grants(operation, input)
				+ " Nothing changes until you approve.")
			.ask(Hitl.approval("ok", "Allow it?"))
			.timeout(EXPIRES_SECONDS)
			.build();
		request = OwnAsks.mark(request, OwnAsks.APPROVAL);
		log.info("{} asks the owner: {}", who, title);
		Job job = engine.jobs().invokeOperation(OP_HITL_REQUEST, request, asker);
		return job.future().handle((out, failed) -> {
			if (failed == null && approves(out)) return null;
			// Its record can say complete a moment before the answer is published: read the output too.
			if (failed != null && job.isComplete() && approves(job.getData().get(Fields.OUTPUT))) return null;
			throw new AuthException("The owner did not approve: " + lower(title) + ". Nothing was changed.");
		});
	}

	/** The card's title: what the call would do, in the owner's words. */
	static String title(String operation, ACell input) {
		if (operation.contains("/ucan/")) return "Issue a grant to " + audience(input) + "?";
		if (operation.contains("/user/")) return "Add the user " + user(input) + "?";
		return "Run " + operation + "?";
	}

	/** The user a user operation names, by its DID's last part where it has one. */
	static String user(ACell input) {
		for (String k : new String[] { "did", "id", "name", "user" }) {
			String v = str(RT.getIn(input, k));
			if (v != null) {
				int u = v.lastIndexOf(":u:");
				return (u >= 0) ? v.substring(u + 3) : v;
			}
		}
		return "a new user";
	}

	/** Who a grant is for, as {@code ucan/issue} names them, or "someone" when it doesn't. */
	static String audience(ACell input) {
		for (String k : new String[] { "aud", "audience", "to" }) {
			String v = str(RT.getIn(input, k));
			if (v != null) return v;
		}
		return "someone";
	}

	/**
	 * For a grant, what it would allow and until when, so the owner never
	 * approves one blind; empty for any other call.
	 */
	static String grants(String operation, ACell input) {
		if (!operation.contains("/ucan/")) return "";
		StringBuilder sb = new StringBuilder(" It would allow: ");
		convex.core.data.AVector<ACell> att = RT.ensureVector(RT.getIn(input, "att"));
		if (att == null || att.isEmpty()) {
			sb.append("nothing named");
		} else {
			for (long i = 0; i < att.count(); i++) {
				if (i > 0) sb.append("; ");
				ACell a = att.get(i);
				sb.append(str(RT.getIn(a, "can"))).append(" on ").append(str(RT.getIn(a, "with")));
			}
		}
		Long exp = (RT.getIn(input, "exp") instanceof convex.core.data.prim.CVMLong l) ? l.longValue() : null;
		sb.append(exp == null ? ". It never expires." : ". It expires " + java.time.Instant.ofEpochSecond(exp) + ".");
		return sb.toString();
	}

	private static boolean approves(ACell out) {
		return CVMBool.TRUE.equals(RT.getIn(out, "answers", "ok"));
	}

	private static String lower(String title) {
		String t = title.endsWith("?") ? title.substring(0, title.length() - 1) : title;
		return t.substring(0, 1).toLowerCase(Locale.ROOT) + t.substring(1);
	}

	private static String str(ACell c) {
		return (c instanceof AString s) ? s.toString() : (c == null ? null : c.toString());
	}
}
