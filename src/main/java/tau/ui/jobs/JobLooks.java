package tau.ui.jobs;

import tau.JobList;
import tau.ui.components.Times;
import tau.ui.components.Tone;

/** How a job reads in Jobs, Record and Schedule, from the same values in the job's record. */
public final class JobLooks {

	private JobLooks() {
	}

	/** The status in words. */
	static String status(String s) {
		if (s == null || s.isBlank()) return "Unknown";
		return switch (s) {
			case "PENDING" -> "Queued";
			case "STARTED" -> "Running";
			case "PAUSED" -> "Paused";
			case "INPUT_REQUIRED", "AUTH_REQUIRED" -> "Waiting on you";
			case "COMPLETE" -> "Completed";
			case "FAILED" -> "Failed";
			case "TIMEOUT" -> "Timed out";
			case "REJECTED" -> "Refused";
			case "CANCELLED" -> "Cancelled";
			default -> s.charAt(0) + s.substring(1).toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
		};
	}

	/** The {@code Lucide} icon beside the status. */
	static String icon(String status) {
		JobList.Group g = JobList.Group.of(status);
		if (g == null) return "history";
		return switch (g) {
			case ACTIVE -> "PAUSED".equals(status) ? "circle-pause" : "loader-circle";
			case WAITING -> "circle-pause";
			case FAILED -> "circle-alert";
			case TIMED_OUT -> "clock";
			case COMPLETED -> "circle-check";
			case CANCELLED -> "circle-x";
		};
	}

	static Tone tone(String status) {
		JobList.Group g = JobList.Group.of(status);
		if (g == null) return Tone.MUTED;
		return switch (g) {
			case ACTIVE -> "PAUSED".equals(status) ? Tone.MUTED : Tone.ACCENT;
			case WAITING -> Tone.WARNING;
			case FAILED -> Tone.ERROR;
			case TIMED_OUT -> Tone.TIMED_OUT;
			case COMPLETED -> Tone.SUCCESS;
			case CANCELLED -> Tone.MUTED;
		};
	}

	/**
	 * What started it, in words: "You", the agent's name, or the caller; for
	 * a scheduled run, whose schedule it was ("Your schedule").
	 */
	public static String startedBy(JobList.Job job) {
		boolean scheduled = job.schedule() != null;
		return switch (job.starter()) {
			case YOU -> scheduled ? "Your schedule" : "You";
			case AGENTS -> {
				String agent = (job.agent() != null) ? tau.ui.orbit.Orbit.agentName(job.agent()) : "An agent";
				yield scheduled ? agent + "'s schedule" : agent;
			}
			case OTHERS -> {
				String other = (job.caller() != null) ? shortDID(job.caller()) : "Someone else";
				yield scheduled ? other + "'s schedule" : other;
			}
			case SCHEDULE -> JobList.Starter.SCHEDULE.label;
		};
	}

	/** The line under a job's title: what it ran, who started it, when, and for how long. */
	static String meta(JobList.Job job, long now) {
		StringBuilder line = new StringBuilder();
		if (job.purpose() != null) line.append(tau.JobList.onScreen(job.name())).append(" · ");
		line.append(startedBy(job));
		if (job.created() > 0) line.append(" · ").append(Times.relative(job.created(), now));
		if (job.created() > 0 && !"PENDING".equals(job.status())) {
			line.append(" · ").append(job.ended() ? "took " : "for ").append(Times.elapsed(job.elapsed(now)));
		}
		return line.toString();
	}

	/** A DID shortened for a line of text: its last part. */
	static String shortDID(String did) {
		int colon = did.lastIndexOf(':');
		String tail = (colon >= 0) ? did.substring(colon + 1) : did;
		return (tail.length() > 16) ? tail.substring(0, 6) + "…" + tail.substring(tail.length() - 4) : tail;
	}
}
