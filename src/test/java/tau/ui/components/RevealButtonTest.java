package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import javax.swing.JPasswordField;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.ui.ChangesLook;
import tau.ui.LAF;
import tau.ui.OnEventThread;

@ChangesLook
class RevealButtonTest {

	/** A new theme makes a new reveal button: the keyboard still reaches it, and no other is left behind. */
	@Test
	@OnEventThread
	void itOutlivesAChangeOfTheme() {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		JPasswordField field = Fields.secret(new JPasswordField());
		LAF.init(LAF.TAU_LIGHT, null, null, false, null);
		SwingUtilities.updateComponentTreeUI(field);
		assertEquals(1, field.getComponentCount());
		var button = field.getComponent(0);
		assertTrue(button.isFocusable());
		assertEquals("Show what you typed", button.getAccessibleContext().getAccessibleName());
	}
}
