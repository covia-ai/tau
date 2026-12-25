package tau.plan;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A refused or failed included-model request, in the words the chat shows:
 * what failed, whether anything was sent to the model, and what to do next.
 * The service refuses before forwarding for every plan code but
 * {@code plan_unavailable} (a fault that may come after it) and
 * {@code plan_upstream_unavailable} (the provider refused the service's own
 * account, never charged); a gateway Tau could not connect to received
 * nothing. Tau adds cases of its own: the operator's stop switch, a
 * computer that is not linked, a token refused twice, and, on an included model, a reply that timed
 * out, a connection that dropped, or an account failure with no plan code. Any other failure is the
 * provider's, and keeps the chat's usual problem.
 */
public record PlanRefusal(String code, String text, List<Action> actions, String planName) {

	/** A next step offered on the card. */
	public enum Action {
		OWN_KEY("Use one of your own keys"), SEE_PLAN("See plan"), RAISE_TODAY("Raise today's limit"),
		CHOOSE_MODEL("Choose another model"), LINK_AGAIN("Link again"), MANAGE_BILLING("Manage billing"), GET_PLAN("Get");

		public final String label;

		Action(String label) {
			this.label = label;
		}
	}

	/** {@code action}'s button label on this card: {@link Action#GET_PLAN} names the plan. */
	public String label(Action action) {
		return action == Action.GET_PLAN ? "Get " + planName : action.label;
	}

	public static final String LIMIT = "plan_limit_reached";
	public static final String DAILY_LIMIT = "plan_daily_limit_reached";
	public static final String MODEL_NOT_INCLUDED = "plan_model_not_included";
	public static final String INACTIVE = "plan_inactive";
	public static final String PAUSED = "plan_paused";
	/** The identity has no plan at the service. */
	public static final String NOT_FOUND = "plan_not_found";
	/** How the code of every refusal of the identity token itself starts; Tau replaces the token at once. */
	public static final String TOKEN = "plan_token_";
	public static final String RATE_LIMITED = "plan_rate_limited";
	public static final String UNAVAILABLE = "plan_unavailable";
	/** The provider refused the service's own account: after forwarding, never charged. */
	public static final String UPSTREAM_UNAVAILABLE = "plan_upstream_unavailable";
	/** Something in the request isn't available with included models (a file, web search): refused before forwarding. */
	public static final String BAD_REQUEST = "plan_bad_request";
	/** The same call, sent again while the first is still running: neither sent on nor charged. */
	public static final String CALL_RUNNING = "plan_call_running";
	/** The same call, sent again after the first ran and was charged: neither sent on nor charged. */
	public static final String CALL_ALREADY_CHARGED = "plan_call_already_charged";
	/** Tau's own name for a gateway it could not connect to; the service never sends it. */
	public static final String UNREACHABLE = "plan_unreachable";
	/** Tau's own name for a gateway that dropped the connection: the call may have run, and been charged. */
	public static final String CONNECTION_DROPPED = "plan_connection_dropped";
	/** Tau's own name for the operator's stop switch: a {@code plan_paused} for everyone. */
	public static final String STOPPED = "plan_stopped";
	/** Tau's own name for an included model on a computer that is not linked: it has no token. */
	public static final String NOT_LINKED = "plan_not_linked";
	/** Tau's own name for a service that refused the token written after a refusal, too. */
	public static final String SIGN_IN_REFUSED = "plan_sign_in_refused";

	/** Whether {@code code} refuses the identity token, not what was asked with it. */
	public static boolean isToken(String code) {
		return code != null && code.startsWith(TOKEN);
	}

	/** The model call's failure when it could not connect to OpenRouter's route, the one included models take. */
	static final String NO_CONNECTION = "Could not reach model provider openrouter ";
	/** The model call's failure when OpenRouter's route did not answer in time (connecting, or after sending). */
	static final String NO_ANSWER_IN_TIME = "Model provider openrouter did not answer in time";
	/** The model call's failure when OpenRouter's route dropped the connection, before answering or part way. */
	static final String CONNECTION_LOST = "Model provider openrouter lost the connection ";
	/** The service's words for its stop switch, in every refusal it gives while the switch is on (API.md). */
	static final String MAINTENANCE = "paused for maintenance";
	/** The model route's failure when the token is not in the owner's secrets. */
	static final String NO_TOKEN = "at " + IncludedModels.TOKEN_REF;
	/** An account failure with no plan code: the provider's 401 or 402, as Covia's failure renders it. */
	static final Pattern ACCOUNT = Pattern.compile("\\(HTTP 40[12][,:)]");

	/**
	 * Whether a failed model call could not connect to the included-model route at all.
	 * Only a card on an included model: on the owner's own OpenRouter key it is the provider's.
	 */
	public static boolean unreachable(String failureMessage) {
		return failureMessage != null && failureMessage.contains(NO_CONNECTION);
	}

	/** Whether a failure is the plan's, with the plan's token or route, whatever model the chat is on. */
	public static boolean plans(String failureMessage) {
		return classify(failureMessage, false) != null || unreachable(failureMessage);
	}

	static final Pattern CODE = Pattern.compile("\\b(plan_(?:limit_reached|daily_limit_reached|model_not_included|inactive|paused|not_found|token_[a-z_]+|rate_limited|upstream_unavailable|unavailable|bad_request|call_running|call_already_charged))\\b");

	/** The plan code in a failed job's message ({@code HTTP 402, plan_limit_reached: …}), or null. */
	public static String codeIn(String failureMessage) {
		if (failureMessage == null) return null;
		Matcher m = CODE.matcher(failureMessage);
		return m.find() ? m.group(1) : null;
	}

	/**
	 * Which card a failed model call gets, or null for the chat's usual problem.
	 * {@code included} says whether the chat's model is one of the plan's: only
	 * then is a failed or dropped connection, a timeout, or an account failure
	 * with no plan code the plan's.
	 */
	public static String classify(String text, boolean included) {
		if (text == null) return null;
		String code = codeIn(text);
		if (PAUSED.equals(code) && text.contains(MAINTENANCE)) return STOPPED;
		if (code != null) return code;
		if (text.contains(NO_TOKEN)) return NOT_LINKED;
		if (!included) return null;
		if (unreachable(text)) return UNREACHABLE;
		if (text.contains(CONNECTION_LOST)) return CONNECTION_DROPPED;
		// A connect timeout and a reply that never came read the same: the fault's words claim nothing about sending.
		if (text.contains(NO_ANSWER_IN_TIME)) return UNAVAILABLE;
		if (ACCOUNT.matcher(text).find()) return UPSTREAM_UNAVAILABLE;
		return null;
	}

	/** Whether a daily reset falls on the owner's today or tomorrow. */
	public enum Day {
		TODAY, TOMORROW
	}

	/** The day {@code resetsAt} falls on where the owner is, from {@code now}. */
	public static Day day(Instant resetsAt, Instant now, ZoneId zone) {
		LocalDate reset = resetsAt.atZone(zone).toLocalDate();
		return reset.equals(now.atZone(zone).toLocalDate()) ? Day.TODAY : Day.TOMORROW;
	}

	/**
	 * What a card is drawn from: the model's name as shown, when a limit resets,
	 * why included models are paused, the owner's zone and now, today's limit
	 * as a percentage of the default (null when not known), whether the
	 * operator's stop switch is on, and the plan's name. All but the zone optional.
	 */
	public record Context(String model, Instant resetsAt, String reason, ZoneId zone, Instant now, Integer limitPercent,
			boolean isStopped, String planName) {

		public static Context of(String model, Instant resetsAt, String reason, ZoneId zone) {
			return new Context(model, resetsAt, reason, zone, Instant.now(), null, false, PlanSettings.DEFAULT_NAME);
		}

		public Context stopped(boolean s) {
			return new Context(model, resetsAt, reason, zone, now, limitPercent, s, planName);
		}

		public Context dailyLimitPercent(Integer p) {
			return new Context(model, resetsAt, reason, zone, now, p, isStopped, planName);
		}

		public Context named(String name) {
			return new Context(model, resetsAt, reason, zone, now, limitPercent, isStopped,
				name == null || name.isBlank() ? planName : name);
		}
	}

	static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM", Locale.UK);
	static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK);

	/** As {@link #of(String, Context)}, with the rest of the context unknown. */
	public static PlanRefusal of(String code, String model, Instant resetsAt, String reason, ZoneId zone) {
		return of(code, Context.of(model, resetsAt, reason, zone));
	}

	/** The card for {@code code}, or null when it is not one of the plan's. */
	public static PlanRefusal of(String code, Context c) {
		if (code == null) return null;
		if (PAUSED.equals(code) && c.isStopped()) code = STOPPED;
		if (isToken(code)) code = TOKEN;
		String plan = c.planName() == null ? PlanSettings.DEFAULT_NAME : c.planName();
		String name = (c.model() == null || c.model().isBlank()) ? "This model" : c.model();
		String reason = c.reason();
		// The service says "see billing" when it has no reason: that is a next step, not a reason.
		boolean noReason = reason == null || reason.isBlank() || reason.equals("see billing");
		List<Action> ownKey = List.of(Action.OWN_KEY);
		String text;
		List<Action> actions;
		switch (code) {
			case LIMIT -> {
				text = "This month's included usage is used up. Nothing was sent. " + (c.resetsAt() == null
					? "It resets when your plan renews." : "It resets on " + DATE.format(c.resetsAt().atZone(c.zone())) + ".");
				actions = List.of(Action.OWN_KEY, Action.SEE_PLAN);
			}
			case DAILY_LIMIT -> {
				text = "Today's limit for included models is reached. Nothing was sent. " + (c.resetsAt() == null
					? "It resets within a day."
					: "It resets at " + TIME.format(c.resetsAt().atZone(c.zone()))
						+ (day(c.resetsAt(), c.now(), c.zone()) == Day.TODAY ? " today." : " tomorrow."));
				// Raising puts the limit back to the default: offered only when it is known to be lower.
				actions = (c.limitPercent() != null && c.limitPercent() < 100) ? List.of(Action.RAISE_TODAY, Action.OWN_KEY)
					: List.of(Action.OWN_KEY, Action.SEE_PLAN);
			}
			case MODEL_NOT_INCLUDED -> {
				text = name + " is no longer included in your plan. Nothing was sent. Choose another model.";
				actions = List.of(Action.CHOOSE_MODEL);
			}
			case INACTIVE -> {
				text = "Your " + plan + " plan has ended, so included models are off. Nothing was sent. "
					+ "Your chats, memory and skills are all still here.";
				actions = List.of(Action.GET_PLAN, Action.OWN_KEY);
			}
			case PAUSED -> {
				text = noReason ? "Included models are paused. Nothing was sent. Check billing, or use one of your own keys."
					: "Included models are paused: " + reason + ". Nothing was sent.";
				actions = List.of(Action.MANAGE_BILLING, Action.OWN_KEY);
			}
			case STOPPED -> {
				text = "Included models are paused for everyone while Covia fixes a problem. Nothing was sent. "
					+ "Use one of your own keys, or try again later.";
				actions = ownKey;
			}
			case NOT_FOUND -> {
				text = "The plan service has no " + plan + " plan for your identity, so included models can't answer. "
					+ "Nothing was sent. Get one in Settings → Plan, or use one of your own keys.";
				actions = List.of(Action.GET_PLAN, Action.OWN_KEY);
			}
			case TOKEN -> {
				text = "This computer's sign-in to the plan service was out of date, so nothing was sent. "
					+ "Tau is renewing it now: send your message again in a moment.";
				actions = ownKey;
			}
			case SIGN_IN_REFUSED -> {
				text = "The plan service doesn't accept this computer's sign-in, even after Tau renewed it. Nothing was sent. "
					+ "Your plan is not affected. Try again later, or use one of your own keys.";
				actions = ownKey;
			}
			case NOT_LINKED -> {
				text = "This computer isn't linked to " + plan + ", so included models can't answer here. Nothing was sent. "
					+ "Link it in Settings → Plan, or use one of your own keys.";
				actions = List.of(Action.LINK_AGAIN, Action.OWN_KEY);
			}
			case RATE_LIMITED -> {
				text = "The plan service is busy. Nothing was sent. Try again in a moment.";
				actions = ownKey;
			}
			case UNAVAILABLE -> {
				text = "The plan service hit a problem with this message. Try again in a moment.";
				actions = ownKey;
			}
			case UPSTREAM_UNAVAILABLE -> {
				text = "Included models can't answer just now because of a problem on Covia's side. "
					+ "This message wasn't charged. Try again later, or use one of your own keys.";
				actions = ownKey;
			}
			case BAD_REQUEST -> {
				text = "Something in this message, or in how this agent is set up, isn't available with included models. "
					+ "Nothing was sent. They take text and images only: start a new chat, or use one of your own keys.";
				actions = ownKey;
			}
			case CALL_RUNNING -> {
				text = "The plan service is still working on this message, so it wasn't sent or charged a second time. "
					+ "Wait a few minutes for the answer: sending it again after that counts as another message.";
				actions = ownKey;
			}
			case CALL_ALREADY_CHARGED -> {
				text = "This message already ran and counted towards your plan, but its answer didn't arrive. "
					+ "It wasn't sent or charged a second time. Send it again for a new answer, which counts as another message.";
				actions = ownKey;
			}
			case CONNECTION_DROPPED -> {
				text = "The connection to the plan service dropped before the answer was finished. "
					+ "This message may still count towards your plan. Check your connection, then send it again.";
				actions = ownKey;
			}
			case UNREACHABLE -> {
				text = "Tau couldn't reach the plan service. Nothing was sent. Check your connection, then try again in a moment.";
				actions = ownKey;
			}
			default -> {
				return null;
			}
		}
		return new PlanRefusal(code, text, actions, plan);
	}
}
