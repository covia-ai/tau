package tau.ui.jobs;

import java.awt.Component;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.ListCellRenderer;

import tau.JobList;
import tau.ui.components.Badge;
import tau.ui.components.Labels;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import tau.ui.components.Tone;
import net.miginfocom.swing.MigLayout;

/**
 * One row of the Jobs list: the status as a badge in its tone, the job's
 * title, a line of what ran, who started it, when and for how long, and the
 * status in words on a pill of the same tone.
 * One panel paints every row, so a long list costs only the rows on screen.
 */
@SuppressWarnings("serial")
final class JobRenderer extends JPanel implements ListCellRenderer<JobList.Job> {

	private final Badge icon = new Badge("history", Tone.MUTED, 28);
	private final JLabel title = Labels.lead(" ");
	private final JLabel meta = Labels.small(" ");
	private final JobStatus status = new JobStatus(null);
	private long now = System.currentTimeMillis();

	JobRenderer() {
		super(new MigLayout("insets 5 14 5 14, fillx, gapx 12, gapy 1", "[]12[grow,fill,100:]12[]", "[][]"));
		add(icon, "spany 2, aligny center");
		add(title, "wmin 0");
		add(status, "spany 2, aligny center, wrap");
		Styles.classes(status, Styles.SMALL);
		status.pill();
		add(meta, "wmin 0");
		setBorder(BorderFactory.createCompoundBorder(
			BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.line()), getBorder()));
	}

	/** The time "how long ago" and "for how long" are measured from, set once per paint of the list. */
	void now(long millis) {
		now = millis;
	}

	@Override
	public Component getListCellRendererComponent(JList<? extends JobList.Job> list, JobList.Job job, int index,
			boolean selected, boolean focused) {
		int pad = tau.ui.components.Density.pad(5);
		((MigLayout) getLayout()).setLayoutConstraints("insets " + pad + " 14 " + pad + " 14, fillx, gapx 12, gapy 1");
		if (job == null) {
			icon.show("history", Tone.MUTED);
			title.setText(" ");
			setToolTipText(null);
			meta.setText(" ");
			status.setText(" ");
			status.setIcon(null);
			status.setVisible(false);
			return this;
		}
		icon.show(JobLooks.icon(job.status()), JobLooks.tone(job.status()));
		title.setText(job.title());
		// A narrow list cuts the title at its end, so its start always shows; the whole title is the tooltip.
		setToolTipText(job.title());
		meta.setText(JobLooks.meta(job, now));
		status.setVisible(true);
		status.setStatus(job.status());
		// The badge at the head of the row carries the icon; the pill carries the words.
		status.setIcon(null);
		setBackground(selected ? Theme.accentGround(0.14f) : Theme.panel());
		setOpaque(true);
		return this;
	}
}
