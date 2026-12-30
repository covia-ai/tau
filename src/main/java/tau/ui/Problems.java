package tau.ui;

import java.util.Locale;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import covia.adapter.LangChainAdapter;
import covia.api.Fields;
import covia.exception.CapabilityDeniedException;
import covia.exception.ModelDeclinedException;
import covia.exception.RuleRefusedException;
import tau.FailureCode;

/**
 * A failure as the owner should read it (docs/DESIGN.md, "fail loudly,
 * kindly"): what happened, what to try, and where the full line is in the
 * log, with the raw text kept behind Details. The raw text never goes into a
 * chat, a dialog or a toast by itself; words Tau's own checks wrote for the
 * owner are shown as written ({@link #fileLine}).
 *
 * <p>A refusal names only the refused ability and the resource; the list of
 * everything the caller may do, which the venue appends to its refusals, is
 * cut from both the message and the Details. Anything shaped like a key
 * ({@link tau.KeyShapes}) is masked.</p>
 *
 * <p>A failure is told by the code Covia gave it ({@link FailureCode}) where
 * it has one that says enough, and by Covia's wording otherwise: a tool's
 * failure inside a conversation reaches here as words alone, and records from
 * before Covia 0.13.0 hold nothing else.</p>
 *
 * <p>The provider patterns are the model-key test's, so a key test and a
 * failed reply say the same thing about the same error.</p>
 */
public final class Problems {

	private static final Logger log = LoggerFactory.getLogger(Problems.class);

	/** Which failure it is. */
	public enum Kind {
		MODEL_AUTH, NO_KEY, QUOTA, RATE_LIMITED, MODEL_NOT_FOUND, PROVIDER_DOWN, VENUE_NOT_READY, TOOL_FAILED, REFUSED,
		CONTEXT_TOO_LONG, DECLINED, EMPTY_ANSWER, PROVIDER_UNREACHABLE, OLLAMA_NOT_RUNNING, MODEL_TOO_SLOW,
		PROVIDER_TIMED_OUT, CONNECTION_LOST, UNREADABLE_ANSWER, OLLAMA_MODEL_MISSING, PLAN, NETWORK, LINKED_AGENT, OTHER
	}

	/**
	 * A failure described: {@code what} happened, what to {@code tryThis},
	 * {@code where} its log line is, and the raw {@code details}, cleaned.
	 * {@code ability} and {@code resource} are set for a refusal only.
	 */
	public record Problem(Kind kind, String what, String tryThis, String where, String details, String ability,
			String resource) {

		/** Whether it shows in the calm Refused style, never the error colour: a refusal is not a fault. */
		public boolean calm() {
			return kind == Kind.REFUSED || kind == Kind.PLAN;
		}

		/** Whether Settings → Models is where the owner puts it right: the key or its account. */
		public boolean fixedInModels() {
			return switch (kind) {
				case NO_KEY, MODEL_AUTH, QUOTA -> true;
				default -> false;
			};
		}

		/** Whether another model for the agent that failed puts it right. */
		public boolean fixedByModel() {
			return kind == Kind.MODEL_NOT_FOUND || kind == Kind.QUOTA;
		}

		/** What happened and what to try, on one line: for a note, a toast or a dialog. */
		public String line() {
			return what + " " + tryThis;
		}
	}

	/** Where the log is, as the menus name it. */
	public static final String LOG = "Settings → General → Open logs folder, tau.log";

	private static final AtomicLong SEQUENCE = new AtomicLong(System.currentTimeMillis() % 100_000);

	private Problems() {
	}

	/**
	 * Describes {@code t} and writes its raw text to the log once, under a
	 * reference the message gives, so the line can be found.
	 */
	public static Problem describe(Throwable t) {
		Throwable root = unwrap(t);
		String raw = raw(root);
		String ref = "problem " + Long.toString(SEQUENCE.incrementAndGet(), 36);
		Problem p = classify(raw, root, FailureCode.of(root), ref, System::getenv);
		log.warn("{}: {} ({})", ref, p.kind(), clean(raw));
		return p;
	}

	/** {@code raw} described, without logging: for tests and for text already logged. */
	public static Problem classify(String raw) {
		return classify(raw, FailureCode.NONE);
	}

	/** As {@link #classify(String)}, for a failure whose record gives {@code code}. */
	public static Problem classify(String raw, FailureCode code) {
		return classify(raw, null, code, null, System::getenv);
	}

	/**
	 * Added to the missing-key line when the environment holds an Anthropic
	 * key: Covia reads the environment only for the venue's own principal, so
	 * the gods answer on it and the owner's agents never see it
	 * (CONFIGURATION.md, Model API keys).
	 */
	static final String ENV_KEY_REACH = "ANTHROPIC_API_KEY in the environment reaches only " + tau.Tau.APP_NAME
		+ "'s own helpers. Add the key in Settings → Models for your assistant.";

	/**
	 * The provider an unreachable-provider failure names, as Settings → Models
	 * shows it, or its id when Tau doesn't list it; null when the failure names
	 * none.
	 */
	static String providerName(String raw) {
		Matcher m = PROVIDER_UNREACHABLE.matcher((raw == null) ? "" : raw);
		return m.find() ? named(m.group(1), m.group(2)).provider() : null;
	}

	/**
	 * The provider and model a failure in Covia's words names: each as
	 * Settings → Models shows it, or by its id when Tau doesn't list it, and
	 * the model's id as the provider knows it.
	 */
	record Named(String provider, String model, String modelId) {
	}

	/** The provider and model Covia's framing of {@code raw} names, or null when it names none. */
	static Named named(String raw) {
		String text = (raw == null) ? "" : raw;
		for (Pattern p : new Pattern[] { PROVIDER_UNREACHABLE, HAS_NO_MODEL, FOR_MODEL }) {
			Matcher m = p.matcher(text);
			if (m.find()) return named(m.group(1), m.group(2));
		}
		return null;
	}

	private static Named named(String providerId, String modelId) {
		tau.model.Providers.Provider p = tau.model.Providers.byId(providerId.toLowerCase(Locale.ROOT));
		tau.model.Providers.Model m = (p != null) ? p.model(modelId) : null;
		return new Named((p != null) ? p.label() : providerId, (m != null) ? m.label() : modelId, modelId);
	}

	/** As {@link #classify(String, FailureCode)}, reading the environment through {@code env}. */
	static Problem classify(String raw, Throwable root, FailureCode code, String ref, Function<String, String> env) {
		String text = (raw == null) ? "" : raw;
		String e = text.toLowerCase(Locale.ROOT);
		String type = (root == null) ? "" : root.getClass().getSimpleName().toLowerCase(Locale.ROOT);
		String where = (ref == null) ? "The log has the details: " + LOG + "."
			: "The log has the details: " + LOG + ", under " + ref + ".";
		String details = clean(text);

		// A linked agent's failure, in the words of Covia's A2A adapter, before
		// anything else: what the far agent says went wrong on its side (its
		// own model, its own time limit, its own refusal) is not this
		// computer's to fix, whatever its words would otherwise match.
		Problem linked = (code != null && code.agentNotSent()) ? notSent(where, details)
			: (code != null && code.agentMayHaveIt()) ? mayHaveIt(where, details) : linkedAgent(text, where, details);
		if (linked != null) return linked;

		// The paid plan's refusals and its missing key, in the chat card's words (docs/PLAN.md).
		String plan = tau.plan.PlanRefusal.classify(text, false);
		tau.plan.PlanRefusal card = tau.plan.PlanRefusal.of(plan, null, null, null, java.time.ZoneId.systemDefault());
		if (card != null) {
			// The card's last sentence is its next step.
			int cut = card.text().lastIndexOf(". ", card.text().length() - 2);
			return new Problem(Kind.PLAN, card.text().substring(0, cut + 1), card.text().substring(cut + 2), where, details,
				null, null);
		}

		Problem told = coded(code, text, where, details, env);
		if (told != null) return told;

		Matcher refused = REFUSAL.matcher(text);
		if (type.equals("authexception") && !MODEL_HINT.matcher(e).find() || refused.find() || ROOM_REFUSAL.matcher(text).find()) {
			String[] ar = refusal(text);
			return refused(ar[0], ar[1], where, details);
		}
		if (VENUE.matcher(e).find()) {
			return new Problem(Kind.VENUE_NOT_READY, "Tau is still starting up.",
				"Wait a moment and try again; if it keeps happening, restart " + tau.Tau.APP_NAME + ".", where, details, null, null);
		}
		// Covia's own framing of a model failure, before any provider pattern:
		// the provider's words and the exception class names further down the
		// chain would otherwise decide it.
		if (CONTEXT_TOO_LONG.matcher(text).find()) {
			return contextTooLong(where, details);
		}
		if (DECLINED.matcher(text).find() || REFUSED_403.matcher(text).find() && !BAD_KEY.matcher(e).find()) {
			return declined(where, details);
		}
		if (NO_ANSWER.matcher(text).find()) {
			return new Problem(Kind.EMPTY_ANSWER, "The model sent back an empty answer.", "Try again.", where, details, null,
				null);
		}
		if (OLLAMA_UNREACHABLE.matcher(text).find()) {
			return new Problem(Kind.OLLAMA_NOT_RUNNING, "Ollama isn't running on this computer.",
				"Start Ollama, then send again.", where, details, null, null);
		}
		Matcher missing = HAS_NO_MODEL.matcher(text);
		if (missing.find()) return modelMissing(missing.group(1), missing.group(2), where, details);
		if (TIMED_OUT.matcher(text).find()) {
			return new Problem(Kind.PROVIDER_TIMED_OUT, named(text).provider() + " didn't answer in time.",
				"Check your connection, then try again.", where, details, null, null);
		}
		Matcher lost = CONNECTION_LOST.matcher(text);
		if (lost.find()) {
			String who = named(text).provider();
			return new Problem(Kind.CONNECTION_LOST, "finishing its reply".equals(lost.group(1))
				? "The connection to " + who + " dropped before the reply was finished."
				: "The connection to " + who + " dropped before it answered.",
				"Send again to try once more.", where, details, null, null);
		}
		if (UNREADABLE.matcher(text).find()) {
			return new Problem(Kind.UNREADABLE_ANSWER, "The model's answer couldn't be read.",
				"Try again, or choose another model.", where, details, null, null);
		}
		String provider = providerName(text);
		if (provider != null) {
			return new Problem(Kind.PROVIDER_UNREACHABLE, tau.Tau.APP_NAME + " couldn't reach " + provider + ".",
				"Check your connection, then try again.", where, details, null, null);
		}
		if (MODEL_CALL_TIMED_OUT.matcher(text).find()) {
			return new Problem(Kind.MODEL_TOO_SLOW, "The model stopped sending anything, so " + tau.Tau.APP_NAME
				+ " stopped waiting.", "Try again. Settings → General sets how long it waits.", where, details, null, null);
		}
		// A tool's own failure, before the key patterns: its 401 is not the model key's.
		if (TOOL.matcher(e).find()) {
			return new Problem(Kind.TOOL_FAILED, "A tool the assistant used failed.",
				"Ask it to try another way, or check that tool's settings.", where, details, null, null);
		}
		if (NO_KEY.matcher(e).find()) return noKey(ANTHROPIC_KEY.matcher(e).find(), env, where, details);
		if (RATE_PER_PERIOD.matcher(e).find()) return rateLimited(where, details);
		if (HTTP_AUTH.matcher(e).find() || FORBIDDEN.matcher(e).find() || BAD_KEY.matcher(e).find() && !NO_CREDIT.matcher(e).find()) {
			return keyRefused(where, details);
		}
		if (NO_CREDIT.matcher(e).find()) return noCredit(where, details);
		if (RATE_LIMITED.matcher(e).find()) return rateLimited(where, details);
		if (MODEL_UNAVAILABLE.matcher(e).find()) {
			return new Problem(Kind.MODEL_NOT_FOUND, "That model isn't available to your key.",
				"Choose another model for this agent.", where, details, null, null);
		}
		if (PROVIDER_ERROR.matcher(e).find()) {
			return new Problem(Kind.PROVIDER_DOWN, "The model provider had a problem on its side.",
				"Try again in a few minutes.", where, details, null, null);
		}
		if (UNREACHABLE.matcher(e).find() || type.contains("unknownhost") || type.contains("connect")
			|| type.contains("timeout")) {
			return new Problem(Kind.NETWORK, "Couldn't reach the network.", "Check your connection and try again.",
				where, details, null, null);
		}
		return new Problem(Kind.OTHER, "Something went wrong.", "Try again; if it keeps happening, look in the log.", where,
			details, null, null);
	}

	private static final Pattern REMOTE_KEY = Pattern.compile(
		"Remote (?:SendMessage|getTask) failed: HTTP 40[13]\\b|Remote agent rejected the message: HTTP 40[13]\\b");
	private static final Pattern REMOTE_BUSY = Pattern.compile("Remote agent rejected the message|"
		+ "External agent message requires an active task or session turn|"
		+ "Job has no agent interaction accepting messages|This interaction does not accept messages");
	private static final Pattern REMOTE_TASK = Pattern.compile("Remote task (FAILED|REJECTED|CANCELLED|TIMEOUT)\\b");
	private static final Pattern REMOTE_UNSURE = Pattern.compile(
		"Remote agent (?:did not acknowledge the message|answered for a different task)");
	private static final Pattern REMOTE_CALL = Pattern.compile("Remote (?:SendMessage|getTask) (?:failed|error)");

	/** What to do after a message to an agent elsewhere never left. */
	public static final String SEND_AGAIN = "Nothing was sent, so it is safe to send again once the agent is running "
		+ "and its address is right.";
	/** What to do after a message an agent elsewhere may have received. */
	public static final String CHECK_FIRST = "It won't be sent again by itself. Before you send the same thing again, "
		+ "ask the agent what it last received, so that nothing is done twice.";

	private static Problem notSent(String where, String details) {
		return new Problem(Kind.LINKED_AGENT, "The agent at the other end could not be reached, so it did not get that message.",
			SEND_AGAIN, where, details, null, null);
	}

	private static Problem mayHaveIt(String where, String details) {
		return new Problem(Kind.LINKED_AGENT, "The agent at the other end did not answer in time. It may have been too slow, not out of reach, so it may have that message.",
			CHECK_FIRST, where, details, null, null);
	}

	/** What a failed job should be followed by when its code says how far a message to an agent elsewhere got, else null. */
	public static String afterAgentFailure(FailureCode code) {
		if (code == null) return null;
		return code.agentNotSent() ? SEND_AGAIN : code.agentMayHaveIt() ? CHECK_FIRST : null;
	}

	/** A failure of an agent linked from elsewhere ([REMOTE_AGENTS.md]), or null when {@code text} is not one. */
	private static Problem linkedAgent(String text, String where, String details) {
		if (REMOTE_KEY.matcher(text).find()) {
			return new Problem(Kind.LINKED_AGENT, "The agent at the other end refused the key it was sent, or needs one.",
				"Replace the key on its page (Agent info), then send again. A link made without a key is made again with one.",
				where, details, null, null);
		}
		if (REMOTE_UNSURE.matcher(text).find()) {
			return new Problem(Kind.LINKED_AGENT, "The agent at the other end may or may not have received that message.",
				"Check its reply before sending it again.", where, details, null, null);
		}
		if (REMOTE_BUSY.matcher(text).find()) {
			return new Problem(Kind.LINKED_AGENT, "The agent at the other end did not take that message.",
				"It may still be working on its reply. Send it again once it has answered.", where, details, null, null);
		}
		if (REMOTE_TASK.matcher(text).find()) {
			return new Problem(Kind.LINKED_AGENT, "The agent at the other end gave up on this reply.",
				"Send again to try once more. The fault was on its side; the details have what it said.", where, details,
				null, null);
		}
		if (REMOTE_CALL.matcher(text).find()) {
			return new Problem(Kind.LINKED_AGENT, "The agent at the other end had a problem with that message.",
				"Try again. If it keeps happening in this chat, start a new chat with it: it may no longer know this one.",
				where, details, null, null);
		}
		return null;
	}

	/**
	 * A failure whose code says enough to describe it, or null for one its
	 * words must decide: with no code, with a code Tau doesn't know, or a model
	 * failure with no reason of its own, such as a dropped connection.
	 */
	private static Problem coded(FailureCode failure, String text, String where, String details, Function<String, String> env) {
		return switch (failure.code()) {
			case null -> null;
			case CapabilityDeniedException.CODE -> refused(ability(failure), resource(failure), where, details);
			case RuleRefusedException.CODE -> refusedByRule(ability(failure), resource(failure), where, details);
			case ModelDeclinedException.CODE -> declined(where, details);
			case LangChainAdapter.NOT_SENT, LangChainAdapter.PROVIDER_ERROR -> modelFailure(failure, text, where, details, env);
			default -> null;
		};
	}

	/** The ability a refusal's facts name, or null when they name none: another venue's job may hold any text there. */
	private static String ability(FailureCode failure) {
		String ability = failure.fact(Fields.ABILITY);
		return (ability != null && ABILITY.matcher(ability).matches()) ? ability : null;
	}

	/** The resource a refusal's facts name, shortened, or null for none, the whole account, or text that is no resource. */
	private static String resource(FailureCode failure) {
		String resource = shortResource(failure.fact(Fields.RESOURCE));
		if (resource == null || resource.startsWith("did:") || !RESOURCE.matcher(resource).matches()) return null;
		return tau.KeyShapes.maskKeys(resource);
	}

	/** Why a model call failed, by the reason Covia recognised in it; null when it recognised none. */
	private static Problem modelFailure(FailureCode failure, String text, String where, String details,
			Function<String, String> env) {
		String reason = failure.fact(Fields.REASON);
		String provider = failure.fact(Fields.PROVIDER);
		if (is(LangChainAdapter.REASON_NO_KEY, reason)) return noKey("anthropic".equals(provider), env, where, details);
		if (is(LangChainAdapter.REASON_KEY_REFUSED, reason)) return keyRefused(where, details);
		if (is(LangChainAdapter.REASON_CONTEXT, reason)) return contextTooLong(where, details);
		if (is(LangChainAdapter.REASON_NO_MODEL, reason)) {
			String model = failure.fact(Fields.MODEL);
			return (provider == null || model == null) ? null : modelMissing(provider, model, where, details);
		}
		if (is(LangChainAdapter.REASON_RATE_LIMITED, reason)) {
			// Providers send the same 429 for an account out of credit; only their own words tell the two apart.
			String e = text.toLowerCase(Locale.ROOT);
			boolean credit = NO_CREDIT.matcher(e).find() && !RATE_PER_PERIOD.matcher(e).find();
			return (credit || "insufficient_quota".equals(failure.fact(Fields.PROVIDER_CODE))) ? noCredit(where, details)
				: rateLimited(where, details);
		}
		return "402".equals(failure.fact(Fields.HTTP_STATUS)) ? noCredit(where, details) : null;
	}

	private static boolean is(convex.core.data.AString reason, String said) {
		return reason.toString().equals(said);
	}

	private static Problem refused(String ability, String resource, String where, String details) {
		String tryThis = (resource != null && resource.startsWith("room "))
			? "That permission wasn't given to this agent or token. A room's owner decides who takes part, in Rooms."
			: "That permission wasn't given to this agent or token. If a tool's token should have it, change its "
				+ "access in Vault → Access.";
		return new Problem(Kind.REFUSED, "Refused" + use(ability, resource), tryThis, where, details, ability, resource);
	}

	/** Refused by a rule its owner put on the resource (Covia's RULES.md), which no permission lifts. */
	private static Problem refusedByRule(String ability, String resource, String where, String details) {
		return new Problem(Kind.REFUSED, "Refused by a rule" + use(ability, resource),
			"More permissions won't change that: whoever owns it set the rule, and can change it.", where, details, ability,
			resource);
	}

	private static String use(String ability, String resource) {
		return (ability == null) ? "." : ": " + ability + (resource == null ? "." : " on " + resource + ".");
	}

	private static Problem contextTooLong(String where, String details) {
		return new Problem(Kind.CONTEXT_TOO_LONG, "This conversation is too long for the model.",
			"Start a new chat, or choose a model with a larger context for this agent.", where, details, null, null);
	}

	private static Problem declined(String where, String details) {
		return new Problem(Kind.DECLINED, "The model declined to answer this message.",
			"Rephrase it, or choose another model.", where, details, null, null);
	}

	/** A model its provider doesn't have, by the ids the call used. */
	private static Problem modelMissing(String providerId, String modelId, String where, String details) {
		Named n = named(providerId, modelId);
		if ("ollama".equals(providerId)) {
			return new Problem(Kind.OLLAMA_MODEL_MISSING, "Ollama doesn't have " + n.modelId() + " yet.",
				"Run ollama pull " + n.modelId() + ", then send again.", where, details, null, null);
		}
		return new Problem(Kind.MODEL_NOT_FOUND, n.model() + " isn't available from " + n.provider() + " any more.",
			"Choose another model for this agent.", where, details, null, null);
	}

	private static Problem noKey(boolean anthropic, Function<String, String> env, String where, String details) {
		String envKey = env.apply("ANTHROPIC_API_KEY");
		String tryThis = (anthropic && envKey != null && !envKey.isBlank()) ? ENV_KEY_REACH : "Add one in Settings → Models.";
		return new Problem(Kind.NO_KEY, "No model key is set.", tryThis, where, details, null, null);
	}

	private static Problem keyRefused(String where, String details) {
		return new Problem(Kind.MODEL_AUTH, "The model provider didn't accept your key.",
			"Check the key in Settings → Models, or paste a new one.", where, details, null, null);
	}

	private static Problem noCredit(String where, String details) {
		return new Problem(Kind.QUOTA, "Your model account has reached its limit.",
			"Check your plan or credit with the provider, or choose another model for this agent.", where, details, null, null);
	}

	private static Problem rateLimited(String where, String details) {
		return new Problem(Kind.RATE_LIMITED, "The model provider is busy or limiting how fast you can ask.",
			"Wait a minute, then send again.", where, details, null, null);
	}

	// ------------------------------------------------------------------
	// Refusals
	// ------------------------------------------------------------------

	/**
	 * Covia's refusals, anchored to its own words so a provider's text that
	 * says "requires X on Y" or "not permitted" is never read as one: the
	 * capability refusal ("Capability denied: requires <ability> on
	 * <resource>", or "Capability denied by gate: …"), the venue's sudo and
	 * administration refusals in the same shape, and a cross-user drive refusal.
	 */
	private static final Pattern REFUSAL = Pattern.compile(
		"(?i)(capability|sudo|venue administration) denied|access is not permitted for '");
	private static final Pattern REQUIRES = Pattern.compile(
		"(?i)(?:capability|sudo|venue administration) denied: requires ([a-z0-9_/:*-]+) on (\\S+?)(?=[.,;]?(\\s|$))");
	/** What a refusal's facts may name as its ability and its resource, as in {@link #REQUIRES}. */
	private static final Pattern ABILITY = Pattern.compile("[A-Za-z0-9_/:*-]+"), RESOURCE = Pattern.compile("\\S+");
	/** The rooms' own refusals, and the venue's for an owner's moderation. */
	private static final Pattern ROOM_REFUSAL = Pattern.compile(
		"This request may not (create|post in|read) room ([a-z0-9-]+)|Only the owner of room ([a-z0-9-]+)");
	/** What the venue appends to a refusal: everything the caller may do. Never shown. */
	private static final Pattern RIGHTS = Pattern.compile("(?i)[ \\t]*\\.?[ \\t]*(Your capabilities are|Caller holds|holds \\[)[^\\r\\n]*");
	/** Words in an auth-typed failure that make it the model provider's, not a refusal. */
	private static final Pattern MODEL_HINT = Pattern.compile("api.?key|x-api-key|provider|anthropic|openai|model");

	/** {ability, resource} of a refusal, the resource shown from its path in the owner's namespace. */
	static String[] refusal(String text) {
		Matcher m = REQUIRES.matcher(text);
		if (m.find()) return new String[] { m.group(1), shortResource(m.group(2)) };
		Matcher r = ROOM_REFUSAL.matcher(text);
		if (r.find()) {
			if (r.group(3) != null) return new String[] { "admin/social/room", "room " + r.group(3) };
			String ability = switch (r.group(1)) {
				case "create" -> "social/room/create";
				case "post in" -> "social/room/post";
				default -> "crud/read";
			};
			return new String[] { ability, "room " + r.group(2) };
		}
		return new String[] { null, null };
	}

	/** {@code did:…:u:sam/s/KEY} as {@code s/KEY}: the path, not the owner's identity; null for none. */
	static String shortResource(String resource) {
		if (resource == null) return null;
		String r = resource.replaceAll("[.,;]+$", "");
		int slash = r.indexOf('/');
		if (r.startsWith("did:") && slash > 0) return r.substring(slash + 1);
		return r;
	}

	// ------------------------------------------------------------------
	// Patterns: the model-key test's, most specific first
	// ------------------------------------------------------------------

	// Covia's model failures (LangChainAdapter, ProviderStop, AbstractLLMAdapter),
	// matched on Covia's framing and never on the provider's words inside it.

	/** A context the provider refused as too large, as the operation and the agent loop each word it. */
	private static final Pattern CONTEXT_TOO_LONG = Pattern.compile(
		"The context is larger than the model accepts|LLM provider rejected the context as too large");
	/** A reply the provider declined to give (a content filter or a refusal). */
	private static final Pattern DECLINED = Pattern.compile("Model provider \\S+ declined to answer for model ");
	/**
	 * A request refused with a 403: Covia reads only a 401 as a refused key,
	 * so a 403 is about the request itself, and moderation is what sends one
	 * back. The provider's own words for it are not matched.
	 */
	private static final Pattern REFUSED_403 = Pattern.compile(
		"Model provider \\S+ refused the request for model \\S+ \\(HTTP 403\\b");
	/** A response with no answer in it. */
	private static final Pattern NO_ANSWER = Pattern.compile("Model provider \\S+ gave no answer for model ");
	private static final Pattern OLLAMA_UNREACHABLE = Pattern.compile("Ollama not reachable at ");
	/** A provider the venue couldn't reach; the groups are its id and the model's. */
	private static final Pattern PROVIDER_UNREACHABLE = Pattern.compile(
		"Could not reach model provider (\\S+) for model ([^\\s;,]+)");
	/**
	 * A model the provider doesn't have (a 404, or a model it has retired, or
	 * one Ollama hasn't pulled); the groups are the provider's id and the model's.
	 */
	private static final Pattern HAS_NO_MODEL = Pattern.compile("Model provider (\\S+) has no model ([^\\s;,]+)");
	/** Any of Covia's provider failures that names the model after "for model". */
	private static final Pattern FOR_MODEL = Pattern.compile("Model provider (\\S+) [^;]*?for model ([^\\s;,]+)");
	/**
	 * The provider library's own time limit, which also covers a connection
	 * that never opened, so it can't be told from the network from Covia's text.
	 */
	private static final Pattern TIMED_OUT = Pattern.compile("Model provider \\S+ did not answer in time for model ");
	/** A connection that dropped after the request was sent; the group is what it dropped before. */
	private static final Pattern CONNECTION_LOST = Pattern.compile(
		"Model provider \\S+ lost the connection before (finishing its reply|answering) for model ");
	/** A response the venue couldn't read. */
	private static final Pattern UNREADABLE = Pattern.compile(
		"Model provider \\S+ answered for model \\S+ with a response the venue could not read");
	/** The agent loop's limit on a model's silence, not a tool's ("tool call timed out after"). */
	private static final Pattern MODEL_CALL_TIMED_OUT = Pattern.compile("LLM call timed out after ");
	/** A missing key that is Anthropic's, the one an environment variable might hold. */
	private static final Pattern ANTHROPIC_KEY = Pattern.compile("provider 'anthropic'|anthropic_api_key");

	private static final Pattern VENUE = Pattern.compile(
		"venue (is )?(not|isn't) (ready|running|started)|venue (is )?(starting|closed|closing|shut)|engine (is )?(closed|shut)|not (yet )?unlocked|no venue");
	private static final Pattern NO_KEY = Pattern.compile(
		"(api.?key|secret).{0,40}(missing|required|not (set|found|provided|configured))|no api.?key|missing (api.?key|credentials)");
	private static final Pattern RATE_PER_PERIOD = Pattern.compile(
		"rate.?limit (reached|exceeded)|per.?minute|per.?day limit|retry in \\d|retry after|requests per|tokens per");
	private static final Pattern HTTP_AUTH = Pattern.compile("\\b401\\b|authenticationexception|unauthori[sz]ed");
	private static final Pattern FORBIDDEN = Pattern.compile("\\b403\\b|permission denied|forbidden");
	private static final Pattern NO_CREDIT = Pattern.compile(
		"\\b402\\b|insufficient[_ ](quota|balance|credits?|funds)|credit balance|out of credits?|payment required|exceeded your current quota|set up billing|billing (is )?not (set up|enabled|active)|billing hard limit");
	private static final Pattern BAD_KEY = Pattern.compile(
		"invalid.{0,12}(api.?key|x-api-key|token|credentials)|incorrect api.?key|api.?key (is )?(not valid|invalid)"
		+ "|api.?key.{0,20}(expired|revoked|disabled)|(expired|revoked|disabled).{0,20}api.?key");
	private static final Pattern RATE_LIMITED = Pattern.compile(
		"\\b429\\b|\\b529\\b|ratelimitexception|rate.?limit|too many requests|overloaded");
	private static final Pattern MODEL_UNAVAILABLE = Pattern.compile(
		"modelnotfoundexception|model.{0,30}(not found|does not exist|not available|unknown|unsupported)|not_found_error|no such model|unknown model|cannot resolve operation: v/(ops|models)/");
	private static final Pattern PROVIDER_ERROR = Pattern.compile(
		"\\b50[0-4]\\b|internalserverexception|internal server error|service unavailable|bad gateway|gateway time-?out");
	private static final Pattern TOOL = Pattern.compile("tool (call )?(failed|error)|tool failure|toolexecution|tool_error");
	private static final Pattern UNREACHABLE = Pattern.compile(
		"unknownhost|unknown host|unresolvedmodelserver|(cannot|could not|unable to) resolve (host|hostname|address)|unresolvedaddress|connect(ion)? (refused|reset|timed out)|connectexception|timeoutexception|timed? ?out|unreachable|no route to host|network is unreachable|failed to connect");

	// ------------------------------------------------------------------

	/**
	 * A file operation's failure in plain words, from the failure at the root
	 * of {@code t}'s causes. Words Tau's own code wrote for the owner ("That
	 * name is already in use.") are shown as they are ({@link #ownWords}). A
	 * file-system failure is named without the paths and internals its raw
	 * text carries (they go to the log). Anything else is described
	 * ({@link #describe}), its raw text kept for Details and the log.
	 */
	public static String fileLine(Throwable t) {
		Throwable root = t;
		while (root.getCause() != null && root.getCause() != root) root = root.getCause();
		String words = ownWords(root);
		if (words != null) return words;
		String line = switch (root) {
			case java.nio.file.NoSuchFileException e -> "That file or folder isn't there any more.";
			case java.nio.file.FileAlreadyExistsException e -> "There's already one with that name.";
			case java.nio.file.DirectoryNotEmptyException e -> "That folder isn't empty.";
			case java.nio.file.AccessDeniedException e -> tau.Tau.APP_NAME + " isn't allowed to change that.";
			case java.nio.file.FileSystemException e -> "The file system refused that.";
			default -> null;
		};
		if (line == null) return describe(t).line();
		log.warn("File operation failed: {}", clean(raw(root)));
		return line;
	}

	/**
	 * The message of a failure Tau's own code raised on purpose, with no cause
	 * behind it: a plain {@link IllegalArgumentException},
	 * {@link IllegalStateException} or {@link java.io.IOException} thrown from
	 * a class of Tau's, as its checks refuse ("Choose an existing folder.").
	 * Null for anything else: the same types thrown by the platform or a
	 * library carry their internals ("The file: C:\… doesn't exist."), and
	 * the failures the JVM raises in Tau's code (a null dereferenced) are of
	 * other types.
	 */
	private static String ownWords(Throwable root) {
		Class<?> type = root.getClass();
		if (type != IllegalArgumentException.class && type != IllegalStateException.class
			&& type != java.io.IOException.class) return null;
		StackTraceElement[] trace = root.getStackTrace();
		if (trace.length == 0 || !trace[0].getClassName().startsWith("tau.")) return null;
		String words = root.getMessage();
		return (words == null || words.isBlank()) ? null : words;
	}

	/** The raw text with the caller's rights cut and keys masked ({@link tau.KeyShapes#maskKeys}): what Details shows. */
	public static String clean(String raw) {
		if (raw == null) return "";
		String out = RIGHTS.matcher(raw).replaceAll("").strip();
		return tau.KeyShapes.maskKeys(out);
	}

	/** The innermost failure that says something, through the futures that wrap it. */
	static Throwable unwrap(Throwable t) {
		Throwable current = t;
		while ((current instanceof CompletionException || current instanceof ExecutionException
			|| current instanceof java.lang.reflect.InvocationTargetException) && current.getCause() != null
			&& current.getCause() != current) {
			current = current.getCause();
		}
		return current;
	}

	/** Every message down the cause chain, so a provider's words deep inside still count. */
	private static String raw(Throwable t) {
		StringBuilder sb = new StringBuilder();
		for (Throwable c = t; c != null && sb.length() < 4000; c = (c.getCause() == c) ? null : c.getCause()) {
			if (sb.length() > 0) sb.append(" | ");
			String m = c.getMessage();
			sb.append(c.getClass().getSimpleName());
			if (m != null && !m.isBlank()) sb.append(": ").append(m);
		}
		return sb.toString();
	}
}
