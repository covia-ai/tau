package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

@ReadsLook
@OnEventThread
class PressButtonTest {

	@Test
	void selectingTheDestinationDuringAPressDoesNotOpenItTwice() {
		PressButton row = new PressButton("A").listRow();
		AtomicInteger opens = new AtomicInteger();
		row.onPress(() -> {
			opens.incrementAndGet();
			row.setSelected(true);
		});
		row.doClick(0);
		assertTrue(row.isSelected());
		assertEquals(1, opens.get());
		row.doClick(0);
		assertTrue(row.isSelected());
		assertEquals(2, opens.get());
	}

	@Test
	void draggingOutAndBackInDuringOnePressDoesNotRepeatIt() {
		AtomicInteger opens = new AtomicInteger();
		PressButton row = new PressButton("A").onPress(opens::incrementAndGet);
		var model = row.getModel();
		model.setArmed(true);
		model.setPressed(true);
		assertEquals(1, opens.get());
		model.setArmed(false);
		model.setArmed(true);
		model.setPressed(false);
		model.setArmed(false);
		assertEquals(1, opens.get());
		assertFalse(row.isSelected());
		row.doClick(0);
		assertEquals(2, opens.get());
	}
}
