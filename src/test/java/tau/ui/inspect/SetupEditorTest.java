package tau.ui.inspect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import tau.chat.ChatSession;
import tau.chat.SetupDefaults.Part;

/** What the owner's changes to an agent's lists write, and that what they don't touch stays. */
class SetupEditorTest {

	private static final ACell ODD = Maps.of("operation", "v/ops/x/y", "name", "why");
	private static final String PIN = "v/skills/tau/research";

	private static final AMap<AString, ACell> CONFIG = Maps.of(
		"tools", Vectors.of(Strings.create("compact"), ODD, Strings.create("v/ops/memory")),
		"defaultTools", CVMBool.TRUE,
		"skillsets", Vectors.of("w/skills", "v/skills/tau-root"),
		"context", Vectors.of(Maps.of("op", "v/ops/a", "label", "First"), Strings.create("w/notes")),
		"loads", Maps.of(PIN, Maps.of("skill", CVMBool.TRUE), "w/plan", Maps.of("label", "The plan"),
			ChatSession.CONTEXT_LOAD_KEY, Maps.of("op", ChatSession.CONTEXT_OP),
			tau.OlderInstall.CONTEXT_LOAD_KEY, Maps.of("op", ChatSession.CONTEXT_OP), "w/gone", null));

	@Test
	void aListIsWhatItsLinesSayAndNothingUnchangedIsWritten() {
		assertTrue(SetupEditor.list(CONFIG, Part.LIBRARIES.key, "w/skills\n\n  v/skills/tau-root \nw/skills").isEmpty());
		assertTrue(SetupEditor.list(CONFIG, Part.SKILLS.key, " \n").isEmpty(), "none before, none now");
		assertTrue(SetupEditor.tools(CONFIG, "compact\nv/ops/memory", true).isEmpty(), "nor put in another order");
		assertEquals(Maps.of("skillsets", Vectors.of("v/skills/tau-root", "w/skills")),
			SetupEditor.list(CONFIG, Part.LIBRARIES.key, "v/skills/tau-root\nw/skills"), "the order is the owner's");
		assertEquals(Maps.of("tools", Vectors.of(Strings.create("v/ops/memory"), ODD)),
			SetupEditor.tools(CONFIG, "v/ops/memory", true), "what the form can't show is kept");
		assertEquals(Set.of(Part.WORKSPACE.key), SetupEditor.tools(CONFIG.assoc(Part.TOOLS.key, Vectors.of("compact")), "compact", false).keySet());
	}

	@Test
	void whatIsInEveryTurnIsAddedAndTakenAway() {
		assertEquals(List.of(PIN), SetupEditor.pinnedSkills(CONFIG));
		assertEquals(List.of("First", "w/notes", "The plan"), List.copyOf(SetupEditor.others(CONFIG).values()), "Tau's own context isn't offered");
		assertTrue(SetupEditor.everyTurn(CONFIG, PIN, Set.of()).isEmpty());

		List<String> keys = List.copyOf(SetupEditor.others(CONFIG).keySet());
		AMap<AString, ACell> change = SetupEditor.everyTurn(CONFIG, "w/skills/weekly-report", Set.of(keys.get(0), keys.get(2)));
		assertEquals(Vectors.of(Strings.create("w/notes")), change.get(Part.CONTEXT.key));
		AMap<AString, ACell> loads = RT.ensureMap(change.get(Strings.create("loads")));
		assertEquals(3, loads.count());
		for (String gone : List.of(PIN, "w/plan")) {
			assertTrue(loads.containsKey(Strings.create(gone)) && loads.get(Strings.create(gone)) == null, gone + ": an update merges, so a null takes it away");
		}
		assertEquals(CVMBool.TRUE, RT.getIn(loads, "w/skills/weekly-report", "skill"));
		assertFalse(loads.containsKey(Strings.create(ChatSession.CONTEXT_LOAD_KEY)));
	}
}
