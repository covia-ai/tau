package tau.ui.chat;

import java.awt.BorderLayout;
import java.awt.Component;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.Timer;

import tau.chat.LiveTurn;
import tau.ui.components.Borders;
import tau.ui.components.Buttons;
import tau.ui.components.Card;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.PressButton;
import tau.ui.components.Styles;
import tau.ui.components.Theme;

/**
 * Compact assistant-side progress bubble for an in-flight turn.
 *
 * <p>The summary is deliberately supplied by real send/cycle events. It must
 * never be manufactured from elapsed time: once Covia exposes its live agent
 * tap, safe narration and tool-name events can update this same component.
 *
 * <p>A reply has no deadline — a turn takes as long as it takes — so once one
 * has run for a while the bubble offers a small stop control. What stopping
 * means is the owner's call ({@code ChatPanel} asks which); this component
 * only shows the control and reports the press.
 *
 * <p>While the model being asked has sent nothing for {@link #QUIET_AFTER_MS},
 * a line under the summary says for how long, and the stop control shows: the
 * venue gives up only much later, and until then the choice is the owner's.
 *
 * <p>Once a tool call has run {@link #LONG_STEP_MS}, a step row under a
 * hairline names it with its own time, while the top line keeps the turn's.
 * When the call's job is known and the owner can stop a step, the row offers
 * {@link #STOP_STEP}, which ends that call alone; the press is reported and
 * the button waits as {@link #STOPPING} until the call returns.
 */
@SuppressWarnings("serial")
final class ThinkingBubble extends Card {

	static final long SHOW_ELAPSED_AFTER_MS = 8_000;
	/** A turn this long is worth a way out. */
	static final long SHOW_STOP_AFTER_MS = 20_000;
	/** A tool step this long gets a row of its own, with its own time, and can be stopped. */
	static final long LONG_STEP_MS = 10_000;
	/** A model this long silent is worth saying so: a slow one still sends signs of life. */
	static final long QUIET_AFTER_MS = 30_000;
	/** Room for a long step's name beside its time. */
	static final int STEP_LABEL_CHARS = 32;

	static final String STOP_REPLY_TIP = "Stop this reply";
	static final String TURN_TIME_TIP = "How long this reply has taken";
	static final String STEP_TIME_TIP = "How long this step has been running";
	/** The step row's name when the summary already names the step. */
	static final String THIS_STEP = "This step";
	/** A step whose label never came. */
	static final String A_STEP = "A step";
	static final String STOP_STEP = "Stop step";
	static final String STOP_STEP_TIP = "End this step alone; the reply carries on without its result";
	static final String STOPPING = "Stopping…";

	private final LongSupplier now;
	private final TypingIndicator indicator = new TypingIndicator();
	private final JLabel summary = Styles.classes(Labels.text(""), Styles.SMALL);
	final JLabel elapsed = Labels.small("");
	private final Component stopGap = Box.createHorizontalStrut(6);
	final JButton stop;
	private final Timer clock;
	private long startedAt;
	/** The tool call running longest this turn, or null: read on each tick. */
	private Supplier<LiveTurn.Running> longestRunning = () -> null;

	/** How long the model has sent nothing, in milliseconds: read on each tick. */
	private LongSupplier silence = () -> 0;
	final JLabel quiet = Labels.small("");

	/** Says the turn is held up by a question for the owner, and leads to it. */
	final JPanel askedRow = new JPanel(new BorderLayout(12, 0));
	/** Where a press of Answer goes, or null while nothing is asked. */
	private Runnable onAnswer;

	final JPanel stepRow = new JPanel(new BorderLayout(8, 0));
	final JLabel stepName = Styles.classes(Labels.text(""), Styles.SMALL);
	final JLabel stepTime = Labels.small("");
	final PressButton stopStep;
	/** The widest the bubble may be, read on layout; zero or less for no limit. */
	private java.util.function.IntSupplier room = () -> 0;
	/** Where a press of Stop step goes, or null while the owner cannot stop a step. */
	private Consumer<LiveTurn.Running> onStopStep;
	/** The step shown in the row, as of the last tick. */
	private LiveTurn.Running shown;
	/** The call whose stop was asked for, until it returns or the stop fails. */
	private String stopping;

	/**
	 * @param onStop called on the event thread when the stop control is pressed
	 */
	ThinkingBubble(String initialSummary, Runnable onStop) {
		this(initialSummary, onStop, System::nanoTime);
	}

	ThinkingBubble(String initialSummary, Runnable onStop, LongSupplier nanoClock) {
		super(20);
		this.now = nanoClock;
		setLayout(new BorderLayout(0, 8));
		setBorder(BorderFactory.createEmptyBorder(10, 14, 10, 14));

		setSummary(initialSummary);
		summary.setMinimumSize(new java.awt.Dimension(0, 0));
		elapsed.setVisible(false);
		elapsed.setToolTipText(TURN_TIME_TIP);

		stop = Buttons.icon(Lucide.icon("x", 14, Theme::muted), STOP_REPLY_TIP);
		// Compact enough to sit on the text line without growing the bubble, and
		// a click leaves the composer its focus.
		Styles.style(stop, "toolbar.margin: 1,1,1,1");
		stop.setRequestFocusEnabled(false);
		stop.setVisible(false);
		stopGap.setVisible(false);
		stop.addActionListener(e -> onStop.run());

		Box trailing = Box.createHorizontalBox();
		trailing.add(elapsed);
		trailing.add(stopGap);
		trailing.add(stop);

		JPanel top = new JPanel(new BorderLayout(10, 0));
		top.setOpaque(false);
		top.add(indicator, BorderLayout.WEST);
		top.add(summary, BorderLayout.CENTER);
		top.add(trailing, BorderLayout.EAST);
		add(top, BorderLayout.NORTH);

		Box name = Box.createHorizontalBox();
		name.add(Labels.icon(Lucide.icon("wrench", 14, Theme::muted)));
		name.add(Box.createHorizontalStrut(8));
		// In a narrow chat the name gives way, cut with "…", before its time or Stop step does.
		stepName.setMinimumSize(new java.awt.Dimension(0, 0));
		name.add(stepName);
		name.add(Box.createHorizontalStrut(6));
		stepTime.setToolTipText(STEP_TIME_TIP);
		name.add(stepTime);
		name.add(Box.createHorizontalGlue());
		stopStep = Buttons.danger(STOP_STEP, this::pressStopStep);
		stopStep.setToolTipText(STOP_STEP_TIP);
		stopStep.setVisible(false);
		stepRow.setOpaque(false);
		stepRow.setBorder(BorderFactory.createCompoundBorder(Borders.hairlineTop(),
			BorderFactory.createEmptyBorder(8, 0, 0, 0)));
		stepRow.add(name, BorderLayout.CENTER);
		stepRow.add(stopStep, BorderLayout.EAST);
		stepRow.setVisible(false);
		add(stepRow, BorderLayout.CENTER);
		quiet.setMinimumSize(new java.awt.Dimension(0, 0));
		quiet.setVisible(false);
		askedRow.setOpaque(false);
		askedRow.add(Styles.classes(Labels.text("Waiting for your answer"), Styles.SMALL), BorderLayout.CENTER);
		askedRow.add(Buttons.action("Answer", () -> {
			if (onAnswer != null) onAnswer.run();
		}), BorderLayout.EAST);
		askedRow.setVisible(false);
		// Not there while it holds nothing, or the gap above it would leave a blank band
		JPanel foot = new JPanel(new BorderLayout(0, 8)) {
			@Override
			public boolean isVisible() {
				return askedRow.isVisible() || quiet.isVisible();
			}
		};
		foot.setOpaque(false);
		foot.add(askedRow, BorderLayout.NORTH);
		foot.add(quiet, BorderLayout.CENTER);
		add(foot, BorderLayout.SOUTH);

		clock = new Timer(1_000, e -> tick());
	}

	void start() {
		start(now.getAsLong());
	}

	/** Starts for a turn that began at {@code since}, on the bubble's clock. */
	void start(long since) {
		startedAt = since;
		elapsed.setVisible(false);
		elapsed.setText("");
		stop.setVisible(false);
		stopGap.setVisible(false);
		quiet.setVisible(false);
		showStep(null);
		indicator.start();
		clock.start();
		tick();
	}

	void stop() {
		clock.stop();
		indicator.stop();
	}

	/**
	 * Where the bubble reads the widest it may be, on each layout: the chat's
	 * width less what sits beside it. Narrower than it would like, the summary
	 * and the step's name are cut with "…"; the times and stop controls stay whole.
	 */
	void fitWithin(java.util.function.IntSupplier width) {
		room = (width != null) ? width : () -> 0;
	}

	@Override
	public java.awt.Dimension getPreferredSize() {
		java.awt.Dimension d = super.getPreferredSize();
		int max = room.getAsInt();
		if (max > 0 && d.width > max) d.width = Math.max(max, getMinimumSize().width);
		return d;
	}

	/** Where the bubble reads the turn's longest-running tool call, on each tick. */
	void followRunning(Supplier<LiveTurn.Running> source) {
		longestRunning = (source != null) ? source : () -> null;
	}

	/** Where the bubble reads how long the model has sent nothing, in milliseconds, on each tick. */
	void followSilence(LongSupplier source) {
		silence = (source != null) ? source : () -> 0;
	}

	/**
	 * Where a press of Stop step goes, on the event thread, with the step as
	 * the row showed it; null takes the button away. The button shows only
	 * for a call whose id is known.
	 */
	void onStopStep(Consumer<LiveTurn.Running> action) {
		onStopStep = action;
		showStep(shown);
	}

	/** The stop of call {@code id} did not happen: Stop step comes back, if the call still runs. */
	void stepNotStopped(String id) {
		if (id == null || !id.equals(stopping)) return;
		stopping = null;
		showStep(shown);
	}

	/** The turn waits on a question for the owner, which {@code open} shows them; null when it no longer does. */
	void setAsked(Runnable open) {
		onAnswer = open;
		if (askedRow.isVisible() == (open != null)) return;
		askedRow.setVisible(open != null);
		revalidate();
		repaint();
	}

	/** Replace the brief display-safe description of the current real activity. */
	void setSummary(String text) {
		if (text == null || text.isBlank()) return;
		summary.setText(text);
		revalidate();
		repaint();
	}

	void tick() {
		long ms = (now.getAsLong() - startedAt) / 1_000_000;
		LiveTurn.Running step = longestRunning.get();
		boolean longStep = step != null && step.millis() >= LONG_STEP_MS;
		boolean changed = showStep(longStep ? step : null);
		long silent = silence.getAsLong();
		boolean gone = silent >= QUIET_AFTER_MS;
		if (gone) changed |= set(quiet, "Nothing from the model for " + clock(silent));
		if (quiet.isVisible() != gone) {
			quiet.setVisible(gone);
			changed = true;
		}
		if (ms < SHOW_ELAPSED_AFTER_MS && !longStep && !gone) {
			if (changed) revalidate();
			return;
		}
		String text = clock(ms);
		if (!text.equals(elapsed.getText())) {
			elapsed.setText(text);
			changed = true;
		}
		if (!elapsed.isVisible()) {
			elapsed.setVisible(true);
			changed = true;
		}
		if ((ms >= SHOW_STOP_AFTER_MS || longStep || gone) && !stop.isVisible()) {
			stopGap.setVisible(true);
			stop.setVisible(true);
			changed = true;
		}
		if (changed) revalidate();
	}

	/** Shows {@code step} in the step row, or hides the row for null. @return whether anything changed */
	private boolean showStep(LiveTurn.Running step) {
		LiveTurn.Running was = shown;
		shown = step;
		if (step == null) {
			stopping = null;
			if (!stepRow.isVisible()) return false;
			stepRow.setVisible(false);
			return true;
		}
		// A different call in the row: any stop asked for was for the one before.
		if (stopping != null && !stopping.equals(step.id())) stopping = null;
		boolean changed = !stepRow.isVisible() || was == null || !java.util.Objects.equals(was.id(), step.id());
		changed |= set(stepName, stepName(step, summary.getText()));
		stepName.setToolTipText(step.tool());
		changed |= set(stepTime, stepTime(step));
		boolean offer = onStopStep != null && step.id() != null;
		if (stopStep.isVisible() != offer) {
			stopStep.setVisible(offer);
			changed = true;
		}
		boolean waiting = stopping != null;
		changed |= set(stopStep, waiting ? STOPPING : STOP_STEP);
		stopStep.setEnabled(!waiting);
		stepRow.setVisible(true);
		return changed;
	}

	private void pressStopStep() {
		LiveTurn.Running step = shown;
		if (step == null || step.id() == null || onStopStep == null || stopping != null) return;
		stopping = step.id();
		showStep(step);
		revalidate();
		onStopStep.accept(step);
	}

	private static boolean set(JLabel label, String text) {
		if (text.equals(label.getText())) return false;
		label.setText(text);
		return true;
	}

	private static boolean set(javax.swing.AbstractButton button, String text) {
		if (text.equals(button.getText())) return false;
		button.setText(text);
		return true;
	}

	/**
	 * A long-running step's name in its row: {@link #THIS_STEP} when the
	 * summary already names it, so the name shows once, else its label cut to
	 * fit.
	 */
	static String stepName(LiveTurn.Running step, String summary) {
		String label = step.label();
		if (label == null || label.isBlank()) return A_STEP;
		if (summary != null && summary.startsWith(label)) return THIS_STEP;
		if (label.length() > STEP_LABEL_CHARS) return label.substring(0, STEP_LABEL_CHARS - 1).stripTrailing() + "…";
		return label;
	}

	/** A long-running step's own time, after its name. */
	static String stepTime(LiveTurn.Running step) {
		return "· " + clock(step.millis());
	}

	static String clock(long ms) {
		long seconds = ms / 1_000;
		return String.format(java.util.Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
	}
}
