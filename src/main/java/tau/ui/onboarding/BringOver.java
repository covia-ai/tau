package tau.ui.onboarding;

import static tau.Tau.APP_NAME;

import java.io.IOException;

import javax.swing.BorderFactory;
import javax.swing.JDialog;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.miginfocom.swing.MigLayout;
import tau.OlderFolder;
import tau.Sizes;
import tau.ui.components.Dialogs;
import tau.ui.components.SelectableText;

/**
 * Asks, before first-run setup, whether to bring an older install's data over
 * ({@link OlderFolder}), and does it. Nothing is touched until the owner says
 * so, and a move that can't go ahead says why and asks again.
 */
public final class BringOver {

	/** What the owner chose. */
	public enum Answer { BRING, FRESH, QUIT }

	/** How the owner is asked and told, on screen or in a test. */
	public interface Owner {
		/** @param problem why the last try didn't go ahead, or null the first time */
		Answer ask(OlderFolder folder, String problem);

		/** Shows that the copy is under way while {@code work} runs. */
		OlderFolder.Moved during(OlderFolder folder, Work work) throws IOException;

		void done(OlderFolder folder, OlderFolder.Moved moved);
	}

	/** The move itself. */
	public interface Work {
		OlderFolder.Moved run() throws IOException;
	}

	private static final Logger log = LoggerFactory.getLogger(BringOver.class);

	private BringOver() {
	}

	/** Asks until the data is over or the owner chooses otherwise: false when they would rather quit. */
	public static boolean offer(OlderFolder folder, Owner owner) {
		String problem = null;
		while (folder.waiting()) { // another Tau may bring it over while this one asks
			switch (owner.ask(folder, problem)) {
				case FRESH -> {
					return true;
				}
				case QUIT -> {
					return false;
				}
				case BRING -> {
					try {
						owner.done(folder, owner.during(folder, folder::move));
						return true;
					} catch (OlderFolder.NotNow e) {
						problem = e.getMessage();
					} catch (IOException | RuntimeException e) {
						log.warn("Could not bring {} over", folder.old(), e);
						problem = "The copy didn't finish: " + e.getMessage();
					}
				}
			}
		}
		return true;
	}

	/** The owner at the screen, for a launch that has no window yet. Never on the event thread. */
	public static final class OnScreen implements Owner {

		private static final String TITLE = "Bring your data to " + APP_NAME;

		@Override
		public Answer ask(OlderFolder folder, String problem) {
			String text = APP_NAME + " used to be called Brightside, and its data is still in " + folder.old() + size(folder) + ".\n\n"
				+ "Bring it over to keep your identity, chats, memory, skills, and keys. " + APP_NAME + " copies it to "
				+ folder.now() + " and keeps the original beside it, so you can go back. Your passphrase stays the same.\n\n"
				+ "Starting fresh sets up a new identity and leaves the old folder alone.";
			int[] chosen = { -1 };
			onEventThread(() -> chosen[0] = Dialogs.choose(null, TITLE, (problem == null)
				? Dialogs.message("Bring over your Brightside data?", text)
				: Dialogs.message("Your data wasn't brought over", problem + "\n\nNothing has changed in " + folder.old() + "."),
				(problem == null) ? "Bring it over" : "Try again", "Start fresh", "Quit"));
			return switch (chosen[0]) {
				case 0 -> Answer.BRING;
				case 1 -> Answer.FRESH;
				default -> Answer.QUIT;
			};
		}

		@Override
		public OlderFolder.Moved during(OlderFolder folder, Work work) throws IOException {
			JDialog[] shown = { null };
			onEventThread(() -> {
				JPanel body = new JPanel(new MigLayout("insets 0, wrap 1, fillx", "[grow,fill]", "[]12[]"));
				body.setBorder(BorderFactory.createEmptyBorder(20, 24, 20, 24));
				JProgressBar bar = new JProgressBar();
				bar.setIndeterminate(true);
				body.add(new SelectableText("Copying your data. A large store can take a few minutes."), "w " + Dialogs.TEXT_WIDTH + "!");
				body.add(bar);
				JDialog d = shown[0] = new JDialog();
				d.setTitle(TITLE);
				d.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
				d.setContentPane(body);
				d.pack();
				d.setLocationRelativeTo(null);
				d.setVisible(true);
			});
			try {
				return work.run();
			} finally {
				onEventThread(() -> {
					if (shown[0] == null) return;
					shown[0].getContentPane().removeAll(); // the look set up next restyles every window there has been
					shown[0].dispose();
				});
			}
		}

		@Override
		public void done(OlderFolder folder, OlderFolder.Moved moved) {
			String text = "The original is in " + moved.original() + ". Remove it once " + APP_NAME + " has run well for a while.";
			if (moved.aside() != null) text += "\n\nWhat was in " + folder.now() + " is in " + moved.aside() + ".";
			if (System.getProperty("os.name", "").startsWith("Windows")) {
				text += "\n\nIf the old build starts when you sign in to Windows, turn it off in Task Manager, under Startup apps.";
			}
			String said = text;
			onEventThread(() -> Dialogs.info(null, TITLE, Dialogs.message("Your data is here", said)));
		}

		private static String size(OlderFolder folder) {
			try {
				return " (" + Sizes.of(folder.bytes()) + ")";
			} catch (IOException e) {
				return "";
			}
		}

		private static void onEventThread(Runnable r) {
			try {
				SwingUtilities.invokeAndWait(r);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			} catch (java.lang.reflect.InvocationTargetException e) {
				throw new IllegalStateException("Could not show the question", e.getCause());
			}
		}
	}
}
