package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.event.ActionEvent;

import javax.swing.JPasswordField;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;
import javax.swing.text.PlainDocument;

import org.junit.jupiter.api.Test;

import tau.ui.ReadsLook;

@ReadsLook
class UndoTest {

	private static void run(JTextComponent text, String action) {
		text.getActionMap().get(action).actionPerformed(new ActionEvent(text, ActionEvent.ACTION_PERFORMED, action));
	}

	@Test
	void aTextAreaUndoesAndRedoesItsEdits() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			TextArea area = new TextArea(3, 20);
			area.append("hello");
			area.append(" world");
			run(area, Undo.UNDO);
			assertEquals("hello", area.getText());
			run(area, Undo.REDO);
			assertEquals("hello world", area.getText());
		});
	}

	@Test
	void aReplacedDocumentStartsAFreshHistory() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			TextArea area = new TextArea(3, 20);
			area.append("old");
			area.setDocument(new PlainDocument());
			area.append("new");
			run(area, Undo.UNDO);
			assertEquals("", area.getText());
			run(area, Undo.UNDO);
			assertEquals("", area.getText());
		});
	}

	@Test
	void aReadOnlyAreaIgnoresUndo() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			TextArea area = new TextArea(3, 20);
			area.append("kept");
			area.setEditable(false);
			run(area, Undo.UNDO);
			assertEquals("kept", area.getText());
		});
	}

	@Test
	void aSecretKeepsNoHistory() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			JPasswordField secret = new JPasswordField();
			Undo.install(secret);
			assertNull(secret.getClientProperty(Undo.KEY));
			TextArea area = new TextArea(1, 10);
			assertNotNull(area.getClientProperty(Undo.KEY));
		});
	}
}
