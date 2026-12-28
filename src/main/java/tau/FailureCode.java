package tau;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.exception.CoviaException;
import covia.exception.JobFailedException;

/**
 * What a failure tells a program, beside its words: the {@code errorCode} a
 * job records and the facts ({@code info}) that go with it (Covia's JOBS.md,
 * "Optional adapter-specific error codes"). Most failures have none, and
 * neither has a record from before Covia 0.13.0.
 */
public record FailureCode(String code, AMap<AString, ACell> info) {

	/** Covia's code for a message to an agent elsewhere that never left: nothing could be connected to. */
	public static final String AGENT_NOT_SENT = "a2a:not-sent";
	/** Covia's code for a message an agent elsewhere may have received without confirming it. */
	public static final String AGENT_NO_RESPONSE = "a2a:no-response";

	/** Whether this says a message to an agent elsewhere was never sent. */
	public boolean agentNotSent() {
		return AGENT_NOT_SENT.equals(code);
	}

	/**
	 * Whether this says an agent elsewhere may have a message it did not
	 * confirm. The code is named whole: a model's and a tool server's own
	 * codes end the same way and mean something else.
	 */
	public boolean agentMayHaveIt() {
		return AGENT_NO_RESPONSE.equals(code);
	}

	/** A failure that has none. */
	public static final FailureCode NONE = new FailureCode(null, null);

	/** The code of {@code failure}: its own, else that of the nearest failure behind it that has one. */
	public static FailureCode of(Throwable failure) {
		for (Throwable t = failure; t != null; t = (t.getCause() == t) ? null : t.getCause()) {
			if (t instanceof JobFailedException job) {
				if (job.getErrorCode() != null) return new FailureCode(job.getErrorCode(), job.getInfo());
			} else if (t instanceof CoviaException typed && typed.failureCode() != null) {
				return new FailureCode(typed.failureCode(), typed.failureInfo());
			}
		}
		return NONE;
	}

	/** The code a job's {@code record} holds. */
	public static FailureCode of(ACell record) {
		AString code = RT.ensureString(RT.getIn(record, Fields.ERROR_CODE));
		return (code == null) ? NONE : new FailureCode(code.toString(), RT.ensureMap(RT.getIn(record, Fields.INFO)));
	}

	/** The fact {@code key} names, or null when the failure gives none. */
	public String fact(AString key) {
		ACell value = RT.getIn(info, key);
		return (value == null) ? null : value.toString();
	}
}
