package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import com.formdev.flatlaf.util.UIScale;

import tau.ui.ReadsLook;

/**
 * Every pop-up's words wrap at the text width and never run wider; short
 * ones keep their own width; HTML and components pass through as they are;
 * and a form is told apart from a question, so only a question makes Cancel
 * the default.
 */
@ReadsLook
class DialogsTest {

	@Test
	void longWordsWrapAtTheTextWidthAndShortOnesKeepTheirOwn() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			int max = UIScale.scale(Dialogs.TEXT_WIDTH);
			SelectableText longOne = (SelectableText) Dialogs.body("word ".repeat(200).strip());
			assertEquals(max, longOne.getPreferredSize().width);
			assertTrue(longOne.getPreferredSize().height > longOne.linesHeight(3), "wrapped onto many lines");
			SelectableText shortOne = (SelectableText) Dialogs.body("Deleted.");
			assertTrue(shortOne.getPreferredSize().width < max, "a short message isn't stretched");
			Object[] parts = (Object[]) Dialogs.body(new Object[] { "word ".repeat(200), new JTextField() });
			assertEquals(max, ((SelectableText) parts[0]).getPreferredSize().width);
			assertTrue(parts[1] instanceof JTextField);
			assertEquals("<html>x</html>", Dialogs.body("<html>x</html>"));
			assertTrue(Dialogs.message("A heading", "word ".repeat(200)).getPreferredSize().width <= max + 1);
		});
	}

	@Test
	void aFormIsToldApartFromAQuestion() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			JPanel form = new JPanel();
			JPanel row = new JPanel();
			row.add(new JTextField());
			form.add(row);
			assertTrue(Dialogs.hasInput(form));
			assertFalse(Dialogs.hasInput(Dialogs.message("Remove it?", "It can't be undone.")),
				"selectable words aren't a field");
		});
	}
}
