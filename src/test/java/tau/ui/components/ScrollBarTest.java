package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Point;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import org.junit.jupiter.api.Test;

import tau.ui.ChangesLook;
import tau.ui.LAF;
import tau.ui.OnEventThread;

/** A list longer than its screen shows a scrollbar that can be seen: on Tau's themes, FlatLaf's and two of the IntelliJ pack's. */
@ChangesLook
@OnEventThread
class ScrollBarTest {

	private static final List<String> THEMES = List.of(LAF.TAU_DARK, LAF.TAU_LIGHT, LAF.FLAT_DARK, LAF.FLAT_LIGHT,
		"flat-darcula", "flat-intellij", "ij:FlatNordIJTheme", "ij:FlatArcDarkIJTheme", "ij:FlatMonokaiProIJTheme");

	/** Rounding a colour to whole steps can cost a hair of its contrast. */
	private static final double ENOUGH = Theme.NON_TEXT_CONTRAST - 0.01;

	@Test
	void theThumbShowsOnEveryGround() {
		List<String> failures = new ArrayList<>();
		for (String theme : THEMES) {
			LAF.init(theme, null, null, false, null);
			for (String key : List.of("ScrollBar.thumb", "ScrollBar.hoverThumbColor", "ScrollBar.pressedThumbColor")) {
				Color thumb = UIManager.getColor(key);
				for (Color ground : List.of(Theme.panel(), Theme.surface(), Theme.card(), Theme.chrome(), Theme.sidebar())) {
					double c = (thumb == null || thumb.getAlpha() < 255) ? 1 : Theme.contrast(thumb, ground);
					if (c < ENOUGH) failures.add(String.format("%s %s only %.2f:1", theme, key, c));
				}
			}
			double rest = Theme.contrast(UIManager.getColor("ScrollBar.thumb"), Theme.panel());
			double hover = Theme.contrast(UIManager.getColor("ScrollBar.hoverThumbColor"), Theme.panel());
			double pressed = Theme.contrast(UIManager.getColor("ScrollBar.pressedThumbColor"), Theme.panel());
			if (!(rest < hover && hover < pressed)) failures.add(theme + " is not stronger under the pointer and dragged");
		}
		assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
	}

	/** Painted, not only named: a long table in a plain scroll pane, as the Record is. */
	@Test
	void aLongTablePaintsItsThumb() {
		for (String theme : List.of(LAF.TAU_DARK, LAF.TAU_LIGHT)) {
			LAF.init(theme, null, null, false, null);
			JScrollPane scroll = new JScrollPane(new JTable(5000, 3));
			JPanel screen = new JPanel(new BorderLayout());
			screen.add(scroll);
			screen.setSize(500, 400);
			screen.doLayout();
			scroll.doLayout();
			JScrollBar bar = scroll.getVerticalScrollBar();
			bar.doLayout();
			assertTrue(bar.isVisible());
			BufferedImage image = new BufferedImage(500, 400, BufferedImage.TYPE_INT_RGB);
			screen.paint(image.getGraphics());
			Point at = SwingUtilities.convertPoint(bar, bar.getWidth() / 2, 0, screen);
			// The thumb is at the top of the bar, and only trough at its end.
			Color thumb = new Color(image.getRGB(at.x, at.y + 12));
			Color trough = new Color(image.getRGB(at.x, at.y + bar.getHeight() - 12));
			assertTrue(Theme.contrast(thumb, trough) >= ENOUGH, theme + " paints the thumb at " + Theme.contrast(thumb, trough) + ":1");
		}
	}
}
