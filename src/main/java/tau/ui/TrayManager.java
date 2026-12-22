package tau.ui;

import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

import javax.swing.SwingUtilities;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tau.Tau;

/**
 * Tau's system-tray presence: the icon the window minimises to, with a
 * Show / Open venue / Exit menu. Clicking the icon brings the window back.
 *
 * <p>Best-effort, as in Covia's own venue tray: on a headless JVM, an
 * unsupported desktop, or under {@code TAU_NO_TRAY=1}, {@link #install}
 * returns null and the window simply behaves as a normal window (minimise
 * minimises, close exits). A tray failure must never take the app down.
 */
public final class TrayManager {

	private static final Logger log = LoggerFactory.getLogger(TrayManager.class);

	/** How long after a balloon a click is taken to be on it. */
	private static final long BALLOON_MILLIS = 60_000;

	/** Windows caps tray tooltips at 127 chars. */
	private static final int TOOLTIP_MAX = 127;

	private final TrayIcon icon;
	private final int px;
	private boolean hiddenNoticeShown;
	private boolean pending;
	/** What the last balloon opens, and until when a click on it counts as one on that balloon. */
	private Runnable opens;
	private long opensUntil;

	private TrayManager(TrayIcon icon, int px) {
		this.icon = icon;
		this.px = px;
	}

	/** Adds the tray icon. Runs on the event thread. Returns null when there is no usable tray. */
	public static TrayManager install(Tau app) {
		if ("1".equals(System.getenv("TAU_NO_TRAY"))) return null;
		try {
			if (GraphicsEnvironment.isHeadless() || !SystemTray.isSupported()) {
				log.info("System tray not available; running as a plain window");
				return null;
			}
			PopupMenu menu = new PopupMenu();
			MenuItem show = new MenuItem("Show " + Tau.APP_NAME);
			show.addActionListener(e -> app.showWindow());
			menu.add(show);
			MenuItem open = new MenuItem("Open dashboard in browser");
			open.addActionListener(e -> app.openDashboard());
			menu.add(open);
			menu.addSeparator();
			MenuItem exit = new MenuItem("Exit");
			exit.addActionListener(e -> app.exit());
			menu.add(exit);

			SystemTray tray = SystemTray.getSystemTray();
			Dimension size = tray.getTrayIconSize();
			int px = (size != null && size.width > 0) ? size.width : 16;
			TrayIcon icon = new TrayIcon(image(px, false), Tau.APP_NAME, menu);
			// The tray ACTION (double-click on Windows, Enter when focused) and a
			// plain left click both mean "get me back to the window".
			// AWT reports a click on a balloon as the same action, so just after one it opens what it told of.
			TrayManager manager = new TrayManager(icon, px);
			icon.addActionListener(e -> {
				if (!manager.open()) app.showWindow();
			});
			icon.addMouseListener(new MouseAdapter() {
				@Override
				public void mouseClicked(MouseEvent e) {
					if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 1) app.showWindow();
				}
			});
			tray.add(icon);
			log.info("Tray icon installed");
			return manager;
		} catch (Throwable t) {
			// AWT can fail in exotic ways (missing native libs, odd DEs) — never fatal.
			log.warn("System tray unavailable: {}", t.toString());
			return null;
		}
	}

	/**
	 * The tray's image: on macOS the black τ as a template, which the menu bar
	 * tints for a light or dark bar (AWT honours it with
	 * {@code apple.awt.enableTemplateImages}, set at start-up); elsewhere the app
	 * icon in full colour, as notification areas expect.
	 */
	static java.awt.Image image(int px, boolean waiting) {
		if (MAC) return Icons.template(px, waiting);
		return waiting ? Icons.marked(px) : Icons.icon(px);
	}

	private static final boolean MAC = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("mac");

	/** Hover text, clamped to the platform limit. */
	public void setTooltip(String text) {
		icon.setToolTip(text.length() <= TOOLTIP_MAX ? text : text.substring(0, TOOLTIP_MAX - 1) + "…");
	}

	/** Marks the icon while something waits for the owner's decision, and clears it after. */
	public void setPending(boolean waiting) {
		if (waiting == pending) return;
		pending = waiting;
		try {
			icon.setImage(image(px, waiting));
		} catch (Exception e) {
			// the mark is decoration
		}
	}

	/** Called when the window is hidden to the tray; shows a one-time hint. */
	public void notifyHidden() {
		if (hiddenNoticeShown) return;
		hiddenNoticeShown = true;
		try {
			icon.displayMessage(Tau.APP_NAME,
				"Still running in the tray. Click the icon to reopen; use Exit to stop " + Tau.APP_NAME + " and your agents.",
				TrayIcon.MessageType.INFO);
		} catch (Exception e) {
			// balloons are decoration
		}
	}

	/** As {@link #notify(String, String)}, with {@code open} run when the owner clicks it. */
	public void notify(String title, String text, Runnable open) {
		opens = open;
		opensUntil = System.currentTimeMillis() + BALLOON_MILLIS;
		notify(title, text);
	}

	/** Opens what the last balloon told of, once, if that was a moment ago. */
	private boolean open() {
		Runnable run = opens;
		opens = null;
		if (run == null || System.currentTimeMillis() > opensUntil) return false;
		run.run();
		return true;
	}

	/** A balloon from the tray icon — decoration, never fatal. */
	public void notify(String title, String text) {
		try {
			icon.displayMessage(title, text, TrayIcon.MessageType.INFO);
		} catch (Exception e) {
			// balloons are decoration
		}
	}

	public void remove() {
		try {
			SystemTray.getSystemTray().remove(icon);
		} catch (Throwable t) {
			// already gone, or the tray went away
		}
	}
}
