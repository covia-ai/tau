package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;

import org.junit.jupiter.api.Test;

import com.formdev.flatlaf.util.UIScale;

import tau.ui.ChangesLook;
import tau.ui.LAF;
import tau.ui.chat.NewAgentPanel;

/**
 * The pop-ups and forms this release changed, laid out in both Tau themes
 * with the bundled Inter: no label, button or option is cut short, and no
 * pop-up is wider than 520. Headless: laid out without a window.
 */
@ChangesLook
class PopupLayoutTest {

	static final int WIDEST = 520;

	@Test
	void nothingIsCutShortAndNoPopupRunsWide() {
		String why = tau.ui.inspect.AgentInspector.unrestrictedWarning("Research partner") + "\n\n"
			+ "GitHub, Tavily and your connected Google account can be used for anything they allow. ".repeat(4);
		for (String theme : List.of(LAF.TAU_DARK, LAF.TAU_LIGHT)) {
			LAF.init(theme, null, null, false, null);
			List<String> problems = new ArrayList<>();
			pane(theme + " unrestricted", Dialogs.message("Make Research partner Unrestricted?", why),
				new Object[] { "Create Unrestricted", "Create scoped", "Cancel" }, problems);
			pane(theme + " created with warnings", Dialogs.message("Research partner is ready, but check its setup",
				"skill name shared, first one used: work (w/skills/work, v/skills/tau-root/work)"),
				new Object[] { "OK" }, problems);
			pane(theme + " remove", Dialogs.message("Remove notion (mcp.notion.com)?",
				"Your agents can no longer use its tools, and its token is deleted from this computer."),
				new Object[] { "Remove", "Cancel" }, problems);
			pane(theme + " plain words", Dialogs.body("word ".repeat(120)), new Object[] { "OK" }, problems);
			NewAgentPanel form = new NewAgentPanel("v/models/anthropic/claude-opus-5-5", Map.of());
			laidOut(form, form.getPreferredSize().width);
			check(theme + " new agent", form, problems);
			ClampedText tool = new ClampedText(SelectableText.description("Search across the workspace and its connected sources. "
				.repeat(6)).small(), 2);
			laidOut(tool, 420);
			assertTrue(tool.clamps());
			check(theme + " tool description", tool, problems);
			assertTrue(problems.isEmpty(), String.join("\n  ", problems));
		}
	}

	/** The dialog of what an agent may do, on screens from small to large: the buttons stay in view, and a large one shows more. */
	@Test
	void aLongListLeavesTheButtonsOnTheScreen() {
		for (String theme : List.of(LAF.TAU_DARK, LAF.TAU_LIGHT)) {
			LAF.init(theme, null, null, false, null);
			int before = 0;
			for (int screen : new int[] { 560, 700, 800, 1000, 5000 }) {
				int room = UIScale.scale(screen);
				JComponent form = tau.ui.inspect.RightsForms.longest(room);
				JOptionPane pane = new JOptionPane(form, JOptionPane.PLAIN_MESSAGE, JOptionPane.OK_CANCEL_OPTION);
				laidOut(pane, pane.getPreferredSize().width);
				int height = pane.getHeight() + UIScale.scale(32);
				assertTrue(height <= room, theme + ": " + height + " on a screen with " + room);
				javax.swing.JScrollPane list = (javax.swing.JScrollPane) form.getComponent(1);
				assertTrue(list.getHeight() >= before, "a taller screen never shows less");
				before = list.getHeight();
				boolean all = list.getViewport().getViewSize().height <= list.getViewport().getHeight();
				assertEquals(screen == 5000, all, theme + ": all in view at " + screen);
				if (!all) assertTrue(list.getVerticalScrollBar().isVisible(), "a bar shows there is more");
				List<String> problems = new ArrayList<>();
				check(theme + " at " + screen, pane, problems);
				assertTrue(problems.isEmpty(), String.join("\n  ", problems));
			}
		}
	}

	@Test
	void aPopupNeverEndsOnALonelyWord() {
		java.awt.FontMetrics fm = new javax.swing.JLabel().getFontMetrics(new java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.PLAIN, 13));
		String text = "word word word word word word";
		int fits5 = fm.stringWidth("word word word word word") + 1;
		assertTrue(Dialogs.lonely(text, fits5, fm), "six words at a width for five leave one alone");
		int w = Dialogs.noLonelyWord(text, fits5, fm);
		assertTrue(w <= fits5);
		assertTrue(!Dialogs.lonely(text, w, fm), "narrowed until the last line has two words");
	}

	private static void pane(String name, Object message, Object[] options, List<String> problems) {
		JOptionPane p = new JOptionPane(message, JOptionPane.WARNING_MESSAGE, JOptionPane.DEFAULT_OPTION, null, options, options[0]);
		int width = p.getPreferredSize().width;
		if (width > UIScale.scale(WIDEST)) problems.add(name + ": " + width + " wide");
		laidOut(p, width);
		check(name, p, problems);
	}

	private static void laidOut(JComponent c, int width) {
		for (int pass = 0; pass < 3; pass++) {
			c.setSize(width, c.getPreferredSize().height);
			layout(c);
		}
	}

	private static void layout(Component c) {
		c.invalidate();
		c.validate();
		if (c instanceof Container k) {
			k.doLayout();
			for (Component child : k.getComponents()) layout(child);
		}
	}

	private static void check(String name, Component c, List<String> problems) {
		if (!c.isVisible()) return; // a hidden section, such as the private agent's rows
		String text = c instanceof JLabel l ? l.getText() : c instanceof AbstractButton b ? b.getText() : null;
		if (text != null && !text.isBlank() && c.getWidth() + 1 < c.getPreferredSize().width) {
			problems.add(name + ": cut short '" + text + "' (" + c.getWidth() + " of " + c.getPreferredSize().width + ")");
		}
		if (c instanceof Container k) {
			for (Component child : k.getComponents()) check(name, child, problems);
		}
	}
}
