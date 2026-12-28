package tau.ui.components;

import java.awt.Component;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.SwingWorker;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tau.KeyCheck;
import tau.ui.Problems;

/**
 * A <b>Test</b> button for a model and its key, and the answer beneath it: the
 * check ({@link KeyCheck}) runs off the event thread, then a line in a tone
 * says how it went and, under it, the venue's own reason for a failure, which
 * can be selected and copied. What to test is read on the event thread when
 * the button is pressed ({@code prepare}). A change to what the answer
 * describes clears it ({@link #reset}), and drops one still on its way.
 * A failure the app recognises ({@link Problems}) also says what to try, and a
 * pass may offer a next step ({@link #onPass}).
 */
@SuppressWarnings("serial")
public final class KeyTest extends JPanel {

	private static final Logger log = LoggerFactory.getLogger(KeyTest.class);

	/** The names of the Test button and of the next step a pass offers. */
	public static final String TEST = "key-test", NEXT = "key-test-next";

	private final JButton button = Buttons.small("Test");
	/** What to do after a pass; hidden unless the last test passed and {@link #offered} held. */
	private final JButton next = Buttons.small(" ");
	private BooleanSupplier offered = () -> false;
	private Runnable step = () -> { };
	private final StatusLabel status = new StatusLabel(" ", null, Tone.MUTED);
	/** What to try, for a failure {@link Problems} recognises. */
	private final SelectableText hint = SelectableText.description("").wrapAt(400);
	/** As wide as a settings field may grow, so a long reason wraps within it. */
	private final SelectableText reason = SelectableText.description("").small().wrapAt(400);
	private final Supplier<Supplier<KeyCheck.Result>> prepare;
	private boolean wanted = true;
	private boolean running;
	/** Bumped whenever what the answer describes changes, so an answer for the old one is dropped. */
	private int generation;

	public KeyTest(Supplier<Supplier<KeyCheck.Result>> prepare) {
		this.prepare = prepare;
		setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
		setOpaque(false);
		button.setToolTipText("Send the model one short request to check that it and the key work");
		button.setName(TEST);
		next.setName(NEXT);
		button.addActionListener(e -> run());
		next.addActionListener(e -> step.run());
		button.setAlignmentX(Component.LEFT_ALIGNMENT);
		status.setAlignmentX(Component.LEFT_ALIGNMENT);
		add(button);
		add(Box.createVerticalStrut(6));
		add(status);
		add(Box.createVerticalStrut(2));
		add(hint);
		hint.setVisible(false);
		add(reason);
		reason.setVisible(false);
		next.setAlignmentX(Component.LEFT_ALIGNMENT);
		add(next);
		next.setVisible(false);
	}

	/**
	 * Offers {@code label} under the answer when a test passes while
	 * {@code offered} holds. It goes with the answer, so it always acts on
	 * what was tested.
	 */
	public void onPass(String label, BooleanSupplier offered, Runnable step) {
		next.setText(label);
		this.offered = offered;
		this.step = step;
	}

	/** Enables the button, unless a test is already running. */
	public void setTestEnabled(boolean on) {
		wanted = on;
		button.setEnabled(on && !running);
	}

	/** Clears the answer: the model or key it described has changed. One still running is not shown. */
	public void reset() {
		generation++;
		answer(" ", null, Tone.MUTED, null, null);
	}

	private void run() {
		Supplier<KeyCheck.Result> test = prepare.get();
		int asked = ++generation;
		running = true;
		button.setEnabled(false);
		answer("Testing…", "loader-circle", Tone.MUTED, null, null);
		new SwingWorker<KeyCheck.Result, Void>() {
			@Override
			protected KeyCheck.Result doInBackground() {
				return test.get();
			}

			@Override
			protected void done() {
				running = false;
				button.setEnabled(wanted);
				if (asked != generation) return;
				try {
					KeyCheck.Result r = get();
					answer(headline(r), r.ok() ? "circle-check" : "circle-alert", r.ok() ? Tone.SUCCESS : Tone.ERROR,
						hint(r), r.message());
					next.setVisible(r.ok() && offered.getAsBoolean());
				} catch (ExecutionException e) {
					log.warn("The model test could not run", e.getCause());
					answer("The test couldn't run.", "circle-alert", Tone.ERROR, null, null);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
		}.execute();
	}

	/** What the outcome means for the owner; the venue's reason follows it. */
	static String headline(KeyCheck.Result r) {
		return switch (r.outcome()) {
			case WORKS -> String.format(Locale.ROOT, "Works: the model replied in %.1f s.", r.millis() / 1000.0);
			case SETUP -> "Not working: the key or the model needs fixing.";
			case UNAVAILABLE -> "The provider couldn't answer just now. Try again later.";
			case FAILED -> "The test call failed.";
		};
	}

	/**
	 * What to try after a failed test, when {@link Problems} recognises the
	 * venue's reason (a refused key, no credit, an unknown model, a busy or
	 * unreachable provider), or {@code null} when it doesn't or the test passed.
	 */
	static String hint(KeyCheck.Result r) {
		if (r.ok() || r.message() == null) return null;
		Problems.Problem p = Problems.classify(r.message());
		return switch (p.kind()) {
			case MODEL_AUTH -> "Check the key for this provider, or paste a new one.";
			case NO_KEY -> "Paste a key for this provider, or choose the echo bot, which needs none.";
			case QUOTA -> "Check your plan or credit with the provider, or choose another model.";
			case MODEL_NOT_FOUND -> "Choose another model.";
			case RATE_LIMITED, PROVIDER_DOWN, PROVIDER_UNREACHABLE, OLLAMA_NOT_RUNNING, MODEL_TOO_SLOW,
				PROVIDER_TIMED_OUT, UNREADABLE_ANSWER, OLLAMA_MODEL_MISSING, NETWORK -> p.tryThis();
			default -> null;
		};
	}

	private void answer(String text, String icon, Tone tone, String tryThis, String detail) {
		status.setText(text);
		status.setIcon((icon != null) ? Lucide.icon(icon, 14, () -> status.tone().colour()) : null);
		status.tone(tone);
		hint.setText((tryThis != null) ? tryThis : "");
		hint.setVisible(tryThis != null);
		reason.setText((detail != null) ? detail : "");
		reason.setVisible(detail != null);
		next.setVisible(false);
		revalidate();
		repaint();
	}
}
