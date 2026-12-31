package tau.ui.inspect;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import tau.AgentInfo;
import tau.ui.ReadsLook;

/** The words an agent's page uses, and what a new reading keeps of it; {@link AgentCardsTest} covers the cards. Headless. */
@ReadsLook
class AgentInspectorLabelsTest {

	@Test
	void thePagePrivacyLineFollowsTheState() {
		org.junit.jupiter.api.Assertions.assertNull(AgentInspector.privacyLine(tau.model.PrivateAgent.State.NOT_PRIVATE));
		String now = AgentInspector.privacyLine(tau.model.PrivateAgent.State.PRIVATE);
		String gone = AgentInspector.privacyLine(tau.model.PrivateAgent.State.NO_LONGER_PRIVATE);
		org.junit.jupiter.api.Assertions.assertNotNull(now);
		org.junit.jupiter.api.Assertions.assertNotNull(gone);
		org.junit.jupiter.api.Assertions.assertNotEquals(now, gone);
	}

	@Test
	void aModelIsNamedAsTheChatNamesItHoweverTheAgentIsToldToUseIt() {
		String op = tau.model.Providers.modelOp("openrouter", "someone/unlisted");
		assertEquals(tau.model.Providers.shortLabel(op), AgentInspector.modelName(op));
		assertEquals(tau.model.Providers.shortLabel(op),
			AgentInspector.modelName("v/ops/langchain/openrouter" + AgentInfo.MODEL_GAP + "someone/unlisted"));
	}

	private static AgentInfo.Summary scoped() {
		return new AgentInfo.Summary("Tau", "Tau", "did:key:zTau", "did:key:zMe", "Sam", true, "SLEEPING",
			null, 0, 0, null, null, null, true, List.of("Read your workspace"), List.of(), List.of(), List.of(), List.of(),
			0, 0, "{}", List.of());
	}

	/** The limit in force and the default both show, the field starts empty for the default. */
	@Test
	void theLimitOnATurnIsShownBesideTheDefault() throws Exception {
		var followed = new tau.model.TurnLimit(null, 1000, false);
		var own = new tau.model.TurnLimit(40L, 1000, false);
		assertTrue(AgentInspector.limitLine(followed).contains("1,000"));
		assertTrue(AgentInspector.limitLine(own).contains("40") && AgentInspector.limitLine(own).contains("1,000"));

		assertEquals("", AgentInspector.limitField(followed).getText());
		assertEquals("1,000", AgentInspector.limitField(followed).getClientProperty(
			com.formdev.flatlaf.FlatClientProperties.PLACEHOLDER_TEXT));
		assertEquals("40", AgentInspector.limitField(own).getText());
	}

	/** A new reading of the same agent keeps Details as the reader left it; another agent's starts folded. */
	@Test
	@tau.ui.OnEventThread
	void aNewReadingKeepsDetailsOpen() {
		javax.swing.JComponent before = AgentInspector.view(scoped(), null, null, null);
		details(before).setExpanded(true);
		javax.swing.JComponent now = AgentInspector.view(scoped(), null, null, null);
		AgentInspector.keepPlace(before, now);
		assertTrue(details(now).isExpanded());

		AgentInfo.Summary other = new AgentInfo.Summary("scout", "scout", "did:key:zScout", "did:key:zMe", "Sam", false,
			"SLEEPING", null, 0, 0, null, null, null, true, List.of(), List.of(), List.of(), List.of(), List.of(), 0, 0,
			"{}", List.of());
		javax.swing.JComponent another = AgentInspector.view(other, null, null, null);
		AgentInspector.keepPlace(before, another);
		assertFalse(details(another).isExpanded());
	}

	private static tau.ui.components.Disclosure details(java.awt.Container in) {
		for (java.awt.Component c : in.getComponents()) {
			if (c instanceof tau.ui.components.Disclosure d) return d;
			if (c instanceof java.awt.Container inner && details(inner) instanceof tau.ui.components.Disclosure d) return d;
		}
		return null;
	}

	@Test
	void inAppActionsAreOutlinedButtonsAndWebLinksAreNot() {
		javax.swing.JComponent action = tau.ui.components.Buttons.action("Open Connections", () -> { });
		javax.swing.JComponent danger = tau.ui.components.Buttons.danger("Remove…", () -> { });
		javax.swing.JComponent web = tau.ui.components.Buttons.web("Get an API key", () -> { });
		assertTrue(classes(action).contains(tau.ui.components.Styles.ACTION));
		assertTrue(classes(danger).contains("danger"));
		assertFalse(classes(web).contains(tau.ui.components.Styles.ACTION));
		assertTrue(classes(web).contains(tau.ui.components.Styles.LINK));
		javax.swing.JComponent quiet = tau.ui.components.Buttons.quiet("Show more", () -> { });
		assertEquals(quiet.getFont().getSize2D(), web.getFont().getSize2D(),
			"the theme's styling reaches the web link as it does the quiet one: " + javax.swing.UIManager.getLookAndFeel());
	}

	private static String classes(javax.swing.JComponent c) {
		Object v = c.getClientProperty(com.formdev.flatlaf.FlatClientProperties.STYLE_CLASS);
		return (v == null) ? "" : v.toString();
	}

	@Test
	void connectedThingsAreListedAsASentence() {
		org.junit.jupiter.api.Assertions.assertEquals("GitHub", tau.UnrestrictedGuard.listed(List.of("GitHub")));
		org.junit.jupiter.api.Assertions.assertEquals("GitHub and Tavily", tau.UnrestrictedGuard.listed(List.of("GitHub", "Tavily")));
		org.junit.jupiter.api.Assertions.assertEquals("GitHub, Tavily, and Moltbook",
			tau.UnrestrictedGuard.listed(List.of("GitHub", "Tavily", "Moltbook")));
	}
}
