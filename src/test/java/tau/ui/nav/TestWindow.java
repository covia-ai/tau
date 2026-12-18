package tau.ui.nav;

import java.awt.BorderLayout;
import java.util.List;

import javax.swing.JComponent;
import javax.swing.JPanel;

/** A window of two places for a test: home, with nothing inside it, and the screen under test. */
@SuppressWarnings("serial")
public final class TestWindow extends JPanel implements NavPage {

	public static final NavPoint HOME = NavPoint.of(NavPoint.HOME);

	public final NavPoint place;
	public final Navigator nav;
	private final NavPage page;
	private String at = NavPoint.HOME;

	/** A window whose place {@code step} is {@code screen}, open on home. */
	public <S extends JComponent & NavPage> TestWindow(String step, S screen) {
		super(new BorderLayout());
		this.place = NavPoint.of(step);
		this.page = screen;
		add(screen);
		nav = new Navigator(this);
		nav.install(this);
	}

	/** The breadcrumbs, as a header would read them. */
	public List<String> names() {
		return nav.trail().stream().map(Crumb::name).toList();
	}

	@Override
	public String at() {
		return at;
	}

	@Override
	public void open(String step) {
		at = (step == null) ? NavPoint.HOME : step;
	}

	@Override
	public String name(String step) {
		return step;
	}

	@Override
	public NavPage inside(String step) {
		return place.place().equals(step) ? page : null;
	}
}
