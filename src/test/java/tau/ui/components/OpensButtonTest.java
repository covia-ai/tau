package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;

import javax.swing.JButton;

import org.junit.jupiter.api.Test;

import tau.ui.ChangesLook;
import tau.ui.LAF;
import tau.ui.OnEventThread;

/** A button that opens a choice shows the arrow every drop-down has, in room of its own, so it doesn't read as a label. */
@ChangesLook
@OnEventThread
class OpensButtonTest {

	@Test
	void theArrowHasRoomAndIsDrawnInBothThemes() {
		for (String theme : java.util.List.of(LAF.TAU_DARK, LAF.TAU_LIGHT)) {
			LAF.init(theme, null, null, false, null);
			JButton plain = Buttons.toolbar();
			JButton opens = Buttons.opens();
			plain.setText("Claude Sonnet 5.6");
			opens.setText("Claude Sonnet 5.6");
			int room = opens.getPreferredSize().width - plain.getPreferredSize().width;
			assertTrue(room >= 12, theme + ": " + room);
			assertEquals(plain.getPreferredSize().height, opens.getPreferredSize().height);
			opens.setSize(opens.getPreferredSize());
			BufferedImage image = new BufferedImage(opens.getWidth(), opens.getHeight(), BufferedImage.TYPE_INT_ARGB);
			opens.paint(image.createGraphics());
			boolean drawn = false;
			for (int x = opens.getWidth() - room; x < opens.getWidth(); x++) {
				for (int y = 0; y < opens.getHeight(); y++) drawn |= (image.getRGB(x, y) >>> 24) > 100;
			}
			assertTrue(drawn, theme + ": no arrow at the end");
		}
	}
}
