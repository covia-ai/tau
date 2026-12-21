package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JToggleButton;

import org.junit.jupiter.api.Test;

import com.formdev.flatlaf.FlatClientProperties;

import tau.ui.ChangesLook;
import tau.ui.LAF;
import tau.ui.OnEventThread;

@ChangesLook
@OnEventThread
class ButtonsTest {

	@Test
	void theSameRolePicksUpTheSameThemeForBothKindsOfButton() {
		for (String theme : List.of(LAF.TAU_LIGHT, LAF.TAU_DARK)) {
			LAF.init(theme, null, null, false, null);
			JButton action = Buttons.action("A");
			PressButton press = Buttons.action("A", () -> {});
			assertEquals(Theme.foreground(), action.getForeground());
			assertEquals(action.getForeground(), press.getForeground());
			assertEquals(action.getFont(), press.getFont());
			assertEquals(action.getMargin(), press.getMargin());
			assertEquals(Buttons.flush(action), Buttons.flush(press));
			assertEquals(Theme.error(), Buttons.danger("B").getForeground());
			assertEquals(Theme.error(), Buttons.danger("B", () -> {}).getForeground());
		}
	}

	@Test
	void aFocusableActionCanStillBeCancelledBeforeRelease() {
		JButton button = Buttons.danger("A");
		assertTrue(button.isFocusable());
		AtomicInteger calls = new AtomicInteger();
		button.addActionListener(e -> calls.incrementAndGet());
		var model = button.getModel();
		model.setArmed(true);
		model.setPressed(true);
		model.setArmed(false);
		model.setPressed(false);
		assertEquals(0, calls.get());
		button.doClick(0);
		assertEquals(1, calls.get());
	}

	@Test
	void aRowFollowsChangedLabelsAndHonoursExplicitSizes() {
		PressButton link = Buttons.web("A", () -> {});
		var row = Buttons.linkRow(List.of(link));
		int before = row.getPreferredSize().width;
		link.setText("ABCDEFGHIJK");
		row.invalidate();
		assertTrue(row.getPreferredSize().width > before);
		assertTrue(row.getPreferredSize().width >= link.getPreferredSize().width);
		var fixed = new java.awt.Dimension(80, 30);
		for (var b : List.of(link, Buttons.filter("A", true), Buttons.action("A"))) {
			b.setPreferredSize(fixed);
			assertEquals(fixed, b.getPreferredSize());
		}
	}

	@Test
	void aFilterKeepsItsSelectionInTheGroup() {
		ButtonGroup group = new ButtonGroup();
		JToggleButton first = Buttons.filter("A", true);
		JToggleButton second = Buttons.filter("B", false);
		group.add(first);
		group.add(second);
		assertEquals(FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON, first.getClientProperty(FlatClientProperties.BUTTON_TYPE));
		assertTrue(first.isSelected());
		second.doClick(0);
		assertFalse(first.isSelected());
		assertTrue(second.isSelected());
	}
}
