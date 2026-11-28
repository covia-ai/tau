package tau.ui.settings;

import java.util.List;
import java.util.function.Supplier;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

import tau.SkillFeedback;
import tau.ui.binding.Watcher;
import tau.ui.components.Buttons;
import tau.ui.components.Chip;
import tau.ui.components.Disclosure;
import tau.ui.components.EmptyState;
import tau.ui.components.Labels;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.components.Times;
import tau.ui.components.Tone;
import convex.core.data.ACell;
import convex.core.lang.RT;
import covia.lattice.Workspace;
import net.miginfocom.swing.MigLayout;

/**
 * Settings → Skill feedback: the misses the assistant and its agents report
 * ({@link SkillFeedback}), open ones first, followed live from the acting
 * principal's workspace while the page shows. Read-only: each entry opens to
 * its details and copies as Markdown, for an issue; closing one is the
 * improvement loop's, which sets its status and resolution.
 */
@SuppressWarnings("serial")
public final class SkillFeedbackPanel extends SettingsPage {

	private final Supplier<Workspace> workspace;
	private final JLabel count = Styles.classes(Labels.small(" "), Styles.SMALL, Styles.MUTED);
	private final JPanel list = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 8", "[grow,fill]", ""));
	private Watcher.Watch<?> watch;
	/** The backlog value on screen, so a change elsewhere in the workspace is skipped; null before the first read. */
	private ACell shown;
	private static final ACell EMPTY = convex.core.data.Maps.empty();

	/** {@code workspace}: the acting principal's workspace, or null while the venue is not up. */
	public SkillFeedbackPanel(Supplier<Workspace> workspace) {
		super(null);
		this.workspace = workspace;
		list.setOpaque(false);
		addSpan(count, "gapbottom 6");
		addSpan(list);
		show(List.of());
	}

	/** Follows the acting principal's workspace while the page shows; call again after a principal switch. */
	public void bind() {
		if (watch != null) watch.close();
		Workspace w = workspace.get();
		shown = null;
		watch = (w == null) ? null : Watcher.watch(list, w, this::changed);
		if (w == null) show(List.of());
	}

	/**
	 * The workspace changed: rebuilt only when the backlog did, so another
	 * write to the workspace leaves an opened entry open.
	 */
	private void changed(ACell workspace) {
		ACell feedback = RT.getIn(workspace, SkillFeedback.KEY);
		if (feedback == null) feedback = EMPTY;
		if (feedback.equals(shown)) return;
		shown = feedback;
		show(SkillFeedback.of(workspace));
	}

	/** Shows {@code entries} in the order given. */
	void show(List<SkillFeedback.Entry> entries) {
		list.removeAll();
		long open = entries.stream().filter(SkillFeedback.Entry::open).count();
		count.setText(entries.isEmpty() ? " " : open + " open · " + (entries.size() - open) + " resolved");
		if (entries.isEmpty()) {
			list.add(new EmptyState("message-square-text", Tone.ACCENT, "No skill feedback",
				"When the assistant can't load a skill, lacks a tool it needs or meets conflicting instructions, "
					+ "it reports it here, and the improvement loop works from the list."));
		}
		long now = System.currentTimeMillis();
		for (SkillFeedback.Entry e : entries) list.add(row(e, now));
		revalidate();
		repaint();
	}

	private static JComponent row(SkillFeedback.Entry e, long now) {
		JPanel head = new JPanel(new MigLayout("insets 0, gap 8, fillx", "[grow,fill][]", ""));
		head.setOpaque(false);
		head.add(Labels.text(e.summary() == null ? e.id() : e.summary()), "wmin 0");
		String when = (e.created() > 0) ? Times.relative(e.created(), now) : "";
		head.add(Styles.classes(Labels.small(when), Styles.SMALL, Styles.MUTED));
		JPanel body = new JPanel(new MigLayout("insets 4 0 8 0, fillx, wrap 1", "[grow,fill]", ""));
		body.setOpaque(false);
		body.add(SelectableText.technical(e.markdown()), "wmin 0");
		body.add(Buttons.copy("as Markdown", e::markdown), "align left");
		Chip state = e.open() ? new Chip(e.category() == null ? "Open" : e.category(), null, Tone.WARNING)
			: new Chip(e.status(), null, Tone.SUCCESS);
		return new Disclosure(head, body).trailing(state);
	}
}
