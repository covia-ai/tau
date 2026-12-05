package tau.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tau.AppConfig;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.SessionHistory;
import tau.SharedVenue;
import tau.chat.ChatSession;
import tau.ui.orbit.Orbit;

/**
 * The screenshot harness's scripted model on a real venue: your main agent
 * really asks your helper agent through agent_chat, and passes on its answer,
 * with no key and no network. Its own venue, so the demo model never joins
 * the catalogue other tests share.
 */
class ScriptedModelTest {

	@TempDir
	Path home;

	@Test
	void theMainAgentAsksTheHelperAndPassesOnItsPlan() throws Exception {
		EmbeddedVenue venue = EmbeddedVenue.launch(SharedVenue.config(home));
		try {
			asksAndPassesOn(venue);
		} finally {
			venue.close();
		}
	}

	private void asksAndPassesOn(EmbeddedVenue venue) throws Exception {
		venue.engine().registerAdapter(new ScriptedModel());
		String did = Identity.of("demo-seed").userDID(venue.did());
		new ChatSession(venue.clientAs(did), new AppConfig.Chat(ScriptedModel.HELPER, AppConfig.DEFAULT_OPERATION,
			ScriptedModel.OPERATION, ScriptedModel.HELPER_PROMPT), "Sam", true).named("Scout").ensureAgent();

		ChatSession main = new ChatSession(venue.clientAs(did), new AppConfig.Chat("demo-tau", AppConfig.DEFAULT_OPERATION,
			ScriptedModel.OPERATION, "You are Tau, your own agent."), "Sam");
		String reply = main.send(ScriptedModel.ASK).text();
		assertTrue(reply.startsWith("I asked Scout"), reply);
		assertTrue(reply.contains(ScriptedModel.PLAN), "the helper's own words come back through the tool: " + reply);
		assertFalse(reply.contains("sk-"), "nothing key-shaped");

		// The orbit strip draws from the chat's own steps: exactly scout, your agent, on a solid line.
		SessionHistory.Snapshot history = SessionHistory.loadLatest(venue.clientAs(did), "demo-tau");
		List<Orbit.Node> nodes = Orbit.fromSteps(history.items(), null, did, "demo-tau");
		assertEquals(List.of("scout"), nodes.stream().map(Orbit.Node::id).toList());
		assertEquals("your agent", nodes.get(0).kind());
		assertFalse(nodes.get(0).dashed());
	}

	@Test
	void anythingElseGetsAPlainReplyThatClaimsNothing() {
		convex.core.data.ACell out = ScriptedModel.reply(convex.core.data.Maps.of("messages", convex.core.data.Vectors.of(
			convex.core.data.Maps.of("role", "user", "content", "Hello"))));
		assertEquals("I can help with that. Tell me a little more about what you need.",
			convex.core.lang.RT.ensureString(convex.core.lang.RT.getIn(out, "content")).toString());
	}
}
