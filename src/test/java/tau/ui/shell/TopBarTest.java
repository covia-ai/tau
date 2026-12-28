package tau.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Rectangle;
import java.awt.event.ContainerAdapter;
import java.awt.event.ContainerEvent;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

import javax.swing.AbstractButton;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRootPane;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

import com.formdev.flatlaf.FlatClientProperties;
import tau.ui.ChangesLook;
import tau.ui.LAF;
import tau.ui.OnEventThread;
import tau.ui.components.Breadcrumbs;
import tau.ui.components.HistoryButton;
import tau.ui.components.ScreenBar;
import tau.ui.nav.NavPage;
import tau.ui.nav.NavPoint;
import tau.ui.nav.Navigator;

/**
 * Where things stand on the window's one top line and on a screen's own bar:
 * each keeps to its edge, whatever the width and however deep the place.
 */
@ChangesLook
@OnEventThread
class TopBarTest {

	private static final int HEIGHT = 44;
	private static final NavPoint HOME = NavPoint.of(NavPoint.HOME);

	{
		LAF.init(LAF.TAU_DARK, null, null, false, null); // Tau's own sizes and fonts, before anything is built
	}

	private final List<Component> menuFrom = new ArrayList<>();
	private final TopBar bar = new TopBar(new TopBar.Host() {
		@Override public void showIdentityMenu(Component from) { menuFrom.add(from); }
		@Override public void goHome() { nav.go(HOME); }
		@Override public void openInbox() { }
		@Override public void openPalette() { }
	});
	private final JPanel window = new JPanel(new BorderLayout());
	private final Navigator nav = new Navigator(new Deep(NavPoint.HOME));

	TopBarTest() {
		nav.install(window);
		window.add(bar, BorderLayout.NORTH);
		for (Component c : all(bar)) if (c instanceof Breadcrumbs || c instanceof HistoryButton) c.addNotify();
		bar.setActing("Ada", false);
		bar.setWaiting(3);
		bar.setSearchKey("Ctrl+K");
	}

	@Test
	void aNameIsNeverReadAsMarkup() {
		bar.setActing("<html><b>Mike", false);
		JButton acting = named(bar, "Identity menu: acting as <html><b>Mike");
		assertEquals("<html><b>Mike", acting.getText());
		assertEquals(null, acting.getClientProperty(javax.swing.plaf.basic.BasicHTML.propertyKey));
	}

	private static JButton named(Container in, String name) {
		for (Component c : in.getComponents()) {
			if (c instanceof JButton b && name.equals(b.getAccessibleContext().getAccessibleName())) return b;
		}
		throw new AssertionError("No button " + name);
	}

	@Test
	void theBreadcrumbsAreOnePathFromTheLeftInOneFont() {
		nav.go(NavPoint.of("jobs").to("a job"));
		for (int width : new int[] { 800, 1200, 2400 }) {
			layOut(width);
			Component[] parts = one(Breadcrumbs.class).getComponents();
			assertTrue(at(parts[0]).x < 16, "the root is at the left edge at " + width);
			for (int i = 1; i < parts.length; i++) {
				int gap = parts[i].getX() - (parts[i - 1].getX() + parts[i - 1].getWidth());
				assertTrue(gap >= -1 && gap < 8, "each follows the one before at " + width + ": " + gap);
			}
			Component jobs = parts[2], job = parts[4];
			assertEquals(jobs.getFont(), job.getFont(), "a level and the open page look alike");
			assertEquals(baseline(jobs), baseline(job), 1, "and stand on one line");
		}
	}

	@Test
	void homeIsTheRootAloneAndTheRootLeadsThere() {
		nav.go(HOME);
		assertEquals(1, one(Breadcrumbs.class).getComponentCount());
		nav.go(NavPoint.of("jobs"));
		((AbstractButton) one(Breadcrumbs.class).getComponent(0)).doClick(0);
		assertEquals(HOME, nav.current());
	}

	@Test
	void pressingHomeAndHoveringAgainKeepsTheRootAttachedAndHistoryUsable() {
		NavPoint jobs = NavPoint.of("jobs");
		nav.go(jobs);
		layOut(1200);
		Breadcrumbs path = one(Breadcrumbs.class);
		AbstractButton home = (AbstractButton) path.getComponent(0);
		List<Component> removed = new ArrayList<>();
		path.addContainerListener(new ContainerAdapter() {
			@Override public void componentRemoved(ContainerEvent e) { removed.add(e.getChild()); }
		});
		List<NavPoint> visited = new ArrayList<>();
		nav.addListener(() -> visited.add(nav.current()));
		mouse(home, MouseEvent.MOUSE_ENTERED);
		assertTrue(home.getModel().isRollover());
		mouse(home, MouseEvent.MOUSE_PRESSED);
		assertEquals(HOME, nav.current());
		assertFalse(removed.contains(home), "Home must stay under the pointer until release");
		mouse(home, MouseEvent.MOUSE_RELEASED);
		mouse(home, MouseEvent.MOUSE_EXITED);
		mouse(home, MouseEvent.MOUSE_ENTERED);
		layOut(1200);
		assertEquals(List.of(HOME), visited);
		assertSame(home, path.getComponent(0));
		assertTrue(home.isDisplayable() && home.isVisible() && home.getWidth() > 0);
		assertFalse(home.getModel().isPressed());
		one(HistoryButton.class).doClick(0);
		assertEquals(jobs, nav.current());
		assertTrue(nav.forward());
		assertEquals(HOME, nav.current());
		assertFalse(removed.contains(home));
	}

	private static void mouse(Component c, int id) {
		int modifiers = id == MouseEvent.MOUSE_PRESSED ? MouseEvent.BUTTON1_DOWN_MASK : 0;
		boolean click = id == MouseEvent.MOUSE_PRESSED || id == MouseEvent.MOUSE_RELEASED;
		c.dispatchEvent(new MouseEvent(c, id, System.currentTimeMillis(), modifiers, 4, 4, 4, 4, click ? 1 : 0,
			false, click ? MouseEvent.BUTTON1 : MouseEvent.NOBUTTON));
	}

	@Test
	void theTopLineAndItsControlsStayPutOnReturningHome() {
		for (int width : new int[] { 720, 1200 }) {
			bar.fit(width);
			window.setSize(width, 600);
			nav.go(NavPoint.of("settings", "connections", "platforms"));
			layoutWindow();
			Rectangle strip = bar.getBounds();
			Rectangle root = at(one(Breadcrumbs.class).getComponent(0));
			Rectangle back = at(one(HistoryButton.class));
			assertTrue(strip.height > 0 && root.width > 0 && back.width > 0);
			nav.go(HOME);
			layoutWindow();
			assertEquals(strip, bar.getBounds());
			assertEquals(root, at(one(Breadcrumbs.class).getComponent(0)));
			assertEquals(back, at(one(HistoryButton.class)));
		}
	}

	private void layoutWindow() {
		window.doLayout();
		bar.doLayout();
		one(Breadcrumbs.class).doLayout();
	}

	@Test
	void thePathKeepsItsButtonsWhenThePageSettlesOrALevelOpensAndCloses() {
		NavPoint jobs = NavPoint.of("jobs");
		nav.go(jobs);
		Breadcrumbs path = one(Breadcrumbs.class);
		AbstractButton parent = (AbstractButton) path.getComponent(2);
		nav.go(jobs.to("a job"));
		assertSame(parent, path.getComponent(2));
		Navigator.settled(path);
		assertSame(parent, path.getComponent(2));
		parent.doClick(0);
		assertSame(parent, path.getComponent(2));
		assertEquals(jobs, nav.current());
	}

	@Test
	void backAndForwardStandTogetherApartFromThePath() {
		layOut(1200);
		List<Component> history = all(bar).stream().filter(HistoryButton.class::isInstance).toList();
		Rectangle back = at(history.get(0)), forward = at(history.get(1)), crumbs = at(one(Breadcrumbs.class));
		assertTrue(back.x >= crumbs.x + crumbs.width && crumbs.width > 400, "past all the room the path has: " + back);
		assertTrue(forward.x >= back.x + back.width && forward.x < back.x + back.width + 8, "side by side: " + forward);
	}

	@Test
	void theIdentityMenuIsInTheCornerAtEveryWidth() {
		for (int width : new int[] { 800, 1200, 2400 }) {
			layOut(width);
			JButton who = identity();
			Rectangle r = at(who);
			assertTrue(r.x + r.width <= width && r.x + r.width > width - 16, "in the corner: " + r);
			assertEquals("Ada", who.getText());
			who.doClick(0);
			assertEquals(who, menuFrom.getLast());
		}
	}

	@Test
	@DisabledOnOs(OS.MAC) // FlatLaf only measures the left-hand Mac placeholder there.
	void titleBarKeepsTheWindowButtonsClear() {
		JRootPane root = new JRootPane();
		root.setContentPane(window);
		JButton who = identity();
		bar.setActing("A long account name that shares the header with a waiting count", true);
		bar.reserveWindowButtons();
		Component buttons = bar.getComponent(bar.getComponentCount() - 1);
		buttons.addNotify();
		try {
			for (int width : new int[] { 720, 1000, 1200 }) {
				int reserved = 138;
				root.putClientProperty(FlatClientProperties.FULL_WINDOW_CONTENT_BUTTONS_BOUNDS,
					new Rectangle(width - reserved, 0, reserved, 32));
				for (NavPoint place : List.of(HOME, NavPoint.of("settings").to("connections").to("mcp-servers"))) {
					nav.go(place);
					bar.invalidate(); // No displayable window to propagate the changed path's size.
					layOut(width);
					assertEquals(reserved, buttons.getWidth());
					assertTrue(who.getWidth() > 0 && who.getX() + who.getWidth() <= width - reserved);
					Breadcrumbs path = one(Breadcrumbs.class);
					Component home = path.getComponent(0);
					assertTrue(path.getWidth() >= home.getPreferredSize().width);
					assertEquals(home.getPreferredSize().width, home.getWidth(), 1);
					if (place.equals(HOME)) continue;
					Component page = path.getComponent(path.getComponentCount() - 1);
					assertTrue(page.getWidth() > 40, "page at " + width + " in " + place + ": " + page.getBounds());
					assertTrue(page.getX() + page.getWidth() <= path.getWidth(), "end of " + place + " at " + width);
				}
			}
		} finally {
			buttons.removeNotify();
		}
	}

	@Test
	void aDeepPlaceWithLongNamesGivesWayToTheRest() {
		nav.go(NavPoint.of("a place with a rather long name").to("a folder with a rather long name")
			.to("another folder with a rather long name").to("one more folder with a rather long name")
			.to("the folder with the longest name of any of them here"));
		for (int width : new int[] { 800, 1200 }) {
			layOut(width);
			assertEquals(11, one(Breadcrumbs.class).getComponentCount(),
				"the root, two levels, the ellipsis and the one it is in, and the page, a chevron before each but the root");
			int from = at(one(Breadcrumbs.class)).x;
			Rectangle crumbs = at(one(Breadcrumbs.class));
			for (Component c : one(Breadcrumbs.class).getComponents()) {
				assertTrue(at(c).x >= from && at(c).x + at(c).width <= crumbs.x + crumbs.width, "inside the breadcrumbs: " + at(c));
			}
			for (Component c : bar.getComponents()) {
				if (!c.isVisible() || c instanceof Breadcrumbs) continue;
				assertTrue(c.getWidth() >= c.getPreferredSize().width, "nothing beside them is squeezed at " + width + ": " + c);
				assertTrue(c.getX() + c.getWidth() <= width, "or pushed off the line");
			}
		}
	}

	@Test
	void theOpenPagesNameIsCutShortBeforeTheLevelsAboveIt() {
		nav.go(NavPoint.of("Jobs").to("a job whose title goes on and on ".repeat(12)));
		layOut(1200);
		Component jobs = one(Breadcrumbs.class).getComponent(2), title = one(Breadcrumbs.class).getComponent(4);
		assertEquals(jobs.getPreferredSize().width, jobs.getWidth());
		assertTrue(title.getWidth() < title.getPreferredSize().width);
		assertEquals(one(Breadcrumbs.class).getWidth(), title.getX() + title.getWidth(), 1, "the title takes all the room there is");
	}

	@Test
	void goingFurtherInAddsToTheEndAndChangesNothingBeforeIt() {
		for (double scale : new double[] { 1, 1.25, 1.5, 2 }) {
			for (String next : List.of("a job", "a job whose title goes on and on ".repeat(12))) {
				nav.go(NavPoint.of("Jobs"));
				layOut(1200);
				Component jobs = one(Breadcrumbs.class).getComponent(2);
				int end = jobs.getX() + jobs.getWidth();
				java.awt.image.BufferedImage before = painted(end, scale);
				nav.go(NavPoint.of("Jobs").to(next));
				layOut(1200);
				assertEquals(5, one(Breadcrumbs.class).getComponentCount(), "the root, then two names with their chevrons");
				assertEquals(0, differing(before, painted(end, scale)), "pixels changed at " + scale);
			}
		}
	}

	@Test
	void everyLevelOfADeepPlaceShowsWhereThereIsRoom() {
		NavPoint place = NavPoint.of("Files");
		Breadcrumbs crumbs = one(Breadcrumbs.class);
		int end = 0;
		java.awt.image.BufferedImage before = null;
		for (String next : List.of("one", "two", "three", "four", "five", "six", "a name that goes on and on ".repeat(20))) {
			place = place.to(next);
			nav.go(place);
			layOut(1600);
			if (before != null) assertEquals(0, differing(before, painted(end, 1)), "what was there changed on going into " + next);
			Component last = crumbs.getComponent(crumbs.getComponentCount() - 1);
			end = last.getX() + last.getWidth();
			before = painted(end, 1);
		}
		assertEquals(1 + 2 * 8, crumbs.getComponentCount(), "the root, then every name with its chevron");
		layOut(700);
		assertTrue(crumbs.getComponentCount() < 1 + 2 * 8, "the middle goes when the window narrows");
		List<Component> narrow = List.of(crumbs.getComponents());
		layOut(700);
		assertEquals(narrow, List.of(crumbs.getComponents()), "an unchanged width keeps the same buttons");
		layOut(1600);
		assertEquals(1 + 2 * 8, crumbs.getComponentCount(), "and comes back with the room");
	}

	/** The breadcrumbs' first {@code width} points as a screen scaled by {@code scale} shows them. */
	private java.awt.image.BufferedImage painted(int width, double scale) {
		Breadcrumbs crumbs = one(Breadcrumbs.class);
		java.awt.image.BufferedImage image = new java.awt.image.BufferedImage((int) (width * scale),
			(int) Math.ceil(crumbs.getHeight() * scale), java.awt.image.BufferedImage.TYPE_INT_ARGB);
		java.awt.Graphics2D g = image.createGraphics();
		try {
			g.scale(scale, scale);
			crumbs.paint(g);
		} finally {
			g.dispose();
		}
		return image;
	}

	private static int differing(java.awt.image.BufferedImage a, java.awt.image.BufferedImage b) {
		int[] before = a.getRGB(0, 0, a.getWidth(), a.getHeight(), null, 0, a.getWidth());
		int[] after = b.getRGB(0, 0, b.getWidth(), b.getHeight(), null, 0, b.getWidth());
		assertTrue(java.util.Arrays.stream(before).distinct().count() > 2, "something was drawn");
		int n = 0;
		for (int i = 0; i < before.length; i++) if (before[i] != after[i]) n++;
		return n;
	}

	@Test
	void aScreensBarKeepsEachSideToItsEdgeAndGoesWhenEmpty() {
		ScreenBar screen = new ScreenBar();
		JLabel detail = new JLabel("detail");
		JButton action = new JButton("action");
		screen.detail(detail);
		assertTrue(screen.getPreferredSize().height > 0);
		detail.setVisible(false);
		assertEquals(0, screen.getPreferredSize().height, "nothing on view, no room taken");
		detail.setVisible(true);
		screen.action(action);
		screen.setSize(1600, screen.getPreferredSize().height);
		screen.doLayout();
		assertTrue(detail.getX() < 32, "the detail is at the left: " + detail.getX());
		assertTrue(action.getX() + action.getWidth() > 1600 - 32, "the action is at the right");
	}

	@Test
	void aNameWithRoomIsNeverCutShortOnAScaledScreen() {
		List<String> cut = new ArrayList<>();
		for (String page : List.of("jobs", "Jobs", "Rooms", "Inbox", "Settings", "Files", "Vault", "Record", "Skills", "Peers")) {
			nav.go(NavPoint.of("Jobs").to(page));
			layOut(1200);
			for (Component c : one(Breadcrumbs.class).getComponents()) {
				for (double scale : new double[] { 1, 1.25, 1.5, 1.75, 2 }) {
					String shown = drawn((javax.swing.JComponent) c, scale);
					if (shown.endsWith("...")) cut.add(page + " at " + scale + ": " + shown);
				}
			}
		}
		assertEquals(List.of(), cut);
	}

	/** The text {@code c} would draw on a screen scaled by {@code scale}, cut short as Swing cuts it. */
	private static String drawn(javax.swing.JComponent c, double scale) {
		String text = (c instanceof JLabel l) ? l.getText() : (c instanceof AbstractButton b) ? b.getText() : null;
		if (text == null || text.isEmpty()) return "";
		java.awt.Graphics2D g = new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB).createGraphics();
		try {
			g.scale(scale, scale);
			java.awt.Insets in = c.getInsets();
			Rectangle view = new Rectangle(in.left, in.top, c.getWidth() - in.left - in.right, c.getHeight() - in.top - in.bottom);
			return SwingUtilities.layoutCompoundLabel(c, g.getFontMetrics(c.getFont()), text, null, javax.swing.SwingConstants.CENTER,
				javax.swing.SwingConstants.LEADING, javax.swing.SwingConstants.CENTER, javax.swing.SwingConstants.TRAILING, view,
				new Rectangle(), new Rectangle(), 0);
		} finally {
			g.dispose();
		}
	}

	private void layOut(int width) {
		bar.fit(width);
		window.setSize(width, HEIGHT);
		bar.setBounds(0, 0, width, HEIGHT);
		bar.doLayout();
		one(Breadcrumbs.class).doLayout();
	}

	private JButton identity() {
		return (JButton) bar.getComponent(bar.getComponentCount() - 1);
	}

	private int baseline(Component c) {
		return at(c).y + c.getBaseline(c.getWidth(), c.getHeight());
	}

	private Rectangle at(Component c) {
		return SwingUtilities.convertRectangle(c.getParent(), c.getBounds(), bar);
	}

	private <T extends Component> T one(Class<T> type) {
		return all(bar).stream().filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
	}

	private static List<Component> all(Container root) {
		List<Component> out = new ArrayList<>();
		for (Component c : root.getComponents()) {
			out.add(c);
			if (c instanceof Container k) out.addAll(all(k));
		}
		return out;
	}

	/** Places inside places, each shown by its step. */
	private static final class Deep implements NavPage {
		private final String closed;
		private String at;
		private Deep inside;

		/** Pages that show {@code closed} until one is opened: home in the window, nothing inside a place. */
		Deep(String closed) {
			this.closed = closed;
		}

		@Override public String at() { return at == null ? closed : at; }
		@Override public void open(String step) {
			if (step != null && !step.equals(at)) inside = new Deep(null);
			at = step;
		}
		@Override public String name(String step) { return step; }
		@Override public List<String> steps() { return List.of(); }
		@Override public NavPage inside(String step) { return step.equals(at) ? inside : null; }
	}
}
