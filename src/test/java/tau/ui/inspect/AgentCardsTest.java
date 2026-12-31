package tau.ui.inspect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JRadioButton;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import tau.AgentInfo;
import tau.AllowedChange;
import tau.AppConfig;
import tau.chat.AgentSetup;
import tau.chat.SetupDefaults;
import tau.model.AgentModel;
import tau.model.AgentPermissions;
import tau.model.AgentTemplate;
import tau.model.LinkedAgent;
import tau.model.PrivateAgent;
import tau.model.TurnLimit;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;
import tau.ui.components.PressButton;
import tau.ui.components.Readout;
import tau.ui.components.SettingCard;

/**
 * An agent's page: a card for each thing its owner can change, with a real
 * button, and everything the page said before still on it. Headless.
 */
@ReadsLook
@OnEventThread
class AgentCardsTest {

	private static final String TOOL = "v/ops/http/get", MODEL = "v/models/anthropic/claude-opus-4-8";
	private static final String INSTRUCTIONS = "You are Scout.\nFind things out.\nSay where.\nBe brief.\nAsk first.\nThe last line.";

	private static AMap<AString, ACell> setup() {
		return AgentSetup.config("op", AppConfig.ECHO_LLM_OPERATION, "", null, null, null, null);
	}

	private static AMap<AString, ACell> changed() {
		return setup().assoc(SetupDefaults.Part.TOOLS.key, Vectors.of(Strings.create(TOOL)))
			.assoc(SetupDefaults.Part.CONTEXT.key, Vectors.empty());
	}

	private static AgentInfo.Summary agent(boolean standard, ACell caps, AMap<AString, ACell> config, PrivateAgent.State privacy) {
		ACell record = Maps.of("config", config.assoc(Strings.create("caps"), caps));
		return new AgentInfo.Summary("scout", "Scout", "did:key:zScout", "did:key:zMe", "Sam", standard, "SLEEPING", "It broke", 3, 42,
			MODEL, "v/ops/agent/chat", INSTRUCTIONS, true, List.of(TOOL, "w/tools/odd"), List.of("w/skills"),
			List.of(new AgentInfo.Pin("w/notes/style", "House style", "skill", 4000)), List.of("The weather"), List.of("v/ops/gone"),
			7, 0, convex.core.util.JSON.toString(record), AgentPermissions.grants(caps), privacy)
			.limited(new TurnLimit(null, 1000, false)).naming(Map.of(TOOL, "Fetch a page"))
			.using(new AgentModel(MODEL, AgentModel.Source.OWN, null, null));
	}

	static AgentInfo.Summary scout() {
		return agent(false, AgentPermissions.caps(AgentTemplate.RESEARCH), setup(), PrivateAgent.State.NOT_PRIVATE);
	}

	private static AgentInfo.Summary main() {
		return agent(true, AgentPermissions.ASSISTANT, setup(), PrivateAgent.State.NOT_PRIVATE);
	}

	private static AgentInfo.Summary wide(boolean standard) {
		return agent(standard, covia.venue.Config.UNRESTRICTED, setup(), PrivateAgent.State.NOT_PRIVATE);
	}

	/** The page of an agent that is its owner's to change. */
	private static JComponent mine(AgentInfo.Summary a) {
		return AgentInspector.view(a, null, (was, now) -> { }, () -> { }, new AgentInspector.Choice(b -> { }, "It can post to Discord.", (w, c) -> { }),
			x -> { }, x -> { }, () -> { }, p -> { }, b -> { }, (from, c) -> { });
	}

	/** The page of one of Tau's own: nothing on it but the limit is the owner's to change. */
	private static JComponent kept(AgentInfo.Summary a) {
		return AgentInspector.view(a, null, null, () -> { }, null, x -> { }, x -> { }, null, null, null, null);
	}

	/** Every word on it, in order: {@code all} counts what is folded away too. */
	private static String words(Container in, boolean all) throws Exception {
		StringBuilder out = new StringBuilder();
		for (Component c : in.getComponents()) {
			if (!all && !c.isVisible()) continue;
			if (c instanceof Readout d) {
				var render = Readout.class.getDeclaredMethod("render");
				render.setAccessible(true);
				render.invoke(d);
				out.append(d.getDocument().getText(0, d.getDocument().getLength())).append('\n');
			} else if (c instanceof javax.swing.text.JTextComponent t) out.append(t.getText()).append('\n');
			else if (c instanceof JLabel l && l.getText() != null) out.append(l.getText()).append('\n');
			else if (c instanceof AbstractButton b) out.append('[').append(b.getText()).append("]\n");
			if (c instanceof Container inner) out.append(words(inner, all));
		}
		return out.toString();
	}

	private static List<String> buttons(Container in) {
		List<String> out = new ArrayList<>();
		for (Component c : in.getComponents()) {
			if (c instanceof PressButton b) out.add(b.getAccessibleContext().getAccessibleName());
			if (c instanceof Container inner) out.addAll(buttons(inner));
		}
		return out;
	}

	private static void has(String page, String... expected) {
		for (String s : expected) assertTrue(page.contains(s), s + " in: " + page);
	}

	private static void hasNot(String page, String... unexpected) {
		for (String s : unexpected) assertFalse(page.contains(s), s + " in: " + page);
	}

	@Test
	void eachThingAnOwnerCanChangeHasAButtonThatSaysSo() {
		List<String> names = buttons(mine(scout()));
		assertTrue(names.containsAll(List.of("Edit how Scout works", "Choose what Scout may do", "Change Scout's model",
			"Change what Scout always knows", "Change Scout's tools", "Change where Scout finds skills", "Change Scout's limit on one turn",
			AgentInspector.MAKE_UNRESTRICTED)), names.toString());
	}

	@Test
	void everythingThePageHasSaidIsStillOnIt() throws Exception {
		for (AgentInfo.Summary a : List.of(scout(), main(), wide(false), wide(true),
			agent(false, PrivateAgent.CAPS, setup(), PrivateAgent.State.PRIVATE),
			agent(false, AgentPermissions.caps(AgentTemplate.RESEARCH), changed(), PrivateAgent.State.NOT_PRIVATE))) {
			for (JComponent view : List.of(mine(a), kept(a))) {
				String page = words(view, true);
				has(page, "Last error", "It broke", "Unavailable", "v/ops/gone", "Agent ID", "did:key:zScout", "Owner", "did:key:zMe", "Operation",
					"v/ops/agent/chat", "Tasks", "Timeline", "42 events", "Raw", MODEL, "Claude Opus 4.8", "The last line.",
					"The weather", "House style", "w/notes/style", "4,000", TOOL, "Fetch a page", "w/tools/odd", "w/skills",
					"Read-only workspace access", "Everything else arrives by loading a skill that grants it.",
					"Limit on one turn", AgentInspector.limitLine(a.limit()), AgentInspector.limitNote(a.limit()),
					a.uses().sourceWords(), a.uses().keyWords());
				hasNot(page, "Agent DID");
				if (a.permissions() != null) for (AgentPermissions.Grant g : a.permissions()) has(page, g.words());
				else has(page, AgentPermissions.UNRESTRICTED_WORDS, "Unrestricted");
			}
		}
	}

	@Test
	void whatIsTechnicalIsFoldedAndWhatWentWrongNeverIs() throws Exception {
		String open = words(mine(scout()), false);
		has(open, "It broke", "v/ops/gone", "Make Scout yours", AgentCards.TECHNICAL);
		hasNot(open, "did:key:zMe", "Timeline", "Raw", TOOL, "v/ops/agent/chat");
	}

	@Test
	void unrestrictedSaysWhatItMeansWithoutAPress() throws Exception {
		String open = words(mine(wide(false)), false);
		has(open, "Unrestricted", "don't ask you first", "Your connections", "It can post to Discord.");
		String scoped = words(mine(scout()), false);
		has(scoped, "Scoped");
		hasNot(scoped, "It can post to Discord.");
	}

	@Test
	void itsReachIsCountedAsThePermissionsSay() throws Exception {
		AgentInfo.Summary a = scout();
		long asks = a.permissions().stream().filter(g -> g.asksFirst() != null).count(), alone = a.permissions().size() - asks;
		has(words(mine(a), false), alone + " things", asks + (asks == 1 ? " thing" : " things"));
		has(words(mine(a.searching(false)), false), (asks + 1) + " things"); // a search that asks waits too
		String page = words(mine(a), true);
		for (AgentPermissions.Grant g : a.permissions()) {
			assertEquals(g.asksFirst() != null, page.indexOf(g.words()) > page.indexOf("Asks you first"), g.words());
		}
	}

	@Test
	void theWaysBetweenTheSetsAreOfferedWhereTheyWere() {
		var none = PrivateAgent.State.NOT_PRIVATE;
		record Case(AgentInfo.Summary a, boolean scoped, boolean unrestricted) {
		}
		for (Case c : List.of(new Case(main(), false, true), new Case(wide(true), true, false), new Case(scout(), false, true),
			new Case(wide(false), false, false), new Case(agent(false, PrivateAgent.CAPS, setup(), PrivateAgent.State.PRIVATE), false, false),
			new Case(agent(false, AgentPermissions.caps(AgentTemplate.RESEARCH), setup(), none), false, true))) {
			List<String> names = buttons(mine(c.a()));
			assertEquals(c.scoped(), names.contains(AgentInspector.USE_SCOPED), names.toString());
			assertEquals(c.unrestricted(), names.contains(AgentInspector.MAKE_UNRESTRICTED), names.toString());
			assertTrue(names.contains("Choose what Scout may do"), names.toString());
		}
	}

	@Test
	void whatTheOwnerAlwaysAllowsAndItsSearchesCanBeTakenBack() throws Exception {
		AllowedChange allowed = new AllowedChange("scout", false, "w/notes", 1);
		String page = words(mine(scout().allowing(List.of(allowed)).searching(true)), true);
		has(page, "Always allowed", allowed.words().substring(1), AgentInspector.SEARCHES);
		assertEquals(2, page.split(java.util.regex.Pattern.quote("[" + AgentInspector.ASK_AGAIN + "]"), -1).length - 1, page);
		hasNot(page, "[" + AgentInspector.SEARCH_FREELY + "]");
		has(words(mine(scout().searching(false)), true), "[" + AgentInspector.SEARCH_FREELY + "]");
		hasNot(words(mine(scout()), true), AgentInspector.SEARCHES, AgentInspector.ASK_AGAIN);
	}

	@Test
	void theScopedAssistantsPageSaysWhatDoesNotAskAndWhatNeedsAGrant() throws Exception {
		String page = words(mine(main()), true);
		has(page, "Doesn't ask first", "Needs an extra grant");
		for (String s : AgentPermissions.DOES_NOT_ASK) has(page, s);
		for (String s : AgentPermissions.NEEDS_MORE) has(page, s);
		hasNot(words(mine(scout()), true), "Needs an extra grant");
	}

	@Test
	void whatWasChangedFromTausSetupIsOnItsOwnCardWithTheWayBack() throws Exception {
		AgentCards cards = AgentInspector.cards(mine(agent(false, AgentPermissions.ASSISTANT, changed(), PrivateAgent.State.NOT_PRIVATE)));
		has(words(cards.card(AgentSetting.TOOLS), true), AgentInspector.CHANGED + ": " + SetupDefaults.Part.TOOLS.label, "[" + AgentInspector.USE_DEFAULT + "]");
		has(words(cards.card(AgentSetting.KNOWS), true), AgentInspector.CHANGED + ": " + SetupDefaults.Part.CONTEXT.label);
		hasNot(words(mine(scout()), true), AgentInspector.CHANGED);
	}

	@Test
	void theInstructionsSayWhetherAnUpdateMayChangeThem() throws Exception {
		has(words(mine(scout()), false), AgentInspector.OWN_INSTRUCTIONS);
	}

	@Test
	void anAgentOfTausOwnAndAnEnvoySayWhyNothingCanBeChanged() throws Exception {
		JComponent god = kept(scout());
		assertEquals(List.of("Change Scout's limit on one turn"), buttons(god).stream().filter(s -> s != null && s.startsWith("Change")).toList());
		has(words(god, false), "How Scout is set up", "looks after");

		var terms = setup().assoc(covia.api.Fields.LOADS, Maps.of(tau.TauSkillsAdapter.ENVOY, Maps.of("skill", true)));
		JComponent envoy = mine(agent(false, AgentPermissions.caps(AgentTemplate.RESEARCH), terms, PrivateAgent.State.NOT_PRIVATE));
		List<String> names = buttons(envoy);
		for (String s : List.of("Choose what Scout may do", "Change Scout's tools", "Change what Scout always knows", AgentInspector.MAKE_UNRESTRICTED)) {
			assertFalse(names.contains(s), names.toString());
		}
		assertTrue(names.contains("Edit how Scout works"), names.toString());
		has(words(envoy, false), "can't be changed here");
	}

	private static AgentInfo.Summary linked(String accepts, boolean keyed) {
		String raw = "{\"agent\": {\"adapter\": \"a2a\", \"endpoint\": \"https://agents.example.org/rpc\""
			+ (keyed ? ", \"auth\": {\"kind\": \"bearer\", \"secret\": \"s/A2A_MINA_KEY\"}" : "") + "}, \"config\": {\"name\": \"Mina\""
			+ (accepts == null ? "" : ", \"accepts\": \"" + accepts + "\"") + "}}";
		return new AgentInfo.Summary("mina", "Mina", "did:key:zMina", "did:key:zMe", "Sam", false, "SLEEPING",
			null, 0, 0, null, null, null, true, List.of(), List.of(), List.of(), List.of(), List.of(), 0, 0, raw, List.of());
	}

	@Test
	void aLinkedAgentsPageSaysWhereItLivesItsKeyAndWhoMayMessageIt() throws Exception {
		assertTrue(AgentInspector.isLinked(linked(null, true)));
		assertFalse(AgentInspector.isLinked(scout()));
		assertEquals("Linked over A2A · lives on agents.example.org", AgentInspector.livesOn(linked(null, true)));
		List<String> keys = new ArrayList<>();
		JComponent view = AgentInspector.linkedView(linked("owner", true), null, null, new AgentInspector.LinkActions(x -> { }, keys::add));
		String page = words(view, false);
		has(page, "https://agents.example.org/rpc", "A2A_MINA_KEY", LinkedAgent.Accepts.OWNER.label, "leaves this computer");
		hasNot(page, "Scoped", "Unrestricted", "What Mina may do");
		for (AbstractButton b : AgentInspector.cards(view).card(AgentSetting.KEY).buttons()) b.doClick();
		assertEquals(List.of("A2A_MINA_KEY"), keys);
		assertTrue(buttons(view).contains("Change who may message Mina"));
		// With nothing to act through, or no key to replace, the page only says what is so.
		List<String> plain = buttons(AgentInspector.linkedView(linked(null, true), null, null, null));
		assertFalse(plain.contains("Replace Mina's key") || plain.contains("Change who may message Mina"), plain.toString());
		assertTrue(AgentInspector.cards(AgentInspector.linkedView(linked(null, false), null, null,
			new AgentInspector.LinkActions(x -> { }, keys::add))).card(AgentSetting.KEY).buttons().isEmpty());
	}

	@Test
	void whoMayMessageIsChosenAmongAllThreeEachWithWhatItMeans() throws Exception {
		Map<LinkedAgent.Accepts, JRadioButton> choices = new EnumMap<>(LinkedAgent.Accepts.class);
		String form = words(AgentCards.acceptsForm(LinkedAgent.Accepts.AGENTS, true, choices), true);
		assertEquals(3, choices.size());
		choices.forEach((c, b) -> {
			assertEquals(c == LinkedAgent.Accepts.AGENTS, b.isSelected());
			assertTrue(form.contains(AgentInspector.acceptsMeaning(c, true)), form);
		});
	}

	@Test
	void whatCameOfAChangeIsSaidOnItsCard() throws Exception {
		JComponent view = mine(scout());
		AgentInspector.said(view, AgentSetting.MODEL, true, "Saved it.");
		AgentInspector.said(view, AgentSetting.MODEL, false, "Couldn't save it.");
		String card = words(AgentInspector.cards(view).card(AgentSetting.MODEL), false);
		has(card, "Couldn't save it.");
		hasNot(card, "Saved it.");
		AgentInspector.said(view, AgentSetting.LIMIT, true, "A new limit.");
		has(words(view, true), "A new limit.");
		has(words(view, false), "A new limit."); // the fold it is in opens for it
	}

	@Test
	void aNewReadingKeepsWhatWasOpened() {
		JComponent before = mine(scout()), now = mine(scout());
		AgentInspector.cards(before).folds().get("permissions").set().accept(true);
		AgentInspector.cards(before).folds().get("instructions").set().accept(true);
		AgentInspector.keepPlace(before, now);
		var folds = AgentInspector.cards(now).folds();
		assertTrue(folds.get("permissions").open().getAsBoolean() && folds.get("instructions").open().getAsBoolean());
		assertFalse(folds.get("tools").open().getAsBoolean() || folds.get("technical").open().getAsBoolean());
	}

	@Test
	void theWayToThePermissionsOpensTheirList() {
		JComponent view = mine(scout());
		assertTrue(AgentInspector.revealPermissions(view));
		assertTrue(AgentInspector.cards(view).folds().get("permissions").open().getAsBoolean());
		assertFalse(AgentInspector.revealPermissions(new javax.swing.JPanel()));
	}

	/** At the docked inspector's width and at a wide window's, no card or word runs past the page, whatever it is called: {@link AgentCardsLookTest}. */
	static void nothingRunsPast() throws Exception {
		String name = "Quarterly research and reporting partner";
		AgentInfo.Summary s = scout();
		AgentInfo.Summary a = new AgentInfo.Summary(s.id(), name, s.did(), s.ownerDID(), s.ownerName(), false, s.status(), null, 0, 0, s.model(),
			s.operation(), s.systemPrompt().repeat(40), true, s.tools(), s.skillsets(), s.pins(), s.context(), List.of(), 1, 0, s.rawJson(),
			s.permissions(), s.privacy(), s.always(), s.limit(), s.uses(), false, s.toolNames());
		for (int at : new int[] { 320, 480, 900 }) {
			int width = com.formdev.flatlaf.util.UIScale.scale(at);
			JComponent view = mine(a);
			for (var fold : AgentInspector.cards(view).folds().values()) fold.set().accept(true);
			words(view, true); // drawn
			view.setSize(width, 1000);
			for (int i = 0; i < 4; i++) lay(view);
			for (AgentSetting setting : AgentSetting.values()) {
				SettingCard card = AgentInspector.cards(view).card(setting);
				if (card == null) continue;
				within(card, card, width);
			}
		}
	}

	private static void lay(Container in) {
		in.doLayout();
		for (Component c : in.getComponents()) if (c instanceof Container inner) lay(inner);
	}

	private static void within(Container card, Container in, int width) {
		for (Component c : in.getComponents()) {
			if (!c.isVisible() || c.getWidth() == 0) continue;
			var at = javax.swing.SwingUtilities.convertRectangle(c.getParent(), c.getBounds(), card);
			assertTrue(at.x >= 0 && at.x + at.width <= card.getWidth(), width + ": " + c.getClass().getSimpleName() + " " + at + " in " + card.getWidth());
			if (c instanceof AbstractButton b) assertTrue(b.getWidth() >= b.getPreferredSize().width, width + ": " + b.getText() + " is cut short: " + b.getWidth() + " of " + b.getPreferredSize().width);
			if (c instanceof Container inner && !(c instanceof Readout)) within(card, inner, width);
		}
	}

	@Test
	void aSettingWithNoPlaceSaysNothing() {
		JComponent view = AgentInspector.linkedView(linked(null, true), null, null, null);
		assertNull(AgentInspector.cards(view).card(AgentSetting.MODEL));
		AgentInspector.said(view, AgentSetting.MODEL, true, "x");
		assertNotNull(AgentInspector.cards(view).card(AgentSetting.ACCEPTS));
	}

	private final List<String> written = new ArrayList<>();
	private boolean leaves;
	private int asked, reread;

	private AgentCards editing() {
		JComponent view = AgentInspector.view(scout(), null, (from, to) -> written.add(from + " > " + to), () -> { }, (AgentInspector.Choice) null);
		AgentCards cards = AgentInspector.cards(view);
		cards.whileEditing(n -> {
			asked++;
			assertEquals("Scout", n);
			return leaves;
		}, () -> reread++);
		cards.edit();
		assertTrue(AgentInspector.editing(view));
		return cards;
	}

	@Test
	void instructionsAreChangedOnTheirOwnCard() throws Exception {
		AgentCards cards = editing();
		SettingCard card = cards.card(AgentSetting.INSTRUCTIONS);
		assertEquals(INSTRUCTIONS, cards.editor().text().getText());
		assertTrue(cards.editor().text().getFocusTraversalKeys(java.awt.KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS)
			.contains(java.awt.AWTKeyStroke.getAWTKeyStroke(java.awt.event.KeyEvent.VK_TAB, 0)), "Tab goes on to Save");
		assertFalse(card.buttons().getFirst().getParent().isVisible(), "Save and Cancel are the only buttons");
		cards.editor().text().setText("  You are Scout, and brief.  ");
		cards.editor().saveButton().doClick();
		assertEquals(List.of(INSTRUCTIONS + " > You are Scout, and brief."), written, "with what they were, to refuse a change made meanwhile");
		assertFalse(cards.editor().text().isEditable(), "while it saves");
		cards.said(AgentSetting.INSTRUCTIONS, true, "Saved.");
		assertFalse(cards.editing());
		assertTrue(card.buttons().getFirst().getParent().isVisible(), "Edit is back");
		assertEquals(1, words(card, false).split("Saved\\.", -1).length - 1, "said once");
	}

	@Test
	void aSaveThatFailsKeepsTheWords() throws Exception {
		AgentCards cards = editing();
		cards.editor().text().setText("New words");
		cards.editor().saveButton().doClick();
		cards.said(AgentSetting.INSTRUCTIONS, false, "It didn't go through.");
		assertTrue(cards.editing());
		assertEquals("New words", cards.editor().text().getText());
		assertTrue(cards.editor().text().isEditable());
		assertTrue(cards.editor().saveButton().isEnabled());
		assertTrue(words(cards.editor(), false).contains("It didn't go through."), "why, where the words are");
		cards.said(AgentSetting.MODEL, true, "Another setting's news.");
		assertTrue(cards.editing());
	}

	@Test
	void blankInstructionsAreNotSaved() throws Exception {
		AgentCards cards = editing();
		cards.editor().text().setText(" \n ");
		cards.editor().saveButton().doClick();
		assertTrue(written.isEmpty());
		assertTrue(cards.editing());
		assertTrue(words(cards.editor(), false).contains(InstructionsEditor.BLANK));
	}

	@Test
	void leavingAsksOnlyAboutUnsavedWords() {
		AgentCards cards = editing();
		cards.editor().cancelButton().doClick();
		assertFalse(cards.editing());
		assertEquals(0, asked);
		assertEquals(1, reread, "what was read meanwhile shows now");
		SettingCard card = cards.card(AgentSetting.INSTRUCTIONS);
		assertTrue(card.buttons().getFirst().getParent().isVisible());

		cards.edit();
		cards.editor().saveButton().doClick();
		assertFalse(cards.editing(), "nothing to save");
		assertTrue(written.isEmpty());

		cards.edit();
		cards.editor().text().append(" More.");
		assertFalse(cards.stopEditing());
		assertTrue(cards.editing(), "the owner stayed");
		leaves = true;
		var text = cards.editor().text();
		assertTrue(javax.swing.SwingUtilities.processKeyBindings(new java.awt.event.KeyEvent(text, java.awt.event.KeyEvent.KEY_PRESSED, 0, 0,
			java.awt.event.KeyEvent.VK_ESCAPE, java.awt.event.KeyEvent.CHAR_UNDEFINED)), "Escape, from the words");
		assertFalse(cards.editing());
		assertEquals(2, asked);
	}

	@Test
	void theDefaultIsTypedOverTheWordsSoUndoBringsThemBack() {
		AgentCards cards = editing();
		for (AbstractButton b : buttonsIn(cards.editor())) if (AgentInspector.DEFAULT_TEXT.equals(b.getText())) b.doClick();
		assertEquals(AgentInspector.defaultInstructions(scout()), cards.editor().text().getText());
		assertTrue(cards.editor().dirty());
		assertTrue(written.isEmpty(), "until it is saved");
	}

	private static List<AbstractButton> buttonsIn(Container in) {
		List<AbstractButton> out = new ArrayList<>();
		for (Component c : in.getComponents()) {
			if (c instanceof AbstractButton b) out.add(b);
			else if (c instanceof Container inner) out.addAll(buttonsIn(inner));
		}
		return out;
	}
}
