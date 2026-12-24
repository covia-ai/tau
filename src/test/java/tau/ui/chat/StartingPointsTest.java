package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import javax.swing.AbstractButton;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import convex.core.lang.RT;
import convex.core.util.JSON;
import tau.TauSkillsAdapter;
import tau.ui.ChangesLook;
import tau.ui.LAF;

/**
 * A new chat offers a few things worth asking for. Choosing one puts it in
 * the composer and sends nothing, and the introduction skill offers the same
 * ones, so the screen and the answer to "What can you do?" agree. Headless.
 */
@ChangesLook
class StartingPointsTest {

	@Test
	void choosingAStartingPointFillsTheComposerAndSendsNothing() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		SwingUtilities.invokeAndWait(() -> {
			ChatPanel panel = new ChatPanel();
			List<Component> before = List.copyOf(panel.rows());
			List<AbstractButton> starters = starters(panel);
			assertEquals(EmptyChatState.STARTERS.size(), starters.size(), "one choice for each starting point");

			AbstractButton second = starters.get(1);
			second.getModel().setArmed(true);
			second.getModel().setPressed(true);

			assertEquals(EmptyChatState.STARTERS.get(1), panel.input.getText());
			assertEquals(before, panel.rows(), "nothing joined the conversation");
			assertEquals(EmptyChatState.STARTERS.size(), starters(panel).size(), "and the choices are still offered");
		});
	}

	@Test
	void theIntroductionSkillOffersTheSameStartingPoints() throws Exception {
		String name = TauSkillsAdapter.INTRODUCTION.substring(TauSkillsAdapter.INTRODUCTION.lastIndexOf('/') + 1);
		String guidance;
		try (InputStream in = TauSkillsAdapter.class.getResourceAsStream("/tau/skills/" + name + ".json")) {
			guidance = RT.getIn(JSON.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8)), "content", "inline")
				.toString().replaceAll("\\s+", " ");
		}
		for (String starter : EmptyChatState.STARTERS) {
			assertTrue(guidance.contains("“" + starter + "”"), "offered when asked what it can do: " + starter);
		}
	}

	private static List<AbstractButton> starters(Container within) {
		List<AbstractButton> found = new ArrayList<>();
		for (Component c : within.getComponents()) {
			if (c instanceof AbstractButton b && "chat-starter".equals(b.getName())) found.add(b);
			else if (c instanceof Container inner) found.addAll(starters(inner));
		}
		return found;
	}
}
