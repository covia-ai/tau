package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import javax.swing.JTextField;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** A hint shown in full beside a label follows the label's hint as the app's state changes it. */
@ReadsLook
class HintLabelTest {

	@Test
	void theShownHintFollowsTheLabelsHint() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			HintLabel label = new HintLabel("label", "first");
			SelectableText shown = new SelectableText("");
			label.showsHintIn(shown);
			assertEquals("first", shown.getText(), "it starts with the label's hint");
			label.setHint("second");
			assertEquals("second", shown.getText());
			assertTrue(shown.isVisible());
			label.setHint(null);
			assertFalse(shown.isVisible(), "no hint, nothing shown");
		});
	}

	/** What a screen reader hears of a field is what the label beside it says now. */
	@Test
	@OnEventThread
	void theFieldFollowsItsLabel() {
		JTextField field = new JTextField();
		HintLabel label = new HintLabel("Name", "before").labels(field);
		var said = field.getAccessibleContext();
		assertEquals("Name", said.getAccessibleName());
		assertEquals("before", said.getAccessibleDescription());
		label.setText("Operator");
		label.setHint("after");
		assertEquals("Operator", said.getAccessibleName());
		assertEquals("after", said.getAccessibleDescription());
		label.setHint(null);
		assertNull(said.getAccessibleDescription());
	}

	@Test
	@OnEventThread
	void aNameOfItsOwnStays() {
		JTextField field = new JTextField();
		field.getAccessibleContext().setAccessibleName("Own");
		new HintLabel("Label", null).labels(field).setText("Changed");
		assertEquals("Own", field.getAccessibleContext().getAccessibleName());
	}
}
