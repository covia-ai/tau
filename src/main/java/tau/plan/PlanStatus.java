package tau.plan;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The plan as the service last described it ({@code GET /v1/plan}): what
 * Settings → Plan, the picker, and refusal cards are drawn from. Display only:
 * the service enforces every limit, so an edited copy changes nothing.
 * {@code serviceStopped} is the operator's stop switch, on for every account.
 * {@code endedAt} is when an ended plan ended, which for a plan cancelled at
 * once comes before {@code periodEnd}; null while it runs, or from a service
 * that does not send it. {@code monthChecking} and {@code dayChecking} are the
 * parts of the month's usage and of the daily limit held for calls whose cost the
 * service is still finding out: 0 from a service that does not send them.
 */
public record PlanStatus(String planName, State state, boolean cancelAtPeriodEnd, Instant periodEnd, Instant graceUntil,
		String pausedReason, int monthPercent, int dayPercent, Instant resetsAt, Instant dayResetsAt,
		int dailyLimitPercent, boolean backgroundAllowed, List<IncludedModel> models, Refusal lastRefusal,
		Instant fetchedAt, String raw, boolean serviceStopped, Instant endedAt, int monthChecking, int dayChecking) {

	public enum State {
		ACTIVE, PAST_DUE, PAUSED, ENDED;

		static State of(String s) {
			return switch (s == null ? "" : s) {
				case "past_due" -> PAST_DUE;
				case "paused" -> PAUSED;
				case "ended" -> ENDED;
				default -> ACTIVE;
			};
		}
	}

	/** A model the plan includes: its OpenRouter id, the name, and the maker shown in the picker. */
	public record IncludedModel(String id, String label, String maker, boolean isDefault) {
	}

	/** The service's account of the last refused request. */
	public record Refusal(String code, String model, Instant resetsAt, Instant at) {
	}

	/** Whether included models are expected to work just now (the service still decides). */
	public boolean usable() {
		return state == State.ACTIVE || state == State.PAST_DUE;
	}

	/**
	 * When the plan ended, as far as it is known: {@code endedAt}, or else the
	 * period's end once that has passed (a plan cancelled at its period's end).
	 * Null when not known: a service that does not send {@code endedAt}, for a
	 * plan that ended before its period would have, gives no true date.
	 */
	public Instant endedOn(Instant now) {
		if (state != State.ENDED) return null;
		if (endedAt != null) return endedAt;
		Instant at = fetchedAt != null ? fetchedAt : now;
		return (periodEnd != null && !periodEnd.isAfter(at)) ? periodEnd : null;
	}

	/** This status without when it was read: equal for two reads that would draw the same screen. */
	PlanStatus shown() {
		return new PlanStatus(planName, state, cancelAtPeriodEnd, periodEnd, graceUntil, pausedReason, monthPercent,
			dayPercent, resetsAt, dayResetsAt, dailyLimitPercent, backgroundAllowed, models, lastRefusal, null, null,
			serviceStopped, endedAt, monthChecking, dayChecking);
	}

	@SuppressWarnings("unchecked")
	public static PlanStatus parse(String json) {
		Map<String, Object> m = convex.core.util.JSON.jvm(json);
		Map<String, Object> usage = map(m.get("usage"));
		List<IncludedModel> models = new ArrayList<>();
		if (m.get("models") instanceof List<?> list) {
			for (Object o : list) {
				Map<String, Object> mm = map(o);
				models.add(new IncludedModel(str(mm, "id"), str(mm, "label"), str(mm, "maker"),
					Boolean.TRUE.equals(mm.get("default"))));
			}
		}
		Refusal refusal = null;
		if (m.get("lastRefusal") instanceof Map<?, ?> r) {
			Map<String, Object> rr = (Map<String, Object>) r;
			refusal = new Refusal(str(rr, "code"), str(rr, "model"), time(rr, "resetsAt"), time(rr, "at"));
		}
		return new PlanStatus(str(m, "planName"), State.of(str(m, "status")), Boolean.TRUE.equals(m.get("cancelAtPeriodEnd")),
			time(m, "periodEnd"), time(m, "graceUntil"), str(m, "pausedReason"), num(usage, "monthPercent"),
			num(usage, "dayPercent"), time(usage, "resetsAt"), time(usage, "dayResetsAt"),
			usage.containsKey("dailyLimitPercent") ? num(usage, "dailyLimitPercent") : 100,
			!Boolean.FALSE.equals(m.get("backgroundAllowed")), List.copyOf(models), refusal, time(m, "fetchedAt"), json,
			Boolean.TRUE.equals(m.get("serviceStopped")), time(m, "endedAt"),
			num(usage, "monthCheckingPercent"), num(usage, "dayCheckingPercent"));
	}

	@SuppressWarnings("unchecked")
	static Map<String, Object> map(Object o) {
		return (o instanceof Map<?, ?> mm) ? (Map<String, Object>) mm : Map.of();
	}

	static String str(Map<String, Object> m, String k) {
		Object v = m.get(k);
		return v == null ? null : v.toString();
	}

	static int num(Map<String, Object> m, String k) {
		Object v = m.get(k);
		int n = (v instanceof Number x) ? x.intValue() : 0;
		return Math.max(0, Math.min(100, n));
	}

	static Instant time(Map<String, Object> m, String k) {
		Object v = m.get(k);
		if (v == null) return null;
		try {
			return Instant.parse(v.toString());
		} catch (Exception e) {
			return null;
		}
	}
}
