package tau.ui.inspect;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import tau.AgentInfo;
import tau.ui.ReadsLook;
import tau.ui.components.Readout;

/** The agent's details name its identifier "Agent ID"; the term DID stays in the tooltip. Headless. */
@ReadsLook
class AgentInspectorLabelsTest {

	@Test
	void theAgentsDetailsCallItsIdentifierAgentId() throws Exception {
		AgentInfo.Summary a = new AgentInfo.Summary("scout", "scout", "did:key:zScout", "did:key:zMe", "Sam", true, "SLEEPING",
			null, 0, 0, null, null, null, true, List.of(), List.of(), List.of(), List.of(), List.of(), 0, 0, "{}", List.of());
		Readout d = AgentInspector.detailsDocument(a, s -> {
		}, null);
		java.lang.reflect.Method render = Readout.class.getDeclaredMethod("render");
		render.setAccessible(true);
		render.invoke(d); // as it is drawn once shown
		String text = d.getDocument().getText(0, d.getDocument().getLength());
		assertTrue(text.contains("Agent ID"), text);
		assertFalse(text.contains("Agent DID"), text);
	}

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

	private static String rendered(Readout d) throws Exception {
		java.lang.reflect.Method render = Readout.class.getDeclaredMethod("render");
		render.setAccessible(true);
		render.invoke(d);
		return d.getDocument().getText(0, d.getDocument().getLength());
	}

	private static AgentInfo.Summary linked(String accepts) {
		String raw = "{\"agent\": {\"adapter\": \"a2a\", \"endpoint\": \"https://agents.example.org/rpc\", "
			+ "\"auth\": {\"kind\": \"bearer\", \"secret\": \"s/A2A_MINA_KEY\"}}, \"config\": {\"name\": \"Mina\""
			+ (accepts == null ? "" : ", \"accepts\": \"" + accepts + "\"") + "}}";
		return new AgentInfo.Summary("mina", "Mina", "did:key:zMina", "did:key:zMe", "Sam", false, "SLEEPING",
			null, 0, 0, null, null, null, true, List.of(), List.of(), List.of(), List.of(), List.of(), 0, 0, raw, List.of());
	}

	@Test
	void aLinkedAgentsPageSaysWhereItLivesItsKeyAndWhoMayMessageIt() throws Exception {
		assertTrue(AgentInspector.isLinked(linked(null)));
		assertFalse(AgentInspector.isLinked(scoped()));
		assertEquals("Linked over A2A · lives on agents.example.org", AgentInspector.livesOn(linked(null)));
		List<tau.model.LinkedAgent.Accepts> chosen = new java.util.ArrayList<>();
		List<String> keys = new java.util.ArrayList<>();
		String page = rendered(AgentInspector.linkDocument(linked("owner"), new AgentInspector.LinkActions(chosen::add, keys::add)));
		assertTrue(page.contains("https://agents.example.org/rpc"), page);
		assertTrue(page.contains("A2A_MINA_KEY") && page.contains(AgentInspector.REPLACE_KEY), page);
		assertTrue(page.contains("Only you"), page);
		assertTrue(page.contains("Change to: Anyone") && page.contains("Change to: You and your agents"), page);
		assertFalse(page.contains("Change to: Only you"), "the choice in force is not offered again");
		assertFalse(page.contains("Permissions"), "it holds no permissions here");
		// With nothing to act through, the page only says what is so.
		String plain = rendered(AgentInspector.linkDocument(linked(null), null));
		assertTrue(plain.contains("You and your agents") && !plain.contains("Change to") && !plain.contains(AgentInspector.REPLACE_KEY), plain);
	}

	private static AgentInfo.Summary scoped() {
		return new AgentInfo.Summary("Tau", "Tau", "did:key:zTau", "did:key:zMe", "Sam", true, "SLEEPING",
			null, 0, 0, null, null, null, true, List.of("Read your workspace"), List.of(), List.of(), List.of(), List.of(),
			0, 0, "{}", List.of());
	}

	private static AgentInfo.Summary wide() {
		return new AgentInfo.Summary("Tau", "Tau", "did:key:zTau", "did:key:zMe", "Sam", true, "SLEEPING",
			null, 0, 0, null, null, null, true, List.of("Read your workspace"), List.of(), List.of(), List.of(), List.of(),
			0, 0, "{}", null);
	}

	@Test
	void unrestrictedIsAlwaysOfferedAndSaysWhatItReachesOnceOn() throws Exception {
		javax.swing.JPanel parent = new javax.swing.JPanel();
		AgentInspector.Choice free = new AgentInspector.Choice(b -> { }, null), beside = new AgentInspector.Choice(b -> { }, "what it reaches");
		assertEquals(List.of(AgentInspector.MAKE_UNRESTRICTED), labels(AgentInspector.choiceActions(parent, scoped(), free)));
		assertTrue(rendered(AgentInspector.document(wide(), null, beside)).contains("what it reaches"));
	}

	/** Every agent of the owner's has its permissions to choose; one made to stay here is never made Unrestricted. */
	@Test
	void eachAgentsPermissionsAreItsOwnersToChoose() throws Exception {
		javax.swing.JPanel parent = new javax.swing.JPanel();
		AgentInspector.Choice choice = new AgentInspector.Choice(b -> { }, null, (wide, chosen) -> { });
		assertEquals(List.of(AgentInspector.CHOOSE_RIGHTS, AgentInspector.MAKE_UNRESTRICTED), labels(AgentInspector.choiceActions(parent, own(false,
			tau.model.PrivateAgent.State.NOT_PRIVATE), choice)));
		assertEquals(List.of(AgentInspector.CHOOSE_RIGHTS), labels(AgentInspector.choiceActions(parent, own(true,
			tau.model.PrivateAgent.State.NOT_PRIVATE), choice)), "the scoped assistant set is the main assistant's");
		assertEquals(List.of(AgentInspector.CHOOSE_RIGHTS), labels(AgentInspector.choiceActions(parent, own(false,
			tau.model.PrivateAgent.State.PRIVATE), choice)));
	}

	private static AgentInfo.Summary own(boolean wide, tau.model.PrivateAgent.State privacy) {
		String raw = convex.core.util.JSON.toString(convex.core.data.Maps.of("config", convex.core.data.Maps.of("caps",
			tau.model.AgentPermissions.caps(tau.model.AgentTemplate.GENERAL))));
		return new AgentInfo.Summary("helper", "Helper", "did:key:zH", "did:key:zMe", "Sam", false, "SLEEPING",
			null, 0, 0, null, null, null, true, List.of(), List.of(), List.of(), List.of(), List.of(), 0, 0, raw,
			wide ? null : List.of(), privacy);
	}

	@Test
	void whatTheOwnerAlwaysAllowsIsListedOnTheAgentsPage() throws Exception {
		tau.AllowedChange allowed = new tau.AllowedChange("Tau", false, "w/notes", 1);
		AgentInfo.Summary a = new AgentInfo.Summary("Tau", "Tau", "did:key:zTau", "did:key:zMe", "Sam", true, "SLEEPING",
			null, 0, 0, null, null, null, true, List.of(), List.of(), List.of(), List.of(), List.of(), 0, 0, "{}",
			List.of(), tau.model.PrivateAgent.State.NOT_PRIVATE).allowing(List.of(allowed));
		String words = allowed.words().substring(1);
		String page = rendered(AgentInspector.document(a, (AgentInspector.Choice) null, g -> { }, null));
		assertTrue(page.contains(words) && page.contains(AgentInspector.ASK_AGAIN), page);
		assertFalse(rendered(AgentInspector.document(scoped(), (AgentInspector.Choice) null, g -> { }, null)).contains(AgentInspector.ASK_AGAIN));
	}

	@Test
	void thePageOffersTheChoiceForSearchesInPrivateChats() throws Exception {
		String asks = rendered(AgentInspector.document(scoped().searching(false), null, null, b -> { }));
		assertTrue(asks.contains(AgentInspector.SEARCH_FREELY) && !asks.contains(AgentInspector.ASK_AGAIN), asks);
		String free = rendered(AgentInspector.document(scoped().searching(true), null, null, b -> { }));
		assertTrue(free.contains(AgentInspector.ASK_AGAIN) && !free.contains(AgentInspector.SEARCH_FREELY), free);
		assertFalse(rendered(AgentInspector.document(scoped(), null, null, b -> { })).contains(AgentInspector.SEARCHES), "it can't search");
	}

	@Test
	void technicalDetailsLeaveTheMainPageAndNothingIsDropped() throws Exception {
		String main = rendered(AgentInspector.document(scoped(), null, (AgentInspector.Choice) null));
		String details = rendered(AgentInspector.detailsDocument(scoped(), null, null));
		for (String key : List.of("Agent ID", "Owner", "Operation", "Tasks", "Timeline", "System prompt", "Raw")) {
			assertFalse(main.contains(key), key + " is under Details: " + main);
			assertTrue(details.contains(key), key + " is still shown: " + details);
		}
		assertTrue(main.contains("What it may do"), main);
	}

	/** A Tau-made agent's page names only what was changed, with the way back; any other agent has no such section. */
	@Test
	void whatTheOwnerChangedInTheSetupIsNamedWithTheWayBack() throws Exception {
		var setup = tau.chat.AgentSetup.config("op", tau.AppConfig.ECHO_LLM_OPERATION, "", null, null, null, null);
		var tools = tau.chat.SetupDefaults.Part.TOOLS;
		assertEquals(List.of(), AgentInspector.changedParts(configured(setup)));
		assertFalse(rendered(AgentInspector.detailsDocument(configured(setup), null, null, p -> { })).contains(AgentInspector.CHANGED));
		var changed = setup.assoc(tools.key, convex.core.data.Vectors.empty());
		assertEquals(List.of(tools), AgentInspector.changedParts(configured(changed)));
		assertTrue(rendered(AgentInspector.detailsDocument(configured(changed), null, null, p -> { })).contains(AgentInspector.USE_DEFAULT));
		for (String link : java.util.List.of(AgentInspector.CHANGE_TOOLS, AgentInspector.CHANGE_LIBRARIES, AgentInspector.CHANGE_EVERY_TURN)) {
			assertTrue(rendered(AgentInspector.detailsDocument(configured(setup), null, null, null, (from, c) -> { })).contains(link), link);
			var envoy = setup.assoc(covia.api.Fields.LOADS, convex.core.data.Maps.of(tau.TauSkillsAdapter.ENVOY, convex.core.data.Maps.of("skill", true)));
			assertFalse(rendered(AgentInspector.detailsDocument(configured(envoy), null, null, null, (from, c) -> { })).contains(link), link + ": nor on an envoy's");
			assertFalse(rendered(AgentInspector.detailsDocument(configured(setup), null, null, null, null)).contains(link), link + ": not offered on a god's page");
		}
		assertEquals(List.of(), AgentInspector.changedParts(configured(changed.dissoc(covia.api.Fields.LOADS))), "not one Tau made");
	}

	@Test
	void theInstructionsSayWhetherAnUpdateMayChangeThem() throws Exception {
		for (boolean standard : new boolean[] { true, false }) {
			AgentInfo.Summary first = instructed(standard, "Mine.");
			AgentInfo.Summary tau = instructed(standard, AgentInspector.defaultInstructions(first));
			assertTrue(AgentInspector.ownInstructions(first));
			assertFalse(AgentInspector.ownInstructions(tau), "what the editor offers is recognised as Tau's");
			assertTrue(rendered(AgentInspector.detailsDocument(first, s -> { }, null)).contains(AgentInspector.OWN_INSTRUCTIONS));
			assertTrue(rendered(AgentInspector.detailsDocument(tau, s -> { }, null)).contains(AgentInspector.DEFAULT_INSTRUCTIONS));
		}
	}

	private static AgentInfo.Summary instructed(boolean standard, String prompt) {
		return new AgentInfo.Summary("scout", "Scout", "did:key:zScout", "did:key:zMe", "Sam", standard, "SLEEPING",
			null, 0, 0, null, null, prompt, true, List.of(), List.of(), List.of(), List.of(), List.of(), 0, 0, "{}", List.of());
	}

	private static AgentInfo.Summary configured(convex.core.data.ACell config) {
		String raw = convex.core.util.JSON.toString(convex.core.data.Maps.of("config", config));
		return new AgentInfo.Summary("Tau", "Tau", "did:key:zTau", "did:key:zMe", "Sam", true, "SLEEPING",
			null, 0, 0, null, null, null, true, List.of(), List.of(), List.of(), List.of(), List.of(), 0, 0, raw, List.of());
	}

	/** The limit in force and the default both show, the field starts empty for the default, and no limit means no section. */
	@Test
	void theLimitOnATurnIsShownBesideTheDefault() throws Exception {
		var followed = new tau.model.TurnLimit(null, 1000, false);
		var own = new tau.model.TurnLimit(40L, 1000, false);
		String page = rendered(AgentInspector.detailsDocument(scoped().limited(followed), null, n -> { }));
		assertTrue(page.contains(AgentInspector.limitLine(followed)) && page.contains(AgentInspector.CHANGE_LIMIT), page);
		assertTrue(AgentInspector.limitLine(followed).contains("1,000"));
		assertTrue(AgentInspector.limitLine(own).contains("40") && AgentInspector.limitLine(own).contains("1,000"));
		assertFalse(rendered(AgentInspector.detailsDocument(scoped(), null, n -> { })).contains(AgentInspector.CHANGE_LIMIT));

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

	private static List<String> labels(List<tau.ui.components.PressButton> buttons) {
		return buttons.stream().map(javax.swing.AbstractButton::getText).toList();
	}

	@Test
	void connectedThingsAreListedAsASentence() {
		org.junit.jupiter.api.Assertions.assertEquals("GitHub", tau.UnrestrictedGuard.listed(List.of("GitHub")));
		org.junit.jupiter.api.Assertions.assertEquals("GitHub and Tavily", tau.UnrestrictedGuard.listed(List.of("GitHub", "Tavily")));
		org.junit.jupiter.api.Assertions.assertEquals("GitHub, Tavily, and Moltbook",
			tau.UnrestrictedGuard.listed(List.of("GitHub", "Tavily", "Moltbook")));
	}

	/** What waits for the owner is under a heading of its own, after what the agent does outright, and the tiles count each. */
	@Test
	void whatAsksFirstIsSetApartAndCounted() throws Exception {
		var grants = List.of(new tau.model.AgentPermissions.Grant("Write to your workspace", "asks you first before overwriting"),
			new tau.model.AgentPermissions.Grant("Read your workspace", null),
			new tau.model.AgentPermissions.Grant("Load skills", null));
		AgentInfo.Summary a = new AgentInfo.Summary("Tau", "Tau", "did:key:zTau", "did:key:zMe", "Sam", true, "SLEEPING",
			null, 0, 0, null, null, null, true, List.of(), List.of(), List.of(), List.of(), List.of(),
			0, 0, "{}", grants);
		String page = rendered(AgentInspector.document(a, null, (AgentInspector.Choice) null));
		int heading = page.indexOf("Asks you first");
		assertTrue(heading > page.indexOf("Load skills"), page);
		assertTrue(page.indexOf("Write to your workspace") > heading, page);

		List<String> figures = new java.util.ArrayList<>();
		collect(AgentInspector.summary(a), figures);
		assertTrue(figures.containsAll(List.of("Scoped", "2", "1")), figures.toString());

		// Too narrow to read three side by side, the tiles stand one above another.
		javax.swing.JComponent row = AgentInspector.summary(a);
		row.setSize(900, 80);
		for (var l : row.getComponentListeners()) l.componentResized(null);
		assertEquals(3, ((java.awt.GridLayout) row.getLayout()).getColumns());
		row.setSize(372, 80);
		for (var l : row.getComponentListeners()) l.componentResized(null);
		assertEquals(1, ((java.awt.GridLayout) row.getLayout()).getColumns());
	}

	private static void collect(java.awt.Container in, List<String> out) {
		for (java.awt.Component c : in.getComponents()) {
			if (c instanceof javax.swing.JLabel l && l.getText() != null) out.add(l.getText());
			if (c instanceof java.awt.Container inner) collect(inner, out);
		}
	}
}
