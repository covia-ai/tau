package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.BorderLayout;
import java.awt.Component;

import javax.swing.JPanel;

import org.junit.jupiter.api.Test;

import tau.ui.ReadsLook;

/** The chat column keeps every row on one left edge, whatever alignment the row was built with. */
@ReadsLook
class MessageColumnTest {
	@Test
	void aRowAddedWithTheDefaultAlignmentIsLeftAligned() {
		MessageColumn column = new MessageColumn();
		JPanel reply = new JPanel(new BorderLayout());
		reply.setAlignmentX(Component.LEFT_ALIGNMENT);
		JPanel progress = new JPanel(new BorderLayout()); // centre, Swing's default for a panel
		column.add(reply);
		column.add(progress);
		assertEquals(Component.LEFT_ALIGNMENT, progress.getAlignmentX());
	}

	@Test
	void aRowInsertedAtAnIndexIsLeftAligned() {
		MessageColumn column = new MessageColumn();
		column.add(new JPanel());
		JPanel inserted = new JPanel();
		column.add(inserted, 0);
		assertEquals(Component.LEFT_ALIGNMENT, inserted.getAlignmentX());
	}
}
