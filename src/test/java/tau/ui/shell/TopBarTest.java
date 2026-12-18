package tau.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;
import tau.ui.components.BackButton;
import tau.ui.components.Breadcrumbs;
import tau.ui.components.ScreenBar;
import tau.ui.nav.NavPage;
import tau.ui.nav.NavPoint;
import tau.ui.nav.Navigator;

/**
 * Where things stand on the window's one top line and on a screen's own bar:
 * each keeps to its edge, whatever the width and however deep the place.
 */
@ReadsLook
@OnEventThread
class TopBarTest {

	private static final int HEIGHT = 44;

	private final List<Component> menuFrom = new ArrayList<>();
	private final TopBar bar = new TopBar(new TopBar.Host() {
		@Override public void showIdentityMenu(Component from) { menuFrom.add(from); }
		@Override public void copyLocalAddress() { }
		@Override public void openInbox() { }
		@Override public void openPalette() { }
	});
	private final JPanel window = new JPanel(new BorderLayout());
	private final Navigator nav = new Navigator(new Deep());

	TopBarTest() {
		nav.install(window);
		window.add(bar, BorderLayout.NORTH);
		for (Component c : all(bar)) if (c instanceof Breadcrumbs || c instanceof BackButton) c.addNotify();
		bar.setActing("Ada", false);
		bar.setWaiting(3);
		bar.setSearchKey("Ctrl+K");
	}

	@Test
	void theBreadcrumbsStartWhereTheContentDoesAndReadFromTheLeft() {
		for (int sidebar : new int[] { ShellLayout.RAIL, ShellLayout.RAIL_ICONS }) {
			for (int width : new int[] { 800, 1200, 2400 }) {
				layOut(sidebar, width);
				Rectangle back = at(one(BackButton.class)), crumbs = at(one(Breadcrumbs.class));
				assertTrue(back.x >= sidebar && back.x < sidebar + 16, "Back stands over the content's edge: " + back);
				assertTrue(crumbs.x >= back.x + back.width && crumbs.x < back.x + back.width + 16, "the breadcrumbs follow it: " + crumbs);
				assertEquals(0, one(Breadcrumbs.class).getComponent(0).getX(), "and start at their own left edge at " + width);
			}
		}
	}

	@Test
	void theIdentityMenuIsInTheCornerAtEveryWidth() {
		for (int width : new int[] { 800, 1200, 2400 }) {
			layOut(ShellLayout.RAIL, width);
			JButton who = identity();
			Rectangle r = at(who);
			assertTrue(r.x + r.width <= width && r.x + r.width > width - 16, "in the corner: " + r);
			assertEquals("Ada", who.getText());
			who.doClick(0);
			assertEquals(who, menuFrom.getLast());
		}
	}

	@Test
	void aDeepPlaceWithLongNamesGivesWayToTheRest() {
		nav.go(NavPoint.of("a place with a rather long name").to("a folder with a rather long name")
			.to("another folder with a rather long name").to("one more folder with a rather long name")
			.to("the folder with the longest name of any of them here"));
		assertEquals(9, one(Breadcrumbs.class).getComponentCount(),
			"two levels, the ellipsis and the one it is in, each with its chevron, then the page");
		for (int width : new int[] { 800, 1200 }) {
			layOut(ShellLayout.RAIL_ICONS, width);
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

	private void layOut(int sidebar, int width) {
		bar.fit(sidebar, width);
		window.setSize(width, HEIGHT);
		bar.setBounds(0, 0, width, HEIGHT);
		bar.doLayout();
		one(Breadcrumbs.class).doLayout();
	}

	private JButton identity() {
		return (JButton) bar.getComponent(bar.getComponentCount() - 1);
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
		private String at;
		private Deep inside;

		@Override public String at() { return at == null ? "home" : at; }
		@Override public void open(String step) {
			if (step != null && !step.equals(at)) inside = new Deep();
			at = step;
		}
		@Override public String name(String step) { return step; }
		@Override public List<String> steps() { return List.of(); }
		@Override public NavPage inside(String step) { return step.equals(at) ? inside : null; }
	}
}
