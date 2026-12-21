package tau.ui.jobs;

import tau.ui.components.Lucide;
import tau.ui.components.StatusLabel;
import tau.ui.components.Tone;

/** A job's status in the list, detail and Record. Takes the original status code, including on a reused row. */
@SuppressWarnings("serial")
public final class JobStatus extends StatusLabel {

	public JobStatus(String code) {
		super(" ", null, Tone.MUTED);
		setStatus(code);
	}

	/** The same words for the timeline and for readers of a table model. */
	public static String text(String code) {
		return JobLooks.status(code);
	}

	public void setStatus(String code) {
		setText(text(code));
		tone(JobLooks.tone(code));
		setIcon(Lucide.icon(JobLooks.icon(code), 14, () -> tone().colour()));
	}
}
