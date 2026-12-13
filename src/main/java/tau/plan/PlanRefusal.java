package tau.plan;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A refused included-model request, in the words the chat shows: what failed,
 * whether anything was sent to the model, and what to do next. The service
 * refuses before forwarding for every plan code but {@code plan_unavailable},
 * a fault that may come after it; a gateway Tau could not connect to received
 * nothing. Only the plan's own codes and that failed connection make a card;
 * any other failure is the provider's, and keeps the chat's usual error.
 */
public record PlanRefusal(String code, String text, List<Action> actions) {

	/** A next step offered on the card. */
	public enum Action {
		OWN_KEY("Use one of your own keys"), SEE_PLAN("See plan"), RAISE_TODAY("Raise today's limit"),
		CHOOSE_MODEL("Choose another model"), LINK_AGAIN("Link again"), MANAGE_BILLING("Manage billing");

		public final String label;

		Action(String label) {
			this.label = label;
		}
	}

	public static final String LIMIT = "plan_limit_reached";
	public static final String DAILY_LIMIT = "plan_daily_limit_reached";
	public static final String MODEL_NOT_INCLUDED = "plan_model_not_included";
	public static final String INACTIVE = "plan_inactive";
	public static final String PAUSED = "plan_paused";
	public static final String KEY_INVALID = "plan_key_invalid";
	public static final String RATE_LIMITED = "plan_rate_limited";
	public static final String UNAVAILABLE = "plan_unavailable";
	/** Tau's own name for a gateway it could not connect to; the service never sends it. */
	public static final String UNREACHABLE = "plan_unreachable";

	/** The model call's failure when it could not connect to OpenRouter's route, the one included models take. */
	static final String NO_CONNECTION = "Could not reach model provider openrouter ";

	/**
	 * Whether a failed model call could not connect to the included-model route at all.
	 * Only a card on an included model: on the owner's own OpenRouter key it is the provider's.
	 */
	public static boolean unreachable(String failureMessage) {
		return failureMessage != null && failureMessage.contains(NO_CONNECTION);
	}

	static final Pattern CODE = Pattern.compile("\\b(plan_(?:limit_reached|daily_limit_reached|model_not_included|inactive|paused|key_invalid|rate_limited|unavailable))\\b");

	/** The plan code in a failed job's message ({@code HTTP 402, plan_limit_reached: …}), or null. */
	public static String codeIn(String failureMessage) {
		if (failureMessage == null) return null;
		Matcher m = CODE.matcher(failureMessage);
		return m.find() ? m.group(1) : null;
	}

	static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM", Locale.UK);
	static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK);

	/**
	 * The card for {@code code}, or null when it is not a plan refusal. {@code model} is the
	 * model's name as shown, {@code resetsAt} when the limit resets, {@code reason} why
	 * included models are paused, all optional.
	 */
	public static PlanRefusal of(String code, String model, Instant resetsAt, String reason, ZoneId zone) {
		if (code == null) return null;
		String date = resetsAt == null ? "the start of next month" : DATE.format(resetsAt.atZone(zone));
		String time = resetsAt == null ? "midnight" : TIME.format(resetsAt.atZone(zone));
		String name = (model == null || model.isBlank()) ? "This model" : model;
		return switch (code) {
			case LIMIT -> new PlanRefusal(code, "This month's included usage is used up. Nothing was sent to the model. "
				+ "It resets on " + date + ".", List.of(Action.OWN_KEY, Action.SEE_PLAN));
			case DAILY_LIMIT -> new PlanRefusal(code, "Today's limit for included models is reached. Nothing was sent. "
				+ "It resets at " + time + ".", List.of(Action.RAISE_TODAY, Action.OWN_KEY));
			case MODEL_NOT_INCLUDED -> new PlanRefusal(code, name + " is no longer included in your plan. Nothing was sent.",
				List.of(Action.CHOOSE_MODEL));
			case INACTIVE, PAUSED -> new PlanRefusal(code, "Included models are paused: "
				+ (reason == null || reason.isBlank() ? (INACTIVE.equals(code) ? "the plan has ended" : "see billing") : reason)
				+ ". Nothing was sent.", List.of(Action.MANAGE_BILLING, Action.OWN_KEY));
			case KEY_INVALID -> new PlanRefusal(code, "This computer's plan link stopped working. Nothing was sent.",
				List.of(Action.LINK_AGAIN));
			case RATE_LIMITED -> new PlanRefusal(code, "The plan service is busy. Nothing was sent. "
				+ "Try again in a moment.", List.of(Action.OWN_KEY));
			case UNAVAILABLE -> new PlanRefusal(code, "The plan service hit a problem with this message. "
				+ "Try again in a moment.", List.of(Action.OWN_KEY));
			case UNREACHABLE -> new PlanRefusal(code, "Tau couldn't reach the plan service. Nothing was sent. "
				+ "Check your connection, then try again in a moment.", List.of(Action.OWN_KEY));
			default -> null;
		};
	}
}
