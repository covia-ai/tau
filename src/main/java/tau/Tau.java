package tau;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.grid.Job;
import covia.grid.Venue;
import covia.venue.RequestContext;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tau.chat.ChatSession;
import tau.model.AgentRef;
import tau.model.Providers;
import tau.ui.LAF;
import tau.ui.MainWindow;
import tau.ui.TrayManager;
import tau.ui.inbox.Alerts;
import tau.ui.inbox.InboxBinding;
import convex.core.data.Blob;
import convex.core.data.Index;
import tau.ui.onboarding.OnboardingWizard;
import tau.ui.onboarding.UnlockDialog;
import tau.ui.onboarding.UnlockPanel;
import tau.ui.settings.SchedulePanel;
import tau.vault.Vault;
import convex.core.util.Shutdown;

/**
 * Tau: a Covia venue on the desktop.
 *
 * <p>Runs an {@link EmbeddedVenue} inside the process and puts a chat window
 * in front of it. The window can be hidden to a system-tray icon so the venue
 * keeps running in the background — explicitly (Hide to tray), or on close /
 * minimise when the owner opts in under Settings → General; by default
 * minimise goes to the taskbar and close quits. Exit — from the tray menu or
 * Settings → General — flushes the venue's state and stops the process.
 *
 * <p>Threading: the UI lives on the Swing event thread; the venue is launched
 * and closed, and the desktop (browser, editor) is opened, on background
 * threads. All public action methods may be called from any thread.
 */
public final class Tau {

	private static final Logger log = LoggerFactory.getLogger(Tau.class);

	/** The product name shown to the owner; internal names stay stable. */
	public static final String APP_NAME = "Tau";

	/**
	 * Preference keys for the look chosen in Settings → Theme: the mode (light or
	 * dark), each mode's theme (a {@link LAF.Choice#id()}) and the accent.
	 */
	private static final String PREF_MODE = "ui.mode";
	private static final String PREF_THEME_DARK = "ui.theme.dark";
	private static final String PREF_THEME_LIGHT = "ui.theme.light";
	private static final String PREF_ACCENT = "ui.accent";
	private static final String PREF_HIGHER_CONTRAST = "ui.higherContrast";
	/**
	 * Preference keys for Settings → General → Startup: take over a Tau
	 * found running without asking, and unlock at launch with the remembered
	 * passphrase without waiting for Unlock. {@code --takeover} does both.
	 */
	private static final String PREF_TAKE_OVER = "startup.takeOver";
	private static final String PREF_UNLOCK = "startup.unlock";
	private static final String PREF_AT_SIGN_IN = "startup.atSignIn";
	/** The venue's model listing: each provider's catalog, readiness and live models. */
	private static final String MODELS_OP = "v/ops/langchain/models";

	/** Read at launch, and again by a restart ({@link #prepareRestart}). */
	private volatile AppConfig config;
	private final Path configPath;
	/** Starting at Windows sign-in, which the owner opts into. */
	private final StartAtSignIn signIn;
	private final Prefs prefs;
	private volatile EmbeddedVenue venue;
	/** Browser sign-ins for the running venue: kept fresh, renewed on a 401, a notice when one lapses. Null until it is up. */
	private volatile tau.connections.signin.SignInKeeper connectionSignIns;
	/** The disk the running venue's store takes; null until it is up, or for a store that is not a file. */
	private volatile StoreSpace storeSpace;
	private volatile ChatSession chat;
	private volatile InboxBinding inboxBinding; // replaced with the venue or acting principal
	/** Follows the acting principal's own versions of the templates' skills ({@link SkillPins}). Event thread. */
	private tau.ui.binding.Watcher.Watch<?> ownSkills;
	private volatile Identity identity;
	private volatile covia.grid.Venue client; // in-process client for the acting user
	private volatile String userDID; // the acting user's DID (for in-process lattice reads)
	private volatile String agentId;
	private volatile MainWindow window; // made and used on the event thread; null until it is made, behind the unlock dialog
	private UnlockDialog unlockDialog; // event thread only; non-null exactly while locked
	private TrayManager tray; // event thread only
	private final AtomicBoolean exiting = new AtomicBoolean();
	/** While the launch waits on {@link #askWithoutBackup}; the event thread's. */
	private boolean askingAboutBackup;
	private final AtomicBoolean chatStarted = new AtomicBoolean();
	/** Whether this launch has brought the gods up to date on a first message yet. */
	private final AtomicBoolean godsEnsured = new AtomicBoolean();
	/** Tells the owner once when the venue says an agent's model may not use tools. */
	private final tau.chat.ToolWarnings toolWarnings = new tau.chat.ToolWarnings();
	/** One god ensure at a time, so two cannot both try to create the same god. */
	private final Object godsLock = new Object();
	/** A restart of the venue inside this process is under way ({@link #prepareRestart}). */
	private final AtomicBoolean restarting = new AtomicBoolean();
	/** Lock (log out) has hidden the window, until a passphrase is proven again; read off the event thread. */
	private volatile boolean locked;
	/** What the venue's lifecycle operations ask of this app. */
	private final TauAdapter.App lifecycle = new TauAdapter.App() {
		@Override
		public void shutdown() {
			exit();
		}

		@Override
		public java.util.concurrent.CompletableFuture<Boolean> leaveScreen() {
			java.util.concurrent.CompletableFuture<Boolean> gone = new java.util.concurrent.CompletableFuture<>();
			SwingUtilities.invokeLater(() -> {
				try {
					offScreen();
				} finally {
					gone.complete(window == null || !window.isShowing());
				}
			});
			return gone.completeOnTimeout(false, 500, TimeUnit.MILLISECONDS); // a stuck event thread must not hold up the answer
		}

		@Override
		public Runnable prepareRestart() throws Exception {
			return Tau.this.prepareRestart();
		}

		@Override
		public ProcessHandle relaunch(covia.grid.AContent jar) throws Exception {
			return Tau.this.relaunch(jar);
		}

		@Override
		public java.util.concurrent.CompletableFuture<WindowOperation.View> window() {
			return java.util.concurrent.CompletableFuture.supplyAsync(() -> {
				String who = actingPrincipal();
				if (locked || window == null || who == null) return WindowOperation.View.LOCKED;
				return new WindowOperation.View(who, window.onScreen(), window.seen(), window.seenBefore(), window.places());
			}, SwingUtilities::invokeLater);
		}

		@Override
		public java.util.function.Consumer<java.net.URI> browser() {
			if (!tau.ui.components.Links.supported()) {
				throw new covia.exception.ConflictException(APP_NAME + " can't open a browser on this computer. Give the owner the link in your reply");
			}
			return link -> {
				try {
					tau.ui.components.Links.browse(link);
				} catch (java.io.IOException e) {
					throw new java.io.UncheckedIOException(e);
				}
			};
		}

		@Override
		public java.util.function.Consumer<java.net.URI> mail() {
			if (!tau.ui.components.Links.mailSupported()) {
				throw new covia.exception.ConflictException(APP_NAME + " can't open a mail app on this computer. Give the owner the email in your reply");
			}
			return link -> {
				try {
					tau.ui.components.Links.mail(link);
				} catch (java.io.IOException e) {
					throw new java.io.UncheckedIOException(e);
				}
			};
		}

		@Override
		public java.util.function.Consumer<String> clipboard() {
			return text -> {
				try {
					// Waited for, so that a clipboard another program holds is told of rather than passed over.
					SwingUtilities.invokeAndWait(() -> tau.ui.components.Clipboard.copy(text, window.getRootPane()));
				} catch (InterruptedException | java.lang.reflect.InvocationTargetException e) {
					throw new IllegalStateException("The clipboard could not be written", e);
				}
			};
		}

		@Override
		public java.util.function.Consumer<String> rename() {
			return name -> {
				try {
					SwingUtilities.invokeAndWait(() -> renameOwner(name));
				} catch (InterruptedException | java.lang.reflect.InvocationTargetException e) {
					throw new IllegalStateException("The name could not be changed", e);
				}
			};
		}
	};
	private final tau.chat.ChatBindings chatBindings = new tau.chat.ChatBindings();
	/** The owner already agreed, at startup, to take over the instance found running. */
	private volatile boolean takeoverApproved;
	/** This launch took over from a running instance, which has gone or agreed to: nothing else runs if it fails now. */
	private volatile boolean tookOver;
	/** Launched with --unlock: a failed unlock exits rather than waiting at the dialog for someone. */
	private volatile boolean unattended;
	/** Launched with --unlock: come up in the tray (minimised without one), not as a window. Event thread. */
	private boolean startQuiet;
	/** Launched with --takeover: a Tau found running is taken over, and a remembered passphrase used, without asking. */
	private volatile boolean takeoverAllowed;
	/** Rewrites the token for local tools while the owner keeps one ({@link ToolToken}). */
	private final java.util.concurrent.ScheduledExecutorService toolTokens =
		java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "tau-tool-token");
			t.setDaemon(true);
			return t;
		});
	private final AtomicBoolean toolTokensStarted = new AtomicBoolean();
	/** Tells the owner of a new version, from the first unlock on. */
	private final UpdateCheck updates;
	/** A venue launch in progress, for {@link #closeVenue} to wait on; null when none is. */
	private volatile CountDownLatch launching;
	private volatile Thread launchThread;
	private volatile Vault vault; // set once onboarded/unlocked
	private volatile String venueSeedHex; // the venue's Ed25519 seed hex (authorises operator takeover)
	/** A recovery withdrew the tool token before the store was open; recorded there once it is. */
	private volatile boolean toolTokenWithdrawn;
	private volatile String llmOverride; // the chosen model op, kept in Tau's adapter state
	private volatile boolean chooseModel; // first run: open Settings → Models once the chat is up

	private enum Mode {
		ONBOARD, UNLOCK
	}

	/** How a chat (re)bind should be presented: first launch, a name change, an agent switch, or a change of acting principal. */
	private enum Bind {
		FIRST, NAME_CHANGE, AGENT_SWITCH, PRINCIPAL_SWITCH
	}

	/**
	 * Identity and request order captured before a background bind starts.
	 * {@code open} is the conversation an agent switch should show, null for the
	 * agent's latest.
	 */
	private record ChatTarget(long generation, String did, String sessionId, boolean operator, String open) {
	}

	private ChatTarget chatTarget(EmbeddedVenue venue, Identity identity, String open, Bind bind) {
		ChatSession current = chat;
		String did = actingDID(identity, venue);
		return new ChatTarget(chatBindings.begin(bind == Bind.AGENT_SWITCH), did,
			current == null ? null : current.sessionId(), actingAsOperator, open);
	}

	/**
	 * Whether the app is acting as the venue operator rather than as the named
	 * user (Settings → Identity → Switch user). The operator sees and chats with the
	 * venue's own agents — the gods — and answers the venue's Inbox; everyday use is
	 * as the user. Never persisted: every launch starts as the user.
	 */
	private volatile boolean actingAsOperator;

	Tau(AppConfig config, Path configPath, Prefs prefs) {
		this.config = config;
		this.configPath = configPath;
		this.signIn = StartAtSignIn.forThisProcess(configPath);
		this.prefs = prefs;
		this.updates = new UpdateCheck(prefs, BuildInfo.version(), this::updateHome, System::currentTimeMillis);
		tau.plan.IncludedModels.configure(config.plan());
	}

	/**
	 * What the command line asked for: the configuration file; whether to
	 * unlock at once with a remembered passphrase instead of waiting for someone
	 * to press Unlock ({@code --unlock}), for a launch nobody is sitting at; and
	 * whether to take over a Tau already running without asking
	 * ({@code --takeover}).
	 */
	record Launch(Path config, boolean unlock, boolean takeover) {
		static Launch parse(String... args) {
			Path config = AppConfig.DEFAULT_FILE;
			boolean unlock = false, takeover = false;
			for (String a : args) {
				if (a.equals("--unlock")) unlock = true;
				else if (a.equals("--takeover")) takeover = true;
				else if (a.startsWith("--")) throw new IllegalArgumentException("Unknown option " + a + " (the options are --unlock and --takeover)");
				else config = Path.of(a).toAbsolutePath().normalize();
			}
			return new Launch(config, unlock, takeover);
		}
	}

	/** Entry point. Arguments: an optional path to the configuration file, {@code --unlock} and {@code --takeover}. */
	public static void main(String[] args) {
		Launch launch;
		try {
			launch = Launch.parse(args);
		} catch (IllegalArgumentException e) {
			System.err.println(e.getMessage());
			System.exit(64); // EX_USAGE
			return;
		}
		Path path = launch.config();
		// macOS: the menu bar at the top of the screen, named for the app. Before any AWT class loads.
		System.setProperty("apple.laf.useScreenMenuBar", "true");
		System.setProperty("apple.awt.application.name", APP_NAME);
		// The tray's black τ is a template image, tinted by the menu bar for light or dark (JDK-8252015).
		System.setProperty("apple.awt.enableTemplateImages", "true");
		LAF.prepare(); // while the settings are read
		if (path.equals(AppConfig.DEFAULT_FILE) && !bringOver(launch)) {
			System.exit(0);
			return;
		}
		Logging.toFiles(path.getParent());
		// Threads' uncaught exceptions — the event thread's included — go to the
		// log file, not only to a console nobody is watching.
		Thread.setDefaultUncaughtExceptionHandler(
			(thread, e) -> log.error("Uncaught exception in {}", thread.getName(), e));
		AppConfig config;
		try {
			config = AppConfig.load(path);
			log.info("Configuration loaded from {}", path);
		} catch (Exception e) {
			log.error("Could not load configuration from {}", path, e);
			LAF.init(null, AppConfig.DEFAULT_THEME, null, false, null);
			JOptionPane.showMessageDialog(null,
				"Could not load the configuration file\n" + path + "\n\n" + e.getMessage(),
				APP_NAME, JOptionPane.ERROR_MESSAGE);
			System.exit(66); // EX_NOINPUT, as the Covia venue does
			return;
		}
		// A soak run records itself beside the store (docs/LAUNCH.md#soak-recording).
		if (config.soak()) tau.soak.SoakRecorder.start(config.home(), config.port());
		// A character pack in the data folder, when nothing names another (docs/CHARACTER.md).
		tau.ui.character.CharacterArt.useDataFolder(config.home());
		// The look chosen in Settings → Theme (remembered in prefs) wins over config.json's light/dark.
		Prefs prefs = Prefs.load(config.home());
		String mode = LAF.effective(prefs.getString(PREF_MODE, config.theme()));
		LAF.init(prefs.getString(themeKey(mode), null), mode, prefs.getString(PREF_ACCENT, null),
			prefs.getBool(PREF_HIGHER_CONTRAST, false), themesDir(config));
		MainWindow.prepare();
		new Tau(config, path, prefs).start(launch);
	}

	/**
	 * Offers to bring an older install's folder over, before anything is
	 * written in the data folder, logs included. A launch with nobody to ask
	 * only says it is there. False when the owner would rather quit.
	 */
	private static boolean bringOver(Launch launch) {
		OlderFolder older = OlderFolder.ofThisAccount();
		if (!older.waiting()) return true;
		if (launch.unlock()) {
			System.err.println("There is data from before the rename in " + older.old() + ": open " + APP_NAME + " without --unlock to bring it over.");
			return true;
		}
		LAF.init(null, AppConfig.DEFAULT_THEME, null, false, null);
		return tau.ui.onboarding.BringOver.offer(older, new tau.ui.onboarding.BringOver.OnScreen());
	}

	/**
	 * Shows the first screen — the onboarding wizard in the main window for a
	 * new person, or the unlock dialog on its own for a returning one, with the
	 * main window built behind it and hidden until the passphrase is accepted
	 * — then brings the venue up in the background once the vault is open,
	 * behind a window already there to write in.
	 * <p>
	 * With {@link Launch#unlock}, a launch nobody may be sitting at: a
	 * remembered passphrase is used at once, without waiting for Unlock, and
	 * anything that would need someone, no passphrase remembered or one that
	 * fails, ends the process with an error instead. An instance already
	 * running is left alone unless {@link Launch#takeover} says to take over
	 * from it, which is then done without asking.
	 * <p>
	 * Otherwise someone is there. {@link Launch#takeover}, or the owner's
	 * startup settings, take over without asking and unlock with the remembered
	 * passphrase. The window then comes up at once, or as soon as that of an
	 * instance to take over from has gone, with no dialog before it; if the
	 * remembered passphrase fails, the dialog takes its place and asks for one
	 * by hand.
	 */
	void start(Launch launch) {
		boolean unlock = launch.unlock();
		takeoverAllowed = launch.takeover();
		identity = null; // in the store: read once it is open
		Mode mode = decideMode();

		char[] remembered = null;
		if (unlock) {
			// Started from a command line: nobody to ask, so nothing that would ask.
			if (!takeoverAllowed && Takeover.isRunning(config.port())) {
				log.info("--unlock: something already answers on port {}; leaving it running and exiting", config.port());
				System.out.println(APP_NAME + " is already running on port " + config.port() + ".");
				System.exit(0);
				return;
			}
			if (mode == Mode.UNLOCK) remembered = RememberedPassphrase.load(config.home());
			if (remembered == null) {
				String why = (mode == Mode.ONBOARD) ? APP_NAME + " is not set up yet; run it without --unlock first."
					: "No passphrase is remembered; unlock once with 'Store my passphrase in plaintext on this computer' ticked, or run without --unlock.";
				log.error("--unlock: {}", why);
				System.err.println(why);
				System.exit(1);
				return;
			}
			unattended = true;
		}

		// Another instance already running? Ask now, before any window — so a
		// Cancel needs no passphrase first. The handover itself waits for the
		// vault: the shutdown request must be signed with the venue seed.
		if (Takeover.isRunning(config.port())) {
			if (unlock && !takeoverAllowed) {
				// An instance may have appeared since the first unattended probe.
				System.exit(0);
				return;
			}
			if (mode == Mode.ONBOARD) {
				// A new install mints a new identity, and only the running venue's
				// own key can ask it to stop: a takeover could never succeed, so
				// say so now rather than after the whole wizard.
				log.info("Something answers on port {} and this install has no vault yet; exiting", config.port());
				alreadyRunning();
				System.exit(0);
				return;
			}
			if (takeOverUnasked()) {
				log.info("Taking over from the instance on port {} without asking", config.port());
			} else if (!confirmTakeover()) {
				log.info("Another " + APP_NAME + " instance is running and takeover was declined; exiting");
				System.exit(0);
				return;
			}
			takeoverApproved = true;
			Takeover.prepare(config.port());
		}

		if (mode == Mode.UNLOCK && remembered == null && (takeoverAllowed || unlockWithoutAsking())) {
			remembered = RememberedPassphrase.load(config.home());
		}
		char[] passphrase = remembered;
		boolean atOnce = passphrase != null; // unlocking waits for no window
		boolean another = takeoverApproved; // read before the unlock clears it
		startQuiet = unlock;

		// Close the venue on any JVM exit (Ctrl-C, SIGTERM) at the level Covia
		// documents for embedders, before Convex closes its servers and stores.
		Shutdown.addHook(Shutdown.SERVICE, this::closeVenue);
		// In the event queue before anything the unlock has to say.
		FutureTask<Void> first = new FutureTask<>(() -> {
			if (mode == Mode.ONBOARD) showSetup();
			else if (atOnce) showAhead(another);
			else showLocked();
		}, null);
		SwingUtilities.invokeLater(first);
		if (atOnce) {
			log.info("Unlocking with the remembered passphrase without asking");
			onUnlock(passphrase, true);
		}
		try {
			first.get();
		} catch (InterruptedException | ExecutionException e) {
			log.error("Could not create the main window", e);
			exit(1);
		}
	}

	/** Setup, in the window. Event thread. */
	private void showSetup() {
		openWindow();
		window.showOnboarding();
		window.setVisible(true);
		window.buildTheRest();
	}

	/**
	 * The window with the venue still to come behind it, or none yet for an
	 * --unlock launch. With {@code another} instance to take over from it is made
	 * but not shown, since that one's may still be on screen: {@link #unlocked}
	 * shows it once that has gone, and the unlock dialog says how it goes if that
	 * takes long. Event thread.
	 */
	private void showAhead(boolean another) {
		openWindow();
		window.showChatStartup();
		ahead = !startQuiet;
		waiting = ahead && another;
		if (waiting) {
			javax.swing.Timer slow = new javax.swing.Timer(SLOW_TAKEOVER_MILLIS, e -> {
				if (waiting && unlockDialog == null) sayTakingOver();
			});
			slow.setRepeats(false);
			slow.start();
			return; // the other screens would only hold up the moment it can show
		}
		if (ahead) window.showAndFocus();
		window.buildTheRest();
	}

	/** What there is to show while {@link #waiting}: the unlock dialog, saying why. Event thread. */
	private void sayTakingOver() {
		if (exiting.get()) return;
		showUnlockDialog(null);
		unlockDialog.showProgress(TAKING_OVER);
	}

	/** The unlock dialog, and the window made behind it. Event thread. */
	private void showLocked() {
		showUnlockDialog(RememberedPassphrase.load(config.home()));
		// Once the dialog has been painted: the window takes a moment to make.
		javax.swing.Timer behind = new javax.swing.Timer(100, e -> {
			if (exiting.get()) return;
			openWindow();
			window.buildTheRest();
		});
		behind.setRepeats(false);
		behind.start();
	}

	/** Makes the window, hidden, and the tray icon it offers to go to, if they are not there yet. Event thread. */
	private void openWindow() {
		if (window != null) return;
		tray = TrayManager.install(this);
		window = new MainWindow(this);
	}

	/** New installs onboard into an encrypted vault; returning installs must unlock one. */
	private Mode decideMode() {
		return Vault.exists(config.home()) ? Mode.UNLOCK : Mode.ONBOARD;
	}

	/** The lock screen as its own small window, the main window hidden behind it. Event thread. */
	private void showUnlockDialog(char[] prefill) {
		if (unlockDialog == null) {
			unlockDialog = new UnlockDialog(new UnlockPanel.Listener() {
				@Override
				public void onUnlock(char[] passphrase, boolean remember) {
					Tau.this.onUnlock(passphrase, remember);
				}

				@Override
				public void onForgot() {
					openRecovery();
				}
			}, this::onUnlockClosing);
		}
		unlockDialog.showUnlock(prefill);
		if (takeoverApproved) unlockDialog.showNote("Another " + APP_NAME + " is running; it will hand over once you open it.");
	}

	/** The window is up before the venue: a start that fails goes back to the unlock dialog. Event thread. */
	private boolean ahead;
	/** The window is {@link #ahead} but not on screen yet: another instance has still to go. Event thread. */
	private boolean waiting;
	/** How long that may take, once the window is made, before something is shown in its place. */
	private static final int SLOW_TAKEOVER_MILLIS = 1000;
	private static final String TAKING_OVER = "Taking over from the running " + APP_NAME + "…";

	/**
	 * The passphrase was accepted (or the identity recovered), and any takeover
	 * is settled: drop the unlock dialog and bring up the window, with the venue
	 * still {@code starting} behind it or already up. Event thread.
	 */
	private void unlocked(boolean starting) {
		if (exiting.get()) return;
		unattended = false; // from here on, as any launch (a later Lock asks as usual)
		openWindow();
		if (unlockDialog != null) {
			unlockDialog.dispose();
			unlockDialog = null;
		}
		boolean there = ahead && !waiting;
		waiting = false;
		if (starting) ahead = true; // first, since showing a window can let other events in
		if (there) {
			// Already there, and perhaps put away again since.
			log.info("Unlocked");
		} else if (startQuiet) {
			// An --unlock launch stays out of the way: in the tray, or minimised without one.
			startQuiet = false;
			if (tray == null) {
				window.setExtendedState(window.getExtendedState() | java.awt.Frame.ICONIFIED);
				window.setVisible(true);
			}
			log.info("--unlock: up {}", (tray != null) ? "in the tray" : "minimised");
		} else {
			window.showChatStartup();
			window.showAndFocus();
			window.buildTheRest(); // those not made behind the unlock dialog
		}
		if (storedLeft) {
			storedLeft = false;
			// In an event of its own: it waits for an answer, and the start goes on.
			SwingUtilities.invokeLater(() -> tau.ui.components.Dialogs.warn(window, "Stored passphrase",
				APP_NAME + " couldn't delete the passphrase stored in " + config.home()
					+ ".\nAnother program may have the file unlock.passphrase open. Close it, then delete that file."));
		}
	}

	/** Unlocking or recovering could not delete the stored passphrase: said once the window is up, even if a first launch fails. */
	private volatile boolean storedLeft;

	/**
	 * An --unlock launch could not come up: nobody is there to try again, so say
	 * why and end with an error. Once it has taken over, nothing else is running
	 * — a relaunch into a jar too old for the store ends here — so where there is
	 * a desktop it also says why in a dialog, and ends when that is closed.
	 */
	private void unattendedFailed(String message) {
		log.error("--unlock: {}", message);
		System.err.println(message);
		if (tookOver && !java.awt.GraphicsEnvironment.isHeadless()) {
			Runnable tell = () -> JOptionPane.showMessageDialog(null,
				APP_NAME + " took over from the one that was running, then couldn't start:\n\n" + message,
				APP_NAME, JOptionPane.ERROR_MESSAGE);
			try {
				if (SwingUtilities.isEventDispatchThread()) tell.run();
				else SwingUtilities.invokeAndWait(tell);
			} catch (Exception e) {
				if (e instanceof InterruptedException) Thread.currentThread().interrupt();
				log.warn("Could not show why the launch failed", e);
			}
		}
		exit(1);
	}

	/** Unlock or recovery failed: back to the dialog with the reason. Event thread. */
	private void unlockFailed(String message) {
		if (unattended) {
			unattendedFailed(message);
			return;
		}
		// Whatever is stored was no use: only the box stays ticked, so that the right one takes its place.
		if (!askAgain(message, false)) window.startupFailed(message);
	}

	/**
	 * Says {@code message} on the unlock dialog, where the owner can try again,
	 * putting away a window that came up before the venue did. {@code fill}: with
	 * the stored passphrase, if there is one, filled in to go again. False when the
	 * window is where it belongs: nothing on the way to the venue failed. Event thread.
	 */
	private boolean askAgain(String message, boolean fill) {
		if (ahead) {
			ahead = false;
			waiting = false;
			boolean locking = window.giveWay();
			char[] stored = RememberedPassphrase.load(config.home());
			showUnlockDialog((stored != null && (locking || !fill)) ? new char[0] : stored);
		} else if (unlockDialog == null && window.locking()) {
			// The owner asked for the lock meanwhile, and the reason is to be read on the dialog it brings.
			logout();
			SwingUtilities.invokeLater(() -> {
				if (unlockDialog != null) unlockDialog.showError(message);
			});
			return true;
		}
		if (unlockDialog == null) return false;
		unlockDialog.showError(message);
		return true;
	}

	/**
	 * The unlock dialog's close button: the same policy as the window's — stay
	 * in the tray if the owner opted in, otherwise quit.
	 */
	public void onUnlockClosing() {
		if (keepInTray() && tray != null) {
			SwingUtilities.invokeLater(() -> {
				if (unlockDialog != null) unlockDialog.setVisible(false);
				tray.notifyHidden();
			});
		} else {
			exit();
		}
	}

	/**
	 * Brings up the venue of an owner just let in, behind the window; or, for an
	 * --unlock launch, before it, since a start that fails then ends the process.
	 */
	private void launchUnlocked(AMap<AString, ACell> venueConfig) {
		if (unattended) launchVenueWith(venueConfig, null, () -> unlocked(false));
		else launchVenueWith(venueConfig, () -> unlocked(true), () -> ahead = false);
	}

	/**
	 * Brings the venue up. If another instance already holds the store, the
	 * owner is first asked whether to take over. {@code settled} runs once the
	 * other instance has put its window away, though it may still be running and
	 * saving: the moment the main window may appear, so that two windows
	 * are never on screen together.
	 * {@code up} runs once the venue is up and its owner known. Both are on the
	 * event thread, and either may be null. {@link #closeVenue} waits for a
	 * launch in progress, so a quit mid-boot still ends with a clean store.
	 */
	private void launchVenueWith(AMap<AString, ACell> venueConfig, Runnable settled, Runnable up) {
		// A private agent stays here only while Ollama is: judge it at the address the venue is given.
		convex.core.data.AString ollamaAt = convex.core.lang.RT.ensureString(
			convex.core.lang.RT.getIn(venueConfig, "adapters", "langchain", "ollamaUrl"));
		if (ollamaAt != null) tau.model.PrivateAgent.useOllamaUrl(ollamaAt.toString());
		CountDownLatch done = new CountDownLatch(1);
		launchThread = Thread.currentThread();
		launching = done;
		Runnable clear = () -> {
			if (settled != null) SwingUtilities.invokeLater(settled);
		};
		try {
			// Quitting meanwhile (during a restart): nothing to open, and the exit,
			// which waits on this launch, must not find a store left open.
			if (exiting.get()) return;
			// Another instance already holds the venue store? Offer to take over
			// (ask it to shut down cleanly) rather than fail on the store lock.
			int port = config.port();
			if (Takeover.isRunning(port)) {
				if (unattended && !takeoverAllowed) {
					// A concurrent launch won while this one was unlocking.
					done.countDown(); // closeVenue has no launch to wait for
					System.exit(0);
					return;
				}
				boolean proceed;
				try {
					proceed = takeOver(port, storePath(venueConfig), clear);
				} catch (Takeover.Refused e) {
					// Not ours to stop: a different identity, a venue that is not
					// Tau, or something else on the port. Say which.
					log.warn("Could not take over the instance on port {}: {}", port, e.getMessage());
					startupFailed(e.getMessage());
					return;
				} catch (Exception e) {
					log.warn("Could not take over the running instance on port {}: {}", port, e.toString());
					startupFailed(tookOver ? "The " + APP_NAME + " that was running agreed to stop, but hasn't finished. Wait a moment, then try again."
						: APP_NAME + " is already running on this computer and couldn't be taken over"
							+ ". Quit it (tray icon ▸ Quit) and try again.");
					return;
				}
				if (!proceed) {
					if (exiting.get()) return;
					log.info("Another " + APP_NAME + " instance is running and takeover was cancelled; exiting");
					done.countDown();
					System.exit(0);
					return;
				}
			} else {
				takeoverApproved = false; // it went by itself, and the owner agreed to no other
				clear.run();
			}
			// The slow part: opening the encrypted store, adapters, provisioning;
			// and compacting the store first, when that was asked for.
			covia.venue.Config storeConfig = new covia.venue.Config(venueConfig);
			StoreSpace space = StoreSpace.of(storeConfig);
			storeSpace = space;
			EmbeddedVenue v;
			StoreRepair.Outcome repaired = null;
			StoreSpace.Compacted compacted = null;
			// A build that has not opened this store before may upgrade its schema: snapshot it first, closed.
			Path storeFile = storePath(venueConfig);
			Path[] backup = { null };
			if (Backups.upgradeDue(config.home(), storeFile, buildId())) {
				boolean goOn = Backups.beforeUpgrade(() -> {
					slowProgress("Backing up the data store before upgrading…");
					backup[0] = Backups.snapshotForUpgrade(config.home(), storeFile, "before-" + BuildInfo.version());
				}, this::askWithoutBackup);
				if (!goOn) {
					if (unattended) unattendedFailed(APP_NAME + " couldn't back up its data before upgrading it, so it changed"
						+ " nothing and stopped. Free some disk space, or check that " + Backups.dir(config.home())
						+ " can be written to, and open " + APP_NAME + " again.");
					else exit();
					return;
				}
			}
			boolean compacting = space != null && space.takeRequest();
			if (compacting) slowProgress("Compacting the data store…");
			else progress("Starting the venue…");
			try {
				if (compacting) compacted = space.compact(storeConfig);
				v = launchOn(venueConfig, compacted);
			} catch (RuntimeException | IOException e) {
				if (EmbeddedVenue.isNewerStore(e)) {
					newerStore(e, backup[0]);
					return;
				}
				if (StoreRepair.isInterruptedCollection(e)) {
					log.error("The store was left part-way through a collection", e);
					startupFailed(APP_NAME + " was stopped part-way through compacting its data store, and can't open"
						+ " it until that is put right by hand. Your data is still in the store: keep every venue.etch file in "
						+ space.store().getParent() + " as it is; putting it right needs Convex's etch tools.");
					return;
				}
				// A store left open by a crash (or a launch stopped dead) is refused
				// by Etch v3 until it is repaired into a fresh file. Do that here,
				// where the key is in hand, unless the owner has switched it off.
				if (!StoreRepair.isUncleanClose(e)) throw e;
				if (!config.repairStore()) {
					log.error("The store was not closed cleanly and repairStore is off", e);
					startupFailed(APP_NAME + "'s data store wasn't closed cleanly last time. Set \"repairStore\": true"
						+ " in config.json to have it repaired on launch, or restore a backup of venue.etch.");
					return;
				}
				log.warn(StoreRepair.REPAIRING);
				slowProgress("Checking the data store…");
				try {
					repaired = StoreRepair.repair(venueConfig);
				} catch (IOException ioe) {
					log.error("Store repair failed", ioe);
					startupFailed(APP_NAME + " couldn't repair its data store: " + ioe.getMessage());
					return;
				}
				log.warn("Store repaired — {}", repaired.summary());
				for (String problem : repaired.problems()) log.warn("Store repair noted: {}", problem);
				if (compacting) slowProgress("Compacting the data store…");
				else progress("Starting the venue…");
				if (compacting) compacted = space.compact(storeConfig);
				try {
					v = launchOn(venueConfig, compacted);
				} catch (RuntimeException again) {
					// Only a store that opens can say that it is newer.
					if (!EmbeddedVenue.isNewerStore(again)) throw again;
					newerStore(again, backup[0]);
					return;
				}
			}
			venue = v;
			Backups.opened(config.home(), buildId(), EmbeddedVenue.storeFormat());
			log.info("Venue '{}' ready at {} as {}", v.name(), v.url(), v.did());
			// The owner's changes to the trusted sites are kept beside config.json from here on.
			WebGateway web = v.engine().findAdapter(WebGateway.class);
			if (web != null) web.keepTrustedIn(config.trustedSites());
			adoptModel(v);
			adoptSettings(v);
			// Bind the identity and move any keys the vault still holds before the
			// start counts as done, so a failure goes back to the unlock dialog.
			// The chat bind starts after that, so its own event-thread update is
			// queued behind it and fills in the conversation.
			Identity bound = onVenueReady();
			startToolTokens();
			if (prefs.getBool(PREF_AT_SIGN_IN, false)) applyStartAtSignIn(); // now that this build has started, name it
			if (up != null) SwingUtilities.invokeLater(up);
			boolean firstRun = chooseModel; // read before the chat bind clears it
			if (bound != null) startChatOnce(v, bound);
			else if (!locked) {
				log.warn("Waiting for the owner's name: setup never got as far as saving one");
				SwingUtilities.invokeLater(() -> {
					if (identity == null && !locked) window.askName();
				});
			}
			// What the owner should know from this start, in one dialog once the
			// window is in front: never written into a conversation.
			List<String> notices = new ArrayList<>();
			if (bound != null && !firstRun) {
				// A model whose provider has no key fails every message until one is
				// added; on first run Settings → Models is about to open instead.
				String op = currentModelOp();
				Providers.Provider keyless = keylessProvider(op, this::keyResolves);
				if (keyless != null) {
					notices.add("No " + keyless.label() + " API key is set, so " + op
						+ " can't answer yet. Add the key in Settings → Models and it takes effect straight away.");
				}
			}
			notices.addAll(v.startup().problems());
			if (repaired != null) notices.add(repaired.notice());
			if (compacted != null) notices.add(compacted.notice());
			if (!notices.isEmpty()) SwingUtilities.invokeLater(() -> window.showNotices(notices));
		} catch (Throwable t) {
			log.error("Venue failed to start", t);
			closeVenue();
			venue = null;
			startupFailed(t);
		} finally {
			launching = null;
			launchThread = null;
			done.countDown();
		}
	}

	/** Reports a store from a newer build, and removes {@code backup}, the copy this launch made to upgrade it, if any. */
	private void newerStore(Exception refused, Path backup) {
		log.error("The store is newer than this build", refused);
		if (backup != null) Backups.notAnUpgrade(config.home(), backup);
		startupFailed("This data store was written by a newer " + APP_NAME + ". Nothing in it was changed: start the"
			+ " newer " + APP_NAME + " to open it.");
	}

	/** Launches the venue on the store {@code compacted} opened, or else on the one the config names. */
	private EmbeddedVenue launchOn(AMap<AString, ACell> venueConfig, StoreSpace.Compacted compacted) {
		return (compacted != null) ? EmbeddedVenue.launch(venueConfig, compacted.store(), lifecycle)
			: EmbeddedVenue.launch(venueConfig, lifecycle);
	}

	/**
	 * Checks that the venue can restart inside this process, for
	 * {@code v/ops/tau/restart}, and returns the restart ({@link #restartVenue}).
	 * {@code config.json} is read again now, so a file that cannot be read, or
	 * venue settings Covia refuses, stop the restart before anything stops.
	 * Refused while exiting, before the venue is up and during another restart.
	 */
	private Runnable prepareRestart() throws Exception {
		if (exiting.get()) throw new covia.exception.ConflictException(APP_NAME + " is shutting down");
		String seedHex = venueSeedHex;
		if (venue == null || seedHex == null || launching != null) {
			throw new covia.exception.ConflictException(APP_NAME + " is still starting up");
		}
		AppConfig fresh;
		try {
			fresh = AppConfig.load(configPath);
			new covia.venue.Config(fresh.venueConfig());
		} catch (Exception e) {
			throw new covia.exception.ConfigurationException("config.json could not be used, so nothing was restarted: " + e.getMessage(), e);
		}
		if (!restarting.compareAndSet(false, true)) throw new covia.exception.ConflictException("A restart is already under way");
		return () -> restartVenue(fresh, seedHex);
	}

	/**
	 * The restart itself, once {@code v/ops/tau/restart} has answered. It lets
	 * go of the venue as Lock does, but keeps the key: the window shows Home
	 * starting up, or the unlock dialog its progress while locked. Then it closes
	 * the venue, saving the store, and launches it again through the startup
	 * path on the configuration just read. The chat binds to the new venue as
	 * at launch — as the named user, on a clean Home with the standard agent,
	 * the conversations waiting in Sessions — and while locked, at the unlock.
	 * A launch that fails is reported where the owner is looking, as at startup.
	 */
	private void restartVenue(AppConfig fresh, String seedHex) {
		try {
			log.info("Restarting the venue");
			chatBindings.begin(false); // a bind still in flight is for the old venue
			InboxBinding oldInbox = inboxBinding;
			inboxBinding = null;
			chat = null;
			client = null;
			actingAsOperator = false; // every launch starts as the user
			chatStarted.set(false);
			godsEnsured.set(false);
			SwingUtilities.invokeAndWait(() -> {
				if (oldInbox != null) oldInbox.close();
				unbindOwnSkills();
				window.clearJobs();
				window.closeSessions();
				if (unlockDialog != null) unlockDialog.showProgress("Restarting…");
				else window.showChatStartup();
			});
			closeVenue();
			venue = null;
			config = fresh;
			launchVenueWith(Vault.secure(fresh.venueConfig(), seedHex), null, this::restarted);
			renewToolToken(); // signed by the new venue, in case one was refreshed while it was down
		} catch (Exception e) {
			if (e instanceof InterruptedException) Thread.currentThread().interrupt();
			log.error("Restart failed", e);
			startupFailed(e);
		} finally {
			restarting.set(false);
		}
	}

	/** The venue is back after a restart. Event thread. */
	private void restarted() {
		// Still locked: back to asking, and the unlock binds the chat to the new venue.
		if (unlockDialog != null) unlockDialog.showUnlock(null);
	}

	/**
	 * Starts the Tau that takes over from this one, for
	 * {@code v/ops/tau/relaunch}: the same configuration, and the same program
	 * or {@code jar}, copied into the run directory first ({@link Relaunch#stage}),
	 * coming back as this one is ({@link #relaunchOptions}). Refused while locked —
	 * unlocking at once would undo the lock, and the newcomer cannot take over
	 * without the key — and while exiting. Never on the event thread.
	 */
	private ProcessHandle relaunch(covia.grid.AContent jar) throws Exception {
		if (exiting.get()) throw new covia.exception.ConflictException(APP_NAME + " is already shutting down");
		boolean[] asking = { false }, showing = { false };
		SwingUtilities.invokeAndWait(() -> {
			asking[0] = unlockDialog != null;
			showing[0] = window != null && window.isShowing()
				&& (window.getExtendedState() & java.awt.Frame.ICONIFIED) == 0;
		});
		if (asking[0]) throw new covia.exception.ConflictException(APP_NAME + " is locked; it can relaunch once the owner unlocks it");
		List<String> options = relaunchOptions(showing[0], RememberedPassphrase.exists(config.home()));
		if (jar == null) {
			log.info("Relaunching: starting a new " + APP_NAME + " with {}", options);
			return Relaunch.start(configPath, options).toHandle();
		}
		Path staged = Relaunch.stage(jar, config.home());
		log.info("Relaunching: starting a new " + APP_NAME + " from {} with {}", staged, options);
		return Relaunch.start(staged, configPath, options).toHandle();
	}

	/**
	 * How a relaunch starts its successor so that it comes back as this one is,
	 * taking over without asking and unlocking with the remembered passphrase at
	 * once. With the window showing, {@code --takeover}: the window comes back.
	 * In the tray, or minimised, with a passphrase remembered,
	 * {@code --unlock --takeover}: it comes back there. With none remembered it
	 * must ask, so {@code --takeover} again: its unlock dialog asks for the
	 * passphrase, and this instance runs on until it is given.
	 */
	static List<String> relaunchOptions(boolean windowShowing, boolean passphraseRemembered) {
		return (!windowShowing && passphraseRemembered) ? List.of("--unlock", "--takeover") : List.of("--takeover");
	}

	/** The persistent store {@code venueConfig} names, or null for a temp or memory store. */
	private static Path storePath(AMap<AString, ACell> venueConfig) {
		String store = new covia.venue.Config(venueConfig).getStore();
		if (store == null || store.isBlank() || "temp".equals(store) || "memory".equals(store)) return null;
		return Path.of(store).toAbsolutePath().normalize();
	}

	/** What the app is doing, on the unlock dialog while it is up. Any thread. */
	private void progress(String message) {
		SwingUtilities.invokeLater(() -> {
			if (unlockDialog != null) unlockDialog.showProgress(message);
		});
	}

	/** {@link #progress} of something that can take minutes: said in the window too, when that is up already. */
	private void slowProgress(String message) {
		SwingUtilities.invokeLater(() -> {
			if (unlockDialog != null) unlockDialog.showProgress(message);
			else if (window != null) window.showStarting(message);
		});
	}

	/** Startup failed: say so where the owner is looking — the unlock dialog while locked, else the window. */
	private void startupFailed(String message) {
		if (unattended) {
			unattendedFailed(message);
			return;
		}
		SwingUtilities.invokeLater(() -> {
			if (!askAgain(message, true)) window.startupFailed(message);
		});
	}

	private void startupFailed(Throwable t) {
		if (unattended) {
			unattendedFailed(APP_NAME + " couldn't start up: " + t + " (see the logs)");
			return;
		}
		SwingUtilities.invokeLater(() -> {
			if (!askAgain("Sorry, " + APP_NAME + " couldn't start up. See the logs.", true)) window.startupFailed(t);
		});
	}

	/** The {@code identity.enc} that this run's setup wrote, to know it by if setup is tried again; else null. */
	private volatile byte[] setupIdentity;

	/**
	 * First-run onboarding is done: derive the vault, store the encrypted seed,
	 * remember the name, and bring up the encrypted venue, then Settings → Models
	 * for the model and its key. Called on the event thread; the work runs off it.
	 */
	public void onOnboardingComplete(OnboardingWizard.Setup setup) {
		Thread t = new Thread(() -> {
			char[] passphrase = setup.passphrase();
			try {
				setUpVault(setup.seedHex(), passphrase, OlderFolder.ofThisAccount());

				identity = Identity.of(setup.name());
				persistIdentity(identity);

				// The model and its key are chosen with the venue up, where Test can
				// try them: Settings → Models opens once the chat is.
				chooseModel = true;
				AMap<AString, ACell> venueConfig = Vault.secure(config.venueConfig(), setup.seedHex());

				// The wizard is already on screen in the main window; nothing to reveal.
				launchVenueWith(venueConfig, null, null);
			} catch (OlderFolder.NotNow e) {
				log.warn("Setup stopped before it stored an identity: {}", e.getMessage());
				startupFailed(e.getMessage());
			} catch (Vault.WrongPhrase e) {
				log.warn("Setup stopped before it stored an identity: {}", e.getMessage());
				startupFailed("There is " + APP_NAME + " data here already, and this recovery phrase doesn't open it.");
			} catch (Exception e) {
				log.error("Onboarding failed", e);
				startupFailed(e);
			} finally {
				java.util.Arrays.fill(passphrase, '\0');
			}
		}, "tau-onboard");
		t.setDaemon(true);
		t.start();
	}

	/** Makes setup's vault and takes it up; package-visible for its test. */
	void setUpVault(String seedHex, char[] passphrase, OlderFolder older) throws IOException {
		Path home = config.home();
		byte[] ours = seedHex.equals(venueSeedHex) ? setupIdentity : null; // finished before, and tried again
		// Data already here must open with this phrase, before it becomes the identity.
		if (ours != null || !Vault.exists(home)) Vault.verifyStoreAccess(config.venueConfig(), seedHex);
		Vault v = newVault(home, passphrase, seedHex, ours, older);
		setupIdentity = Files.readAllBytes(home.resolve(Vault.IDENTITY_FILE));
		vault = v;
		venueSeedHex = seedHex;
	}

	/**
	 * The vault of a new identity in {@code home}, never in place of one that
	 * another Tau put there, by setup or by bringing {@code older} over, since
	 * this one began. {@code ours} is the identity file this setup wrote before
	 * a launch that failed, or null: while it is still the one there it is
	 * written again, since the passphrase may have been chosen anew.
	 */
	static Vault newVault(Path home, char[] passphrase, String seedHex, byte[] ours, OlderFolder older) throws IOException {
		try (OlderFolder.Hold hold = older.hold()) {
			refuseAnothers(home, ours);
			Vault v = Vault.renew(home, passphrase);
			refuseAnothers(home, ours); // deriving the key takes a second, and nothing holds off a second setup
			v.storeSeed(seedHex);
			return v;
		}
	}

	private static void refuseAnothers(Path home, byte[] ours) throws IOException {
		if (Vault.exists(home) && !java.util.Arrays.equals(ours, Files.readAllBytes(home.resolve(Vault.IDENTITY_FILE)))) {
			throw new OlderFolder.NotNow(APP_NAME + " is already set up here, so nothing was saved. Quit, and open " + APP_NAME + " again.");
		}
	}

	/** Returning user entered a passphrase: derive the vault, decrypt the seed, launch. */
	public void onUnlock(char[] passphrase, boolean remember) {
		Thread t = new Thread(() -> {
			try {
				Path home = config.home();
				Vault v = Vault.unlock(home, passphrase);
				String seedHex = v.seedHex(); // throws on a wrong passphrase (GCM tag)
				String runningSeed = this.venueSeedHex;
				if (runningSeed != null && !runningSeed.equals(seedHex)) {
					throw new IOException("The unlocked identity does not match the running venue");
				}
				// Only now that the passphrase is proven correct: honour the remember choice.
				if (remember) {
					try {
						RememberedPassphrase.store(home, passphrase);
						storedIsStale = false;
						storedLeft = false;
					} catch (Exception e) {
						storedIsStale = true; // whatever is there may be an earlier one
						log.warn("Could not store the remembered passphrase: {}", e.getMessage());
					}
				} else {
					storedLeft = !forgetRememberedPassphrase();
				}
				this.vault = v;
				this.venueSeedHex = seedHex;
				locked = false; // proven: a venue launched from here binds the chat
				EmbeddedVenue up = venue;
				Identity saved = (up != null) ? adoptOwner(up, config.home()) : null;
				this.identity = saved;

				EmbeddedVenue running = venue;
				if (running != null) {
					if (saved == null) { // locked before a name was given
						SwingUtilities.invokeLater(() -> unlocked(false));
						SwingUtilities.invokeLater(window::askName);
						return;
					}
					saved = bindIdentityToVenue(saved, running);
					chatStarted.set(true);
					SwingUtilities.invokeLater(() -> unlocked(false));
					startChat(running, saved, effectiveChat(), Bind.FIRST);
					return;
				}
				AMap<AString, ACell> venueConfig = Vault.secure(config.venueConfig(), seedHex);
				launchUnlocked(venueConfig);
			} catch (Exception e) {
				String problem = unlockProblem(e);
				SwingUtilities.invokeLater(() -> unlockFailed(problem));
			} finally {
				java.util.Arrays.fill(passphrase, '\0');
			}
		}, "tau-unlock");
		// Not a daemon: an --unlock launch without a tray has nothing on screen until
		// the venue is up, and Java would end the process part-way there.
		t.setDaemon(false);
		t.start();
	}

	/** What the unlock window says of {@code e}, logged unless it is only a wrong passphrase; package-visible for its test. */
	static String unlockProblem(Exception e) {
		if (e instanceof Vault.WrongPassphrase) return "That passphrase didn't work.";
		if (e instanceof Vault.FilesUnusable) {
			log.warn("Could not unlock: {}", e.getMessage());
			return "Part of the vault is missing or damaged, so no passphrase can open it. "
				+ "Put identity.enc and vault.salt back from the same backup, or choose Forgot passphrase? and use your recovery phrase.";
		}
		log.error("Unlock failed", e);
		return "Couldn't open: see the logs.";
	}

	/**
	 * What changing the passphrase did besides: whether a stored passphrase
	 * was forgotten, whether one could not be deleted, how many backups there
	 * are, each still under the passphrase it was made with, and the folders
	 * of an older install kept when its data was brought over, likewise.
	 */
	public record PassphraseChange(boolean forgotStored, boolean stillStored, int backups, List<Path> olderFolders) {
	}

	/**
	 * Changes the vault passphrase for an owner who gives the current one,
	 * asked for even when it is stored here. The seed, and so the venue, its
	 * store and every login made from it, stay as they are. A stored
	 * passphrase is forgotten, as in {@link #recover}: storing the new one in
	 * plaintext is a choice to make again. Both arrays are wiped. Never on the
	 * event thread.
	 *
	 * @throws Vault.WrongPassphrase when {@code current} is wrong; whatever it throws, the passphrase is unchanged
	 */
	public PassphraseChange changePassphrase(char[] current, char[] next) throws IOException {
		return changePassphrase(vault, venueSeedHex, current, next);
	}

	/** {@link #changePassphrase(char[], char[])} for the unlocked vault {@code v} holding {@code seed}; package-visible for its test. */
	PassphraseChange changePassphrase(Vault v, String seed, char[] current, char[] next) throws IOException {
		try {
			String problem = tau.vault.NewPassphrase.problem(next, next);
			if (problem != null) throw new IOException(problem);
			if (v == null || seed == null) throw new IOException("No logged-in identity");
			EmbeddedVenue up = venue;
			Identity id = identity;
			// Keys an older install left in the vault move out first, if the launch could not move them.
			if (up != null && id != null && Files.exists(config.home().resolve(Vault.KEYS_FILE))) {
				migrateProviderKeys(up, v, id.userDID(up.did()));
			}
			int backups = Backups.list(config.home()).size();
			List<Path> older = OlderFolder.kept(config.home());
			v.changePassphrase(current, next, seed);
			log.info("The vault passphrase was changed");
			// Only now: a change that fails leaves the stored passphrase, which still works.
			boolean stored = hasRememberedPassphrase();
			try {
				forgetRememberedPassphrase();
			} catch (RuntimeException e) {
				log.warn("Could not clear every start-up setting that used the old passphrase", e); // it has changed all the same
			}
			boolean still = hasRememberedPassphrase();
			if (still) log.warn("The old passphrase is still stored on this computer: its file could not be deleted");
			return new PassphraseChange(stored && !still, still, backups, older);
		} finally {
			java.util.Arrays.fill(current, '\0');
			java.util.Arrays.fill(next, '\0');
		}
	}

	/** Whether a logged-in user may request a passphrase-gated private-seed export. */
	public boolean canRevealPrivateSeed() {
		return identity != null && vault != null && venueSeedHex != null;
	}

	/**
	 * Re-authenticates with the vault passphrase before returning the venue's
	 * Ed25519 seed for an explicit Advanced export.
	 */
	public String revealPrivateSeed(char[] passphrase) throws IOException {
		try {
			if (!canRevealPrivateSeed()) throw new IOException("No logged-in identity");
			String candidate = Vault.unlock(config.home(), passphrase).seedHex();
			String runningSeed = venueSeedHex;
			if (runningSeed == null || !runningSeed.equals(candidate)) {
				throw new IOException("The passphrase did not unlock the running identity");
			}
			if (!canRevealPrivateSeed()) throw new IOException("The user logged out during re-authentication");
			return candidate;
		} finally {
			java.util.Arrays.fill(passphrase, '\0');
		}
	}

	/** The identity's Ed25519 public key (hex), derived from the seed; null if unavailable. */
	public String publicKeyHex() {
		if (!canRevealPrivateSeed()) return null;
		String seed = venueSeedHex;
		try {
			return convex.core.crypto.AKeyPair.create(convex.core.data.Blob.fromHex(seed.trim()))
				.getAccountKey().toHexString();
		} catch (Exception e) {
			return null;
		}
	}

	/** Logs out the current user while leaving the embedded venue running. */
	public void logout() {
		if (vault == null) {
			SwingUtilities.invokeLater(() -> window.showSystemMessage("This install has no passphrase to lock behind."));
			return;
		}
		locked = true;
		chatBindings.begin(false);
		InboxBinding oldInbox = inboxBinding;
		inboxBinding = null;
		EmbeddedVenue running = venue;
		String did = userDID;
		chat = null;
		client = null;
		userDID = null;
		agentId = null;
		identity = null;
		vault = null;
		actingAsOperator = false;
		chatStarted.set(false);
		renewToolToken(); // with nobody unlocked, that is none
		SwingUtilities.invokeLater(() -> {
			if (oldInbox != null) oldInbox.close();
			if (tray != null) tray.setPending(false);
			window.clearJobs();
			window.userLoggedOut();
			window.putAway();
			showUnlockDialog(null);
			watchInboxWhileLocked(running, did);
		});
	}

	/** Whether a recovery phrase is checked here: against the running venue, or the store it has to open. */
	public boolean checksPhrase() {
		return venue != null || Vault.hasStore(config.venueConfig());
	}

	/** Opens recovery (Forgot passphrase?) over the unlock dialog: restore identity from the recovery phrase. */
	public void openRecovery() {
		SwingUtilities.invokeLater(() -> {
			if (unlockDialog != null) unlockDialog.openRecovery(new tau.ui.onboarding.RecoveryDialog.Listener() {
				@Override
				public void onRecover(String seedHex, char[] passphrase) {
					recover(seedHex, passphrase);
				}

				@Override
				public boolean checksPhrase() {
					return Tau.this.checksPhrase();
				}
			});
		});
	}

	/**
	 * The vault under a new {@code passphrase}, once {@code seedHex} is seen to
	 * be this data's: the {@code running} venue's, or else the store's key.
	 * What went with the forgotten passphrase goes only after the identity is
	 * saved, so a recovery that fails leaves what worked before working.
	 * Package-visible for its test.
	 */
	Vault recoverVault(String running, String seedHex, char[] passphrase) throws IOException {
		Path home = config.home();
		if (running == null) {
			Vault.verifyStoreAccess(config.venueConfig(), seedHex);
		} else if (!running.equals(seedHex)) {
			throw new Vault.WrongPhrase("That recovery phrase does not match the running venue", null);
		}
		Vault v = Vault.renew(home, passphrase); // the salt stays if it can
		v.storeSeed(seedHex);
		// Like the remembered passphrase, the logins for local tools are something to opt back into.
		ToolToken.USER.clear(home);
		ToolToken.OPERATOR.clear(home);
		try {
			storedLeft = !forgetRememberedPassphrase();
			mirrorKeepToolToken(prefs, false);
			if (appState() != null) {
				setFlag(TauAdapter.KEEP_TOOL_TOKEN, false);
				setFlag(TauAdapter.KEEP_OPERATOR_TOKEN, false);
			} else {
				toolTokenWithdrawn = true; // the store is not open yet: withdrawn once it is
			}
			// A keys.enc left by an earlier build was encrypted under the forgotten
			// passphrase and can't be read now; drop it. Provider keys live in the
			// venue's secret stores, which are keyed to the seed, so they reopen intact.
			Files.deleteIfExists(home.resolve(Vault.KEYS_FILE));
		} catch (IOException | RuntimeException e) {
			log.warn("Recovered, but could not clear everything that went with the old passphrase", e);
		}
		return v;
	}

	/**
	 * Recover from a BIP39 recovery phrase. The store's encryption key is derived
	 * from the seed, so the recovery phrase reopens the <em>existing</em> encrypted
	 * store — recovery just re-encrypts the seed under a new passphrase. Runs from
	 * the unlock screen, where no venue is holding the store.
	 */
	public void recover(String seedHex, char[] passphrase) {
		Thread t = new Thread(() -> {
			try {
				// The seed of a launch that failed proves nothing: only a running venue's does.
				Vault v = recoverVault((venue != null) ? venueSeedHex : null, seedHex, passphrase);
				this.vault = v;
				this.venueSeedHex = seedHex;
				locked = false; // proven: a venue launched from here binds the chat
				EmbeddedVenue up = venue;
				Identity saved = (up != null) ? adoptOwner(up, config.home()) : null;
				this.identity = saved;
				EmbeddedVenue running = venue;
				if (running != null) {
					if (saved == null) { // locked before a name was given
						SwingUtilities.invokeLater(() -> unlocked(false));
						SwingUtilities.invokeLater(window::askName);
						return;
					}
					saved = bindIdentityToVenue(saved, running);
					chatStarted.set(true);
					SwingUtilities.invokeLater(() -> unlocked(false));
					startChat(running, saved, effectiveChat(), Bind.FIRST);
					return;
				}
				AMap<AString, ACell> venueConfig = Vault.secure(config.venueConfig(), seedHex);
				launchUnlocked(venueConfig);
			} catch (Vault.WrongPhrase e) {
				log.warn("Recovery refused: {}", e.getMessage());
				SwingUtilities.invokeLater(() -> unlockFailed("That recovery phrase doesn't match the data here."));
			} catch (Exception e) {
				log.error("Recovery failed", e);
				SwingUtilities.invokeLater(() -> unlockFailed("Recovery failed. See the logs."));
			} finally {
				java.util.Arrays.fill(passphrase, '\0');
			}
		}, "tau-recover");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * One-way migration: provider keys still in the vault's {@code keys.enc}
	 * move into the encrypted secret stores — the acting user's and the
	 * operator's, so each user's agents resolve their own key and the gods the
	 * operator's — without overwriting a value already set in a store (a store
	 * edit wins). {@code keys.enc} is then removed: the stores are the single
	 * home for API keys, and they survive passphrase recovery where the vault
	 * copy never did. Package-visible for the migration test.
	 */
	static void migrateProviderKeys(EmbeddedVenue v, Vault vlt, String userDID) {
		try {
			Map<String, String> keys = vlt.apiKeys();
			if (!keys.isEmpty()) {
				for (Map.Entry<String, String> e : keys.entrySet()) {
					seedIfAbsent(v, userDID, e.getKey(), e.getValue());
					seedIfAbsent(v, v.did(), e.getKey(), e.getValue());
				}
				v.durable(); // before the only other copy goes: a crash must not lose them
				log.info("Moved {} provider key(s) from the vault into the encrypted secret stores", keys.size());
			}
			vlt.clearApiKeys();
		} catch (Exception e) {
			log.warn("Could not migrate provider keys into the secret stores: {}", e.toString());
		}
	}

	private static void seedIfAbsent(EmbeddedVenue v, String did, String name, String value) {
		v.secrets(did, true).storeIfAbsent(Strings.create(name), Strings.create(value), v.secretKey());
	}

	/** The provider of {@code modelOp} when it needs an API key that {@code resolves} does not find, else null. */
	static Providers.Provider keylessProvider(String modelOp, Predicate<String> resolves) {
		Providers.Provider p = Providers.byId(Providers.providerOf(modelOp));
		return (p != null && p.needsApiKey() && !resolves.test(p.secretName())) ? p : null;
	}

	/** Whether {@code s/<name>} currently resolves for the named user's agents. */
	/** Whether an API key is stored for {@code providerId}; true for a provider that needs none. */
	public boolean hasApiKey(String providerId) {
		Providers.Provider p = Providers.byId(providerId);
		if (p == null || !p.needsApiKey()) return true;
		return keyResolves(p.secretName());
	}

	private boolean keyResolves(String name) {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null || name == null) return false;
		try {
			String key = v.engine().resolveSecret("s/" + name,
				RequestContext.of(Strings.create(id.userDID(v.did()))));
			return key != null && !key.isBlank();
		} catch (Exception e) {
			return false;
		}
	}

	// ------------------------------------------------------------------
	// Settings (model & API key)
	// ------------------------------------------------------------------

	/**
	 * The acting principal's standard agent's model ({@code v/models/<provider>/<id>}):
	 * for the owner's assistant the default or one of its own, for Odin the default.
	 */
	public String currentModelOp() {
		return actingAsOperator ? defaultModelOp() : effectiveChat().llmOperation();
	}

	/** The owner's default model: the one chosen in Settings → Models, else config.json's. */
	public String defaultModelOp() {
		return (llmOverride != null) ? llmOverride : config.chat().llmOperation();
	}

	/** The model the owner gave the standard assistant alone, from its record, or null while it follows the default. */
	private String assistantsOwnModel() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null) return null;
		ACell agent = convex.core.lang.RT.getIn(v.agentRecord(id.userDID(v.did()), config.chat().agentId()), "config");
		return tau.model.AgentModel.chosen(agent) ? tau.model.AgentModel.opOf(agent) : null;
	}

	/** An agent's name as the app shows it, or null for no agent. */
	public String agentName(String agentId) {
		return (agentId == null) ? null : displayNameFor(agentId);
	}

	/**
	 * The model an agent of the acting principal uses and where that comes
	 * from; null when it has no record yet, or thinks elsewhere (a linked
	 * agent). A read of the in-process lattice.
	 */
	public tau.model.AgentModel agentModel(String agentId) {
		EmbeddedVenue v = venue;
		String did = actingPrincipal();
		if (v == null || did == null || agentId == null) return null;
		return agentModel(v, did, agentId, standardAssistantId());
	}

	static tau.model.AgentModel agentModel(EmbeddedVenue v, String did, String agentId, String standard) {
		ACell record = v.agentRecord(did, agentId);
		if (record == null || tau.model.LinkedAgent.of(record) != null) return null;
		tau.model.AgentModel.Source follows = null;
		if (did.equals(v.did()) && Gods.byId(agentId) != null) follows = tau.model.AgentModel.Source.KEPT;
		else if (agentId.equals(standard) && !tau.model.AgentModel.chosen(convex.core.lang.RT.getIn(record, "config"))) {
			follows = tau.model.AgentModel.Source.DEFAULT;
		}
		covia.venue.Agent maker = tau.model.AgentModel.maker(v.engine(), record);
		String makerName = null;
		if (maker != null) {
			String address = String.valueOf(convex.core.lang.RT.getIn(record, covia.venue.Agent.KEY_CONTROLLER));
			makerName = AgentRef.displayName(maker.getRecord(), address.substring(address.lastIndexOf('/') + 1), standard);
		}
		return tau.model.AgentModel.of(record, convex.core.lang.RT.getIn(v.runningRecord(did, agentId), "config"), follows, makerName);
	}

	/** The names of the acting principal's agents that think with {@code agentId}'s model, as those it made do. */
	public List<String> modelFollowers(String agentId) {
		EmbeddedVenue v = venue;
		String did = actingPrincipal();
		if (v == null || did == null) return List.of();
		AString main = covia.grid.Principals.agentDID(Strings.create(did), Strings.create(agentId));
		return v.agents(did).stream().filter(aid -> !aid.equals(agentId)
			&& tau.model.ModelReach.follows(v.engine(), v.agentRecord(did, aid), main)).map(this::displayNameFor).toList();
	}

	/**
	 * The names of the agents the standard assistant made for the model it uses
	 * now: scoped, it can let them use no other ({@link tau.model.ModelUse}).
	 * Empty for any other agent.
	 */
	public List<String> modelStranded(String agentId) {
		EmbeddedVenue v = venue;
		String did = actingPrincipal();
		if (v == null || did == null || agentId == null || !agentId.equals(standardAssistantId()) || assistantUnrestricted()) {
			return List.of();
		}
		return modelStranded(v, did, agentId).stream().map(this::displayNameFor).toList();
	}

	static List<String> modelStranded(EmbeddedVenue v, String did, String standard) {
		tau.model.AgentModel assistant = agentModel(v, did, standard, standard);
		AString main = covia.grid.Principals.agentDID(Strings.create(did), Strings.create(standard));
		if (assistant == null || assistant.op() == null) return List.of();
		return v.agents(did).stream().filter(aid -> {
			tau.model.AgentModel m = agentModel(v, did, aid, standard);
			return m != null && m.source() == tau.model.AgentModel.Source.MADE_WITH && assistant.op().equals(m.op())
				&& main.equals(convex.core.lang.RT.getIn(v.agentRecord(did, aid), covia.venue.Agent.KEY_CONTROLLER));
		}).toList();
	}

	/**
	 * Puts one agent on {@code op}, from its next message; null puts the
	 * standard assistant back on the owner's default. The default and every
	 * other agent stay as they are, but for those that follow this one.
	 */
	public void setAgentModel(String agentId, String op) {
		EmbeddedVenue v = venue;
		String did = actingPrincipal();
		if (v == null || did == null || agentId == null) return;
		boolean standard = agentId.equals(standardAssistantId());
		if (op == null && !standard) return;
		String name = displayNameFor(agentId), model = (op == null) ? defaultModelOp() : op;
		Thread.ofVirtual().name("tau-agent-model").start(() -> {
			String note;
			boolean saved = false;
			try {
				List<String> warnings = setAgentModel(v, did, agentId, model, standard ? (op != null) : null);
				log.info("Agent '{}' now uses {}", agentId, model);
				note = name + ((op == null) ? " follows your default again: " : " now uses ") + Providers.shortLabel(model) + ".";
				ChatSession c = chat;
				if (standard) {
					// The open chat holds the last model, and the grants its helpers think with follow this one.
					if (c != null && appliesModelLive(actingAsOperator, this.agentId, agentId)) {
						// On the model just chosen, whatever a message on its way had the record say meanwhile.
						AppConfig.Chat now = effectiveChat();
						c.reconfigure(new AppConfig.Chat(now.agentId(), now.operation(), model, now.systemPrompt()));
					} else bindConnections();
				} else {
					toolWarnings.note(did + "/g/" + agentId, warnings);
					if (toolWarnings.untold(did + "/g/" + agentId)) {
						note += " " + tau.chat.ToolWarnings.sentence(Providers.shortLabel(model));
					}
				}
				saved = true;
			} catch (Exception e) {
				log.warn("Could not change the model of agent {}: {}", agentId, e.toString());
				note = "Couldn't change " + name + "'s model (" + rootMessage(e) + ").";
			}
			settingChanged(agentId, tau.ui.inspect.AgentSetting.MODEL, saved, note, note);
			SwingUtilities.invokeLater(() -> window.updateModelChip());
		});
	}

	/** Writes {@link tau.model.AgentModel#change} and starts an agent its last model's failure stopped; what the venue warned of. */
	static List<String> setAgentModel(EmbeddedVenue v, String did, String agentId, String op, Boolean own) throws Exception {
		Venue owner = v.clientAs(did);
		ACell record = v.agentRecord(did, agentId);
		ACell done = invokeOp(owner, "v/ops/agent/update", Maps.of("agentId", agentId,
			"config", tau.model.AgentModel.change(record, op, own)));
		v.durable();
		if (Suspension.byFault(record)) {
			try {
				invokeOp(owner, "v/ops/agent/resume", Maps.of("agentId", agentId));
			} catch (Exception e) {
				log.warn("Could not resume agent '{}' on its new model: {}", agentId, e.toString()); // the model did change
			}
		}
		return ChatSession.warnings(done);
	}

	/**
	 * The owner's agents that a change of the default model changes, and those
	 * that don't use it, by name: the gods are kept on the default, the standard
	 * assistant is until it is given a model of its own, and an agent that names
	 * no model follows its maker's. A linked agent thinks elsewhere, so it is in neither list. A read
	 * of the in-process lattice.
	 */
	public tau.model.ModelReach modelReach() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null) return tau.model.ModelReach.NONE;
		return modelReach(v, id.userDID(v.did()), config.chat().agentId());
	}

	static tau.model.ModelReach modelReach(EmbeddedVenue v, String did, String standard) {
		AString main = covia.grid.Principals.agentDID(Strings.create(did), Strings.create(standard));
		List<String> follow = new ArrayList<>(), keep = new ArrayList<>();
		ACell assistant = v.agentRecord(did, standard);
		boolean own = tau.model.AgentModel.chosen(convex.core.lang.RT.getIn(assistant, "config"));
		(own ? keep : follow).add(AgentRef.displayName(assistant, standard, standard));
		for (String aid : v.agents(did)) {
			if (aid.equals(standard)) continue;
			ACell record = v.agentRecord(did, aid);
			if (record == null || tau.model.LinkedAgent.of(record) != null) continue;
			(!own && tau.model.ModelReach.follows(v.engine(), record, main) ? follow : keep)
				.add(AgentRef.displayName(record, aid, standard));
		}
		for (God god : Gods.ALL) follow.add(god.id());
		return new tau.model.ModelReach(List.copyOf(follow), List.copyOf(keep));
	}

	/**
	 * Every step the venue's records show leaving this computer, for the
	 * Record's filter ({@link Departures}): the acting principal's job records,
	 * its agents' own records, and, for the owner, the gods', since they act on
	 * the owner's behalf. Read off the event thread from the
	 * in-process lattice; no job is run.
	 */
	public java.util.concurrent.CompletableFuture<List<Departures.Step>> departures() {
		EmbeddedVenue v = venue;
		String did = actingPrincipal();
		if (v == null || did == null) return java.util.concurrent.CompletableFuture.completedFuture(List.of());
		return java.util.concurrent.CompletableFuture.supplyAsync(() -> departures(v, did, actingAsOperator),
			covia.adapter.AAdapter.VIRTUAL_EXECUTOR);
	}

	static List<Departures.Step> departures(EmbeddedVenue v, String did, boolean operator) {
		String venueDID = v.did();
		Departures.Lookup lookup = departureLookup(v, did);
		List<Departures.Step> steps = new java.util.ArrayList<>();
		steps.addAll(Departures.fromJobs(v.engine().jobs().getJobs(covia.venue.RequestContext.of(Strings.create(did))),
			did, lookup));
		Map<String, ACell> agents = new java.util.LinkedHashMap<>();
		for (String aid : v.agentStatuses(did).keySet()) agents.put(aid, v.runningRecord(did, aid));
		steps.addAll(Departures.fromAgents(agents, lookup));
		if (!operator) {
			for (God god : Gods.ALL) steps.addAll(Departures.fromAgent(god.id(), v.agentRecord(venueDID, god.id()), lookup));
			// Connect… on a peer's card runs as the Home's operator, so its job is among the venue's,
			// where the Jobs page of the one acting doesn't look: the step names no job to open.
			Departures.fromJobs(v.engine().jobs().getJobs(covia.venue.RequestContext.of(Strings.create(venueDID))), venueDID, lookup)
				.stream().filter(step -> tau.peers.PeerConnection.OP_CONNECT.equals(step.operation()))
				.map(step -> new Departures.Step(step.time(), step.agent(), step.kind(), step.destination(), step.operation(), null))
				.forEach(steps::add);
		}
		return Departures.newestFirst(steps, tau.ui.record.RecordScreen.MAX_ROWS);
	}

	/** Tool servers' addresses and tool names' operations, read from the lattice as {@code did}. */
	private static Departures.Lookup departureLookup(EmbeddedVenue v, String did) {
		Map<String, String> tools = new java.util.HashMap<>();
		collectToolNames(v.resolve(did, "v/ops"), "v/ops/", tools);
		collectToolNames(v.resolve(did, "o"), "o/", tools);
		return new Departures.Lookup() {
			@Override
			public String toolServerUrl(boolean venueScope, String name) {
				ACell server = venueScope ? v.resolve(v.did(), "v/mcp/servers/" + name)
					: v.resolve(did, "w/mcp/servers/" + name);
				AString url = convex.core.lang.RT.ensureString(convex.core.lang.RT.getIn(server, "url"));
				return (url == null) ? null : url.toString();
			}

			@Override
			public String toolOperation(String toolName) {
				return (toolName == null) ? null : tools.get(toolName);
			}

			@Override
			public String searchHost() {
				return WebGateway.searchHost(v.engine(), did);
			}

			@Override
			public String tauServerHost(String name) {
				if (!(v.engine().getAdapter(tau.connections.McpServersAdapter.NAME) instanceof tau.connections.McpServersAdapter a)) {
					return null;
				}
				tau.connections.McpServer s = a.server(Strings.create(did), name);
				return (s == null) ? null : s.host();
			}
		};
	}

	/** Each catalogued operation's tool name, declared or as the venue derives it from the path, to its path. */
	private static void collectToolNames(ACell node, String prefix, Map<String, String> out) {
		if (!(node instanceof convex.core.data.AMap<?, ?> map)) return;
		for (long i = 0; i < map.count(); i++) {
			convex.core.data.MapEntry<?, ?> e = map.entryAt(i);
			ACell value = (ACell) e.getValue();
			String path = prefix + e.getKey();
			if (convex.core.lang.RT.getIn(value, "operation") instanceof convex.core.data.AMap<?, ?>) {
				AString declared = convex.core.lang.RT.ensureString(convex.core.lang.RT.getIn(value, "operation", "toolName"));
				if (declared != null) out.putIfAbsent(declared.toString(), path);
				String rest = path.substring(path.indexOf('/') + 1);
				if (path.startsWith("v/ops/")) rest = path.substring("v/ops/".length());
				out.putIfAbsent(rest.replace('/', '_').replace('-', '_'), path);
			} else if (prefix.length() < 200) {
				collectToolNames(value, path + "/", out);
			}
		}
	}

	/**
	 * The open chat's agent's configuration from its record, or null for the
	 * standard agent (whose model is {@link #currentModelOp}) and for an agent
	 * with no record yet. A read of the in-process lattice.
	 */
	public ACell openAgentConfig() {
		EmbeddedVenue v = venue;
		String did = actingPrincipal();
		String aid = agentId;
		if (v == null || did == null || aid == null || aid.equals(defaultAgentId())) return null;
		return convex.core.lang.RT.getIn(v.runningRecord(did, aid), "config");
	}

	/**
	 * Agent {@code agentId}'s record under the acting principal, or null when
	 * it has none. A read of the in-process lattice, like {@link #openAgentConfig}.
	 */
	public ACell agentRecord(String agentId) {
		EmbeddedVenue v = venue;
		String did = actingPrincipal();
		if (v == null || did == null || agentId == null) return null;
		return v.agentRecord(did, agentId);
	}

	/**
	 * A key was stored as {@code name}: the chosen model, when it was saved without this key and so never reached
	 * the assistant, is applied now. Nothing to do for the operator, whose keys the owner's assistant doesn't use,
	 * or while the owner has chosen no model.
	 */
	public void keyStored(String name) {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null || actingAsOperator || llmOverride == null) return;
		ACell agent = convex.core.lang.RT.getIn(v.runningRecord(id.userDID(v.did()), config.chat().agentId()), "config");
		String op = defaultModelOp();
		if (tau.model.AgentModel.chosen(agent)) {
			// The assistant isn't waiting for the default: only the gods can be.
			Providers.Provider p = Providers.byId(Providers.providerOf(op));
			if (p != null && name.equals(p.secretName())) ensureGods(v);
		} else if (waitsForKey(op, agent, name)) applyModel(op);
	}

	/** Whether {@code modelOp} needs the key {@code name} and isn't yet what the agent configured as {@code agent} uses. */
	static boolean waitsForKey(String modelOp, ACell agent, String name) {
		Providers.Provider p = Providers.byId(Providers.providerOf(modelOp));
		if (p == null || name == null || !name.equals(p.secretName())) return false;
		if (tau.plan.IncludedModels.onPlan(agent)) return true; // the same model, but on the plan's key
		ACell llm = convex.core.lang.RT.getIn(agent, "llmOperation");
		ACell model = convex.core.lang.RT.getIn(agent, "model");
		return llm == null || !modelOp.equals(Providers.fromRoute(llm.toString(), (model == null) ? null : model.toString()));
	}

	/** Apply a chosen model live (re-configures the running agent) and persist it. */
	public void applyModel(String providerId, String modelId) {
		applyModel(Providers.modelOp(providerId, modelId));
	}

	private void applyModel(String op) {
		llmOverride = op;
		EmbeddedVenue v = venue;
		TauAdapter app = (v != null) ? v.tau() : null;
		if (app != null) {
			app.saveModel(op);
			v.durable();
		}
		Providers.Provider keyless = keylessProvider(op, this::keyResolves);
		if (keyless != null) {
			// Saved, but no key resolves for this provider yet — switching the
			// running agent to it now would fail at the model call. A key added
			// in Settings → Models takes effect immediately, so no restart needed.
			String label = keyless.label();
			SwingUtilities.invokeLater(() -> window.showSystemMessage(
				"Saved. Add the " + label + " API key (Settings → Models) and it takes effect straight away."));
			return;
		}
		ensureGods(venue);
		if (assistantsOwnModel() != null) {
			SwingUtilities.invokeLater(() -> window.showSystemMessage("Saved: " + Providers.shortLabel(op) + " is your default. "
				+ displayNameFor(venue, identity.userDID(venue.did()), config.chat().agentId()) + " keeps its own model."));
			return;
		}
		ChatSession c = chat;
		if (c == null) return;
		if (!appliesModelLive(actingAsOperator, agentId, config.chat().agentId())) {
			// The gods took it above, and the owner's assistant takes it when it is
			// next opened; reconfiguring this session would point it at the
			// assistant's id under whoever is signed in, creating it there.
			SwingUtilities.invokeLater(() -> window.showSystemMessage("Saved: the assistant will use " + Providers.shortLabel(op) + "."));
			return;
		}
		// The model's name as the picker shows it ("Echo bot", "Claude Opus 5.5"), never its operation path.
		String name = Providers.shortLabel(op);
		Thread t = new Thread(() -> {
			String note;
			boolean inUse = false;
			try {
				// A reply in flight finishes on the old model. A change the venue
				// refused is tried again before the next message goes out.
				inUse = c.reconfigure(effectiveChat());
				note = inUse
					? "Now using " + name + "."
					: "Saved: " + name + " will be used from your next message.";
			} catch (Exception e) {
				log.warn("Could not apply the model change", e);
				note = "Saved " + name + ", but it couldn't be applied yet: " + e.getMessage();
			}
			String text = note;
			boolean done = inUse;
			SwingUtilities.invokeLater(() -> {
				// A clean chat keeps its welcome: the model is named by the message box.
				if (!done || !window.chatWelcomes()) window.showSystemMessage(text);
			});
		}, "tau-model");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Says in {@code session}'s chat, while it is the one open, that the
	 * model of its agent may not be able to use tools: once for each time the
	 * venue's warning of it changes.
	 */
	private void tellToolWarning(String did, ChatSession session) {
		SwingUtilities.invokeLater(() -> {
			AppConfig.Chat told = session.config();
			if (chat != session || !toolWarnings.untold(did + "/g/" + told.agentId())) return;
			window.showSystemMessage(tau.chat.ToolWarnings.sentence(Providers.shortLabel(told.llmOperation())));
		});
	}

	/**
	 * Whether a model chosen in Settings re-configures the open chat: only when
	 * it is the owner's standard assistant ({@code standardId}). Another agent
	 * keeps its own model, and the operator has no standard assistant.
	 */
	static boolean appliesModelLive(boolean actingAsOperator, String openAgentId, String standardId) {
		return !actingAsOperator && standardId != null && standardId.equals(openAgentId);
	}

	/**
	 * Stores a provider API key in the encrypted secret stores — the named
	 * user's and the operator's, so the chat agent and the gods all resolve it —
	 * effective immediately. A different per-user value can be set in
	 * Settings → Secrets. Returns false if it couldn't.
	 */
	public boolean storeApiKey(String providerId, String apiKey) {
		EmbeddedVenue v = venue;
		Identity id = identity;
		Providers.Provider p = Providers.byId(providerId);
		if (v == null || id == null || p == null || p.secretName() == null
				|| apiKey == null || apiKey.isBlank()) return false;
		try {
			String value = apiKey.trim();
			AString owner = Strings.create(id.userDID(v.did())), operator = Strings.create(v.did());
			covia.venue.SecretStore.Keys keys = v.secretKey();
			// The owner's agents and the gods use the same key: both copies change together.
			v.engine().getVenueState().execute(state -> {
				state.users().ensure(owner).secrets().store(p.secretName(), value, keys);
				state.users().ensure(operator).secrets().store(p.secretName(), value, keys);
			});
			v.durable();
			discovery(v, id).keyChanged(providerId);
			return true;
		} catch (Exception e) {
			log.warn("Could not store the API key", e);
			return false;
		}
	}

	/**
	 * Settings → Models's Test: one short request to the chosen model as the
	 * owner, with {@code apiKey} if typed, else the owner's stored key. No key
	 * or setting is saved. A provider that takes no key is never sent one: a
	 * key left in the field from another provider stays here. Blocks: call off
	 * the event thread.
	 */
	public KeyCheck.Result testModel(String providerId, String modelId, String apiKey) {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null) {
			return new KeyCheck.Result(KeyCheck.Outcome.UNAVAILABLE, APP_NAME + " is still starting", 0);
		}
		return new KeyCheck(ownerClient(v, id)).check(Providers.modelOp(providerId, modelId),
			keyToSend(providerId, apiKey));
	}

	/** The typed key, for a provider that takes one; null for any other. */
	static String keyToSend(String providerId, String apiKey) {
		Providers.Provider p = Providers.byId(providerId);
		return (p != null && p.secretName() != null) ? apiKey : null;
	}

	// ------------------------------------------------------------------
	/** A notification from a room, plain text, through the tray when there is one. Event thread. */
	public void notifyRoom(String text) {
		if (tray != null && alertsOn(Alerts.About.ROOMS)) tray.notify(APP_NAME, text);
	}

	// Connections (Discord)
	// ------------------------------------------------------------------

	/** The owner's in-process client — the named user even while the app acts as the operator. */
	private Venue ownerClient(EmbeddedVenue v, Identity id) {
		return v.clientAs(id.userDID(v.did()));
	}

	/**
	 * Reads, off the event thread, the models the venue catalogues at
	 * {@code v/models} and asks it which each provider serves right now beyond
	 * that, and offers both in the model pickers. Both are reads: the
	 * catalogue straight from the lattice, the listing a read-only operation.
	 * A listing that goes unanswered still leaves the catalogue offered.
	 */
	public void refreshServedModels() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null) return;
		Thread t = new Thread(() -> {
			Map<String, List<String>> catalogued = Providers.catalogued(v.resolve(id.userDID(v.did()), "v/models"));
			Map<String, List<String>> served = Map.of();
			tau.model.PrivateAgent.Ollama ollama = tau.model.PrivateAgent.Ollama.UNKNOWN;
			try {
				ACell report = ownerClient(v, id).run(MODELS_OP, Maps.empty()).get(30, TimeUnit.SECONDS);
				served = Providers.served(report);
				ollama = tau.model.PrivateAgent.Ollama.of(report);
				// Where the venue itself finds Ollama, so "on this computer" is judged at the address it uses.
				if (ollama != tau.model.PrivateAgent.Ollama.UNKNOWN) tau.model.PrivateAgent.useOllamaUrl(ollama.url());
			} catch (Exception e) {
				log.warn("Could not list the models the venue serves: {}", e.toString());
			}
			Map<String, List<String>> offered = Providers.offered(catalogued, served);
			tau.model.PrivateAgent.Ollama local = ollama;
			SwingUtilities.invokeLater(() -> window.showOllama(local));
			if (!offered.isEmpty()) SwingUtilities.invokeLater(() -> window.showServedModels(offered));
		}, "tau-served-models");
		t.setDaemon(true);
		t.start();
	}

	/** One per user, so each keeps a file of its own and what it has asked or warned of. */
	private final Map<String, tau.model.ModelDiscovery> modelDiscoveries = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * Finds, off the event thread, the models {@code providerId} lists, and
	 * shows them in the model pickers: the kept list at once,
	 * and the provider's answer if that list is missing, a day old, or
	 * {@code refresh} is asked ({@link tau.model.ModelDiscovery}). Called only
	 * when the owner looks at a picker or saves a key, never at startup. The venue asks the
	 * provider with the owner's key; only ids and names are kept, under
	 * {@code model-lists/} in the data folder.
	 */
	public void discoverModels(String providerId, boolean refresh) {
		EmbeddedVenue v = venue;
		Identity id = identity;
		Providers.Provider p = Providers.byId(providerId);
		// Ollama's models come with the venue's own report (refreshServedModels); the echo bot has none to find.
		if (v == null || id == null || p == null || !p.needsApiKey()) return;
		tau.model.ModelDiscovery discovery = discovery(v, id);
		if (refresh) discovery.refresh(providerId);
		else discovery.open(providerId);
	}

	private tau.model.ModelDiscovery discovery(EmbeddedVenue v, Identity id) {
		return modelDiscoveries.computeIfAbsent(id.userDID(v.did()), u -> new tau.model.ModelDiscovery(
			config.home().resolve("model-lists").resolve(u.replaceAll("[^A-Za-z0-9.-]", "_") + ".json"),
			System::currentTimeMillis,
			provider -> ownerClient(v, id).run(MODELS_OP,
				Maps.of("provider", provider, "live", convex.core.data.prim.CVMBool.TRUE)),
			(provider, models) -> SwingUtilities.invokeLater(() -> window.showListedModels(provider, models)),
			(provider, why) -> SwingUtilities.invokeLater(() -> window.showModelsNotListed(provider, why)),
			covia.adapter.AAdapter.VIRTUAL_EXECUTOR));
	}

	/**
	 * Asks the venue, off the event thread, what Ollama has on this computer
	 * now: for the new-agent dialog's Check again. A read; an unanswered ask
	 * completes with nothing known.
	 */
	public java.util.concurrent.CompletableFuture<tau.model.PrivateAgent.Ollama> checkOllama() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null) {
			return java.util.concurrent.CompletableFuture.completedFuture(tau.model.PrivateAgent.Ollama.UNKNOWN);
		}
		return java.util.concurrent.CompletableFuture.supplyAsync(() -> {
			try {
				ACell report = ownerClient(v, id).run(MODELS_OP, Maps.empty()).get(30, TimeUnit.SECONDS);
				return tau.model.PrivateAgent.Ollama.of(report);
			} catch (Exception e) {
				log.warn("Could not ask the venue about Ollama: {}", e.toString());
				return tau.model.PrivateAgent.Ollama.UNKNOWN;
			}
		}, covia.adapter.AAdapter.VIRTUAL_EXECUTOR);
	}

	/**
	 * Reads the acting principal's scheduled operations off the event thread
	 * and shows them in Settings → Schedule: the owner's, or the venue's own
	 * while acting as the operator. A failed read is shown as one, never as an
	 * empty schedule.
	 */
	public void refreshSchedule(BiConsumer<List<Schedule.Event>, String> done) {
		Venue reader = scheduleClient();
		if (reader == null) {
			SwingUtilities.invokeLater(() -> done.accept(List.of(), APP_NAME + " is still starting up."));
			return;
		}
		Thread t = new Thread(() -> {
			List<Schedule.Event> events = null;
			String error = null;
			try {
				events = Schedule.list(reader);
			} catch (Exception e) {
				log.warn("Could not read the schedule: {}", e.toString());
				error = rootMessage(e);
			}
			List<Schedule.Event> shown = events;
			String note = error;
			SwingUtilities.invokeLater(() -> done.accept(shown, note));
		}, "tau-schedule");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Runs a scheduled event now, as the acting principal, off the event
	 * thread. Waits a little for the run so the note can say how it went; a
	 * longer run carries on and its outcome shows on the next refresh.
	 */
	public void runScheduled(Schedule.Event event, SchedulePanel.Result done) {
		scheduleAction("tau-schedule-run", done, reader -> {
			ACell result = Schedule.runNow(reader, event.handle(), 10_000);
			return (result != null) ? "Ran " + event.label() + "."
				: event.label() + " is running; its outcome shows when it finishes.";
		}, "Couldn't run " + event.label() + ": ");
	}

	/** Schedules a new event as the acting principal, off the event thread. */
	public void scheduleNew(String operation, ACell input, long afterMillis, long everyMillis, boolean track,
			SchedulePanel.Result done) {
		scheduleAction("tau-schedule-new", done, reader -> {
			Schedule.schedule(reader, operation, input, afterMillis, everyMillis, track);
			return "Scheduled " + Schedule.label(reader, operation) + ".";
		}, "Couldn't schedule it: ");
	}

	/** Cancels a scheduled event as the acting principal, off the event thread. */
	public void cancelScheduled(Schedule.Event event, SchedulePanel.Result done) {
		scheduleAction("tau-schedule-cancel", done, reader -> Schedule.cancel(reader, event.handle())
			? "Cancelled " + event.label() + "." : event.label() + " had already gone.",
			"Couldn't cancel " + event.label() + ": ");
	}

	private interface ScheduleAction {
		String run(Venue reader) throws Exception;
	}

	private void scheduleAction(String thread, SchedulePanel.Result done, ScheduleAction action, String failure) {
		Venue reader = scheduleClient();
		if (reader == null) {
			done.done(APP_NAME + " is still starting up.", true);
			return;
		}
		Thread t = new Thread(() -> {
			String note;
			boolean error = false;
			try {
				note = action.run(reader);
			} catch (Exception e) {
				log.warn("Scheduled event action failed: {}", e.toString());
				note = failure + rootMessage(e);
				error = true;
			}
			String n = note;
			boolean err = error;
			SwingUtilities.invokeLater(() -> done.done(n, err));
		}, thread);
		t.setDaemon(true);
		t.start();
	}

	/** The acting principal's own directory, including while switching roles. */
	public tau.peers.PeerDirectory peerDirectory() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null || locked) return null;
		TauAdapter adapter = v.tau();
		return adapter == null ? null : adapter.peerDirectory(Strings.create(actingDID(id, v)));
	}

	/**
	 * The acting person's Peers map settings: kept by Tau's adapter on
	 * the venue for whoever is acting (the owner, or the operator), or held in
	 * memory until the venue is up.
	 */
	public tau.peers.MapSettingsStore peersMapSettings() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null) return tau.peers.MapSettingsStore.memory();
		String did = userDID;
		if (did == null && id != null) did = id.userDID(v.did());
		return (did == null) ? tau.peers.MapSettingsStore.memory() : v.mapSettings(did);
	}

	/**
	 * Your venue as peer data, for the Peers map: the venue, its operator, the
	 * named user and each one's agents, read in-process, so opening the tab
	 * leaves no job records. Empty until the venue and identity are up.
	 */
	public List<tau.peers.Node> homePeers() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		String venueDID = (v == null) ? null : v.did();
		if (venueDID == null || id == null) return List.of();
		String userDID = id.userDID(venueDID);
		return tau.peers.HomePeers.of(venueDID, v.name(), id.operatorName(), v.agentsForMap(venueDID, null),
			userDID, id.name(), v.agentsForMap(userDID, config.chat().agentId()), config.chat().agentId());
	}

	/** Local map layer, drawn only for the named owner. Neither list tests the services. */
	public List<tau.peers.Node> servicePeers() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null || locked || actingAsOperator) return List.of();
		try {
			String owner = id.userDID(v.did());
			var servers = v.mcpServers();
			return tau.peers.ServicePeers.of(owner,
				servers == null ? List.of() : servers.servers(Strings.create(owner)), trustedSites());
		} catch (RuntimeException failure) {
			// Never keep a previous owner's services on the map.
			log.warn("Could not read services for the Peers map", failure);
			return List.of();
		}
	}

	/** The acting principal's client for the schedule: the bound chat principal, else the owner. */
	private Venue scheduleClient() {
		Venue acting = client;
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (acting == null && v != null && id != null) acting = ownerClient(v, id);
		return acting;
	}

	/** Reads the owner's Discord bot off the event thread and shows it in Settings → Connections. */
	public void refreshDiscordStatus() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null) {
			SwingUtilities.invokeLater(() -> window.showDiscordStatus(null, null));
			return;
		}
		Thread t = new Thread(() -> reportDiscord(v, id, null), "tau-discord-status");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Stores the bot token (in the owner's encrypted secret store, via
	 * {@link Discord#configure}) and creates or replaces the owner's Discord
	 * bot live, answering as the configured chat agent for the listed Discord
	 * users. {@code token} null keeps the stored one.
	 */
	public void saveDiscord(String token, List<String> allow) {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null) return;
		Thread t = new Thread(() -> {
			String note;
			try {
				if (token != null && !token.isBlank() && !consent.store(v, id.userDID(v.did()), Discord.TOKEN_SECRET)) throw new NotStored();
				Discord.configure(ownerClient(v, id), config.chat().agentId(), token, allow);
				note = "Saved. The bot connects in a moment; message it on Discord to try it.";
			} catch (Exception e) {
				log.warn("Could not set up the Discord bot", e);
				note = "Couldn't set up the bot: " + rootMessage(e);
			}
			reportDiscord(v, id, note);
		}, "tau-discord-save");
		t.setDaemon(true);
		t.start();
	}

	/** Disconnects and deletes the owner's bot and its Discord conversations. */
	public void removeDiscord() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null) return;
		Thread t = new Thread(() -> {
			String note;
			try {
				Discord.remove(ownerClient(v, id));
				note = "Removed.";
			} catch (Exception e) {
				log.warn("Could not remove the Discord bot", e);
				note = "Couldn't remove the bot: " + rootMessage(e);
			}
			reportDiscord(v, id, note);
		}, "tau-discord-remove");
		t.setDaemon(true);
		t.start();
	}

	/** Reads the bot's state and record and hands both to the window with {@code note}. */
	private void reportDiscord(EmbeddedVenue v, Identity id, String note) {
		Discord.Bot bot = null;
		String n = note;
		try {
			String did = id.userDID(v.did());
			bot = Discord.status(v.clientAs(did));
		} catch (Exception e) {
			log.warn("Could not read the Discord bot: {}", e.toString());
			if (n == null) n = "Couldn't read the bot: " + rootMessage(e);
		}
		Discord.Bot shown = bot;
		String shownNote = n;
		SwingUtilities.invokeLater(() -> window.showDiscordStatus(shown, shownNote));
	}

	// ------------------------------------------------------------------
	// Moltbook (Settings → Connections → Moltbook)
	//
	// The key has one home: the owner's encrypted secret store inside the
	// venue store, which is keyed from the identity seed and so outlives a
	// forgotten-passphrase recovery (that deletes keys.enc). It deliberately
	// does not go in the vault — provisionKeys publishes every vault key as a
	// venue-wide secret, and this one is the owner's alone. Both this page and
	// the assistant's own registration (MoltbookAdapter) write the same store.
	// ------------------------------------------------------------------

	/** Reads the owner's Moltbook account off the event thread and shows it in Settings → Connections. */
	public void refreshMoltbookStatus() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null) {
			SwingUtilities.invokeLater(() -> window.showMoltbookStatus(null, null));
			return;
		}
		Thread t = new Thread(() -> reportMoltbook(v, id, null), "tau-moltbook-status");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Registers the assistant on Moltbook as {@code name}, keeps the key in the
	 * owner's venue secret store and remembers the claim page the owner must
	 * visit to activate the account.
	 */
	public void registerMoltbook(String name, String description) {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null) return;
		Thread t = new Thread(() -> {
			String note;
			try {
				if (!consent.store(v, id.userDID(v.did()), Moltbook.KEY_SECRET)) throw new NotStored();
				Moltbook.Registration r = Moltbook.register(name, description);
				keepMoltbookKey(v, id, r.apiKey(), name, r.claimUrl(), r.verificationCode());
				note = "Registered. Open the claim page and finish as the owner: an email, then a tweet.";
			} catch (Exception e) {
				log.warn("Could not register on Moltbook", e);
				note = "Couldn't register: " + rootMessage(e);
			}
			reportMoltbook(v, id, note);
		}, "tau-moltbook-register");
		t.setDaemon(true);
		t.start();
	}

	/** Connects an account that already exists, from its API key (the owner dashboard can rotate one). */
	public void connectMoltbook(String apiKey) {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null || apiKey == null || apiKey.isBlank()) return;
		Thread t = new Thread(() -> {
			String note;
			try {
				if (!consent.store(v, id.userDID(v.did()), Moltbook.KEY_SECRET)) throw new NotStored();
				Moltbook.Account account = Moltbook.lookup(apiKey, null);
				keepMoltbookKey(v, id, apiKey, account.name(), null, null);
				note = "Connected as " + account.name() + ".";
			} catch (Exception e) {
				log.warn("Could not connect the Moltbook account", e);
				note = "Couldn't connect: " + rootMessage(e);
			}
			reportMoltbook(v, id, note);
		}, "tau-moltbook-connect");
		t.setDaemon(true);
		t.start();
	}

	/** Forgets the key and the record here; the account itself stays on Moltbook for the owner. */
	/** Whether this venue runs Claude Code at all. */
	public boolean claudeCodeAvailable() {
		EmbeddedVenue v = venue;
		return v != null && v.engine().getAdapter(ClaudeCode.ADAPTER) != null;
	}

	/** Whether config.json declares Claude Code projects of the owner's own. */
	public boolean claudeCodeDeclaresProjects() {
		EmbeddedVenue v = venue;
		return v != null && ClaudeCode.declaresProjects(v.engine());
	}

	/** What the owner allows jobs handed to Claude Code. */
	public ClaudeCode.Choices claudeCodeChoices() {
		EmbeddedVenue v = venue;
		return ClaudeCode.Choices.of(v == null ? null : v.tau());
	}

	/** Keeps the owner's choices and applies them to Tau's own project at once. */
	public void saveClaudeCodeChoices(ClaudeCode.Choices choices) {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || v.tau() == null) return;
		choices.save(v.tau());
		if (id == null) return;
		ClaudeCode.ownWithoutFolders(v, id.userDID(v.did()), config.home(), choices);
		if (choices.reviewed()) checkAndApplyClaudeCodeFolders(v);
	}

	/** The folders the owner chose in Settings for Claude Code, by project name; none when they cannot be read. */
	public java.util.SortedMap<String, Path> claudeCodeFolders() {
		EmbeddedVenue v = venue;
		if (v == null) return new java.util.TreeMap<>();
		try {
			return ClaudeCodeFolders.of(config.home(), v.engine()).saved();
		} catch (IOException | RuntimeException e) {
			log.warn("Could not read the Claude Code folders: {}", e.getMessage());
			return new java.util.TreeMap<>();
		}
	}

	/**
	 * Checks the chosen Claude Code folders again, so one that has come back or
	 * gone is right for the next job, and gives why jobs do not use a project's
	 * folder, by name, for each they do not. Off the event thread, since a
	 * folder on a drive that has gone can take long to answer.
	 */
	public java.util.concurrent.CompletableFuture<Map<String, String>> checkClaudeCodeFolders() {
		EmbeddedVenue v = venue;
		if (v == null) return java.util.concurrent.CompletableFuture.completedFuture(Map.of());
		return java.util.concurrent.CompletableFuture.supplyAsync(() -> {
			applyClaudeCodeFolders(v);
			ClaudeCodeFolders folders = ClaudeCodeFolders.of(config.home(), v.engine());
			java.util.Set<String> declared = ClaudeCode.declaredNames(v.engine());
			java.util.Set<String> names = new java.util.TreeSet<>(claudeCodeFolders().keySet());
			names.add(ClaudeCode.PROJECT);
			Map<String, String> problems = new java.util.TreeMap<>();
			for (String name : names) {
				String problem = declared.contains(name) ? "config.json sets up a project of this name, and jobs use the folder it gives."
					: folders.savedProblem(name);
				if (problem != null) problems.put(name, problem);
			}
			return problems;
		}, covia.adapter.AAdapter.VIRTUAL_EXECUTOR);
	}

	/** Whether {@code config.json} declares Tau's own project, which Settings then leaves alone. */
	public boolean claudeCodeFolderInConfig() {
		EmbeddedVenue v = venue;
		return v != null && ClaudeCode.declaredNames(v.engine()).contains(ClaudeCode.PROJECT);
	}

	/**
	 * The folder jobs on Tau's own source work in: the one {@code config.json}
	 * declares (null when its path cannot be read), else the one the owner
	 * chose, else the default checkout.
	 */
	public Path claudeCodeFolder() {
		EmbeddedVenue v = venue;
		if (claudeCodeFolderInConfig()) return ClaudeCode.declaredFolder(v.engine(), ClaudeCode.PROJECT);
		Path chosen = claudeCodeFolders().get(ClaudeCode.PROJECT);
		return (chosen != null) ? chosen : ClaudeCode.checkoutDir(config.home());
	}

	/**
	 * Keeps {@code folder} as the Claude Code project {@code name}'s and applies
	 * it to the next job; {@code adding} refuses a name already in use. Returns
	 * why it was not kept, or null when it was.
	 */
	public String saveClaudeCodeFolder(String name, Path folder, boolean adding) {
		EmbeddedVenue v = venue;
		if (v == null) return "Claude Code isn't running yet.";
		try {
			ClaudeCodeFolders folders = ClaudeCodeFolders.of(config.home(), v.engine());
			java.util.Set<String> declared = ClaudeCode.declaredNames(v.engine());
			String problem = adding ? folders.add(name, folder, declared) : folders.save(name, folder, declared);
			if (problem != null) return problem;
		} catch (IOException | RuntimeException e) {
			log.warn("Could not save the Claude Code folder for {}", name, e);
			return "Couldn't save the folder: " + rootMessage(e);
		}
		reapplyClaudeCodeFolders(v);
		return null;
	}

	/** Forgets the folder of the Claude Code project {@code name}. Returns why it could not, or null when it did. */
	public String removeClaudeCodeFolder(String name) {
		EmbeddedVenue v = venue;
		if (v == null) return "Claude Code isn't running yet.";
		try {
			ClaudeCodeFolders.of(config.home(), v.engine()).remove(name);
		} catch (IOException | RuntimeException e) {
			log.warn("Could not remove the Claude Code folder for {}", name, e);
			return "Couldn't remove the folder: " + rootMessage(e);
		}
		reapplyClaudeCodeFolders(v);
		return null;
	}

	/** Stops jobs using a folder just replaced or removed at once, then brings the chosen folders back as they are now. */
	private void reapplyClaudeCodeFolders(EmbeddedVenue v) {
		Identity id = identity;
		if (id == null) return;
		ClaudeCode.ownWithoutFolders(v, id.userDID(v.did()), config.home(), ClaudeCode.Choices.of(v.tau()));
		checkAndApplyClaudeCodeFolders(v);
	}

	/** {@link #applyClaudeCodeFolders} off the event thread, since a folder on a drive that has gone can take long to answer. */
	private void checkAndApplyClaudeCodeFolders(EmbeddedVenue v) {
		java.util.concurrent.CompletableFuture.runAsync(() -> applyClaudeCodeFolders(v), covia.adapter.AAdapter.VIRTUAL_EXECUTOR)
			.exceptionally(e -> {
				log.warn("Could not apply the Claude Code folders: {}", rootMessage(e));
				return null;
			});
	}

	/** Applies the owner's choices with the folders jobs can use now, and once more for one that answers late. */
	private void applyClaudeCodeFolders(EmbeddedVenue v) {
		Identity id = identity;
		if (id == null) return;
		ClaudeCode.own(v, id.userDID(v.did()), config.home());
		// Not followed up in turn, so a folder that is always slow is not checked for ever.
		ClaudeCodeFolders.of(config.home(), v.engine()).whenUsableLate(() -> {
			Identity now = identity;
			if (v == venue && now != null) ClaudeCode.own(v, now.userDID(v.did()), config.home());
		});
	}

	public void forgetMoltbook() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null) return;
		Thread t = new Thread(() -> {
			String note;
			try {
				Venue user = ownerClient(v, id);
				Moltbook.forgetKey(user);
				releaseRule(v, id.userDID(v.did()), Moltbook.KEY_SECRET);
				MoltbookAdapter moltbook = v.moltbook();
				if (moltbook != null) moltbook.clearRecord(Strings.create(id.userDID(v.did())));
				note = "Forgotten here. The account is still yours on Moltbook; connect it again with its key any time.";
			} catch (Exception e) {
				log.warn("Could not forget the Moltbook account", e);
				note = "Couldn't forget it: " + rootMessage(e);
			}
			reportMoltbook(v, id, note);
		}, "tau-moltbook-forget");
		t.setDaemon(true);
		t.start();
	}

	private void keepMoltbookKey(EmbeddedVenue v, Identity id, String apiKey, String name,
			String claimUrl, String verificationCode) throws Exception {
		Venue user = ownerClient(v, id);
		Moltbook.storeKey(user, apiKey.trim());
		String did = id.userDID(v.did());
		MoltbookAdapter moltbook = v.moltbook();
		if (moltbook != null) moltbook.saveRecord(Strings.create(did), Moltbook.record(name, claimUrl, verificationCode));
		v.durable();
		// Moltbook was asked in between, long enough for an agent to have been made Unrestricted.
		if (!UnrestrictedGuard.unrestrictedAgents(v, did).isEmpty()) {
			keepWhatCameMeanwhile(v, did, () -> new KeyRules.Reach(List.of(
				new KeyRules.Key("Moltbook", tau.connections.Grants.MOLTBOOK_SECRET, tau.connections.Grants.MOLTBOOK_SITE))));
		}
	}

	/**
	 * Reads the account (Moltbook's view, with the record's claim page while
	 * pending) and hands it to the window. The key comes from the owner's
	 * secret store in the venue, which the assistant's own registration writes
	 * too — the same resolution the Moltbook operations use.
	 */
	private void reportMoltbook(EmbeddedVenue v, Identity id, String note) {
		Moltbook.Account account = null;
		try {
			String did = id.userDID(v.did());
			String key = v.engine().resolveSecret(MoltbookAdapter.SECRET_REF, RequestContext.of(Strings.create(did)));
			if (key != null && !key.isBlank()) {
				MoltbookAdapter moltbook = v.moltbook();
				ACell record = (moltbook != null) ? moltbook.record(Strings.create(did)) : null;
				try {
					account = Moltbook.lookup(key, record);
				} catch (Exception e) {
					log.warn("Could not read the Moltbook account: {}", e.toString());
					account = Moltbook.fromRecord(record, rootMessage(e));
				}
			}
		} catch (Exception e) {
			log.warn("Could not read the Moltbook key: {}", e.toString());
		}
		Moltbook.Account shown = account;
		SwingUtilities.invokeLater(() -> window.showMoltbookStatus(shown, note));
	}

	/**
	 * Mints a venue-signed access-token JWT authenticating the bearer as the
	 * current named user, or with {@code asOperator} as the venue operator,
	 * valid for {@code expiresInSeconds}. The home venue is the signing
	 * authority ({@code iss}) and audience, and the subject ({@code sub}) is the
	 * stable user DID unless the operator was asked for by name: nothing hands
	 * a user the operator's authority silently. Returns null if the venue isn't
	 * up yet or no seed is available.
	 */
	public String mintAccessToken(long expiresInSeconds, boolean asOperator) {
		if (identity == null || vault == null) return null;
		EmbeddedVenue v = venue;
		String seed = venueSeedHex;
		if (v == null || seed == null || seed.isBlank()) return null;
		try {
			String venueDID = v.did();
			String subjectDID = asOperator ? venueDID : identity.userDID(venueDID);
			long now = System.currentTimeMillis() / 1000;
			return signAccessToken(seed, venueDID, subjectDID, now, expiresInSeconds);
		} catch (Exception e) {
			log.warn("Could not mint an access token", e);
			return null;
		}
	}

	/** Signs the claims of a login made in Settings → Access. Package-visible for claim-level tests. */
	static String signAccessToken(String seedHex, String venueDID, String subjectDID,
			long issuedAt, long expiresInSeconds) {
		convex.core.crypto.AKeyPair keyPair =
			convex.core.crypto.AKeyPair.create(convex.core.data.Blob.fromHex(seedHex.trim()));
		return convex.auth.jwt.JWT.signPublic(Maps.of(
			"sub", subjectDID, "iss", venueDID, "aud", venueDID,
			"iat", issuedAt, "exp", issuedAt + expiresInSeconds), keyPair).toString();
	}

	// ------------------------------------------------------------------
	// Secrets (Settings → Secrets): the acting user's encrypted store
	// ------------------------------------------------------------------

	/** A storable secret name: what {@code s/<name>} references can carry. */
	public static boolean validSecretName(String name) {
		return name != null && name.matches("[A-Za-z0-9_.-]{1,64}");
	}

	/** The acting principal's DID for the secrets page: the bound chat principal, else the named user. */
	private String secretsDID(EmbeddedVenue v) {
		String did = userDID;
		if (did != null) return did;
		Identity id = identity;
		return (id == null) ? null : id.userDID(v.did());
	}

	/**
	 * The owner's connection tokens, opened in memory for Copy diagnostics to
	 * mask wherever they appear ({@link Diagnostics#redact(String, java.util.Collection)}):
	 * each catalogue platform's stored secrets (an older Vercel token has no
	 * shape of its own) and each MCP server's sealed token. Empty when locked
	 * or before the venue is up. Blocks.
	 */
	public List<String> storedTokens() {
		EmbeddedVenue v = venue;
		String did = (v == null || locked) ? null : secretsDID(v);
		return (did == null) ? List.of() : storedTokens(v, did);
	}

	/** As {@link #storedTokens()}, for {@code did} on {@code v}. Package-visible for tests. */
	static List<String> storedTokens(EmbeddedVenue v, String did) {
		List<String> out = new ArrayList<>();
		covia.venue.SecretStore store = v.secrets(did, false);
		if (store != null) {
			for (tau.connections.Platform p : tau.connections.Catalogue.get().platforms()) {
				for (String name : p.secretNames()) {
					try {
						AString value = store.decrypt(name, v.secretKey());
						if (value != null) out.add(value.toString());
					} catch (RuntimeException e) {
						// one that doesn't open has nothing to mask
					}
				}
			}
		}
		tau.connections.McpServersAdapter mcp = v.mcpServers();
		if (mcp != null) {
			AString owner = Strings.create(did);
			for (String name : mcp.tokenNames(owner)) {
				String value = mcp.token(owner, name);
				if (value != null) out.add(value);
			}
		}
		return out;
	}

	/** The owner's secret store, for the Secrets page to follow; null before the venue is up or the owner has one. */
	public convex.lattice.ALatticeComponent<?> secretStore() {
		EmbeddedVenue v = venue;
		String did = (v == null) ? null : secretsDID(v);
		return (did == null) ? null : v.secrets(did, false);
	}

	/** The names in the acting user's encrypted secret store, sorted; empty when locked or before the venue is up. */
	public List<String> listSecretNames() {
		EmbeddedVenue v = venue;
		if (v == null) return List.of();
		String did = secretsDID(v);
		if (did == null) return List.of();
		try {
			covia.venue.SecretStore store = v.secrets(did, false);
			if (store == null) return List.of();
			List<String> names = new ArrayList<>();
			var listed = store.list();
			for (long i = 0; i < listed.count(); i++) names.add(listed.get(i).toString());
			names.sort(String.CASE_INSENSITIVE_ORDER);
			return names;
		} catch (Exception e) {
			log.warn("Could not list secrets: {}", e.toString());
			return List.of();
		}
	}

	/**
	 * Stores (or replaces) a secret in the acting user's encrypted store — the
	 * same store and encryption {@code secret:set} uses, so {@code s/<name>}
	 * references resolve it immediately. Asks first, and so waits for the owner,
	 * when it connects something an Unrestricted agent of theirs could use. Blocks.
	 *
	 * @return null when it is stored, else why not, in words to show
	 */
	public String storeSecret(String name, String value) {
		EmbeddedVenue v = venue;
		if (!validSecretName(name)) return "Couldn't store it: names use letters, digits, dots, dashes, and underscores.";
		// Covia makes this one: another in its place would leave the drives it opens out of reach for good.
		if (DRIVES_KEY.equals(name)) return name + " is kept for the key that opens your personal files. Choose another name.";
		String did = (v == null) ? null : secretsDID(v);
		if (did == null || value == null || value.isBlank()) return "Couldn't store it.";
		try {
			if (!consent.store(v, did, name)) return NotStored.WORDS;
		} catch (Exception e) {
			log.warn("Could not keep {} to its site: {}", name, e.toString());
			return APP_NAME + " couldn't check or set the rule that keeps this key to its site, so it wasn't stored.";
		}
		return putSecret(v, did, name, value) ? null : "Couldn't store it.";
	}

	/** The owner chose not to store a key beside an Unrestricted agent ({@link KeyConsent}). */
	private static final class NotStored extends Exception {
		private static final long serialVersionUID = 1L;
		static final String WORDS = "You chose not to connect it. Nothing was saved.";

		NotStored() {
			super(WORDS);
		}
	}

	/** Stores a secret, whatever it opens: the caller has seen to {@link #consent}. */
	private boolean putSecret(EmbeddedVenue v, String did, String name, String value) {
		try {
			v.secrets(did, true).store(name, value.trim(), v.secretKey());
			v.durable();
			Identity id = identity;
			for (Providers.Provider p : Providers.ALL) {
				if (id != null && name.equals(p.secretName())) discovery(v, id).keyChanged(p.id());
			}
			return true;
		} catch (Exception e) {
			log.warn("Could not store secret {}: {}", name, e.toString());
			return false;
		}
	}

	/** What asks the owner about an Unrestricted agent beside their connections. */
	private final KeyConsent consent = new KeyConsent(this::askAboutKeys, this::displayNameFor);

	/** Puts a question to the owner in a dialog and waits, from any thread; -1 when they chose nothing. */
	private int askAboutKeys(String heading, String words, String... actions) {
		int[] answer = { -1 };
		Runnable show = () -> {
			javax.swing.JComponent body = tau.ui.components.Dialogs.message(heading, words);
			if (actions.length == 1) {
				if (tau.ui.components.Dialogs.confirmDanger(window, "Permissions", body, actions[0])) answer[0] = 0;
				return;
			}
			String[] all = java.util.Arrays.copyOf(actions, actions.length + 1);
			all[actions.length] = "Cancel";
			answer[0] = tau.ui.components.Dialogs.choose(window, "Permissions", body, all);
		};
		try {
			if (SwingUtilities.isEventDispatchThread()) show.run();
			else SwingUtilities.invokeAndWait(show);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (java.lang.reflect.InvocationTargetException e) {
			log.warn("Could not ask about the connections: {}", String.valueOf(e.getCause()));
		}
		return answer[0];
	}

	/** Takes Tau's rule off secret {@code name}, which is gone, or it would bind whatever is next stored there. */
	private static void releaseRule(EmbeddedVenue v, String did, String name) {
		if (!UnrestrictedGuard.connectionKey(name)) return;
		try {
			KeyRules.release(v, did, "s/" + name);
		} catch (Exception e) {
			log.warn("Could not take the rule off {}: {}", name, e.toString());
		}
	}

	/**
	 * Stores {@code value} in the acting user's encrypted store without
	 * replacing a secret already there ({@link #keepSecret}): for a key caught
	 * in a chat message, which need not be the one the owner keeps under that
	 * name. Blocks while the store is written to disk, so call it off the event
	 * thread.
	 *
	 * @return the name it is stored as, or null when it couldn't be stored
	 */
	public String storeNewSecret(String name, String value) {
		EmbeddedVenue v = venue;
		if (v == null || !validSecretName(name) || value == null || value.isBlank()) return null;
		String did = secretsDID(v);
		if (did == null) return null;
		try {
			// A name already taken is kept: the key goes beside it, under a name that connects nothing.
			if (!listSecretNames().contains(name) && !consent.store(v, did, name)) return null;
			String stored = keepSecret(v.secrets(did, true), v.secretKey(), name, value.trim());
			if (stored != null) v.durable();
			return stored;
		} catch (Exception e) {
			log.warn("Could not store secret {}: {}", name, e.toString());
			return null;
		}
	}

	/**
	 * Keeps {@code value} in {@code store} as {@code name} when that name is
	 * free or already holds this value, else as the first of {@code name_2},
	 * {@code name_3}, … that is: a secret already stored is never replaced.
	 *
	 * @return the name it is kept as, or null when no valid name is free
	 */
	static String keepSecret(covia.venue.SecretStore store, covia.venue.SecretStore.Keys keys, String name, String value) {
		AString plain = Strings.create(value);
		for (int n = 1; ; n++) {
			String candidate = (n == 1) ? name : name + "_" + n;
			if (!validSecretName(candidate)) return null;
			AString key = Strings.create(candidate);
			if (store.storeIfAbsent(key, plain, keys)) return candidate;
			try {
				if (plain.equals(store.decrypt(key, keys))) return candidate;
			} catch (covia.exception.IntegrityException e) {
				// A record that doesn't open holds something else: keep it, and look further.
			}
		}
	}

	/**
	 * The name Covia keeps a user's personal drives' key under
	 * ({@code DLFSAdapter.DLFS_KEY_SECRET}). Without that key every file in
	 * them is out of reach, so the owner's screens never set or forget it.
	 */
	public static final String DRIVES_KEY = "DLFS_KEY";

	/**
	 * Forgets one secret from the acting user's store; false when there is
	 * nothing to do, or when it is {@link #DRIVES_KEY}.
	 */
	public boolean deleteSecret(String name) {
		EmbeddedVenue v = venue;
		if (v == null || !validSecretName(name) || DRIVES_KEY.equals(name)) return false;
		String did = secretsDID(v);
		if (did == null) return false;
		try {
			covia.venue.SecretStore store = v.secrets(did, false);
			boolean gone = store != null && store.deleteIfPresent(Strings.create(name));
			releaseRule(v, did, name); // whoever deleted it
			if (!gone) return false;
			v.durable();
			return true;
		} catch (Exception e) {
			log.warn("Could not delete secret {}: {}", name, e.toString());
			return false;
		}
	}

	// ------------------------------------------------------------------
	// Connections (Settings → Connections → Platforms)
	// ------------------------------------------------------------------

	/** The acting user's client on the venue, for the connection records; null before the venue is up. */
	private covia.grid.Venue ownerClient() {
		EmbeddedVenue v = venue;
		String did = (v == null) ? null : secretsDID(v);
		return (did == null) ? null : v.clientAs(did);
	}

	/**
	 * The owner's main assistant's caps as its record holds them: null when it
	 * has no record yet (it will be made with the scoped set) or while acting
	 * as the operator, and {@link covia.venue.Config#UNRESTRICTED} when the
	 * record holds none.
	 */
	private ACell assistantCaps() {
		EmbeddedVenue v = venue;
		String did = (v == null) ? null : secretsDID(v);
		if (did == null || actingAsOperator) return null;
		ACell record = v.agentRecord(did, mainAgentId());
		if (record == null) return null;
		ACell caps = convex.core.lang.RT.getIn(record, "config", "caps");
		return (caps == null) ? covia.venue.Config.UNRESTRICTED : caps;
	}

	/** Whether the owner's main assistant is Unrestricted. */
	public boolean assistantUnrestricted() {
		ACell caps = assistantCaps();
		return caps != null && tau.model.AgentPermissions.unrestricted(caps);
	}

	/**
	 * Moves the main assistant onto the scoped set, keeping its connections,
	 * on the owner's click. Blocks until the change is written or refused, as
	 * the Connections tabs' hosts promise, so the tab's reload afterwards reads
	 * where it ended. Off the event thread.
	 */
	public void useSaferPermissions() {
		setAgentPermissions(mainAgentId(), false).join();
	}

	/**
	 * Applies {@code change} to the main assistant's caps and writes them back
	 * as the owner, when it has a record and is not Unrestricted. False when
	 * nothing could be written; true when written, unchanged, or when there is
	 * no assistant yet (it is made with the scoped set and bound on first use).
	 */
	private boolean changeAssistantCaps(java.util.function.UnaryOperator<ACell> change) {
		EmbeddedVenue v = venue;
		String did = (v == null) ? null : secretsDID(v);
		if (did == null || actingAsOperator) return true;
		return changeAgentCaps(v, did, mainAgentId(), change);
	}

	/**
	 * Applies {@code change} to agent {@code agentId}'s caps, as read from its
	 * record, and writes them back as its owner {@code did}. True when written,
	 * unchanged, or when the agent has no record yet; false when it is
	 * Unrestricted or the write failed. Package-visible for tests.
	 */
	static boolean changeAgentCaps(EmbeddedVenue v, String did, String agentId, java.util.function.UnaryOperator<ACell> change) {
		CAPS.lock();
		try {
			return writeAgentCaps(v, did, agentId, change);
		} finally {
			CAPS.unlock();
		}
	}

	private static boolean writeAgentCaps(EmbeddedVenue v, String did, String agentId, java.util.function.UnaryOperator<ACell> change) {
		ACell record = v.agentRecord(did, agentId);
		if (record == null) return true;
		ACell caps = convex.core.lang.RT.getIn(record, "config", "caps");
		if (caps == null || tau.model.AgentPermissions.unrestricted(caps)) return false;
		ACell next = change.apply(caps);
		if (next.equals(caps)) return true;
		try {
			invokeOp(v.clientAs(did), "v/ops/agent/update", Maps.of("agentId", agentId, "config", Maps.of("caps", next)));
			return true;
		} catch (Exception e) {
			log.warn("Could not change the assistant's connection permissions: {}", e.toString());
			return false;
		}
	}

	/**
	 * Narrows the main assistant's caps and binds every connected platform
	 * with a fixed address that has no binding yet. Never moves an existing
	 * binding, and never binds a site-based platform, whose site comes only
	 * from the owner's Connect. Binds the owner's connected accounts as
	 * {@code oauth:status} lists them, so one connected or disconnected while
	 * Tau wasn't watching (by another of the owner's apps, or by Thor) is
	 * caught. Run when the assistant is first ready in a launch and after a
	 * switch to the scoped set, so an install upgraded from the wider set
	 * loses it, and an assistant made after a platform was connected gets its
	 * grant. Run after each change of its model too: the grants that let the
	 * agents it makes use that model ({@link tau.model.ModelUse}) follow it.
	 */
	void bindConnections() {
		ACell caps = assistantCaps();
		if (caps == null || tau.model.AgentPermissions.unrestricted(caps)) return;
		List<String> names = listSecretNames();
		EmbeddedVenue v = venue;
		String did = (v == null) ? null : secretsDID(v);
		// Null when the venue couldn't say: then no account binding is added or taken away.
		List<String> accounts = (did == null) ? null : connectedAccounts(v, did);
		TauAdapter app = (did == null) ? null : v.engine().findAdapter(TauAdapter.class);
		AString owner = (did == null) ? null : Strings.create(did);
		ACell running = (did == null) ? null : convex.core.lang.RT.getIn(v.agentRecord(did, mainAgentId()), "config");
		CAPS.lock();
		try {
			// An assistant from before envoys were a permission of their own is given it once, unless its owner has chosen since.
			boolean give = app != null && !app.envoysGiven(owner);
			boolean changed = changeAssistantCaps(current -> {
				ACell next = tau.model.ModelUse.bind(boundCaps(current, names, accounts, secret -> KeyRules.site(v, did, "s/" + secret)), running);
				return give ? tau.model.AgentPermissions.withEnvoys(next) : next;
			});
			if (give && changed) app.saveEnvoysGiven(owner);
		} finally {
			CAPS.unlock();
		}
	}

	/**
	 * {@code current} narrowed, with each stored platform secret in
	 * {@code names} of a fixed-address platform bound when it has no binding
	 * yet, and with the connected accounts bound exactly as {@code accounts}
	 * lists them; accounts left as they are when {@code accounts} is null.
	 * Package-visible for tests.
	 */
	static ACell boundCaps(ACell current, List<String> names, List<String> accounts) {
		return boundCaps(current, names, accounts, secret -> null);
	}

	/**
	 * As above; {@code ruled} gives the site one of the owner's rules keeps a
	 * secret to, null when none does. Only the owner makes a rule, so it is as
	 * good a source as their Connect for a platform whose site is theirs, once
	 * an assistant that was Unrestricted holds no binding to say.
	 */
	static ACell boundCaps(ACell current, List<String> names, List<String> accounts,
			java.util.function.UnaryOperator<String> ruled) {
		ACell next = tau.connections.Grants.narrow(current);
		if (accounts != null) next = tau.connections.Grants.syncAccounts(next, accounts);
		for (tau.connections.Platform p : tau.connections.Catalogue.get().platforms()) {
			// A web search key is Tau's to send for the owner, never an agent's to use.
			List<String> held = p.secretNames().stream().filter(names::contains).toList();
			if (held.isEmpty() || tau.connections.Grants.boundOrigin(next, held.get(0)) != null) continue;
			// A site-based platform's address comes only from the owner's Connect, or a rule of theirs, never
			// from the workspace record an agent could write: left unbound, its card asks to connect again.
			if (p.siteBased() && !p.webSearch()) {
				String site = ruled.apply(held.get(0));
				// A rule naming some other address holds the key back; it is no reason to grant it there.
				if (site != null && p.allowsHost(KeyRules.host(site))) next = tau.connections.Grants.connect(next, held, site);
				continue;
			}
			if (!p.bindsAtLaunch()) continue;
			next = tau.connections.Grants.connect(next, held, tau.connections.Grants.origin(p.host()));
		}
		return next;
	}

	/**
	 * The providers of {@code did}'s connected accounts (the venue's
	 * {@code oauth} adapter), as {@code oauth:status} lists them to the owner;
	 * null when the venue couldn't say, so a caller never mistakes a failure
	 * for "none connected" and takes every account's grant away.
	 */
	static List<String> connectedAccounts(EmbeddedVenue v, String did) {
		try {
			ACell out = runOp(v.clientAs(did), "v/ops/oauth/status", Maps.empty());
			convex.core.data.AVector<ACell> list = convex.core.lang.RT.ensureVector(convex.core.lang.RT.getIn(out, "connections"));
			if (list == null) return null;
			List<String> providers = new ArrayList<>();
			for (ACell c : list) {
				ACell p = convex.core.lang.RT.getIn(c, "provider");
				if (p != null && !providers.contains(p.toString())) providers.add(p.toString());
			}
			return providers;
		} catch (Exception e) {
			log.debug("Connected accounts not read: {}", e.toString());
			return null;
		}
	}

	/**
	 * Finishes connecting one of the owner's accounts with the venue's
	 * one-time completion {@code code} ({@code oauth:complete}, as the owner),
	 * then binds the assistant's use of it to its provider's addresses
	 * ({@link tau.connections.Grants#connectAccount}). Blocks: call it off the
	 * event thread. The provider connected, or null when it couldn't be
	 * completed.
	 */
	public String completeAccount(String code) {
		EmbeddedVenue v = venue;
		String did = (v == null) ? null : secretsDID(v);
		if (did == null || actingAsOperator) return null;
		return completeAccount(v, did, mainAgentId(), code);
	}

	/** As {@link #completeAccount(String)}, for agent {@code agentId} of {@code did}. Package-visible for tests. */
	static String completeAccount(EmbeddedVenue v, String did, String agentId, String code) {
		return completeAccount(v, did, agentId, code, tau.connections.Grants::accountSites);
	}

	/** As {@link #completeAccount(String)}, binding at the addresses {@code sites} gives a provider: for tests' stand-in providers. */
	static String completeAccount(EmbeddedVenue v, String did, String agentId, String code,
			java.util.function.Function<String, List<String>> sites) {
		String wide = UnrestrictedGuard.connectRefusal(v, did);
		if (wide != null) {
			log.warn("Not completing a connected account: an agent of the owner's is Unrestricted");
			return null;
		}
		ACell out;
		try {
			out = runOp(v.clientAs(did), "v/ops/oauth/complete", Maps.of("code", code));
		} catch (Exception e) {
			log.warn("Could not complete the connected account: {}", e.toString());
			return null;
		}
		ACell p = convex.core.lang.RT.getIn(out, "provider");
		if (p == null) return null;
		String provider = p.toString();
		changeAgentCaps(v, did, agentId, caps -> tau.connections.Grants.connectAccount(caps, provider, sites.apply(provider)));
		return provider;
	}

	/**
	 * Disconnects the owner's account at {@code provider} ({@code oauth:disconnect},
	 * as the owner) and takes away the assistant's use of it and, where nothing
	 * else is bound there, its outbound to the provider's addresses. Blocks:
	 * call it off the event thread. False when the venue refused.
	 */
	public boolean disconnectAccount(String provider) {
		EmbeddedVenue v = venue;
		String did = (v == null) ? null : secretsDID(v);
		if (did == null || actingAsOperator) return false;
		return disconnectAccount(v, did, mainAgentId(), provider);
	}

	/** As {@link #disconnectAccount(String)}, for agent {@code agentId} of {@code did}. Package-visible for tests. */
	static boolean disconnectAccount(EmbeddedVenue v, String did, String agentId, String provider) {
		boolean done;
		try {
			runOp(v.clientAs(did), "v/ops/oauth/disconnect", Maps.of("provider", provider));
			KeyRules.release(v, did, tau.connections.Grants.OAUTH + provider);
			done = true;
		} catch (Exception e) {
			log.warn("Could not disconnect the {} account: {}", provider, e.toString());
			done = false;
		}
		// The grant goes either way: an account the venue no longer has, or one the owner asked to drop.
		changeAgentCaps(v, did, agentId, caps -> tau.connections.Grants.disconnectAccount(caps, provider));
		return done;
	}

	/**
	 * Whether the assistant can use platform {@code p}: each of its stored
	 * secrets bound to an address, or any stored one while it is Unrestricted.
	 */
	public boolean platformBound(tau.connections.Platform p) {
		if (p.webSearch()) {
			// Used by Tau's web gateway for the owner, with no grant to bind: usable once stored.
			List<String> names = listSecretNames();
			return p.secretNames().stream().anyMatch(names::contains);
		}
		ACell caps = assistantCaps();
		if (caps == null) return true; // made with the scoped set, and bound when first ready
		List<String> names = listSecretNames();
		List<String> held = p.secretNames().stream().filter(names::contains).toList();
		if (tau.model.AgentPermissions.unrestricted(caps)) return !held.isEmpty();
		return !held.isEmpty() && held.stream().allMatch(n -> tau.connections.Grants.boundOrigin(caps, n) != null);
	}

	/**
	 * Connects platform {@code p} with what the owner typed: stores each secret
	 * its skill reads, under its own name, replacing what was there, and
	 * writes its record (its host, and its site when it has one). Blocks:
	 * call it off the event thread. Test it afterwards with
	 * {@link #testPlatform}, so the stored form is what is tested.
	 *
	 * @return null when it is connected, or what stopped it, in words to show
	 */
	public String connectPlatform(tau.connections.Platform p, Map<String, String> inputs) {
		String host;
		Map<String, String> values;
		try {
			host = p.siteBased() ? p.siteHost(inputs.get(p.fields().stream()
				.filter(tau.connections.Platform.Field::site).findFirst().orElseThrow().id())) : p.host();
			values = p.secretValues(inputs);
		} catch (IllegalArgumentException e) {
			return e.getMessage();
		}
		covia.grid.Venue owner = ownerClient();
		if (owner == null) return "Your Home isn't running yet. Nothing was saved; try again in a moment.";
		EmbeddedVenue cv = venue;
		String did = secretsDID(cv);
		String origin = tau.connections.Grants.origin(host);
		try {
			if (!consent.store(cv, did, p.name(), List.copyOf(values.keySet()), origin)) return NotStored.WORDS;
		} catch (Exception e) {
			log.warn("Could not keep the {} key to its site: {}", p.id(), e.toString());
			return APP_NAME + " couldn't check or set the rule that keeps this token to its site, so nothing was saved.";
		}
		for (Map.Entry<String, String> s : values.entrySet()) {
			if (!putSecret(cv, did, s.getKey(), s.getValue())) {
				return "Couldn't save the token. If " + p.name() + " was connected before, connect it again.";
			}
		}
		for (String other : p.secretNames()) {
			if (!values.containsKey(other)) deleteSecret(other); // the other kind of token, if one was stored
		}
		// These secret names, usable only at this address, bound before anything uses them. A web search
		// key gets no grant at all: Tau's web gateway sends it to its provider for the owner, after its own checks.
		List<String> names = List.copyOf(values.keySet());
		boolean bound = changeAssistantCaps(caps -> p.webSearch() ? tau.connections.Grants.disconnect(caps, p.secretNames())
			: tau.connections.Grants.connect(tau.connections.Grants.disconnect(caps, p.secretNames()), names, origin));
		try {
			tau.connections.Records.write(owner, p, host, null);
		} catch (Exception e) {
			log.warn("Could not write the {} connection record: {}", p.id(), e.toString());
			if (p.siteBased()) return "The token is saved, but Tau couldn't record your site. Try connecting again.";
		}
		if (!bound && !p.webSearch() && !assistantUnrestricted()) return "The token is saved, but your assistant can't use it yet. Try connecting again.";
		return null;
	}

	/** Where rules keep every key stored for {@code p}, for every agent, as its card says it; null when any is kept nowhere. Blocks. */
	public tau.ui.settings.ConnectionsPlatformsPanel.Kept keptTo(tau.connections.Platform p) {
		EmbeddedVenue v = venue;
		String did = (v == null) ? null : secretsDID(v);
		if (did == null) return null;
		List<String> stored = listSecretNames();
		try {
			KeyRules.Kept k = KeyRules.kept(v, did, p.secretNames().stream().filter(stored::contains).map(n -> "s/" + n).toList());
			if (k == null) return null;
			return new tau.ui.settings.ConnectionsPlatformsPanel.Kept(k.site().replaceFirst("^https://", "").replaceFirst("/$", ""), k.ours());
		} catch (Exception e) {
			log.warn("Could not read the rules on the {} key: {}", p.id(), e.toString());
			return null;
		}
	}

	/** Takes Tau's rule off {@code p}'s key, on the owner's word: only each agent's own permissions bind it then. Blocks. */
	public boolean stopKeeping(tau.connections.Platform p) {
		EmbeddedVenue v = venue;
		String did = (v == null) ? null : secretsDID(v);
		if (did == null) return false;
		try {
			for (String n : p.secretNames()) KeyRules.release(v, did, "s/" + n);
			v.durable();
			return true;
		} catch (Exception e) {
			log.warn("Could not take the rule off the {} key: {}", p.id(), e.toString());
			return false;
		}
	}

	/** The site {@code p}'s key is used at, for a platform whose site is the owner's: as bound in the assistant's caps, else as a rule keeps it. */
	private String ownSite(tau.connections.Platform p) {
		if (!p.siteBased()) return null;
		String bound = tau.connections.Records.testSite(p, assistantCaps());
		if (bound != null) return bound;
		tau.ui.settings.ConnectionsPlatformsPanel.Kept kept = keptTo(p);
		return (kept != null && p.allowsHost(kept.site())) ? kept.site() : null;
	}

	/**
	 * Tests platform {@code p} with what is stored for it, from Tau itself
	 * ({@link tau.connections.PlatformTest}): the secrets are decrypted here
	 * and never leave this method. Records how it went, so the card can say so
	 * after a relaunch. Blocks for up to the test's timeouts.
	 */
	public tau.connections.PlatformTest.Result testPlatform(tau.connections.Platform p) {
		EmbeddedVenue v = venue;
		String did = (v == null) ? null : secretsDID(v);
		Map<String, String> stored = new java.util.HashMap<>();
		if (did != null) {
			try {
				covia.venue.SecretStore store = v.secrets(did, false);
				List<String> names = listSecretNames();
				for (String n : p.secretNames()) {
					if (store == null || !names.contains(n)) continue;
					AString value = store.decrypt(n, v.secretKey());
					if (value != null) stored.put(n, value.toString());
				}
			} catch (Exception e) {
				log.warn("Could not read the {} connection: {}", p.id(), e.toString());
			}
		}
		String site = ownSite(p);
		tau.connections.PlatformTest.Result result = tau.connections.PlatformTest.STRICT.run(p, stored, site);
		String host = p.siteBased() ? site : p.host();
		if (did != null && host != null && !stored.isEmpty()) {
			try {
				tau.connections.Records.write(v.clientAs(did), p, host, result);
			} catch (Exception e) {
				log.warn("Could not record the {} test: {}", p.id(), e.toString());
			}
		}
		return result;
	}

	/**
	 * The MCP servers tab's actions, as the owner (docs/CONNECTIONS.md, "MCP
	 * servers"): the record is kept by Tau's own adapter, and each server's
	 * token sealed beside it, out of the owner's secret store. Each call blocks.
	 */
	public tau.connections.McpServers mcpServers() {
		return new tau.connections.McpServers(tau.connections.McpServers.Access.of(() -> venue,
			() -> { EmbeddedVenue v = venue; return (v == null || actingAsOperator) ? null : secretsDID(v); }), secret -> {
				tau.connections.signin.SignInKeeper k = connectionSignIns;
				return k != null && k.signedIn(secret);
			});
	}

	/** Platform {@code p}'s record, or null when there is none or it can't be read. Blocks. */
	public tau.connections.Records.Record platformRecord(tau.connections.Platform p) {
		covia.grid.Venue owner = ownerClient();
		if (owner == null) return null;
		try {
			return tau.connections.Records.read(owner, p);
		} catch (Exception e) {
			return null;
		}
	}

	/** Disconnects platform {@code p}: deletes every secret it is stored under, and its record. Blocks. */
	public boolean removePlatform(tau.connections.Platform p) {
		changeAssistantCaps(caps -> tau.connections.Grants.disconnect(caps, p.secretNames()));
		boolean any = false;
		for (String n : p.secretNames()) any |= deleteSecret(n);
		covia.grid.Venue owner = ownerClient();
		if (owner != null) {
			try {
				tau.connections.Records.delete(owner, p);
			} catch (Exception e) {
				log.warn("Could not delete the {} connection record: {}", p.id(), e.toString());
			}
		}
		return any;
	}

	/**
	 * Re-authenticates with the vault passphrase, then decrypts one secret for
	 * an explicit view — the same gate as the private seed
	 * ({@link #revealPrivateSeed}). The passphrase array is wiped either way.
	 */
	public String revealSecret(String name, char[] passphrase) throws IOException {
		try {
			requirePassphrase(passphrase);
			EmbeddedVenue v = venue;
			String did = (v == null) ? null : secretsDID(v);
			if (did == null) throw new IOException("The user logged out during re-authentication");
			covia.venue.SecretStore store = v.secrets(did, false);
			convex.core.data.AString value = (store == null) ? null : store.decrypt(name, v.secretKey());
			if (value == null) throw new IOException("No secret of that name");
			return value.toString();
		} finally {
			java.util.Arrays.fill(passphrase, '\0');
		}
	}

	/** Refuses unless {@code passphrase} unlocks the running identity: the gate before showing a secret or a key. */
	private void requirePassphrase(char[] passphrase) throws IOException {
		if (!canRevealPrivateSeed()) throw new IOException("No logged-in identity");
		String candidate;
		try {
			candidate = Vault.unlock(config.home(), passphrase).seedHex();
		} catch (IOException e) {
			throw new IOException("That passphrase didn't unlock this identity.", e);
		}
		if (!candidate.equals(venueSeedHex)) {
			throw new IOException("That passphrase didn't unlock this identity.");
		}
	}

	// ------------------------------------------------------------------
	// Named access tokens (Settings → Access): the named user's, in-process
	// ------------------------------------------------------------------

	/** The named user's tokens, or null before the venue is up or once locked: never the operator's. */
	private Tokens tokens() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null) return null;
		return new Tokens(v.engine(), Strings.create(id.userDID(v.did())));
	}

	public List<String> collaborationRooms() {
		Tokens t = tokens();
		return t == null ? List.of() : t.collaborationRooms();
	}

	/** The named user's tokens as Settings lists them, newest first; empty before the venue is up. */
	public List<tau.ui.settings.AccessPanel.Row> listTokens() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null) return List.of();
		String owner = id.userDID(v.did());
		Tokens t = new Tokens(v.engine(), Strings.create(owner));
		String agentId = config.chat().agentId();
		List<tau.ui.settings.AccessPanel.Row> rows = new ArrayList<>();
		List<String> everyRoom = t.reachingEveryRoom();
		for (covia.adapter.token.AccessToken token : t.list()) {
			Tokens.Scope scope = Tokens.scope(token);
			TokenPreset preset = (scope == null) ? null : TokenPreset.matching(scope, agentId);
			String shown = (scope == null) ? "Accepted beyond the MCP endpoint"
				: (preset != null) ? preset.label() : "Custom: " + scope.tools().count() + " tools";
			if (preset == TokenPreset.COLLABORATE) shown += " · " + TokenPreset.collaborationRoom(scope);
			String issuer = String.valueOf(token.issuer());
			String madeBy = issuer.equals(owner) ? "you" : issuer.substring(issuer.lastIndexOf(':') + 1);
			long created = Tokens.created(token);
			boolean unrestricted = scope != null && covia.lattice.Caps.UNRESTRICTED.equals(scope.caps());
			rows.add(new tau.ui.settings.AccessPanel.Row(token.name().toString(), shown, created, madeBy,
				unrestricted, token.expires(), everyRoom.contains(token.name().toString())));
		}
		rows.sort(java.util.Comparator.comparingLong(tau.ui.settings.AccessPanel.Row::created).reversed());
		return rows;
	}

	/** The names of the tokens {@link #listTokens} lists that reach {@code room} by their own permissions. */
	public List<String> tokensReaching(tau.rooms.Rooms.Room room) {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null || room.owner() == null) return List.of();
		return new Tokens(v.engine(), Strings.create(id.userDID(v.did()))).reachingRoom(room);
	}

	/**
	 * Each named token's tools and permissions by name, for the reach map.
	 * A token accepted beyond the MCP endpoint maps to null: its reach is
	 * whatever its permissions allow there, drawn as one line.
	 */
	public java.util.Map<String, Tokens.Scope> tokenScopes() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null) return java.util.Map.of();
		java.util.Map<String, Tokens.Scope> out = new java.util.HashMap<>();
		for (covia.adapter.token.AccessToken token : new Tokens(v.engine(), Strings.create(id.userDID(v.did()))).list()) {
			Tokens.Scope scope = Tokens.scope(token);
			out.put(token.name().toString(), scope);
		}
		return out;
	}

	/** Who the owner lets do each privileged thing, and who has been granted it; empty before the venue is up. */
	public List<tau.ui.settings.AccessPanel.Permission> permissions() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		TauAdapter app = (v == null) ? null : v.tau();
		if (app == null || id == null) return List.of();
		AString owner = Strings.create(id.userDID(v.did()));
		List<tau.ui.settings.AccessPanel.Permission> out = new ArrayList<>();
		for (Privilege p : Privilege.values()) {
			out.add(new tau.ui.settings.AccessPanel.Permission(p, app.who(owner, p), app.privileges().holders(owner, p)));
		}
		return out;
	}

	/** Sets who may do a privileged thing, as the owner (worker thread only). */
	public void setPermission(Privilege privilege, Privilege.Who who) throws Exception {
		Venue client = ownerClient();
		if (client == null) throw new IOException("Permissions are available once " + APP_NAME + " is unlocked.");
		invokeOp(client, Privileges.OP_SET, Privileges.setting(privilege, who));
	}

	/** The acting principal's workspace, for Settings → Skill feedback to follow; null before the venue is up. */
	public covia.lattice.Workspace workspace() {
		EmbeddedVenue v = venue;
		String did = actingPrincipal();
		return (v == null || did == null) ? null : v.workspace(did);
	}

	/** The token store, for Settings to follow; null before the venue is up. */
	public convex.lattice.ALatticeComponent<?> tokenStore() {
		Tokens t = tokens();
		return (t == null) ? null : t.store();
	}

	/** Makes a named token lasting {@code lifetimeSeconds}, or until revoked when null, and returns its key. */
	public String createToken(String name, Tokens.Scope scope, Long lifetimeSeconds) throws IOException {
		Tokens t = requireTokens();
		String room = TokenPreset.collaborationRoom(scope);
		if (room != null && !t.collaborationRooms().contains(room)) throw new IOException("Choose one of your current rooms.");
		return t.create(name, scope, lifetimeSeconds).bearer();
	}

	public String newTokenKey(String name) throws IOException {
		Tokens tokens = requireTokens();
		covia.adapter.token.TokenAdapter.Issued issued = tokens.newKey(name);
		EmbeddedVenue v = venue;
		if (v != null && v.tau() != null) new Envoys(v.engine(), v.tau()).remindAgain(Strings.create(actingPrincipal()), issued.token());
		return issued.bearer();
	}

	public void revokeToken(String name) throws IOException {
		requireTokens().revoke(name);
	}

	/** A token's key, behind the passphrase as a secret is; the passphrase array is wiped either way. */
	public String revealTokenKey(String name, char[] passphrase) throws IOException {
		try {
			requirePassphrase(passphrase);
			return requireTokens().key(name);
		} catch (covia.exception.UnsupportedException e) {
			// Made or last given a key while the venue kept none (adapters.token.keepRawTokens).
			throw new IOException("This token was made before " + APP_NAME + " kept keys: give it a new key to see one.", e);
		} finally {
			java.util.Arrays.fill(passphrase, '\0');
		}
	}

	private Tokens requireTokens() throws IOException {
		Tokens t = tokens();
		if (t == null) throw new IOException("Tokens are available once " + APP_NAME + " is unlocked.");
		return t;
	}


	/**
	 * The chosen model, kept in Tau's adapter state: each launch reads it
	 * back, and a choice made before a restart is saved there.
	 */
	private void adoptModel(EmbeddedVenue v) {
		TauAdapter app = v.tau();
		if (app == null) return;
		String chosen = llmOverride;
		if (chosen == null) chosen = app.model();
		if (chosen == null) return;
		if (!chosen.equals(app.model())) app.saveModel(chosen);
		llmOverride = chosen;
	}

	/**
	 * The owner's standard assistant's chat config: the model of its own, else
	 * the default, and its system prompt under the name the app shows for it.
	 */
	private AppConfig.Chat effectiveChat() {
		AppConfig.Chat c = config.chat();
		String own = assistantsOwnModel();
		return new AppConfig.Chat(c.agentId(), c.operation(), (own != null) ? own : defaultModelOp(),
			config.systemPromptFor(assistantName(venue, identity, c.agentId())));
	}

	/**
	 * Prompts (Take Over / Cancel); on Take Over, asks the running instance to
	 * shut down cleanly and waits for it to release the store. Returns true to
	 * proceed with launch, false to cancel this instance. {@code gone} runs once
	 * the other instance has no window left on screen, which is before it has
	 * saved and ended. Refused, with a message for the owner, when what answers on the
	 * port is not a Tau holding our identity.
	 */
	private boolean takeOver(int port, Path store, Runnable gone) throws Exception {
		// Already agreed at startup; otherwise the instance appeared since, so ask now.
		if (!takeoverApproved && !takeOverUnasked() && !confirmTakeover()) return false;
		takeoverApproved = false;
		progress(TAKING_OVER);
		// Who is it? A Tau holding our identity answers v/ops/tau/info
		// to our key and names its store and process; anything else is refused.
		Takeover.Instance other = Takeover.identify(port, venueSeedHex);
		other.requireReadableBy(covia.venue.migration.VenueMigrations.VERSION, EmbeddedVenue.stateVersions());
		log.info("Taking over from {} on port {}", other.describe(), port);
		Path theirs = other.storePath();
		if (theirs != null && store != null && !theirs.equals(store)) {
			log.warn("The running instance holds a different store ({}); this one will open {}", theirs, store);
		}
		Runnable away = () -> {
			prefs.takeSaved("ui.window."); // it has just saved where its window was, for this one to open there
			SwingUtilities.invokeLater(() -> {
				if (window != null && !window.isShowing()) window.restoreGeometry();
			});
			gone.run();
		};
		if (exiting.get()) return false; // quit meanwhile: leave the other one running
		boolean offScreen = Takeover.requestShutdown(port, other.did(), venueSeedHex);
		long asked = System.nanoTime();
		tookOver = true;
		if (offScreen) away.run();
		if (!Takeover.waitUntilDown(port, 20_000)) {
			throw new covia.exception.ConflictException("the previous instance did not shut down in time");
		}
		// An older one doesn't say. It puts its window away before it closes its port,
		// unless its event thread is stuck: then it goes on without after five
		// seconds, and its window is there until the process ends.
		if (!offScreen && System.nanoTime() - asked < TimeUnit.SECONDS.toNanos(4)) {
			offScreen = true;
			away.run();
		}
		// The venue closes its port before it flushes and closes the store, so
		// a quiet port is not a free store: wait for the process to go, then for
		// the store file's lock to lift.
		if (!Takeover.waitUntilExited(other.pid(), 3_000)) slowProgress("Waiting for the " + APP_NAME + " that was running to finish saving…");
		if (!Takeover.waitUntilExited(other.pid(), 57_000)) {
			throw new covia.exception.ConflictException("the previous instance did not exit in time");
		}
		if (!offScreen) away.run();
		if (!Takeover.waitUntilReleased(store, 20_000)) {
			throw new covia.exception.ConflictException("the previous instance did not release the data store in time");
		}
		return true;
	}

	/**
	 * A new install found the port taken: there is nothing to unlock and no key
	 * to take over with, so say so and stop. Never on the event thread.
	 */
	private void alreadyRunning() {
		try {
			SwingUtilities.invokeAndWait(() -> JOptionPane.showMessageDialog(null,
				APP_NAME + " seems to be running on this computer already"
					+ " (something answers on port " + config.port() + ").\n\n"
					+ "Quit it (tray icon ▸ Quit) before setting up a new " + APP_NAME + " here. To run two,\n"
					+ "give this one another port in config.json.",
				APP_NAME, JOptionPane.INFORMATION_MESSAGE));
		} catch (Exception e) {
			log.warn("Could not show the already-running notice", e);
		}
	}

	/**
	 * Asks what to do about an upgrade that can't be backed up. With nobody to
	 * ask, it stops: nothing has changed yet. Never on the event thread.
	 */
	private Backups.Answer askWithoutBackup(Exception problem) {
		if (unattended || exiting.get()) return Backups.Answer.QUIT;
		int[] chosen = { -1 };
		try {
			SwingUtilities.invokeAndWait(() -> {
				if (exiting.get()) return;
				askingAboutBackup = true;
				java.awt.Component parent = (unlockDialog != null && unlockDialog.isShowing()) ? unlockDialog
					: (window != null && window.isShowing()) ? window : null;
				chosen[0] = tau.ui.components.Dialogs.choose(parent, "Back up before upgrading",
					tau.ui.components.Dialogs.message("Your data couldn't be backed up",
						tau.ui.Problems.fileLine(problem) + "\n\nThis is a new version of " + APP_NAME + ", and it may change how your data"
							+ " is stored. Without a backup you may not be able to go back to the version you had. Nothing has"
							+ " changed yet.\n\nThe backup goes in " + Backups.dir(config.home()) + ". It needs as much free"
							+ " space as your data takes now."),
					"Try again", "Go on without a backup", "Quit");
				askingAboutBackup = false;
			});
		} catch (Exception e) {
			if (e instanceof InterruptedException) Thread.currentThread().interrupt();
			log.warn("Could not ask about the backup; stopping", e);
		}
		return exiting.get() ? Backups.Answer.QUIT : switch (chosen[0]) {
			case 0 -> Backups.Answer.TRY_AGAIN;
			case 1 -> {
				Backups.wentOnWithout(config.home());
				yield Backups.Answer.GO_ON;
			}
			default -> Backups.Answer.QUIT;
		};
	}

	/**
	 * Asks Take Over / Cancel over whatever is on screen — the unlock dialog
	 * while locked, the window once shown, or nothing at all at startup. Never
	 * on the event thread.
	 */
	private boolean confirmTakeover() {
		boolean[] takeOver = { false };
		try {
			SwingUtilities.invokeAndWait(() -> {
				Object[] options = { "Take Over", "Cancel" };
				java.awt.Component parent = (unlockDialog != null && unlockDialog.isShowing()) ? unlockDialog
					: (window != null && window.isShowing()) ? window : null;
				// Remembered where the choice is made, undone in Settings → General → Startup.
				javax.swing.JCheckBox always = new javax.swing.JCheckBox("Always take over without asking");
				Object[] message = { APP_NAME + " is already running on this computer.\n\nTake over from it?", always };
				int choice = JOptionPane.showOptionDialog(parent, message,
					APP_NAME, JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE,
					null, options, options[0]);
				takeOver[0] = (choice == JOptionPane.OK_OPTION);
				if (takeOver[0] && always.isSelected()) setTakeOverWithoutAsking(true);
			});
		} catch (Exception e) {
			log.warn("Takeover prompt failed; cancelling", e);
			return false;
		}
		return takeOver[0];
	}

	/**
	 * The venue is up: bind the identity to it and move any provider keys the
	 * vault still holds. Returns the bound identity for the caller to start the
	 * chat with — a returning person (name already known), or a new one who
	 * typed their name while it booted — or null while {@link #submitName} is
	 * still awaited.
	 */
	private Identity onVenueReady() {
		// Default skills are installed by TauAdapter at venue launch. The
		// gods are not touched here: they are created or brought up to date when
		// first needed (the first message, acting as the operator, or a model
		// change), so a launch submits no jobs.
		if (locked) return null; // a restart behind Lock: the unlock binds
		EmbeddedVenue v = venue;
		Vault vlt = vault;
		Identity id = identity;
		if (v != null && (id == null || id.did() == null)) {
			id = ownerAtLaunch(v, config.home(), id);
			identity = id;
		}
		if (v != null && vlt != null && id != null) {
			migrateProviderKeys(v, vlt, id.userDID(v.did()));
		}
		return (v != null && id != null) ? bindIdentityToVenue(id, v) : null;
	}

	/**
	 * Who {@code v} is for: its store's owner, called by the name {@code typed}
	 * at setup if there is one, since another name must not open an empty
	 * account beside theirs. A store with no owner gives {@code typed}, which
	 * is null when nobody has given a name yet.
	 */
	static Identity ownerAtLaunch(EmbeddedVenue v, Path home, Identity typed) {
		Identity owner = adoptOwner(v, home);
		if (owner == null) return typed; // saved once bound
		if (typed == null || typed.name().equals(owner.name())) return owner;
		Identity renamed = owner.withName(typed.name());
		v.tau().saveOwner(renamed.toCell());
		v.durable();
		return renamed;
	}

	/**
	 * Keeps the {@link Gods} configured with the owner's default model on the first
	 * message, and whenever that changes. Each launch has already brought
	 * them up to date with the stored model ({@link Startup}); this covers a
	 * first run, before a model is stored, and a change of model.
	 * A god already configured costs no job. Best-effort and off the calling
	 * thread: the chat never waits on them.
	 */
	private void ensureGods(EmbeddedVenue v) {
		if (v == null) return;
		String model = defaultModelOp();
		Thread t = new Thread(() -> {
			synchronized (godsLock) {
				Gods.ensureAll(v, model);
			}
		}, "tau-gods");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * The person entered a name on the welcome screen. Saves it, then either
	 * starts chatting (first time) or rebinds the chat to the new name (a
	 * later change). Called on the event thread from {@link MainWindow}.
	 */
	public void submitName(String rawName) {
		Identity current = identity;
		if (actingAsOperator && current != null) {
			renameOperator(current, rawName);
			return;
		}
		Identity id;
		try {
			// A rename keeps the existing principal (slug): same agent, memory
			// and skills, just addressed differently. Only a first name mints one.
			id = (current != null) ? current.withName(rawName) : Identity.of(rawName);
		} catch (IllegalArgumentException e) {
			window.welcomeBusy(null); // clear any busy state; the panel shows its own error
			return;
		}
		EmbeddedVenue v = venue;
		if (current == null && v != null) {
			identity = id;
			window.welcomeBusy("Getting everything ready…");
			Thread t = new Thread(() -> firstName(v), "tau-first-name");
			t.setDaemon(true);
			t.start();
			return;
		}
		if (v != null) id = id.withVenueDID(v.did());
		boolean changing = chatStarted.get();
		identity = id;
		persistIdentity(id);
		if (changing) {
			startChatBackground(v, id, currentChatConfig(), Bind.NAME_CHANGE);
			tellAgentsName(v, id);
		} else if (v != null) {
			startChatOnce(v, id);
		} else {
			// Venue still booting; onVenueReady() will pick this name up.
			window.welcomeBusy("Getting everything ready…");
		}
	}

	/**
	 * Calls the owner {@code name}, which an agent asked for and they approved.
	 * The same name as Settings changes, but the chat on screen is kept: the
	 * agent asked during its own reply, which may still be arriving, and the
	 * owner may have approved from another screen. On the event thread.
	 */
	private void renameOwner(String name) {
		Identity current = identity;
		EmbeddedVenue v = venue;
		if (locked || current == null || v == null || actingAsOperator) throw new IllegalStateException("The window is not open for the owner");
		Identity id = current.withName(name).withVenueDID(v.did());
		persistIdentity(id); // first, so a name that couldn't be saved is never shown
		identity = id;
		window.ownerRenamed(id);
		if (tray != null) tray.setTooltip(APP_NAME + " — " + id.name());
		tellAgentsName(v, id);
	}

	/** Tells the owner's agents the name they go by now, those set up with another ({@link OwnerName}). */
	private void tellAgentsName(EmbeddedVenue v, Identity id) {
		OwnerName.tell(v, id.userDID(v.did()), id.name(), () -> {
			Identity now = identity;
			return venue == v && !exiting.get() && now != null && now.name().equals(id.name());
		});
	}

	/** {@code id} as it is now: a rename may have been approved since a chat began to open for it. */
	private Identity named(Identity id) {
		Identity now = identity;
		return (now != null) ? now : id;
	}

	/** The owner of a running venue that had none has given a name: binds them and starts the chat, as setup would have. */
	private void firstName(EmbeddedVenue v) {
		try {
			Identity bound = onVenueReady();
			if (bound == null) return; // locked meanwhile
			chooseModel = v.tau().model() == null;
			SwingUtilities.invokeLater(window::showChatStartup);
			startChatOnce(v, bound);
		} catch (RuntimeException e) {
			log.error("Could not start with the name given", e);
			startupFailed(e);
		}
	}

	/**
	 * While acting as the operator, "your name" is the operator's label: a
	 * display name only, since the operator is the venue itself. Saved beside
	 * the user's identity; nothing on the venue changes.
	 */
	private void renameOperator(Identity current, String rawName) {
		Identity id = current.withOperatorName(rawName);
		identity = id;
		persistIdentity(id);
		SwingUtilities.invokeLater(() -> {
			window.refreshSettings();
			window.showSystemMessage("The venue operator is now shown as " + id.operatorName() + ".");
			if (tray != null) tray.setTooltip(APP_NAME + ": " + id.name() + " (" + id.operatorName() + ")");
		});
	}

	/** What the app calls the venue operator (Settings → Identity while acting as it). */
	public String operatorName() {
		Identity id = identity;
		return (id != null) ? id.operatorName() : Identity.DEFAULT_OPERATOR_NAME;
	}

	/** Cancel a name change and return to the chat. */
	public void cancelNameChange() {
		window.showChatCard();
	}

	/** Open the name screen so the person can change how they're addressed. */
	public void changeName() {
		if (venue == null) return;
		window.promptChangeName(identity != null ? identity.name() : Identity.suggestName());
	}

	/** Keeps the identity in the store; before the venue is up, binding it to the venue saves it. */
	private void persistIdentity(Identity id) {
		EmbeddedVenue v = venue;
		TauAdapter app = (v != null) ? v.tau() : null;
		if (app == null) return;
		app.saveOwner(id.toCell());
		v.durable();
		log.info("Saved name '{}'", id.name());
	}

	/**
	 * The owner's identity from the store; one an earlier Tau kept in a file
	 * moves in, once. The file goes only when the store has the identity on
	 * disk. Without either copy Tau would ask for a name again, and another
	 * answer opens an empty account beside the owner's own. A file that names an
	 * owner on another venue is left alone: they could never be bound to this one.
	 */
	static Identity adoptOwner(EmbeddedVenue v, Path home) {
		TauAdapter app = v.tau();
		if (app == null) return null;
		Identity id = Identity.fromCell(app.owner());
		if (id != null) return id;
		id = Identity.readFile(home);
		if (id == null) return null;
		if (id.did() != null && !id.did().equals(Identity.composeDID(v.did(), id.slug()))) {
			log.warn("Left {} alone: it names an owner on another venue", Identity.FILE_NAME);
			return null;
		}
		app.saveOwner(id.toCell());
		try {
			v.durable();
			Files.deleteIfExists(home.resolve(Identity.FILE_NAME));
		} catch (IOException | RuntimeException e) {
			log.warn("Kept {}: {}", Identity.FILE_NAME, e.toString());
		}
		return id;
	}

	/** Pins and persists the full user DID once the home venue identity is known. */
	private Identity bindIdentityToVenue(Identity id, EmbeddedVenue v) {
		Identity bound = id.withVenueDID(v.did());
		identity = bound;
		if (id.did() == null) persistIdentity(bound);
		config = OlderInstall.assistant(config, agentId -> v.agentRecord(bound.userDID(v.did()), agentId) != null);
		// The Claude Code projects are the owner's to use, Tau's own source among them.
		applyClaudeCodeFolders(v);
		renewToolToken(); // unlocked again: local tools need not wait for the hour
		resumeSignIns(v);
		// Unattended work hears a plan refusal even when no window ever opens.
		planState();
		tellOfFailedSchedules(v, bound.userDID(v.did()));
		updates.start();
		return bound;
	}

	/** The venue whose scheduled runs are followed: a restart in this process starts another. */
	private EmbeddedVenue scheduleNoticesOf;

	/**
	 * A scheduled run of the owner's that fails leaves a notice in the Inbox,
	 * whether or not a window is open; so does one that ended before this
	 * could listen, cut off by the last close or failed as the venue opened.
	 */
	private synchronized void tellOfFailedSchedules(EmbeddedVenue v, String userDid) {
		if (scheduleNoticesOf == v) return;
		scheduleNoticesOf = v;
		ScheduleNotices notices = new ScheduleNotices(v.engine(), () -> userDid, () -> {
			try {
				return Schedule.list(v.clientAs(userDid));
			} catch (Exception e) {
				return List.of();
			}
		}, job -> {
			tau.plan.PlanNotices plan = planNotices;
			return plan != null && plan.tells(job);
		});
		v.engine().jobs().addJobUpdateListener(notices::updated);
		notices.lookBack(v.opened());
	}

	/** Where the update check asks and tells: the owner's venue, or null while Tau is locked. */
	private UpdateCheck.Home updateHome() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		return (v == null || id == null || id.did() == null || exiting.get() || restarting.get()) ? null : new UpdateCheck.Home(v.engine(), id.did());
	}

	/** Whether the owner is told of a new version of Tau, and what tells them. */
	public UpdateCheck updates() {
		return updates;
	}

	/**
	 * Starts keeping the owner's browser sign-ins fresh on {@code v}, once per
	 * venue launch, and schedules each one's next refresh now that the owner's
	 * store is open (docs/CONNECTIONS.md, "Signing in"). A lapse raises one
	 * Inbox notice whose yes opens that sign-in in Settings.
	 */
	private void resumeSignIns(EmbeddedVenue v) {
		// An older install kept the servers' tokens and sign-ins in the owner's secret store,
		// where an Unrestricted agent could use them anywhere: sealed apart before anything reads them.
		try {
			int moved = tau.connections.signin.Secrets.moveFromVault(v, ownerDID(v));
			if (moved > 0) log.info("Moved {} MCP server tokens out of the secret store", moved);
		} catch (RuntimeException e) {
			log.warn("Couldn't move the MCP server tokens out of the secret store: {}", e.getClass().getSimpleName());
		}
		tau.connections.signin.SignInKeeper k;
		synchronized (this) {
			k = connectionSignIns;
			if (k == null) {
				k = tau.connections.signin.SignInKeeper.start(v, () -> ownerDID(v));
				connectionSignIns = k;
			}
		}
		k.resume();
	}

	/** The named owner's DID on {@code v}, or null while locked or before the identity is known. */
	private String ownerDID(EmbeddedVenue v) {
		Identity id = identity;
		return (locked || id == null || venue != v) ? null : id.userDID(v.did());
	}

	/** The running venue's sign-ins, started on first use (a first run names its owner after launch); null before it is up. */
	public tau.connections.signin.SignIn connectionSignIn() {
		tau.connections.signin.SignInKeeper k = connectionSignIns;
		EmbeddedVenue v = venue;
		if (k == null && v != null && ownerDID(v) != null) {
			resumeSignIns(v);
			k = connectionSignIns;
		}
		return (k == null) ? null : k.signIn();
	}

	/** Starts the first chat exactly once, whichever of name/venue arrives last. */
	private void startChatOnce(EmbeddedVenue v, Identity id) {
		if (v == null || id == null) return;
		if (chatStarted.compareAndSet(false, true)) startChatBackground(v, id, effectiveChat(), Bind.FIRST);
	}

	private void startChatBackground(EmbeddedVenue v, Identity id, AppConfig.Chat chatConfig, Bind bind) {
		startChatBackground(v, id, chatConfig, bind, null);
	}

	/** As above, showing conversation {@code open} once bound (null: the agent's latest, on a switch). */
	private void startChatBackground(EmbeddedVenue v, Identity id, AppConfig.Chat chatConfig, Bind bind, String open) {
		// The operator's agents keep the configuration their records hold — a
		// god's is owned by God.ensure, never by the chat's persona config.
		boolean configureExisting = !actingAsOperator && chatConfig.agentId().equals(config.chat().agentId());
		startChatBackground(v, id, chatConfig, bind, configureExisting, open);
	}

	// ------------------------------------------------------------------
	// Acting principal (the named user, or the venue operator)
	// ------------------------------------------------------------------

	public boolean actingAsOperator() {
		return actingAsOperator;
	}

	/**
	 * Switch the app between acting as the named user and as the venue operator,
	 * rebinding the chat, agents, conversations and Inbox to that principal. As
	 * the operator the default agent is Odin. No-op before the venue and identity
	 * are up, or when nothing changes.
	 */
	public void actAs(boolean operator) {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null || operator == actingAsOperator) return;
		actingAsOperator = operator;
		log.info("Acting as {}", operator ? "the venue operator" : id.label());
		startChatBackground(v, id, chatConfigFor(defaultAgentId()), Bind.PRINCIPAL_SWITCH);
	}

	/**
	 * Chat with {@code agentId}, or the principal's standard agent when null,
	 * as the operator or the named user, switching principal first if need be,
	 * in one bind. From the Peers map's menu on a planet or a moon.
	 */
	public void chatWith(boolean operator, String agentId) {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null) return;
		if (operator == actingAsOperator) {
			if (agentId != null && !agentId.equals(this.agentId)) switchAgent(agentId);
			return;
		}
		actingAsOperator = operator;
		log.info("Acting as {}", operator ? "the venue operator" : id.label());
		startChatBackground(v, id, chatConfigFor(agentId != null ? agentId : defaultAgentId()), Bind.PRINCIPAL_SWITCH);
	}

	/** The DID of whoever the app acts as now, or null before the venue is up. */
	public String actingPrincipal() {
		EmbeddedVenue v = venue;
		Identity id = identity;
		return (v == null || id == null) ? null : actingDID(id, v);
	}

	/** The acting principal's agents' run states by id, as Covia observes them; empty before the venue is up. */
	public Map<String, String> agentStatuses() {
		EmbeddedVenue v = venue;
		String did = actingPrincipal();
		return (v == null || did == null) ? Map.of() : v.agentStatuses(did);
	}

	/** The named user's main assistant: the chat agent the configuration names. */
	public String mainAgentId() {
		return config.chat().agentId();
	}

	// ------------------------------------------------------------------
	// Web reading: Settings → Connections → Web reading
	// ------------------------------------------------------------------

	/** The owner's trusted sites in force; empty before the venue is up. */
	public java.util.List<String> trustedSites() {
		WebGateway web = webGateway();
		return (web == null) ? java.util.List.of() : web.trustedSites();
	}

	/** Adds {@code typed} to the trusted sites, as the owner, a job in the Record; null when done, else why not. Blocks. */
	public String addTrustedSite(String typed) {
		return WebGateway.changeAsOwner(venue, webOwner(), "add", typed);
	}

	/** Removes {@code site} from the trusted sites, as {@link #addTrustedSite}. Blocks. */
	public String removeTrustedSite(String site) {
		return WebGateway.changeAsOwner(venue, webOwner(), "remove", site);
	}

	/** The sites each of the owner's chats was allowed from a card this run. */
	public java.util.List<WebGateway.ChatSites> sitesAllowedInChats() {
		WebGateway web = webGateway();
		String did = webOwner();
		return (web == null || did == null) ? java.util.List.of() : web.allowedSites(did);
	}

	/** Forgets the sites chat {@code chat} was allowed, so it asks again, as {@link #addTrustedSite}. Blocks. */
	public String forgetChatSites(String chat) {
		return WebGateway.changeAsOwner(venue, webOwner(), "forget", chat);
	}

	/** The search provider the owner's searches use ("Tavily", "Exa"), or null for none. */
	public String webSearchProvider() {
		EmbeddedVenue v = venue;
		String did = webOwner();
		return (v == null || did == null) ? null : WebGateway.searchProviderName(v.engine(), did);
	}

	/** The owner whose chats and search key the Web reading tab shows: the user, whoever is acting. */
	private String webOwner() {
		EmbeddedVenue v = venue;
		return (v == null) ? null : secretsDID(v);
	}

	/** Whether the owner's agent's chat {@code sessionId} has used private data, for the chat's Private chip. */
	public boolean chatIsPrivate(String agentId, String sessionId) {
		WebGateway web = webGateway();
		return web != null && web.chatIsPrivate(webOwner(), agentId, sessionId);
	}

	private WebGateway webGateway() {
		EmbeddedVenue v = venue;
		return (v == null) ? null : v.engine().findAdapter(WebGateway.class);
	}

	/** Folder access applies to the installation; {@link #applyFileRoots} gives saved edits to the running venue. */
	public FileRoots fileRoots() {
		return new FileRoots(config.home(), config.venueConfig());
	}

	/** Gives the running venue the folders as saved; before it is up, its launch reads them instead. */
	public void applyFileRoots() throws java.io.IOException {
		EmbeddedVenue v = venue;
		if (v != null) fileRoots().applyTo(v.engine());
	}

	/** The principal the app acts as: the venue itself as operator, else {@code id}'s user. */
	private String actingDID(Identity id, EmbeddedVenue v) {
		return actingAsOperator ? v.did() : id.userDID(v.did());
	}

	/** The standard agent for the acting principal: Odin for the operator, the configured chat agent otherwise. */
	/** The acting principal's standard agent: Odin for the operator, otherwise the owner's assistant. */
	public String defaultAgentId() {
		return actingAsOperator ? Odin.AGENT_ID : config.chat().agentId();
	}

	private void startChatBackground(EmbeddedVenue v, Identity id, AppConfig.Chat chatConfig, Bind bind,
			boolean configureExisting) {
		startChatBackground(v, id, chatConfig, bind, configureExisting, null);
	}

	private void startChatBackground(EmbeddedVenue v, Identity id, AppConfig.Chat chatConfig, Bind bind,
			boolean configureExisting, String open) {
		ChatTarget target = chatTarget(v, id, open, bind);
		Thread t = new Thread(() -> {
			try {
				startChat(v, id, chatConfig, bind, configureExisting, target);
			} catch (Throwable e) {
				// Off the event thread and after the reveal: without this the
				// window would say "starting up" for ever, and the trace would
				// reach no one.
				if (!chatBindings.current(target.generation())) {
					log.warn("Could not bind a chat the owner has since turned from", e);
					return;
				}
				log.error("Could not bind the chat", e);
				startupFailed(APP_NAME + " couldn't open the conversation (" + rootMessage(e) + "). See the logs.");
			}
		}, "tau-chat");
		t.setDaemon(true);
		t.start();
	}

	/** Binds a chat session to {@code id}'s principal and prepares its conversation view. */
	private void startChat(EmbeddedVenue v, Identity id, AppConfig.Chat chatConfig, Bind bind) {
		startChat(v, id, chatConfig, bind, true, chatTarget(v, id, null, bind));
	}

	private void startChat(EmbeddedVenue v, Identity id, AppConfig.Chat chatConfig, Bind bind,
			boolean configureExisting, ChatTarget target) {
		if (bind != Bind.FIRST) SwingUtilities.invokeLater(window::syncSending);
		try {
			bindChat(v, id, chatConfig, bind, configureExisting, target);
		} catch (Throwable e) {
			// The last chat stays on screen, so it can be sent to again.
			boolean latest = chatBindings.current(target.generation());
			chatBindings.settle(target.generation());
			if (latest && !chatConfig.agentId().equals(defaultAgentId())) leaveDeleted();
			SwingUtilities.invokeLater(window::syncSending);
			throw e;
		}
	}

	/** Whether another chat is on its way to the screen: nothing is sent until it is there. */
	public boolean switchingChat() {
		return chatBindings.pending();
	}

	/**
	 * Keeps the chat on screen, calling off a switch to another agent if one is
	 * on its way. False when the principal, their name or the venue is changing,
	 * which goes on. On the event thread.
	 */
	public boolean stayWithAgent() {
		boolean switching = chatBindings.pending();
		if (!chatBindings.turnBack()) return false;
		if (switching) {
			leaveDeleted();
			window.stayed();
		}
		return true;
	}

	/** The agent on screen, when it was deleted while a switch to another was on its way; else null. */
	private volatile String deletedOnScreen;

	/** Goes to the standard agent when the one on screen has been deleted: a message to it would make it again, without its limits. */
	private void leaveDeleted() {
		String gone = deletedOnScreen;
		if (gone != null && gone.equals(agentId)) switchAgent(defaultAgentId());
	}

	private void bindChat(EmbeddedVenue v, Identity id, AppConfig.Chat chatConfig, Bind bind,
			boolean configureExisting, ChatTarget target) {
		String did = target.did();
		covia.grid.Venue userClient = v.clientAs(did);
		if (!target.operator()) {
			try {
				new PersonalDrives(v, did).initialise();
			} catch (Exception e) {
				log.warn("Could not prepare personal storage for {}", did, e);
			}
		}
		ChatSession session = new ChatSession(userClient, chatConfig, id.name(), configureExisting)
			.waitingForModel(chosenModelSilence());

		// The agent is not created or reconfigured here: ChatSession.ensureAgent
		// runs on the first send, so binding submits no agent jobs — and Home
		// leaves ChatSession.sessionId null until the user actually sends their
		// first message. A god is the exception when the operator turns to it:
		// it is configured by its own ensure, so the session must find it there.
		// The rest of the gods follow on the first message, so an assistant can
		// reach them; once configured, that costs nothing.
		God god = target.operator() ? Gods.byId(chatConfig.agentId()) : null;
		if (god != null) {
			try {
				synchronized (godsLock) {
					god.ensure(v, chatConfig.llmOperation());
				}
			} catch (Exception e) {
				log.warn("{} not ready", god.id(), e);
			}
		}
		// Said whenever this chat sets the agent up: on its first message, and on a change of model
		session.onSetupWarnings(said -> {
			toolWarnings.note(did + "/g/" + chatConfig.agentId(), said);
			tellToolWarning(did, session);
		});
		session.whenReady(() -> {
			if (godsEnsured.compareAndSet(false, true)) ensureGods(v);
			// The owner's assistant: no blanket key use, and each connection bound to its address.
			if (!target.operator() && chatConfig.agentId().equals(config.chat().agentId())) bindConnections();
		});
		// Import any skills the user has dropped into ~/.tau/skills/
		// (agentskills.io SKILL.md folders) on the first bind. Check the stored
		// value in-process so an unchanged skill costs no write job.
		if (bind == Bind.FIRST) {
			try {
				tau.skills.FilesystemSkills.sync(userClient, config.skillsDir(),
					path -> v.resolve(did, path));
			} catch (Exception e) {
				log.warn("Filesystem skill import failed", e);
			}
		}
		String aid = chatConfig.agentId();

		// The venue is in-process: read the agent record straight from the lattice
		// (no job) and project it, rather than submitting a covia:read.
		convex.core.data.ACell record = v.agentRecord(did, aid);
		// What Home shows once bound. A launch lands on a clean Home: nothing
		// resumes until the first message mints a session, and the saved
		// conversations wait in Sessions (DESIGN.md §5). A name change keeps the
		// conversation on screen, if any; a switch of agent or principal opens
		// that agent's latest, so "Now chatting with X" has X's context behind it.
		String viewed = target.sessionId();
		SessionHistory.Snapshot history = switch (bind) {
			case FIRST -> null;
			case NAME_CHANGE -> (viewed != null) ? SessionHistory.snapshotOf(record, viewed, did) : null;
			case AGENT_SWITCH, PRINCIPAL_SWITCH -> SessionHistory.snapshotOf(record, target.open(), did);
		};
		if (history != null) session.resume(history.sessionId());
		List<SessionHistory.Item> turns = (history != null) ? history.items() : List.of();
		List<SessionHistory.Session> sessionList = (record != null) ? SessionHistory.sessionsOf(record) : List.of();
		List<AgentRef> agentRefs = listAgents(v, did, aid,
			target.operator() ? Odin.AGENT_ID : config.chat().agentId());
		log.info("Chatting as {} with agent '{}' — showing {} live message(s) across {} saved conversation(s)",
			id.label(), aid, turns.size(), sessionList.size());

		SwingUtilities.invokeLater(() -> {
			if (exiting.get() || !chatBindings.current(target.generation())) return;
			// From here to the end of this event the window turns to the new chat, so nothing can be sent in between.
			chatBindings.settle(target.generation());
			chat = session;
			deletedOnScreen = null;
			client = userClient;
			agentId = aid;
			userDID = did;
			switch (bind) {
				case FIRST -> {
					window.showChat(v, session, id, turns);
					tellAgentsName(v, id); // any it couldn't tell when it last changed
					if (chooseModel) {
						chooseModel = false;
						window.finishSetup();
					}
				}
				case NAME_CHANGE -> window.userChanged(session, named(id), turns);
				case AGENT_SWITCH -> window.showAgentChat(session, turns, displayNameFor(aid));
				case PRINCIPAL_SWITCH -> {
					window.showAgentChat(session, turns, displayNameFor(aid));
					window.showSystemMessage(actingAsOperator
						? "You're acting as " + id.operatorName() + ", the venue operator, now: the venue's own agents are listed, and " + displayNameFor(aid) + " is on the line."
						: "Back to acting as " + id.name() + ".");
					// The switch is made from Settings → Identity, which is still on
					// screen: show the identity the app now acts as.
					window.principalChanged();
				}
			}
			window.bindSessions(v, did, session, sessionList);
			window.setAgents(agentRefs, aid, defaultAgentId());
			if (inboxBinding == null || bind == Bind.FIRST || bind == Bind.PRINCIPAL_SWITCH) {
				bindInbox(v, did, bind == Bind.FIRST);
				bindOwnSkills(v, did);
				window.setJobs(v.jobs(did), did);
			}
			if (tray != null) tray.setTooltip(APP_NAME + " — " + named(id).name() + (actingAsOperator ? " (" + id.operatorName() + ")" : ""));
			// A new agent was set up by the session that made it, before this chat opened
			tellToolWarning(did, session);
		});
	}

	// ------------------------------------------------------------------
	// Agents (multi-agent switcher)
	// ------------------------------------------------------------------

	/** Switch the chat to another existing agent (from the agents pane). */
	public void switchAgent(String agentId) {
		switchAgent(agentId, null);
	}

	/** As {@link #switchAgent(String)}, showing its conversation {@code sessionId} (null: its latest). */
	public void switchAgent(String agentId, String sessionId) {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null || agentId == null) return;
		if (chatBindings.replacing()) return; // the agents on screen are the last principal's or venue's
		startChatBackground(v, id, chatConfigFor(agentId), Bind.AGENT_SWITCH, sessionId);
	}

	/** Create a general-purpose agent using the current default model. */
	public void createAgent(String rawName) {
		String name = (rawName != null) ? rawName.trim() : "";
		String prompt = tau.model.AgentTemplate.GENERAL.systemPrompt(name);
		createAgent(name, defaultModelOp(), prompt, tau.model.AgentTemplate.GENERAL.skill());
	}

	/**
	 * Create a new agent with the chosen model and starting prompt, then switch
	 * to it. The record is written first, through the venue's own
	 * {@code agent:create} — the operation the assistant's agent tools call —
	 * with the name as its {@code config.name}, so the agent exists from this
	 * moment: in the pane's {@code g/} listing, to other venues, and whether or
	 * not anything is ever said to it. (Binding a chat alone creates nothing;
	 * {@link ChatSession#ensureAgent} otherwise runs on the first send.) An
	 * agent already shown by that name is opened as it is, its record
	 * untouched; a new one's id comes from the name ({@link AgentRef#newId}).
	 * {@code skill}, from the template, is pinned from the start (null: none).
	 * What Covia warns of in the new agent's setup is shown to the owner.
	 */
	public void createAgent(String rawName, String modelOp, String systemPrompt, String skill) {
		createAgent(rawName, modelOp, systemPrompt, skill,
			tau.model.AgentPermissions.caps(tau.model.AgentTemplate.GENERAL));
	}

	/** As {@link #createAgent(String, String, String, String)}, with what the agent may do: {@code caps}. */
	public void createAgent(String rawName, String modelOp, String systemPrompt, String skill, ACell caps) {
		createAgent(rawName, modelOp, systemPrompt, skill, caps, false);
	}

	/** As above; {@code privateAgent}: made from the private template, so marked as such in its record. */
	public void createAgent(String rawName, String modelOp, String systemPrompt, String skill, ACell caps,
			boolean privateAgent) {
		createAgent(rawName, modelOp, systemPrompt, skill, caps, privateAgent, null);
	}

	/**
	 * As above; {@code scoped}: the caps to offer instead of Unrestricted while
	 * something is connected ("Create scoped"), null to offer nothing.
	 */
	public void createAgent(String rawName, String modelOp, String systemPrompt, String skill, ACell caps,
			boolean privateAgent, ACell scoped) {
		String name = (rawName != null) ? rawName.trim() : "";
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (name.isEmpty() || v == null || id == null) return;
		String did = actingDID(id, v);
		AgentRef there = AgentRef.named(listAgents(v, did, this.agentId), name);
		if (there != null) {
			boolean open = there.id().equals(this.agentId);
			if (!open) switchAgent(there.id());
			SwingUtilities.invokeLater(() -> {
				if (open) stayWithAgent();
				window.showCurrentChat();
				window.showSystemMessage("An agent called " + name + " already exists, so here it is.");
			});
			return;
		}
		String aid = AgentRef.newId(name, taken -> v.agentRecord(did, taken) != null);
		AppConfig.Chat base = effectiveChat();
		String chosenModel = (modelOp == null || modelOp.isBlank()) ? defaultModelOp() : modelOp;
		String chosenPrompt = (systemPrompt == null || systemPrompt.isBlank())
			? tau.model.AgentTemplate.GENERAL.systemPrompt(name) : systemPrompt;
		AppConfig.Chat chosen = new AppConfig.Chat(aid, base.operation(), chosenModel, chosenPrompt);
		Thread t = new Thread(() -> {
			// An Unrestricted agent could use the owner's connections as they can: said first, and theirs to accept.
			if (UnrestrictedGuard.unrestricted(caps)) {
				Boolean go = mayBeUnrestricted(v, did, name, "Create Unrestricted", false, scoped != null);
				if (go == null) return;
				if (!go) {
					createAgent(rawName, modelOp, systemPrompt, skill, scoped, privateAgent, null);
					return;
				}
			}
			ChatSession making = new ChatSession(v.clientAs(did), chosen, id.name(), true).named(name).pinning(skill)
				.withCaps(caps).waitingForModel(chosenModelSilence()).asPrivate(privateAgent);
			try {
				making.ensureAgent();
				if (UnrestrictedGuard.unrestricted(caps)) keepWhatCameMeanwhile(v, did, () -> KeyRules.planned(v, did, assistantCaps()));
				// Hold the model advisory for this agent's chat, which opens in another session.
				toolWarnings.note(did + "/g/" + aid, making.setupWarnings());
				// Its first message already goes by the owner's own version of the template's skill.
				if (skill != null) SkillPins.follow(v, did);
			} catch (Exception e) {
				log.warn("Could not create agent {}: {}", aid, e.toString());
				SwingUtilities.invokeLater(() -> tau.ui.components.Dialogs.warn(window, "New agent",
					tau.ui.components.Dialogs.message("Tau didn't create " + name, tau.ui.Problems.describe(e).line())));
				return;
			}
			log.info("Created agent '{}' ({})", aid, name);
			// Its chat opens, wherever it was made from: otherwise Home would switch to it with no word.
			SwingUtilities.invokeLater(window::showCurrentChat);
			// The record holds the chosen configuration now: bind without re-applying it.
			// Not over a change of principal, whose Inbox and Jobs come with its own bind.
			if (!chatBindings.replacing() && did.equals(actingPrincipal())) startChatBackground(v, id, chosen, Bind.AGENT_SWITCH, false);
			List<String> warnings = tau.chat.ToolWarnings.forDialog(making.createWarnings());
			if (!warnings.isEmpty()) {
				SwingUtilities.invokeLater(() -> tau.ui.components.Dialogs.warn(window, "New agent",
					tau.ui.components.Dialogs.message(name + " is ready, but check its setup",
						String.join("\n\n", warnings))));
			}
		}, "tau-create-agent");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Asks the owner whether {@code name} is to be Unrestricted
	 * ({@link KeyConsent#unrestricted}), and says so when it can't be. Off the
	 * event thread.
	 */
	private Boolean mayBeUnrestricted(EmbeddedVenue v, String did, String name, String verb, boolean always, boolean scoped) {
		try {
			return consent.unrestricted(v, did, name, verb, always, scoped, this::assistantCaps);
		} catch (Exception e) {
			log.warn("Could not keep the connections' keys to their sites: {}", e.toString());
			SwingUtilities.invokeLater(() -> tau.ui.components.Dialogs.warn(window, "Permissions",
				tau.ui.components.Dialogs.message(name + " isn't Unrestricted", APP_NAME
					+ " couldn't check or set the rules that keep your connections' keys to their own sites, so it stopped there ("
					+ rootMessage(e) + ").")));
			return null;
		}
	}

	/** Keeps what was connected while an agent was being made Unrestricted too: neither saw the other. Says so when it can't. */
	private void keepWhatCameMeanwhile(EmbeddedVenue v, String did, java.util.concurrent.Callable<KeyRules.Reach> what) {
		try {
			KeyRules.keep(v, did, what.call().keys());
			v.durable();
		} catch (Exception e) {
			log.warn("Could not keep the connections' keys to their sites: {}", e.toString());
			SwingUtilities.invokeLater(() -> tau.ui.components.Dialogs.warn(window, "Permissions",
				tau.ui.components.Dialogs.message("Check your connections", APP_NAME + " couldn't check that every connected key is kept to its "
					+ "own site. The assistant's page and the cards in Connections say which are.")));
		}
	}

	/** What the Unrestricted assistant can do with what is connected, for its page; null when nothing is. */
	private String besideConnections(EmbeddedVenue v) {
		try {
			return KeyRules.held(v, secretsDID(v)).words("It");
		} catch (Exception e) {
			log.warn("Could not read the rules on the connections' keys: {}", e.toString());
			return APP_NAME + " couldn't check which sites your connections' keys are kept to.";
		}
	}

	/** What each of {@code tools} without plain words of Tau's own calls itself, by address, where it says. */
	static Map<String, String> toolTitles(EmbeddedVenue v, String did, List<String> tools) {
		Map<String, String> out = new java.util.HashMap<>();
		for (String tool : tools) {
			if (tau.chat.SetupDefaults.plainTool(tool) != null) continue;
			try {
				AString title = convex.core.lang.RT.ensureString(convex.core.lang.RT.getIn(v.resolve(did, tool), covia.api.Fields.NAME));
				if (title != null && !title.toString().isBlank()) out.put(tool, title.toString());
			} catch (RuntimeException e) {
				log.debug("No title for the tool {}: {}", tool, e.toString()); // its address is shown
			}
		}
		return out;
	}

	/** Show the agent info screen for {@code agentId}. */
	public void showAgentInfo(String agentId, int version) {
		Venue c = client;
		EmbeddedVenue v = venue;
		Identity id = identity;
		String did = userDID;
		if (c == null || v == null || id == null || did == null || agentId == null) return;
		boolean standard = agentId.equals(defaultAgentId());
		boolean editable = instructionsEditable(agentId);
		Thread t = new Thread(() -> {
			// The assistant is made by the first message sent to it: until then there is nothing to read, and no fault.
			if (standard && v.agentRecord(did, agentId) == null) {
				SwingUtilities.invokeLater(() -> window.showAgentNotMade(agentId, version));
				return;
			}
			// Null when it could not be read: the Agent view says so.
			AgentInfo.Summary info = AgentInfo.load(c, v.runningRecord(did, agentId), agentId, did, id.name(), standard);
			if (info != null) {
				info = info.allowing(v.engine().findAdapter(TauAdapter.class).allowedChanges(Strings.create(did)))
					.limited(tau.model.TurnLimit.of(v.engine(), v.agentRecord(did, agentId),
						covia.venue.RequestContext.of(Strings.create(did))))
					.using(agentModel(v, did, agentId, standardAssistantId()))
					.searching(WebGateway.searchesFreely(v.engine(), did, agentId));
				info = info.naming(toolTitles(v, did, info.tools()));
			}
			AgentInfo.Summary read = info;
			tau.chat.AgentActivity.Call call = v.toolCall(did, agentId);
			// What it could do with the owner's connections, for the page of one that is Unrestricted.
			String beside = (read != null && editable && tau.ui.inspect.AgentInspector.unrestricted(read)) ? besideConnections(v) : null;
			SwingUtilities.invokeLater(() -> window.showAgentInfo(agentId, version, read, call, editable, beside));
		}, "tau-agent-info");
		t.setDaemon(true);
		t.start();
	}

	/** Set while a link is being made: one at a time, so two cannot take the same names. */
	private final java.util.concurrent.atomic.AtomicBoolean linking = new java.util.concurrent.atomic.AtomicBoolean();

	/**
	 * Links an agent outside Tau as the acting principal in person
	 * ({@link LinkedAgents}) and opens its chat. A failure is said in a dialog,
	 * in the venue's own words. The principal and its secrets are those in
	 * force when this is called, whatever changes while the link is made.
	 */
	public void linkAgent(LinkedAgents.Link link) {
		EmbeddedVenue v = venue;
		Identity id = identity;
		String title = "Link an agent";
		if (link == null) return;
		if (v == null || id == null || locked) {
			tau.ui.components.Dialogs.warn(window, title, "Wait until Home is ready, then link the agent again.");
			return;
		}
		String name = link.name().trim();
		String did = actingDID(id, v);
		Venue owner = v.clientAs(did);
		if (!linking.compareAndSet(false, true)) {
			tau.ui.components.Dialogs.warn(window, title, "Another agent is still being linked. Try again in a moment.");
			return;
		}
		Thread t = new Thread(() -> {
			String aid;
			try {
				covia.venue.SecretStore store = v.secrets(did, true);
				aid = LinkedAgents.link(owner, link, taken -> v.agentRecord(did, taken) != null, new LinkedAgents.Secrets() {
					@Override
					public boolean storeIfAbsent(String secret, String value) {
						if (!validSecretName(secret) || DRIVES_KEY.equals(secret)) return false;
						if (!store.storeIfAbsent(Strings.create(secret), Strings.create(value), v.secretKey())) return false;
						try {
							v.durable();
						} catch (RuntimeException e) {
							// Not on disk, so not kept: nothing of it stays behind.
							store.deleteIfPresent(Strings.create(secret));
							throw e;
						}
						return true;
					}

					@Override
					public void delete(String secret) {
						if (store.deleteIfPresent(Strings.create(secret))) v.durable();
					}
				}, (host, typed) -> {
					boolean[] yes = new boolean[1];
					try {
						SwingUtilities.invokeAndWait(() -> {
							// Only whoever started the link answers, and never over a locked window.
							if (locked || !did.equals(actingPrincipal())) return;
							yes[0] = tau.ui.components.Dialogs.confirm(window, title,
								tau.ui.components.Dialogs.message("Send your key to " + host + "?",
									name + "'s card says its messages go to " + host + ", not " + typed
										+ ". Your key would be sent there with each message."), "Link it");
						});
					} catch (Exception e) {
						return false;
					}
					return yes[0] && !locked;
				});
			} catch (Exception e) {
				log.warn("Could not link agent {}: {}", name, e.toString());
				String why = tau.ui.Problems.clean(LinkedAgents.reason(e));
				SwingUtilities.invokeLater(() -> {
					if (!locked) tau.ui.components.Dialogs.warn(window, title,
						tau.ui.components.Dialogs.message("Tau didn't link " + name, why));
				});
				return;
			} finally {
				linking.set(false);
			}
			log.info("Linked agent '{}' ({})", aid, name);
			SwingUtilities.invokeLater(() -> {
				// Not over a change of principal: the agent and its chat belong to whoever linked it.
				if (locked || chatBindings.replacing() || !did.equals(actingPrincipal())) return;
				refreshAgents();
				switchAgent(aid);
				window.showCurrentChat();
			});
		}, "tau-link-agent");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Delete an agent outright — record, conversations and memory. The standard
	 * agent is never deleted; if the deleted agent was on screen, the chat drops
	 * back to the standard one.
	 */
	public void deleteAgent(String agentId) {
		Venue c = client;
		EmbeddedVenue v = venue;
		Identity id = identity;
		String def = defaultAgentId();
		if (c == null || v == null || id == null || agentId == null || agentId.equals(def)) return;
		String name = displayNameFor(agentId);
		Thread t = new Thread(() -> {
			try {
				deleteAgent(c, agentId);
			} catch (Exception e) {
				log.warn("Could not delete agent {}: {}", agentId, e.toString());
				SwingUtilities.invokeLater(() -> window.showSystemMessage("Sorry, I couldn't delete " + name + "."));
				return;
			}
			log.info("Deleted agent '{}'", agentId);
			// Read before asking about a switch, so one called off just now finds it.
			if (agentId.equals(this.agentId)) deletedOnScreen = agentId;
			if (agentId.equals(this.agentId) && !chatBindings.pending()) {
				// Rebind to the standard agent first; its screen update is queued
				// before the note, so the note lands on the new conversation.
				startChat(v, id, chatConfigFor(def), Bind.AGENT_SWITCH);
			} else {
				// On the event thread, where the agent and its chat are read together.
				SwingUtilities.invokeLater(this::refreshAgents);
			}
			SwingUtilities.invokeLater(() -> window.showSystemMessage("Deleted " + name + "."));
		}, "tau-delete-agent");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Whether the owner may change {@code agentId}'s instructions from the Agent
	 * tab: any but a god's, which carry policy that {@link God} re-applies.
	 */
	private boolean instructionsEditable(String agentId) {
		return agentId != null && !(actingAsOperator && Gods.byId(agentId) != null);
	}

	/**
	 * Says what came of a change to an agent: {@code card} beside the setting on
	 * its page, read again, and {@code note} in the chat. From any thread.
	 */
	private void settingChanged(String agentId, tau.ui.inspect.AgentSetting setting, boolean saved, String note, String card) {
		SwingUtilities.invokeLater(() -> {
			window.agentChanged(agentId, setting, saved, card);
			window.showSystemMessage(note);
		});
	}

	/** What a saved setting's own card says of when it counts. */
	private static String usedNext(String name) {
		return "Saved. Used from " + name + "'s next message.";
	}

	/**
	 * Gives one of the owner's own agents new instructions, in force from its
	 * next message, and reads its Agent tab again. {@code from}: what they
	 * were when the owner began; refused when they are no longer that.
	 */
	public void setAgentInstructions(String agentId, String from, String instructions) {
		Venue c = client;
		EmbeddedVenue v = venue;
		String did = userDID;
		String name = displayNameFor(agentId);
		if (c == null || v == null || did == null || !instructionsEditable(agentId) || instructions == null || instructions.isBlank()) {
			String why = "Couldn't save " + name + "'s instructions: they can't be changed now.";
			settingChanged(agentId, tau.ui.inspect.AgentSetting.INSTRUCTIONS, false, why, why);
			return;
		}
		String configured = agentId.equals(defaultAgentId()) ? config.systemPromptFor(name) : null;
		Thread t = new Thread(() -> {
			String note;
			boolean saved = false;
			try {
				saved = changeInstructions(c, v, did, agentId, from, instructions.trim(), configured);
				if (saved) log.info("Changed the instructions of agent '{}'", agentId);
				note = saved ? "Saved " + name + "'s instructions. They apply from its next message."
					: name + "'s instructions changed while you were writing, so yours aren't saved. Your words are still here: "
						+ "copy them, cancel to see the change, then edit again.";
			} catch (Exception e) {
				log.warn("Could not change the instructions of agent {}: {}", agentId, e.toString());
				note = "Couldn't save " + name + "'s instructions (" + rootMessage(e) + ").";
			}
			settingChanged(agentId, tau.ui.inspect.AgentSetting.INSTRUCTIONS, saved, note, saved ? usedNext(name) : note);
		}, "tau-agent-instructions");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Sets how many tool steps an agent may take in one turn, null for the
	 * default, in force from its next turn, and reads its Agent tab again.
	 */
	public void setAgentTurnLimit(String agentId, Long limit) {
		Venue c = client;
		if (c == null || agentId == null) return;
		String name = displayNameFor(agentId);
		Thread t = new Thread(() -> {
			String note;
			boolean saved = false;
			try {
				setAgentTurnLimit(c, agentId, limit);
				log.info("Agent '{}' now has {} tool steps a turn", agentId, (limit == null) ? "the default" : limit);
				note = (limit == null) ? name + " now follows the default limit on tool steps, from its next message."
					: name + "'s limit on tool steps is now " + tau.model.TurnLimit.words(limit) + ", from its next message.";
				saved = true;
			} catch (Exception e) {
				log.warn("Could not change the turn limit of agent {}: {}", agentId, e.toString());
				note = "Couldn't change " + name + "'s limit on tool steps (" + rootMessage(e) + ").";
			}
			settingChanged(agentId, tau.ui.inspect.AgentSetting.LIMIT, saved, note, note);
		}, "tau-agent-limit");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Sets who may message a linked agent, from its page: Covia's
	 * {@code accepts} on the agent, changed as the acting principal in person
	 * (docs/REMOTE_AGENTS.md, "Linked agents").
	 */
	public void setLinkAccepts(String agentId, tau.model.LinkedAgent.Accepts who) {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null || agentId == null || who == null) return;
		Venue owner = v.clientAs(actingDID(id, v));
		String name = displayNameFor(agentId);
		Thread t = new Thread(() -> {
			String note;
			boolean saved = false;
			try {
				LinkedAgents.setAccepts(owner, agentId, who);
				log.info("Linked agent '{}' now accepts {}", agentId, who);
				note = "Who may message " + name + " is now: " + who.label.toLowerCase(java.util.Locale.ROOT) + ".";
				saved = true;
			} catch (Exception e) {
				log.warn("Could not change who may message agent {}: {}", agentId, e.toString());
				note = "Couldn't change who may message " + name + " (" + tau.ui.Problems.clean(LinkedAgents.reason(e)) + ").";
			}
			settingChanged(agentId, tau.ui.inspect.AgentSetting.ACCEPTS, saved, note, note);
		}, "tau-link-accepts");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Replaces the key of a linked agent: the secret its definition names is
	 * given the new value, which Covia sends from the next message on. Only a
	 * secret that the agent's record names is replaced.
	 */
	public void replaceLinkKey(String agentId, String secret, String value) {
		EmbeddedVenue v = venue;
		Identity id = identity;
		if (v == null || id == null || agentId == null || value == null || value.isBlank()) return;
		String did = actingDID(id, v);
		String name = displayNameFor(agentId);
		Thread t = new Thread(() -> {
			boolean kept = false;
			try {
				if (secret != null && secret.equals(tau.model.LinkedAgent.keyName(v.agentRecord(did, agentId)))
					&& validSecretName(secret) && !DRIVES_KEY.equals(secret)) {
					v.secrets(did, true).store(secret, value.trim(), v.secretKey());
					v.durable();
					kept = true;
				}
			} catch (Exception e) {
				log.warn("Could not replace the key of agent {}: {}", agentId, e.toString());
			}
			String text = kept ? name + " has a new key, used from its next message."
				: "Couldn't replace " + name + "'s key.";
			settingChanged(agentId, tau.ui.inspect.AgentSetting.KEY, kept, text, text);
		}, "tau-link-key");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Stops what the agent is doing now, from its Agent tab: unlike ✕ on a
	 * reply, which can only stop waiting, this ends the agent's turn.
	 */
	public void stopAgent(String agentId) {
		Venue c = client;
		EmbeddedVenue v = venue;
		String did = locked ? null : userDID;
		if (c == null || v == null || did == null) return;
		String name = displayNameFor(agentId);
		stopping("agent '" + agentId + "'", name, () -> stopWork(c, v, did, agentId, () -> {
			ChatSession s = chat;
			if (s != null && agentId.equals(s.config().agentId())) s.stopWaiting();
		}), false);
	}

	/**
	 * Stops the reply on screen, as the principal the chat acts as: the turn
	 * its conversation is in and nothing else the agent does
	 * ({@link ChatSession#stopReply()}).
	 *
	 * @param waiting whether the chat is waiting for the reply, and so says itself that it was stopped
	 */
	public void stopReply(ChatSession session, boolean waiting) {
		stopping("the reply of agent '" + session.config().agentId() + "'",
			displayNameFor(session.config().agentId()), session::stopReply, waiting);
	}

	/** Runs {@code stop} off the event thread and says how it went, a success only when not {@code saidElsewhere}. */
	private void stopping(String what, String name, java.util.concurrent.Callable<Boolean> stop, boolean saidElsewhere) {
		Thread t = new Thread(() -> {
			String note;
			try {
				boolean stopped = stop.call();
				log.info(stopped ? "Stopped {} at the owner's request" : "Nothing to stop: {} had finished", what);
				note = !stopped ? name + " had already finished."
					: saidElsewhere ? null : "Stopped " + name + ". It is ready for the next message.";
			} catch (Exception e) {
				log.warn("Could not stop {}: {}", what, e.toString());
				note = "Couldn't stop " + name + " (" + rootMessage(e) + ").";
			}
			String text = note;
			SwingUtilities.invokeLater(() -> {
				window.agentChanged();
				if (text != null) window.showSystemMessage(text);
			});
		}, "tau-agent-stop");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Makes one of the owner's agents Unrestricted, or gives the main
	 * assistant the scoped set, on the owner's word from its page:
	 * {@code agent:update} of its caps, as the owner. Returns at
	 * once; the future completes once the change is written, refused or has
	 * failed (the window is told on the event thread).
	 */
	public java.util.concurrent.CompletableFuture<Void> setAgentPermissions(String agentId, boolean unrestricted) {
		java.util.concurrent.CompletableFuture<Void> done = new java.util.concurrent.CompletableFuture<>();
		Venue c = client;
		if (c == null || !instructionsEditable(agentId) || !(unrestricted || agentId.equals(defaultAgentId()))) {
			done.complete(null);
			return done;
		}
		String name = displayNameFor(agentId);
		Thread t = new Thread(() -> {
			try {
				changePermissions(c, agentId, name, unrestricted);
			} finally {
				done.complete(null);
			}
		}, "tau-agent-permissions");
		t.setDaemon(true);
		t.start();
		return done;
	}

	/** Takes back a change the owner always allowed, so its agent asks again, then reads the agent's page again. */
	public void askAgain(AllowedChange change) {
		EmbeddedVenue v = venue;
		String did = userDID;
		if (v == null || did == null) return;
		String name = displayNameFor(change.agent());
		Thread t = new Thread(() -> {
			String note;
			boolean saved = false;
			try {
				v.engine().findAdapter(TauAdapter.class).askAgain(Strings.create(did), change);
				v.durable();
				note = name + " asks you again before it may " + change.words() + ".";
				saved = true;
			} catch (RuntimeException e) {
				log.warn("Could not take back that {} may always {}: {}", change.agent(), change.words(), e.toString());
				note = "Couldn't change what " + name + " may do without asking (" + rootMessage(e) + ").";
			}
			settingChanged(change.agent(), tau.ui.inspect.AgentSetting.PERMISSIONS, saved, note, note);
		}, "tau-agent-permissions");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Lets an agent search the web from private chats without asking, or has it
	 * ask again, as its owner chose on its page; then reads the page again.
	 */
	public void searchFreely(String agentId, boolean free) {
		EmbeddedVenue v = venue;
		String did = locked ? null : userDID;
		if (v == null || did == null) return;
		String name = displayNameFor(agentId);
		Thread t = new Thread(() -> {
			String note;
			boolean saved = false;
			try {
				v.engine().findAdapter(TauAdapter.class).searchFreely(Strings.create(did), agentId, free);
				v.durable();
				log.info("Agent '{}' {} before it searches from a private chat", agentId, free ? "no longer asks" : "asks");
				note = name + (free ? " searches the web without asking you first." : " asks you again before it searches from a private chat.");
				saved = true;
			} catch (RuntimeException e) {
				log.warn("Could not change whether agent {} asks before it searches: {}", agentId, e.toString());
				note = "Couldn't change what " + name + " may do without asking (" + rootMessage(e) + ").";
			}
			settingChanged(agentId, tau.ui.inspect.AgentSetting.PERMISSIONS, saved, note, note);
		}, "tau-agent-permissions");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Sets what an agent may do as its owner {@code chosen} on its page, permission by
	 * permission, off the event thread. {@code wasUnrestricted}: whether it
	 * was when they chose; nothing changes when that no longer holds.
	 */
	public void setAgentRights(String agentId, boolean wasUnrestricted,
			Map<tau.model.AgentRights.Right, tau.model.AgentRights.Choice> chosen) {
		EmbeddedVenue v = venue;
		String did = (v == null) ? null : userDID;
		if (did == null || !instructionsEditable(agentId) || chosen == null || chosen.isEmpty()) return;
		String name = displayNameFor(agentId);
		boolean standard = agentId.equals(defaultAgentId());
		Thread t = new Thread(() -> {
			String note;
			boolean saved = false;
			try {
				changeRights(v, did, agentId, standard, wasUnrestricted, chosen);
				// One that was Unrestricted holds none of its connections' grants yet.
				if (standard) bindConnections();
				v.durable();
				log.info("Agent '{}' has changed permissions: {}", agentId, chosen);
				note = "Changed what " + name + " may do.";
				saved = true;
			} catch (Exception e) {
				log.warn("Could not change the permissions of agent {}: {}", agentId, e.toString());
				note = "Couldn't change " + name + "'s permissions (" + rootMessage(e) + ").";
			}
			settingChanged(agentId, tau.ui.inspect.AgentSetting.PERMISSIONS, saved, note, note);
		}, "tau-agent-permissions");
		t.setDaemon(true);
		t.start();
	}

	/** Held while an agent's caps are read, changed and written back, so no change writes over another made meanwhile. */
	private static final java.util.concurrent.locks.ReentrantLock CAPS = new java.util.concurrent.locks.ReentrantLock();

	/** The work of {@link #setAgentRights}, on the permissions the agent has at this moment. */
	static void changeRights(EmbeddedVenue v, String did, String agentId, boolean standard, boolean wasUnrestricted,
			Map<tau.model.AgentRights.Right, tau.model.AgentRights.Choice> chosen) throws Exception {
		CAPS.lock();
		try {
			writeRights(v, did, agentId, standard, wasUnrestricted, chosen);
			// Envoys are the owner's to choose from now on.
			if (standard) v.engine().findAdapter(TauAdapter.class).saveEnvoysGiven(Strings.create(did));
		} finally {
			CAPS.unlock();
		}
		// Asking first means it: what was always allowed there before is no longer.
		TauAdapter app = v.engine().findAdapter(TauAdapter.class);
		for (AllowedChange always : app.allowedChanges(Strings.create(did))) {
			if (always.agent().equals(agentId) && chosen.entrySet().stream().anyMatch(e -> e.getValue() == tau.model.AgentRights.Choice.ASKS
				&& e.getKey().can().equals(always.delete() ? "crud/delete" : "crud/write") && always.place().startsWith(e.getKey().with()))) {
				app.askAgain(Strings.create(did), always);
			}
		}
	}

	private static void writeRights(EmbeddedVenue v, String did, String agentId, boolean standard, boolean wasUnrestricted,
			Map<tau.model.AgentRights.Right, tau.model.AgentRights.Choice> chosen) throws Exception {
		ACell config = convex.core.lang.RT.getIn(v.agentRecord(did, agentId), covia.api.Fields.CONFIG);
		ACell held = convex.core.lang.RT.getIn(config, covia.api.Fields.CAPS);
		boolean unrestricted = tau.model.AgentPermissions.unrestricted(held);
		if (config == null || unrestricted != wasUnrestricted) {
			throw new IllegalStateException("they were changed while you had this open; look again");
		}
		boolean isPrivate = tau.model.PrivateAgent.state(config) != tau.model.PrivateAgent.State.NOT_PRIVATE;
		ACell from = unrestricted ? tau.model.AgentRights.start(standard, isPrivate) : held;
		invokeOp(v.clientAs(did), "v/ops/agent/update", Maps.of("agentId", agentId, "config",
			Maps.of(covia.api.Fields.CAPS, tau.model.AgentRights.choose(from, chosen))));
	}

	/** The work of {@link #setAgentPermissions}, on its own thread. */
	private void changePermissions(Venue c, String agentId, String name, boolean unrestricted) {
		String note;
		boolean saved = false;
		try {
			EmbeddedVenue v = venue;
			String less = unrestricted ? keptToLess(v.agentRecord(secretsDID(v), agentId)) : null;
			if (less != null) throw new IllegalStateException(less);
			if (unrestricted && !Boolean.TRUE.equals(mayBeUnrestricted(v, secretsDID(v), name, "Make it Unrestricted", true, false))) return;
			ACell before;
			CAPS.lock();
			try {
				before = assistantCaps();
				setAgentCaps(c, agentId, unrestricted, before);
			} finally {
				CAPS.unlock();
			}
			if (unrestricted) keepWhatCameMeanwhile(v, secretsDID(v), () -> KeyRules.planned(v, secretsDID(v), before));
			if (!unrestricted) bindConnections(); // the stored tokens of its connections, bound at once
			log.info("Agent '{}' now has {}", agentId, unrestricted ? "Unrestricted caps" : "the scoped assistant set");
			note = unrestricted
				? name + " is Unrestricted: its deletes and overwrites won't ask you first."
				: name + " now uses the scoped set: overwrites and deletes ask you first.";
			saved = true;
		} catch (Exception e) {
			log.warn("Could not change the permissions of agent {}: {}", agentId, e.toString());
			note = "Couldn't change " + name + "'s permissions (" + rootMessage(e) + ").";
		}
		settingChanged(agentId, tau.ui.inspect.AgentSetting.PERMISSIONS, saved, note, note);
	}

	/**
	 * Why an agent can't be Unrestricted, or null when it can: the permissions
	 * of the agent that made it limit it, even once that agent is deleted, it is
	 * an envoy, or it was made to stay on this computer.
	 */
	static String keptToLess(ACell record) {
		ACell config = convex.core.lang.RT.getIn(record, covia.api.Fields.CONFIG);
		if (convex.core.lang.RT.getIn(record, covia.venue.Agent.KEY_CONTROLLER) != null) {
			return "another agent made it, and it can never do more than that agent may, or anything once that agent is deleted";
		}
		if (AgentInfo.envoy(config)) return "it speaks for an agent outside this Home";
		return (tau.model.PrivateAgent.state(config) == tau.model.PrivateAgent.State.NOT_PRIVATE) ? null : "it was made to stay on this computer";
	}

	/** Sets an agent's caps to the scoped assistant set or Unrestricted ({@code agent:update}). */
	static void setAgentCaps(Venue client, String agentId, boolean unrestricted) throws Exception {
		setAgentCaps(client, agentId, unrestricted, null);
	}

	/**
	 * As above, carrying each connection's bound grants from {@code current}
	 * (the caps it had, or null) into the scoped set, so switching to the
	 * scoped set keeps the owner's connections.
	 */
	static void setAgentCaps(Venue client, String agentId, boolean unrestricted, ACell current) throws Exception {
		invokeOp(client, "v/ops/agent/update", Maps.of("agentId", agentId, "config", Maps.of("caps",
			unrestricted ? covia.venue.Config.UNRESTRICTED : tau.model.AgentPermissions.withConnections(current))));
	}

	/**
	 * Replaces an agent's instructions: {@code agent:update} merging in its
	 * {@code systemPrompt}, keeping the rest. {@code configured}: those the app
	 * would set at its next message, which these then stand over; null for none.
	 */
	static void setAgentInstructions(Venue client, String agentId, String instructions, String configured) throws Exception {
		invokeOp(client, "v/ops/agent/update", Maps.of("agentId", agentId, "config",
			tau.chat.SetupDefaults.instructing(instructions, configured)));
	}

	/** The work of {@link #setAgentInstructions(String, String, String)}; false, with nothing written, when they have changed since {@code from}. */
	static boolean changeInstructions(Venue client, EmbeddedVenue v, String did, String agentId, String from, String instructions,
			String configured) throws Exception {
		ACell held = convex.core.lang.RT.getIn(v.runningRecord(did, agentId), covia.api.Fields.CONFIG, "systemPrompt"); // as its page reads it
		if (!java.util.Objects.equals(from, (held == null) ? null : held.toString())) return false;
		setAgentInstructions(client, agentId, instructions, configured);
		return true;
	}

	/**
	 * Merges {@code change}, made on its page while it was configured as
	 * {@code from}, into an agent's configuration, off the event thread, and
	 * says when something it now names is of no use to it.
	 */
	public void changeAgentSetup(String agentId, ACell from, AMap<AString, ACell> change) {
		Venue c = client;
		EmbeddedVenue v = venue;
		String did = userDID;
		if (c == null || v == null || !instructionsEditable(agentId) || change == null || change.isEmpty()) return;
		String name = displayNameFor(agentId);
		Thread t = new Thread(() -> {
			String note;
			boolean saved = false;
			List<String> warnings = List.of();
			try {
				warnings = changeSetup(c, v, did, agentId, from, change);
				log.info("Agent '{}' has a changed setup: {}", agentId, change.getKeys());
				note = "Changed " + name + "'s setup, from its next message.";
				saved = true;
			} catch (Exception e) {
				log.warn("Could not change the setup of agent {}: {}", agentId, e.toString());
				note = "Couldn't change " + name + "'s setup (" + rootMessage(e) + ").";
			}
			settingChanged(agentId, tau.ui.inspect.AgentSetting.of(change), saved, note, saved ? usedNext(name) : note);
			String check = String.join("\n\n", warnings);
			SwingUtilities.invokeLater(() -> {
				if (!check.isEmpty()) tau.ui.components.Dialogs.warn(window, "Changed setup",
					tau.ui.components.Dialogs.message("Saved, but check " + name + "'s setup", check));
			});
		}, "tau-agent-setup");
		t.setDaemon(true);
		t.start();
	}

	/** The work of {@link #changeAgentSetup}: what is wrong with the agent's setup after it, in words. Refused when it has changed since {@code from}. */
	static List<String> changeSetup(Venue client, EmbeddedVenue v, String did, String agentId, ACell from, AMap<AString, ACell> change)
			throws Exception {
		ACell held = convex.core.lang.RT.getIn(v.agentRecord(did, agentId), covia.api.Fields.CONFIG);
		if (!tau.chat.SetupDefaults.fits(change, from, held)) {
			throw new IllegalStateException("it was changed while you had this open; look again and make your change to that");
		}
		ACell done = invokeOp(client, "v/ops/agent/update", Maps.of("agentId", agentId, "config", tau.chat.SetupDefaults.choosing(change, held)));
		List<String> warnings = new ArrayList<>(tau.chat.ToolWarnings.forDialog(ChatSession.warnings(done)));
		List<String> not = notSkills(v, did, change);
		if (!not.isEmpty()) warnings.add("Not a skill now, so not loaded until it is: " + String.join(", ", not) + ".");
		return warnings;
	}

	/**
	 * The skills {@code change} has always loaded that don't load now, read as
	 * the agent's owner: the venue warns of the rest of a
	 * setup, not of these. The agent's own notes aren't read here.
	 */
	static List<String> notSkills(EmbeddedVenue v, String did, AMap<AString, ACell> change) {
		List<String> out = new ArrayList<>();
		AMap<AString, ACell> loads = convex.core.lang.RT.ensureMap(change.get(covia.api.Fields.LOADS));
		if (loads != null) for (Map.Entry<AString, ACell> e : loads.entrySet()) {
			String ref = e.getKey().toString();
			if (e.getValue() == null || ref.startsWith("n/")) continue;
			if (!SkillPins.isSkill(v, did, ref)) out.add(ref);
		}
		return out;
	}

	/** Gives one part of an agent's setup back Tau's default, which it follows from then on, off the event thread. */
	public void restoreAgentPart(String agentId, tau.chat.SetupDefaults.Part part) {
		Venue c = client;
		if (c == null || agentId == null || part == null) return;
		String name = displayNameFor(agentId);
		Thread t = new Thread(() -> {
			String note;
			boolean saved = false;
			try {
				restoreAgentPart(c, agentId, part);
				log.info("Agent '{}' follows Tau's {} again", agentId, part.key);
				note = name + " now follows " + APP_NAME + "'s default for \"" + part.label + "\", from its next message.";
				saved = true;
			} catch (Exception e) {
				log.warn("Could not restore {} of agent {}: {}", part.key, agentId, e.toString());
				note = "Couldn't change \"" + part.label + "\" for " + name + " (" + rootMessage(e) + ").";
			}
			settingChanged(agentId, tau.ui.inspect.AgentSetting.of(part), saved, note, note);
		}, "tau-agent-setup");
		t.setDaemon(true);
		t.start();
	}

	static void restoreAgentPart(Venue client, String agentId, tau.chat.SetupDefaults.Part part) throws Exception {
		invokeOp(client, "v/ops/agent/update", Maps.of("agentId", agentId, "config", tau.chat.SetupDefaults.restoring(part)));
	}

	/** Sets an agent's own limit on tool steps in a turn; null leaves it none, so the default applies. */
	static void setAgentTurnLimit(Venue client, String agentId, Long limit) throws Exception {
		// agent:update only merges, so a limit is taken away by a null, which Covia reads as none.
		invokeOp(client, "v/ops/agent/update", Maps.of("agentId", agentId, "config", Maps.of(
			covia.adapter.agent.AbstractLLMAdapter.K_MAX_TOOL_ITERATIONS, limit)));
	}

	/**
	 * Stops one running tool call of the reply on screen, so the agent's turn
	 * carries on without the call's result and the step reads Stopped. When
	 * nothing was stopped, {@code notStopped} runs on the event thread, and on
	 * a failure the chat says so.
	 */
	public void stopStep(ChatSession session, tau.chat.LiveTurn.Running step, Runnable notStopped) {
		String name = (step.label() == null || step.label().isBlank()) ? "the step" : step.label();
		Thread t = new Thread(() -> {
			String failure = null;
			try {
				if (session.stopStep(step.id())) {
					log.info("Stopped tool call {} at the owner's request", step.id());
					return;
				}
			} catch (Exception e) {
				log.warn("Could not stop tool call {}: {}", step.id(), e.toString());
				failure = "Couldn't stop " + name + " (" + rootMessage(e) + ").";
			}
			String text = failure;
			SwingUtilities.invokeLater(() -> {
				if (text != null) window.showSystemMessage(text);
				notStopped.run();
			});
		}, "tau-step-stop");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Stops what an agent is doing now, a tool call that will not return
	 * included. The turn it is in, whichever conversation that is for, is
	 * stopped alone: what it was asked is cancelled, not tried again, and the
	 * agent goes on to its other work. A run no conversation has, such as one
	 * a schedule started, is not a turn the venue can stop alone, so
	 * {@code agent:suspend} ends it and {@code agent:resume} leaves the agent
	 * free.
	 *
	 * @param beforeSuspend runs before the agent is suspended: a chat waiting
	 *                      then fails with it, and the chat window sends a
	 *                      message again when its agent was suspended
	 * @return false when it was doing nothing
	 */
	static boolean stopWork(Venue client, EmbeddedVenue venue, String ownerDID, String agentId, Runnable beforeSuspend)
			throws Exception {
		String reason = "Stopped by the owner";
		boolean stopped = false;
		for (Blob session : venue.sessionsInTurn(ownerDID, agentId)) {
			stopped |= ChatSession.cancelTurn(client, agentId, session.toHexString(), null, reason);
		}
		if (stopped) return true;
		if (!"RUNNING".equals(String.valueOf(RT.getIn(venue.agentRecord(ownerDID, agentId), "status")))) return false;
		beforeSuspend.run();
		invokeOp(client, "v/ops/agent/suspend", Maps.of("agentId", agentId, "reason", reason));
		invokeOp(client, "v/ops/agent/resume", Maps.of("agentId", agentId));
		return true;
	}

	/** Removes an agent's record ({@code agent:delete} with {@code remove}), not merely marking it terminated. */
	static void deleteAgent(Venue client, String agentId) throws Exception {
		invokeOp(client, "v/ops/agent/delete", Maps.of("agentId", agentId, "remove", true));
	}

	// ------------------------------------------------------------------
	// Inbox (HITL requests to the owner)
	// ------------------------------------------------------------------

	/** Bind cards, badge and arrivals to the same owner's domain snapshots. Event thread. */
	private void bindInbox(EmbeddedVenue v, String did, boolean greet) {
		InboxBinding old = inboxBinding;
		if (old != null) old.close();
		window.clearInbox();
		if (tray != null) tray.setPending(false);
		Notifications.Source notices = v.notices(did);
		inboxBinding = new InboxBinding(v.inboxes(did), notices, (requests, told) -> {
			window.setInbox(requests, told);
			if (tray != null) tray.setPending(Inbox.pending(requests) > 0);
		}, new Alerts(new Telling(v, did), System::currentTimeMillis, greet));
		inboxBinding.start();
		Thread t = new Thread(() -> notices.tidy(System.currentTimeMillis()), "tau-notices-tidy");
		t.setDaemon(true);
		t.start();
	}

	/** Has agents made from a template use {@code did}'s own version of its skill, now and whenever it is written or deleted, while Tau is locked too. Event thread. */
	private void bindOwnSkills(EmbeddedVenue v, String did) {
		unbindOwnSkills();
		ownSkills = tau.ui.binding.Watcher.observe(() -> SkillPins.own(v, did),
			own -> Thread.ofVirtual().name("tau-skill-pins").start(() -> SkillPins.follow(v, did)));
	}

	private void unbindOwnSkills() {
		if (ownSkills != null) ownSkills.close();
		ownSkills = null;
	}

	/**
	 * Follows the owner's Inbox while Tau is locked, only to say that something
	 * has arrived: nothing is shown until they unlock, which binds the Inbox
	 * again in its place. Event thread.
	 */
	private void watchInboxWhileLocked(EmbeddedVenue v, String did) {
		if (v == null || did == null || !locked || inboxBinding != null) return;
		inboxBinding = new InboxBinding(v.inboxes(did), v.notices(did), (requests, told) -> {
		}, new Alerts(new Telling(v, did), System::currentTimeMillis, false));
		inboxBinding.start();
	}

	/** Shows what {@link Alerts} decides: inside the window while the owner is in it, on the desktop otherwise. */
	private final class Telling implements Alerts.Delivery {
		private final EmbeddedVenue venue;
		private final String owner;

		Telling(EmbeddedVenue venue, String owner) {
			this.venue = venue;
			this.owner = owner;
		}

		@Override
		public Alerts.Where where() {
			return locked ? Alerts.Where.LOCKED : window.whereabouts();
		}

		@Override
		public String name(String agent) {
			return tau.ui.orbit.Orbit.agentName(agent);
		}

		@Override
		public boolean isPrivate(String agent) {
			return tau.model.PrivateAgent.state(convex.core.lang.RT.getIn(venue.agentRecord(owner, agent), covia.api.Fields.CONFIG))
				== tau.model.PrivateAgent.State.PRIVATE;
		}

		@Override
		public boolean wants(Alerts.About about) {
			return alertsOn(about);
		}

		@Override
		public void show(Alerts.Alert alert, Alerts.Where where) {
			boolean urgent = alert.kind() == Notifications.Kind.SECURITY;
			if (where == Alerts.Where.IN_APP) {
				String text = alert.text().isEmpty() ? alert.title()
					: APP_NAME.equals(alert.title()) ? alert.text() : alert.title() + ": " + alert.text();
				window.showAlert(text, urgent, alert.item());
			} else if (tray != null) {
				tray.notify(alert.title(), alert.text(), () -> openFromAlert(alert.item()));
			} else {
				window.askForAttention(urgent);
			}
		}
	}

	/** Brings the window back on the Inbox item an alert told of; while locked, the unlock dialog. */
	private void openFromAlert(String item) {
		showWindow();
		SwingUtilities.invokeLater(() -> {
			if (!locked && unlockDialog == null) window.showInbox(item);
		});
	}

	/** The owner has seen these: marked as read in their name, off the event thread. */
	public void markRead(List<Notifications.Told> told) {
		EmbeddedVenue v = venue;
		if (v == null || locked || told.isEmpty()) return;
		Thread t = new Thread(() -> Notifications.markRead(v.engine(), told), "tau-notices-read");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Pauses, resumes, cancels or messages {@code job} as the acting principal,
	 * off the event thread, then says how it went.
	 */
	public void controlJob(JobList.Job job, tau.ui.jobs.JobsScreen.Control control, String message,
			tau.ui.jobs.JobsScreen.Result done) {
		Venue acting = scheduleClient();
		if (acting == null) {
			done.done(APP_NAME + " is still starting up.", true);
			return;
		}
		Thread t = new Thread(() -> {
			String note;
			boolean error = false;
			try {
				switch (control) {
					case PAUSE -> JobList.pause(acting, job.id());
					case RESUME -> JobList.resume(acting, job.id());
					case CANCEL -> JobList.cancel(acting, job.id());
					case MESSAGE -> JobList.message(acting, job, message);
				}
				note = switch (control) {
					case PAUSE -> "Asked to pause " + job.title() + ".";
					case RESUME -> "Asked to resume " + job.title() + ".";
					case CANCEL -> "Asked to cancel " + job.title() + ".";
					case MESSAGE -> "Sent.";
				};
			} catch (Exception e) {
				log.warn("Could not {} job {}: {}", control, job.id(), e.toString());
				note = "Couldn't " + control.name().toLowerCase(java.util.Locale.ROOT) + " it: " + rootMessage(e);
				error = true;
			}
			String shown = note;
			boolean failed = error;
			SwingUtilities.invokeLater(() -> done.done(shown, failed));
		}, "tau-job-control");
		t.setDaemon(true);
		t.start();
	}

	/**
	 * Answer a request as the inbox's owner — the named user, or the operator for
	 * a request to the venue — never as an agent; then refresh the inbox.
	 */
	public void answerRequest(Inbox.Request request, Inbox.Answer answer) {
		respond(request, c -> Inbox.answer(c, request.id(), answer), "Answered.");
	}

	public void rejectRequest(Inbox.Request request, String reason) {
		respond(request, c -> Inbox.reject(c, request.id(), reason), "Rejected.");
	}

	private interface InboxAction {
		void run(Venue client) throws Exception;
	}

	private void respond(Inbox.Request request, InboxAction action, String done) {
		if (!SwingUtilities.isEventDispatchThread()) {
			SwingUtilities.invokeLater(() -> respond(request, action, done));
			return;
		}
		InboxBinding bound = inboxBinding;
		EmbeddedVenue v = venue;
		if (request == null || bound == null || v == null || locked || exiting.get()) return;
		if (!bound.canRespond(request)) {
			window.showInboxNotice(request, "That request has changed. Refreshing…");
			bound.refresh();
			return;
		}
		Venue c = v.did().equals(request.owner()) ? v.operator() : v.clientAs(request.owner());
		Thread t = new Thread(() -> {
			String note;
			try {
				action.run(c);
				note = done;
			} catch (Exception e) {
				log.warn("Could not respond to request {}: {}", request.id(), e.toString());
				note = "Sorry, that didn't go through: " + rootMessage(e);
			}
			String n = note;
			SwingUtilities.invokeLater(() -> {
				if (inboxBinding != bound || locked || exiting.get()) return;
				window.showInboxNotice(request, n);
				bound.refresh();
			});
		}, "tau-hitl-respond");
		t.setDaemon(true);
		t.start();
	}

	private static String rootMessage(Throwable e) {
		Throwable t = e;
		while (t.getCause() != null && t.getCause() != t) t = t.getCause();
		return (t.getMessage() != null) ? t.getMessage() : t.toString();
	}

	/**
	 * The chat config for {@code aid}: a god's own identity for the operator,
	 * the default persona for the configured chat agent, else a named one.
	 */
	private AppConfig.Chat chatConfigFor(String aid) {
		AppConfig.Chat base = effectiveChat();
		God god = actingAsOperator ? Gods.byId(aid) : null;
		if (god != null) {
			return new AppConfig.Chat(aid, base.operation(), defaultModelOp(), god.systemPrompt());
		}
		if (aid.equals(config.chat().agentId())) {
			return new AppConfig.Chat(aid, base.operation(), base.llmOperation(), config.systemPromptFor(displayNameFor(aid)));
		}
		String persona = tau.model.Persona.agent(displayNameFor(aid));
		return new AppConfig.Chat(aid, base.operation(), defaultModelOp(), persona);
	}

	private AppConfig.Chat currentChatConfig() {
		return chatConfigFor((agentId != null) ? agentId : defaultAgentId());
	}

	/**
	 * Lists the acting principal's agents through the agent adapter's public
	 * job-free listing (terminated agents already excluded upstream) — always
	 * including the default and current.
	 */
	private List<AgentRef> listAgents(EmbeddedVenue v, String did, String currentAid) {
		return listAgents(v, did, currentAid, defaultAgentId());
	}

	private List<AgentRef> listAgents(EmbeddedVenue v, String did, String currentAid, String def) {
		java.util.LinkedHashMap<String, AgentRef> map = new java.util.LinkedHashMap<>();
		map.put(def, new AgentRef(def, displayNameFor(v, did, def)));
		if (currentAid != null) {
			map.putIfAbsent(currentAid, new AgentRef(currentAid, displayNameFor(v, did, currentAid)));
		}
		for (String aid : v.agents(did)) {
			map.putIfAbsent(aid, new AgentRef(aid, displayNameFor(v, did, aid)));
		}
		return stableAgentOrder(new ArrayList<>(map.values()), def);
	}

	/** Default agent first, then immutable ids: selection and activity never reorder rows. */
	static List<AgentRef> stableAgentOrder(List<AgentRef> agents, String defaultId) {
		ArrayList<AgentRef> ordered = new ArrayList<>(agents);
		ordered.sort(Comparator
			.comparing((AgentRef agent) -> !agent.id().equals(defaultId))
			.thenComparing(AgentRef::id));
		return List.copyOf(ordered);
	}

	/** An agent's display name: an explicit {@code config.name} in its record, else the id exactly as written. */
	private String displayNameFor(String agentId) {
		return displayNameFor(venue, userDID, agentId);
	}

	private String displayNameFor(EmbeddedVenue v, String did, String agentId) {
		ACell record = (v != null && did != null && agentId != null) ? v.agentRecord(did, agentId) : null;
		return AgentRef.displayName(record, agentId, standardAssistantId());
	}

	/**
	 * The owner's standard assistant's name as the app shows it: its record's
	 * {@code config.name} under the owner's own DID, else the app's name. Read
	 * from the identity, so it holds before a chat is bound and while acting
	 * as the operator.
	 */
	static String assistantName(EmbeddedVenue v, Identity id, String agentId) {
		ACell record = (v != null && id != null) ? v.agentRecord(id.userDID(v.did()), agentId) : null;
		return AgentRef.displayName(record, agentId, agentId);
	}

	/** The owner's standard assistant, shown by the app's name until it is given one; null while acting as the operator. */
	public String standardAssistantId() {
		return actingAsOperator ? null : config.chat().agentId();
	}

	/**
	 * Re-reads the agents pane from {@code g/}. Agents can appear out of band —
	 * created by the assistant in a turn, by Odin, or by a background task — so
	 * the sessions screen refreshes on entry rather than trusting the last bind.
	 */
	public void refreshAgents() {
		EmbeddedVenue v = venue;
		String did = userDID;
		String aid = agentId;
		ChatSession expected = chat;
		if (v == null || did == null) return;
		Thread t = new Thread(() -> {
			List<AgentRef> refs = listAgents(v, did, aid);
			SwingUtilities.invokeLater(() -> {
				if (chat == expected) window.setAgents(refs, aid, defaultAgentId());
			});
		}, "tau-agents-refresh");
		t.setDaemon(true);
		t.start();
	}

	/** Show the full context the assistant's model receives for a conversation. */
	public void showSessionInfo(String sessionId, int version) {
		covia.grid.Venue c = client;
		EmbeddedVenue v = venue;
		String aid = agentId, did = userDID;
		if (c == null || v == null || aid == null || did == null || sessionId == null) return;
		Thread t = new Thread(() -> {
			// The assembled context is a computation (agent:context op); the raw
			// turns and the discoverable skills are lattice reads, done in-process.
			// A null report (it could not be read) reaches the views, which say so.
			AgentContext.Report report = AgentContext.load(c, aid, sessionId);
			ACell record = v.agentRecord(did, aid);
			List<SessionHistory.RawTurn> turns = SessionHistory.rawTurnsOf(record, sessionId);
			// The conversation's Skills tab lists the skills loaded in it; what they
			// reveal links into the library, the Skills screen.
			java.util.Set<String> loaded = new java.util.HashSet<>();
			if (report != null) {
				for (AgentContext.Load l : report.loads()) {
					if ("skill".equals(l.kind()) && l.ref() != null) loaded.add(l.ref());
				}
			}
			List<SkillIndex.Skill> skills = SkillIndex.of(v, did, record).stream()
				.filter(s -> loaded.contains(s.path())).toList();
			SwingUtilities.invokeLater(() -> window.showContextInfo(sessionId, version, report, turns, skills));
		}, "tau-session-info");
		t.setDaemon(true);
		t.start();
	}

	/** Invokes a venue operation, waits for it to finish and returns its output (worker thread only). */
	static ACell runOp(Venue client, String operation, AMap<AString, ACell> input) throws Exception {
		Job job = client.invoke(operation, input).get(30, TimeUnit.SECONDS);
		return job.future().get(30, TimeUnit.SECONDS);
	}

	/** Invokes a venue operation and waits for it to finish (worker thread only). */
	private static ACell invokeOp(Venue client, String operation, AMap<AString, ACell> input) throws Exception {
		Job job = client.invoke(operation, input).get(30, TimeUnit.SECONDS);
		return job.future().get(30, TimeUnit.SECONDS);
	}

	// ------------------------------------------------------------------
	// Paid plan (config.json "plan"; nothing here runs while it is off)
	// ------------------------------------------------------------------

	private volatile tau.plan.PlanState planState;
	private volatile tau.plan.PlanNotices planNotices;

	/** The plan's daily note for work that runs without the owner, or null while there is no plan. */
	public tau.plan.PlanNotices planNotices() {
		return planNotices;
	}

	/**
	 * This Home's plan, or null while the plan is off or the Home is locked.
	 * Signs in as the user's Agent ID with tokens it writes with the venue key;
	 * keeps the one for model calls in the user's encrypted secrets.
	 */
	public tau.plan.PlanState planState() {
		tau.plan.PlanSettings settings = config.plan();
		if (!settings.enabled()) return null;
		tau.plan.PlanState s = planState;
		if (s != null) return s;
		synchronized (this) {
			if (planState != null) return planState;
			EmbeddedVenue v = venue;
			Identity id = identity;
			String seed = venueSeedHex;
			if (v == null || id == null || seed == null) return null;
			convex.core.crypto.AKeyPair kp = convex.core.crypto.AKeyPair.create(convex.core.data.Blob.fromHex(seed.trim()));
			String userDid = id.userDID(v.did());
			tau.plan.PlanClient client = new tau.plan.PlanClient(settings, new tau.plan.PlanClient.Signer() {
				public String userDid() {
					return userDid;
				}

				public convex.core.crypto.AKeyPair keyPair() {
					return kp;
				}
			});
			tau.plan.PlanState.TokenStore tokens = new tau.plan.PlanState.TokenStore() {
				public String read() {
					try {
						String t = v.engine().resolveSecret(tau.plan.IncludedModels.TOKEN_REF,
							RequestContext.of(Strings.create(userDid)));
						return (t == null || t.isBlank()) ? null : t;
					} catch (Exception e) {
						return null;
					}
				}

				public boolean store(String token) {
					return storeSecret(tau.plan.PlanState.TOKEN_SECRET, token) == null;
				}

				public void delete() {
					deleteSecret(tau.plan.PlanState.TOKEN_SECRET);
				}
			};
			tau.plan.PlanState.Cache cache = new tau.plan.PlanState.Cache() {
				public String get(String key) {
					return prefs.getString(key, null);
				}

				public void set(String key, String value) {
					prefs.setString(key, value);
				}
			};
			planState = new tau.plan.PlanState(settings, client, tokens, cache);
			// Tau writes its own sign-in to the plan service, and the next one before it runs out.
			planState.startRenewing();
			// Work that runs without the owner hears about a plan refusal once a day (docs/INBOX.md).
			tau.plan.PlanState st = planState;
			planNotices = new tau.plan.PlanNotices(v.engine(), () -> userDid, st::status);
			planNotices.onTokenRefused(st::tokenRefused);
			v.engine().jobs().addJobUpdateListener(planNotices::updated);
			return planState;
		}
	}

	public AppConfig config() {
		return config;
	}

	public Path configPath() {
		return configPath;
	}

	/** The running venue, or null until it has started. */
	public EmbeddedVenue venue() {
		return venue;
	}

	public boolean hasTray() {
		return tray != null;
	}

	/** Bring the app back: the unlock dialog while locked, otherwise the window. */
	public void showWindow() {
		SwingUtilities.invokeLater(() -> {
			if (unlockDialog != null) unlockDialog.showAndFocus();
			else if (waiting) sayTakingOver(); // the other instance's window may still be up
			else window.showAndFocus();
		});
	}

	public void hideToTray() {
		if (tray == null) return;
		SwingUtilities.invokeLater(() -> {
			window.setVisible(false);
			tray.notifyHidden();
		});
	}

	/**
	 * Window close button. Only stays resident in the tray if the user opted in
	 * (Settings → General → System tray). By default, closing the
	 * window shuts Tau down cleanly (flushing the venue store).
	 */
	public void onWindowClosing() {
		if (keepInTray() && tray != null) hideToTray();
		else quit();
	}

	/** Minimise: to the tray when enabled and available, otherwise the usual taskbar minimise. */
	public void onWindowIconified() {
		if (minimiseToTray() && tray != null) hideToTray();
	}

	/** Tau's adapter on the running venue, which keeps the app's own state; null before the venue is up. */
	private TauAdapter appState() {
		EmbeddedVenue v = venue;
		return (v != null) ? v.tau() : null;
	}

	/**
	 * Whether each reply the chat waits for is read aloud (default false: a fresh
	 * install is silent). Off, a reply is read only when the owner asks.
	 */
	public boolean readRepliesAloud() {
		return flag(TauAdapter.READ_ALOUD);
	}

	public void setReadRepliesAloud(boolean value) {
		setFlag(TauAdapter.READ_ALOUD, value);
	}

	/** One of the installation's on/off settings in Tau's adapter state: off until chosen, and before the venue is up. */
	private boolean flag(String key) {
		TauAdapter app = appState();
		Boolean on = (app != null) ? app.flag(key) : null;
		return on != null && on;
	}

	private void setFlag(String key, boolean value) {
		TauAdapter app = appState();
		if (app != null) app.saveFlag(key, value);
	}

	/**
	 * How long a pause after speaking sends a spoken message, in seconds (default
	 * {@link tau.voice.Dictation#LONG_PAUSE_SECONDS}); 0: never, only "Go"
	 * or Enter sends.
	 */
	public int sendAfterPauseSeconds() {
		TauAdapter app = appState();
		Integer seconds = (app != null) ? app.sendAfterPauseSeconds() : null;
		return (seconds != null) ? seconds : tau.voice.Dictation.LONG_PAUSE_SECONDS;
	}

	public void setSendAfterPauseSeconds(int seconds) {
		TauAdapter app = appState();
		if (app != null) app.saveSendAfterPauseSeconds(seconds);
	}

	/** The wait for a silent model the owner chose, in seconds, or null while the venue's own limit stands. */
	private Integer chosenModelSilence() {
		TauAdapter app = appState();
		return (app != null) ? app.modelSilenceSeconds() : null;
	}

	/** How long the owner's agents wait for a model that sends nothing before the reply fails, in seconds. */
	public int modelSilenceSeconds() {
		Integer seconds = chosenModelSilence();
		return (seconds != null) ? seconds
			: (int) (covia.adapter.agent.AbstractLLMAdapter.DEFAULT_LLM_TIMEOUT_MS / 1000);
	}

	/** Keeps the choice for agents made from now on, and gives it to each agent the owner has and to the gods. */
	public void setModelSilenceSeconds(int seconds) {
		TauAdapter app = appState();
		EmbeddedVenue v = venue;
		String did = userDID;
		if (app == null || v == null) return;
		app.saveModelSilenceSeconds(seconds);
		ensureGods(v);
		if (did == null) return;
		Thread.ofVirtual().name("tau-model-silence").start(() -> {
			List<String> missed = applyModelSilence(v, did, seconds);
			if (missed.isEmpty()) return;
			SwingUtilities.invokeLater(() -> window.showSystemMessage(
				"Saved, but these agents kept their old limit: " + String.join(", ", missed) + "."));
		});
	}

	/** Gives every agent of {@code did}'s the wait for a silent model; the ids of those that could not take it. */
	static List<String> applyModelSilence(EmbeddedVenue v, String did, int seconds) {
		List<String> missed = new ArrayList<>();
		for (String id : EmbeddedVenue.agents(v.engine(), did)) {
			try {
				invokeOp(v.clientAs(did), "v/ops/agent/update", Maps.of("agentId", id,
					"config", tau.chat.AgentSetup.waiting(Maps.empty(), seconds)));
			} catch (Exception e) {
				log.warn("Could not change how long agent {} waits for its model: {}", id, e.toString());
				missed.add(id);
			}
		}
		return missed;
	}

	/**
	 * Moves the settings an earlier Tau kept in prefs.properties into the
	 * store, once. prefs.properties keeps only what acts before the store opens.
	 */
	private void adoptSettings(EmbeddedVenue v) {
		TauAdapter app = v.tau();
		if (app == null) return;
		adoptFlag(app, "voice.readRepliesAloud", TauAdapter.READ_ALOUD);
		adoptFlag(app, "tray.minimise", TauAdapter.MINIMISE_TO_TRAY);
		String pause = prefs.getString("voice.sendAfterPauseSeconds", null);
		if (pause != null) {
			try {
				if (app.sendAfterPauseSeconds() == null) app.saveSendAfterPauseSeconds(Integer.parseInt(pause.strip()));
			} catch (NumberFormatException e) {
				// not a number: nothing worth keeping
			}
			prefs.setString("voice.sendAfterPauseSeconds", null);
		}
		if (toolTokenWithdrawn) {
			app.saveFlag(TauAdapter.KEEP_TOOL_TOKEN, false);
			app.saveFlag(TauAdapter.KEEP_OPERATOR_TOKEN, false);
			toolTokenWithdrawn = false;
		}
		adoptKeepToolToken(prefs, app);
	}

	/** Writes the owner's "keep a login for local tools" where the MCP bridge reads it before the store opens. */
	static void mirrorKeepToolToken(Prefs prefs, boolean keep) {
		prefs.setBool(McpStartup.KEEP_TOOL_TOKEN_PREF, keep);
	}

	/**
	 * Adopts an earlier install's "keep a login for local tools" into the
	 * store, where it is decided from then on, and mirrors the store's choice
	 * back to prefs.properties for the MCP bridge, which reads it before any
	 * store is open ({@link McpStartup}).
	 */
	static void adoptKeepToolToken(Prefs prefs, TauAdapter app) {
		String value = prefs.getString(McpStartup.KEEP_TOOL_TOKEN_PREF, null);
		if (value != null && app.flag(TauAdapter.KEEP_TOOL_TOKEN) == null) {
			app.saveFlag(TauAdapter.KEEP_TOOL_TOKEN, Boolean.parseBoolean(value.strip()));
		}
		mirrorKeepToolToken(prefs, Boolean.TRUE.equals(app.flag(TauAdapter.KEEP_TOOL_TOKEN)));
	}

	private void adoptFlag(TauAdapter app, String pref, String key) {
		String value = prefs.getString(pref, null);
		if (value == null) return;
		if (app.flag(key) == null) app.saveFlag(key, Boolean.parseBoolean(value.strip()));
		prefs.setString(pref, null);
	}

	/** The data store's size, compaction request and kept originals; null when it is not a file or can't be read. */
	public StoreSpace.Report storeReport() {
		StoreSpace space = storeSpace;
		if (space == null) return null;
		try {
			return space.report();
		} catch (IOException e) {
			log.warn("Could not read the data store's size: {}", e.toString());
			return null;
		}
	}

	/** Compacts the data store the next time Tau starts, or withdraws that. */
	public void setCompactAtNextStart(boolean value) throws IOException {
		StoreSpace space = storeSpace;
		if (space != null) space.compactAtNextStart(value);
	}

	/** Deletes the originals repairs kept beside the store, once the owner has confirmed. */
	public void removeKeptOriginals() throws IOException {
		StoreSpace space = storeSpace;
		if (space != null) space.removeKeptOriginals();
	}

	/** Whether closing the window keeps Tau running in the tray (default false). */
	public boolean keepInTray() {
		return prefs.getBool("tray.keepOpen", false);
	}

	/** Whether the owner is alerted about this, on the desktop or in the window (default true). */
	public boolean alertsOn(Alerts.About about) {
		return prefs.getBool(about.pref, true);
	}

	public void setAlertsOn(Alerts.About about, boolean value) {
		prefs.setBool(about.pref, value);
	}

	public void setKeepInTray(boolean value) {
		prefs.setBool("tray.keepOpen", value);
	}

	/**
	 * Whether minimising sends the window to the tray (default false — on Windows a
	 * click on the active window's taskbar button is a minimise, so hiding on
	 * minimise made the window vanish). The tray is reached deliberately instead.
	 */
	public boolean minimiseToTray() {
		return flag(TauAdapter.MINIMISE_TO_TRAY);
	}

	public void setMinimiseToTray(boolean value) {
		setFlag(TauAdapter.MINIMISE_TO_TRAY, value);
	}

	/**
	 * Whether a user token for local tools is kept fresh in a file while
	 * Tau runs (default false). See {@link ToolToken}.
	 */
	public boolean keepToolToken() {
		return flag(TauAdapter.KEEP_TOOL_TOKEN);
	}

	public void setKeepToolToken(boolean value) {
		setFlag(TauAdapter.KEEP_TOOL_TOKEN, value);
		mirrorKeepToolToken(prefs, value);
		renewToolToken();
	}

	/**
	 * Whether a venue operator login for local tools is kept fresh in a file
	 * while Tau runs (default false), so a tool on this computer can do what
	 * the venue's own authority allows, such as relaunching Tau. See
	 * {@link ToolToken#OPERATOR}.
	 */
	public boolean keepOperatorToken() {
		return flag(TauAdapter.KEEP_OPERATOR_TOKEN);
	}

	public void setKeepOperatorToken(boolean value) {
		setFlag(TauAdapter.KEEP_OPERATOR_TOKEN, value);
		renewToolToken();
	}

	/**
	 * Whether the owner has a Tau found running at launch taken over
	 * without asking (default false). Never for {@code --unlock}: a launch
	 * nobody is sitting at leaves a running instance alone unless
	 * {@code --takeover} says otherwise.
	 */
	public boolean takeOverWithoutAsking() {
		return prefs.getBool(PREF_TAKE_OVER, false);
	}

	public void setTakeOverWithoutAsking(boolean value) {
		prefs.setBool(PREF_TAKE_OVER, value);
	}

	/** Whether to take over without asking: {@code --takeover}, or the owner's setting. */
	private boolean takeOverUnasked() {
		return takeoverAllowed || takeOverWithoutAsking();
	}

	/**
	 * Whether a launch unlocks with the remembered passphrase without waiting
	 * for Unlock (default false). Only at launch: Lock always asks.
	 */
	public boolean unlockWithoutAsking() {
		return prefs.getBool(PREF_UNLOCK, false);
	}

	public void setUnlockWithoutAsking(boolean value) {
		prefs.setBool(PREF_UNLOCK, value);
	}

	/**
	 * Whether Tau starts when the owner signs in to Windows (default false).
	 * Only with a passphrase remembered: the start unlocks with it.
	 */
	public boolean startAtSignIn() {
		return prefs.getBool(PREF_AT_SIGN_IN, false) && hasRememberedPassphrase();
	}

	/** Whether this computer has sign-in starts at all: Windows only. */
	public boolean startAtSignInOffered() {
		return signIn.offered();
	}

	/** Why starting at sign-in cannot be turned on in this launch, or null when it can. */
	public String startAtSignInUnavailable() {
		return signIn.unavailable();
	}

	/**
	 * Turns starting at sign-in on or off, and makes the entry match. If the
	 * entry cannot be made to match, the setting goes back to what it was.
	 */
	public void setStartAtSignIn(boolean value) {
		boolean before = prefs.getBool(PREF_AT_SIGN_IN, false);
		prefs.setBool(PREF_AT_SIGN_IN, value);
		if (!applyStartAtSignIn()) {
			prefs.setBool(PREF_AT_SIGN_IN, before);
			if (window != null) SwingUtilities.invokeLater(window::refreshSettings);
		}
	}

	/**
	 * Makes the sign-in entry match the setting: there, naming this build, or
	 * gone. Never throws: a registry that fails is reported, and the launch or
	 * unlock that asked goes on.
	 */
	private boolean applyStartAtSignIn() {
		String failed = signIn.tryApply(startAtSignIn());
		if (failed == null) return true;
		log.warn("Could not update the Windows sign-in entry: {}", failed);
		if (window != null) SwingUtilities.invokeLater(() -> window.showSystemMessage(
			"Couldn't change whether " + APP_NAME + " starts when you sign in: " + failed));
		return false;
	}

	/** Keeps the tool token fresh from the moment the venue is up. Once. */
	private void startToolTokens() {
		if (toolTokensStarted.compareAndSet(false, true)) {
			toolTokens.scheduleWithFixedDelay(this::refreshToolToken, 0, ToolToken.REFRESH_SECONDS, TimeUnit.SECONDS);
		}
	}

	/** {@link #refreshToolToken} now, off the calling thread; nothing once exiting. */
	private void renewToolToken() {
		try {
			toolTokens.execute(this::refreshToolToken);
		} catch (java.util.concurrent.RejectedExecutionException e) {
			// exiting: the file is already gone
		}
	}

	/** Each login for local tools fresh if the owner keeps it and the venue can sign it; otherwise none at all. */
	private void refreshToolToken() {
		refreshToolToken(ToolToken.USER, keepToolToken(), false);
		refreshToolToken(ToolToken.OPERATOR, keepOperatorToken(), true);
	}

	private void refreshToolToken(ToolToken kind, boolean keep, boolean asOperator) {
		Path home = config.home();
		try {
			String jwt = (keep && !exiting.get()) ? mintAccessToken(ToolToken.LIFETIME_SECONDS, asOperator) : null;
			if (jwt == null) kind.clear(home);
			else kind.write(home, jwt);
		} catch (Exception e) {
			log.warn("Could not write the {} for local tools: {}", kind.file(home).getFileName(), e.toString());
		}
	}

	/** {@link LAF#LIGHT} or {@link LAF#DARK}: the mode in use. */
	public String mode() {
		return LAF.mode();
	}

	/** The mode chosen: dark, light, or {@link LAF#SYSTEM} to match the operating system. */
	public String modeChoice() {
		return prefs.getString(PREF_MODE, config.theme());
	}

	/** The id of the theme in use (the chosen one for the mode, else the mode's default). */
	public String theme() {
		return LAF.current().id();
	}

	/** The accent chosen in Settings → Theme as {@code #RRGGBB}, or null for the default. */
	public String accent() {
		return LAF.accent();
	}

	/** A remembered window and layout choice ({@code ui.*} in prefs.properties), or {@code fallback}. */
	public String uiPref(String key, String fallback) {
		return prefs.getString("ui." + key, fallback);
	}

	/** Remembers a window or layout choice on this computer; null forgets it. */
	public void setUiPref(String key, String value) {
		prefs.setString("ui." + key, value);
	}

	/** Switches to light or dark — each mode keeps its own chosen theme — and remembers it. */
	public void setMode(String mode) {
		prefs.setString(PREF_MODE, mode);
		if (!LAF.SYSTEM.equalsIgnoreCase(mode)) {
			showMode(mode);
			return;
		}
		// Asking the system runs a short command, so it is asked off the event thread; a
		// mode chosen meanwhile, on the event thread, wins.
		Thread.ofVirtual().name("tau-system-appearance").start(() -> {
			String shown = LAF.effective(mode);
			SwingUtilities.invokeLater(() -> {
				if (LAF.SYSTEM.equalsIgnoreCase(prefs.getString(PREF_MODE, null))) showMode(shown);
			});
		});
	}

	/** Switches every window to {@code mode}'s chosen theme ({@link LAF#LIGHT} or {@link LAF#DARK}). */
	private void showMode(String mode) {
		applyLook(prefs.getString(themeKey(mode), LAF.defaultTheme(mode)), accent());
	}

	/** Remembers the theme as its mode's choice, switches to that mode, and switches every window to it. */
	public void setTheme(String id) {
		LAF.Choice chosen = LAF.choice(id);
		if (chosen == null) return;
		String mode = chosen.dark() ? LAF.DARK : LAF.LIGHT;
		prefs.setString(themeKey(mode), id);
		// Matching the system stays on: the theme becomes that mode's choice.
		if (!LAF.SYSTEM.equalsIgnoreCase(prefs.getString(PREF_MODE, null))) prefs.setString(PREF_MODE, mode);
		applyLook(id, accent());
	}

	/** Whether higher contrast, chosen in Settings → Theme, is in use. */
	public boolean higherContrast() {
		return LAF.higherContrast();
	}

	/** Remembers whether higher contrast is wanted and switches every window to it. */
	public void setHigherContrast(boolean on) {
		prefs.setBool(PREF_HIGHER_CONTRAST, on);
		applyLook(theme(), accent());
	}

	/** Switches every window to the theme and accent, at the remembered contrast, then lets the Theme page reflect what is now in use. */
	private void applyLook(String themeId, String accent) {
		boolean higher = prefs.getBool(PREF_HIGHER_CONTRAST, false);
		SwingUtilities.invokeLater(() -> {
			LAF.apply(themeId, accent, higher);
			if (window != null) window.refreshTheme();
		});
	}

	private static String themeKey(String mode) {
		return LAF.isLight(mode) ? PREF_THEME_LIGHT : PREF_THEME_DARK;
	}

	/** Remembers the accent (null: the default) and switches every window to it. */
	public void setAccent(String accent) {
		prefs.setString(PREF_ACCENT, accent);
		applyLook(theme(), accent);
	}

	/** Where the owner's own {@code .theme.json} files live: {@code <home>/themes}. */
	private static Path themesDir(AppConfig config) {
		return config.home().resolve("themes");
	}

	/** Opens (creating if needed) the folder for the owner's own themes. */
	public void openThemesFolder() {
		Path dir = themesDir(config);
		desktop("open the themes folder", d -> {
			try {
				Files.createDirectories(dir);
			} catch (IOException ignored) {
				// best effort; open will simply fail if it truly cannot be created
			}
			d.open(dir.toFile());
		});
	}

	/**
	 * Copies the character pack at {@code source} (its folder or a zip) into the
	 * data folder and uses it for every view made from now on; the ones already
	 * showing keep the glyph until Tau restarts.
	 */
	public tau.ui.character.CharacterArt addCharacterPack(Path source) throws IOException {
		tau.ui.character.CharacterArt art = tau.ui.character.CharacterPacks.install(source, config.home());
		if (!tau.ui.character.CharacterArt.namedElsewhere()) tau.ui.character.CharacterArt.use(art);
		log.info("Character pack added to the data folder");
		return art;
	}

	/** Force an immediate lattice value compare and refresh the transcript if it changed. */
	public void refreshNow() {
		if (!SwingUtilities.isEventDispatchThread()) {
			SwingUtilities.invokeLater(this::refreshNow);
			return;
		}
		window.refreshSessions();
		InboxBinding i = inboxBinding;
		if (i != null) i.refresh();
		if (window.isSkillsShowing()) refreshSkills();
	}

	/**
	 * Re-read the skills the current agent can discover, for the Skills
	 * screen: its skillsets and everything they reach, read in-process as the
	 * owner. The window asks on each visit and whenever what the screen follows
	 * changes while it shows.
	 */
	public void refreshSkills() {
		// One read at a time: what the Skills screen follows can change many times a second, and a change
		// that arrives during a read asks for one more when it ends.
		skillsAsked.set(true);
		if (!skillsReading.compareAndSet(false, true)) return;
		Thread t = new Thread(() -> {
			do {
				try {
					while (skillsAsked.getAndSet(false)) readSkills();
				} finally {
					skillsReading.set(false);
				}
				// Asked again between the last look and letting go: take it up, unless another read has.
			} while (skillsAsked.get() && skillsReading.compareAndSet(false, true));
		}, "tau-skills-refresh");
		t.setDaemon(true);
		try {
			t.start();
		} catch (Throwable e) {
			skillsReading.set(false); // no thread to read: the next ask must be able to try again
			throw e;
		}
	}

	private final AtomicBoolean skillsReading = new AtomicBoolean(), skillsAsked = new AtomicBoolean();

	/** Reads the current agent's skills as they stand and hands them to the Skills screen. Off the event thread. */
	private void readSkills() {
		EmbeddedVenue v = venue;
		String did = userDID;
		String aid = agentId;
		if (v == null || did == null || aid == null) return;
		ACell record = v.agentRecord(did, aid);
		List<String> skillsets = SkillIndex.skillsetsOf(record);
		List<SkillIndex.Skill> index = SkillIndex.of(v, did, record);
		String name = AgentRef.displayName(record, aid, standardAssistantId());
		java.util.Map<String, SkillIndex.Tool> tools = SkillIndex.tools(v, did, index);
		String standard = standardAssistantId();
		java.util.Map<String, List<String>> users = SkillIndex.users(v, did,
			(agent, id) -> AgentRef.displayName(agent, id, standard), skillsets, index);
		SwingUtilities.invokeLater(() -> {
			if (java.util.Objects.equals(agentId, aid)) window.setSkills(name, skillsets, index, tools, users);
		});
	}

	/** Opens General settings (once the venue is up). */
	public void openSettings() {
		if (venue == null || identity == null || vault == null) {
			SwingUtilities.invokeLater(() -> window.showSystemMessage("Settings are available once " + APP_NAME + " has started."));
			return;
		}
		SwingUtilities.invokeLater(window::showGeneralSettings);
	}

	/** Opens the Identity section of Settings. */
	public void openProfile() {
		if (venue == null || identity == null || vault == null) {
			SwingUtilities.invokeLater(() -> window.showSystemMessage("Your identity is available once " + APP_NAME + " has started."));
			return;
		}
		SwingUtilities.invokeLater(window::showProfileSettings);
	}

	/** The stored passphrase was to be deleted and could not be, so it may be out of date, until another is stored. */
	private volatile boolean storedIsStale;

	/** Whether a passphrase is currently remembered on this computer. */
	public boolean hasRememberedPassphrase() {
		return RememberedPassphrase.exists(config.home());
	}

	/**
	 * The passphrase remembered in plaintext on this computer, read afresh
	 * (null: none). A reveal that would ask for the passphrase uses this
	 * instead: it is already readable to anyone who can read the file, so
	 * asking would prove nothing. The caller wipes the array — the reveal
	 * gates do.
	 */
	public char[] rememberedPassphrase() {
		if (storedIsStale) return null; // it would fail every gate, with no way to type the new one
		return RememberedPassphrase.load(config.home());
	}

	/**
	 * Delete the remembered passphrase from this computer. Unlocking with it
	 * without asking goes too: remembering a passphrase again is not consent to
	 * that, so it is something to opt back into.
	 *
	 * @return whether the passphrase is gone; false when its file could not be deleted
	 */
	public boolean forgetRememberedPassphrase() {
		boolean gone = RememberedPassphrase.clear(config.home());
		storedIsStale = !gone;
		if (!gone) log.warn("The stored passphrase could not be deleted from {}", config.home());
		prefs.setBool(PREF_UNLOCK, false);
		if (prefs.getBool(PREF_AT_SIGN_IN, false)) {
			// Starting at sign-in unlocks with it, so it goes too.
			prefs.setBool(PREF_AT_SIGN_IN, false);
			applyStartAtSignIn();
		}
		return gone;
	}

	/** Opens the venue's own web dashboard (Settings → General → Advanced). */
	public void openDashboard() {
		EmbeddedVenue v = venue;
		if (v == null) return;
		String url = v.url();
		desktop("open the dashboard", d -> d.browse(URI.create(url)));
	}

	/**
	 * Snapshots the running store now ({@link Backups}): flushed first, so the
	 * copy holds everything saved. Returns the snapshot's folder, or null when
	 * there is no store to copy. Never on the event thread.
	 */
	public Path backUp(String reason) throws IOException {
		EmbeddedVenue v = venue;
		if (v != null) v.durable();
		Path store = storePath(config.venueConfig());
		if (store == null) return null;
		return Backups.snapshot(config.home(), store, reason);
	}

	/** Where snapshots are kept, and how many there are now. */
	public Path backupsDir() {
		return Backups.dir(config.home());
	}

	/**
	 * Which build this is, for knowing when a new one first opens the store:
	 * the version and when it was built, so two builds of one version count as
	 * different and the copy a relaunch runs counts as the same build.
	 */
	static String buildId() {
		return BuildInfo.version() + "+" + BuildInfo.built();
	}

	/** The configuration file this instance runs with. */
	public Path configFile() {
		return configPath;
	}

	public void openConfigFile() {
		desktop("open the settings file", d -> d.open(configPath.toFile()));
	}

	public void openLogsFolder() {
		openFolder("open the logs folder", config.home().resolve("logs"));
	}

	/** Opens the folder snapshots are kept in, making it when there are none yet. */
	public void openBackupsFolder() {
		openFolder("open the backups folder", backupsDir());
	}

	private void openFolder(String action, Path folder) {
		desktop(action, d -> {
			try {
				java.nio.file.Files.createDirectories(folder);
			} catch (IOException ignored) {
				// best effort; open will simply fail if it truly cannot be created
			}
			d.open(folder.toFile());
		});
	}

	@FunctionalInterface
	private interface DesktopAction {
		void run(Desktop desktop) throws Exception;
	}

	/** Desktop integration runs off the event thread (it can shell out) and never throws. */
	private void desktop(String what, DesktopAction action) {
		Thread t = new Thread(() -> {
			try {
				if (!Desktop.isDesktopSupported()) throw new UnsupportedOperationException("no desktop integration available");
				action.run(Desktop.getDesktop());
			} catch (Exception e) {
				log.warn("Could not {}: {}", what, e.toString());
				SwingUtilities.invokeLater(() -> window.showSystemMessage("Could not " + what + ": " + e.getMessage()));
			}
		}, "tau-desktop");
		t.setDaemon(true);
		t.start();
	}

	/** Takes the window and the unlock dialog off the screen for good, keeping where the window was. Event thread. */
	private void offScreen() {
		if (window != null) {
			// Quitting from the menu, a shortcut or the tray never closes the window itself.
			if (window.isShowing()) window.saveGeometry();
			window.setVisible(false);
		}
		if (unlockDialog != null) unlockDialog.dispose();
	}

	/** Ends Tau at the owner's word, unless they stay with changes they have not saved. From any thread. */
	public void quit() {
		SwingUtilities.invokeLater(() -> {
			if (window != null && !locked && !window.leaveEdits()) {
				showWindow(); // where the words are
				return;
			}
			exit();
		});
	}

	/** Stops the venue (flushing its state) and ends the process. */
	public void exit() {
		exit(0);
	}

	/** {@link #exit()}, ending with {@code status}. */
	private void exit(int status) {
		if (!exiting.compareAndSet(false, true)) return;
		toolTokens.shutdownNow(); // no refresh may write it back
		updates.close();
		ToolToken.USER.clear(config.home()); // nothing left to connect to
		ToolToken.OPERATOR.clear(config.home());
		chatBindings.begin(false);
		log.info("Exit requested");
		java.util.concurrent.CountDownLatch viewsClosed = new java.util.concurrent.CountDownLatch(1);
		SwingUtilities.invokeLater(() -> {
			try {
				if (window != null) window.closeSessions();
				InboxBinding i = inboxBinding;
				if (i != null) i.close();
				unbindOwnSkills();
				if (window != null) window.clearJobs();
				offScreen();
				if (askingAboutBackup) for (java.awt.Window w : java.awt.Window.getWindows()) {
					if (w instanceof java.awt.Dialog d && d.isModal()) d.dispose(); // the launch waits for its answer
				}
				if (tray != null) tray.remove();
			} finally {
				viewsClosed.countDown();
			}
		});
		Thread t = new Thread(() -> {
			try {
				// The views stop reading the lattice before the venue closes its store;
				// a stuck event thread delays the close only so long.
				viewsClosed.await(5, java.util.concurrent.TimeUnit.SECONDS);
				closeVenue();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				closeVenue();
			} finally {
				System.exit(status);
			}
		}, "tau-exit");
		t.setDaemon(true);
		t.start();
	}

	private void closeVenue() {
		// A launch in progress owns the store: let it finish (or fail) first, or
		// the process ends with the store open and the next launch must repair it.
		// Not when the launch thread itself is exiting — it would wait on itself.
		CountDownLatch launch = launching;
		if (launch != null && launchThread != Thread.currentThread()) {
			try {
				if (!launch.await(60, TimeUnit.SECONDS)) log.warn("Exiting while the venue is still launching");
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
		tau.connections.signin.SignInKeeper k = connectionSignIns;
		connectionSignIns = null;
		if (k != null) k.close();
		EmbeddedVenue v = venue;
		if (v == null) return;
		try {
			v.close();
			log.info("Venue closed");
		} catch (Exception e) {
			log.warn("Venue close failed", e);
		}
	}
}
