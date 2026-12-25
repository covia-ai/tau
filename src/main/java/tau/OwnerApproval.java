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

	private OwnerApproval() {
	}

	/**
	 * Asks the owner, as {@code asker}, whether {@code operation} may run with
	 * {@code input}; completes once they answer yes, and fails otherwise.
	 */
	static CompletableFuture<Void> ask(Engine engine, RequestContext asker, String who, String operation, ACell input) {
		String title;
		String description;
		try {
			check(operation, input);
			title = title(operation, input, engine.getDIDString().toString());
			description = who + " wants to " + lower(title) + " (" + operation + ")." + grants(engine, operation, input)
				+ " Nothing changes until you approve.";
		} catch (RuntimeException refused) {
			return CompletableFuture.failedFuture(refused);
		}
		return raise(engine, asker, who, title, description);
	}

	/**
	 * Asks the owner, as {@code asker}, the yes-or-no question a card with
	 * {@code title} and {@code description} shows; completes once they answer
	 * yes, and fails otherwise. For calls whose card the caller words itself
	 * (a relaunch from another build, say), the description saying exactly
	 * what will run.
	 */
	static CompletableFuture<Void> askPlain(Engine engine, RequestContext asker, String who, String title, String description) {
		return raise(engine, asker, who, title, description);
	}

	private static CompletableFuture<Void> raise(Engine engine, RequestContext asker, String who, String title,
			String description) {
		ACell request = Hitl.request(title)
			.description(description)
			.ask(Hitl.approval("ok", "Allow it?"))
			.timeout(ChangeGate.ASK_SECONDS)
			.build();
		request = OwnAsks.mark(request, OwnAsks.APPROVAL);
		log.info("{} asks the owner: {}", who, title);
		Approvals approvals = engine.findAdapter(TauAdapter.class).approvals();
		Job job = approvals.raised(engine.jobs().invokeOperation(OP_HITL_REQUEST, request, OwnAsks.raising(asker)), Hands.in(engine, asker));
		return job.future().handle((out, failed) -> {
			// Its record can say complete a moment before the answer is published: read the output too.
			if ((failed == null && approves(out)) || (failed != null && job.isComplete() && approves(job.getData().get(Fields.OUTPUT)))) {
				if (approvals.counts(asker.getUserDID().toString(), job)) return null;
				throw new AuthException(Approvals.ELSEWHERE.formatted(lower(title)));
			}
			throw new AuthException("The owner did not approve: " + lower(title) + ". Nothing was changed.");
		});
	}

	/**
	 * The fields of each call the owner is asked about that the card shows in
	 * full: exactly those Covia reads. Anything else is refused before a card
	 * is raised, so the card can never show one thing while Covia runs another:
	 * a decoy field Covia ignores, a sign-in key riding along with a new user
	 * ({@code authenticationKeys}, which stays with the owner's own screens),
	 * or proofs the venue would pass on ({@code prf}).
	 */
	private static final java.util.Map<String, java.util.Set<String>> SHOWN = java.util.Map.of(
		"v/ops/user/create", java.util.Set.of("did", "username"),
		"v/ops/ucan/issue", java.util.Set.of("aud", "att", "exp"));

	/** Refuses an input with a field the card would not show. */
	static void check(String operation, ACell input) {
		java.util.Set<String> shown = SHOWN.get(operation);
		if (shown == null) throw new AuthException("No approval card for " + operation);
		if (input == null) return;
		if (!(input instanceof convex.core.data.AMap<?, ?> map)) {
			throw new covia.exception.InvalidInputException(operation + " takes an object");
		}
		for (long i = 0; i < map.count(); i++) {
			String k = str(map.entryAt(i).getKey());
			if (!shown.contains(k)) {
				throw new covia.exception.InvalidInputException("Odin cannot pass '" + k + "' to " + operation
					+ ": the owner's approval card would not show it (only " + String.join(", ", new java.util.TreeSet<>(shown)) + ")");
			}
		}		if (operation.contains("/ucan/")) checkGrants(operation, RT.getIn(input, "att"));
	}

	/** What a grant's entry may carry: the card shows its {@code with} and {@code can}, and nothing else. */
	private static final java.util.Set<String> ENTRY = java.util.Set.of("with", "can");

	private static void checkGrants(String operation, ACell att) {
		if (att == null) return;
		if (!(att instanceof convex.core.data.AVector<?> entries)) {
			throw new covia.exception.InvalidInputException(operation + " takes its grants as a list");
		}
		for (long i = 0; i < entries.count(); i++) {
			if (!(entries.get(i) instanceof convex.core.data.AMap<?, ?> entry)) {
				throw new covia.exception.InvalidInputException(operation + " takes each grant as an object");
			}
			for (long j = 0; j < entry.count(); j++) {
				String k = str(entry.entryAt(j).getKey());
				if (ENTRY.contains(k) && !(entry.entryAt(j).getValue() instanceof AString)) {
					throw new covia.exception.InvalidInputException("A grant's " + k + " must be text");
				}
				if (!ENTRY.contains(k)) {
					throw new covia.exception.InvalidInputException("Odin cannot pass '" + k + "' in a grant to " + operation
						+ ": the owner's approval card would not show it (only can, with)");
				}
			}
		}
	}

	/** The card's title: what the call would do, in the owner's words. */
	static String title(String operation, ACell input, String venueDID) {
		if (operation.contains("/ucan/")) return "Issue a grant to " + audience(input) + "?";
		if (operation.contains("/user/")) return "Add the user " + user(input, venueDID) + "?";
		return "Run " + operation + "?";
	}

	/**
	 * The user {@code user/create} names, as Covia reads it: by name when it is
	 * one of this venue's own ({@code username}, or a DID under the venue's
	 * {@code :u:}), any other DID in full, so it never passes for a local one.
	 */
	static String user(ACell input, String venueDID) {
		String username = str(RT.getIn(input, "username"));
		if (username != null) return username;
		String did = str(RT.getIn(input, "did"));
		if (did == null) return "a new user";
		String local = venueDID + ":u:";
		return did.startsWith(local) ? did.substring(local.length()) : did;
	}

	/** Who a grant is for, as {@code ucan/issue} reads it, or "someone" when it doesn't say. */
	static String audience(ACell input) {
		String v = str(RT.getIn(input, "aud"));
		return (v != null) ? v : "someone";
	}

	/**
	 * For a grant, what it would allow and until when, so the owner never
	 * approves one blind; empty for any other call.
	 */
	static String grants(Engine engine, String operation, ACell input) {
		if (!operation.contains("/ucan/")) return "";
		StringBuilder sb = new StringBuilder(" It would allow: ");
		convex.core.data.AVector<ACell> att = RT.ensureVector(RT.getIn(input, "att"));
		if (att == null || att.isEmpty()) {
			sb.append("nothing named");
		} else {
			for (long i = 0; i < att.count(); i++) {
				if (i > 0) sb.append("; ");
				ACell a = att.get(i);
				sb.append(str(RT.getIn(a, "can"))).append(" on ").append(resource(engine, RT.getIn(a, "with")));
			}
		}
		Long exp = (RT.getIn(input, "exp") instanceof convex.core.data.prim.CVMLong l) ? l.longValue() : null;
		sb.append(exp == null ? ". It never expires." : ". It expires " + java.time.Instant.ofEpochSecond(exp) + ".");
		return sb.toString();
	}

	/**
	 * A grant's resource as Covia signs it: a bare path is the venue's own, so
	 * the card names it under the venue's DID rather than as if it were the owner's.
	 */
	static String resource(Engine engine, ACell with) {
		if (!(with instanceof AString w)) {
			throw new covia.exception.InvalidInputException("A grant's resource (with) must be a path or DID");
		}
		try {
			return covia.lattice.CapabilityChecker.canonicalResource(engine.expandPath(w).toString(), engine.getDIDString());
		} catch (RuntimeException unreadable) {
			// The card must name what Covia would sign; if it cannot, there is no card.
			throw new covia.exception.InvalidInputException("Cannot read the grant's resource " + w + ": " + unreadable.getMessage());
		}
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
