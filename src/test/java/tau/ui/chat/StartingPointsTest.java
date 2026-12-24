package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import javax.swing.AbstractButton;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.lang.RT;
import convex.core.util.JSON;
import tau.AppConfig;
import tau.Identity;
import tau.SharedVenue;
import tau.TauSkillsAdapter;
import tau.chat.ChatSession;
import tau.ui.EventThread;
import tau.ui.ReadsLook;

/**
 * A new chat offers a few things worth asking for. Choosing one puts it in
 * the composer and sends nothing, in a chat that could send; before a chat
 * is on the line the choices cannot be made, as the composer cannot be typed
 * in. The introduction skill names the same ones. Headless.
 */
@ReadsLook
class StartingPointsTest {

	private static final String AGENT = "starting-points";

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@Test
	void choosingAStartingPointFillsTheComposerAndSendsNothing() throws Exception {
		String owner = Identity.of("starting-points").userDID(shared.venue().did());
		ChatSession session = new ChatSession(shared.venue().clientAs(owner), new AppConfig.Chat(AGENT,
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user."), "Owner");
		EventThread.get(() -> {
			ChatPanel panel = new ChatPanel();
			List<AbstractButton> starters = starters(panel);
			assertEquals(EmptyChatState.STARTERS.size(), starters.size(), "one choice for each starting point");
			assertFalse(starters.get(0).isEnabled(), "no chat on the line yet, so nothing to fill");

			panel.setSession(session);
			assertTrue(starters.get(1).isEnabled());
			List<Component> before = List.copyOf(panel.rows());
			starters.get(1).getModel().setArmed(true);
			starters.get(1).getModel().setPressed(true);

			assertEquals(EmptyChatState.STARTERS.get(1), panel.input.getText());
			assertEquals(before, panel.rows(), "no message joined the conversation");
			return null;
		});
		assertEquals(null, shared.venue().agentRecord(owner, AGENT), "and the venue was sent nothing");
	}

	@Test
	void theIntroductionSkillNamesTheSameStartingPoints() throws Exception {
		String name = TauSkillsAdapter.INTRODUCTION.substring(TauSkillsAdapter.INTRODUCTION.lastIndexOf('/') + 1);
		String guidance;
		try (InputStream in = TauSkillsAdapter.class.getResourceAsStream("/tau/skills/" + name + ".json")) {
			guidance = RT.getIn(JSON.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8)), "content", "inline")
				.toString().replaceAll("\\s+", " ");
		}
		for (String starter : EmptyChatState.STARTERS) {
			assertTrue(guidance.contains("“" + starter + "”"), "an example for what it can do: " + starter);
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
