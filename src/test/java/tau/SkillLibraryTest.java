package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AVector;
import convex.core.lang.RT;

/**
 * What {@link SkillLibrary} may not do quietly when it builds a directory for
 * each parent at launch: lose a child that a skill file names, or list one
 * skill where another was named. Neither shows in the skills themselves, so
 * both are checked against the venue that the build left.
 */
class SkillLibraryTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	/**
	 * The skills another takes the place of on purpose, by address: a skill
	 * that some parent names, then the one its name leads to instead. A skill
	 * is listed by the last part of its address, so Tau's own skill of a name
	 * takes the place of the venue's on every route.
	 *
	 * <p>An address missing from here means two skills have come to share a
	 * name. Decide which the assistant should get: add the pair here when
	 * Tau's is to take the venue's place, or give one a name of its own in
	 * {@link SkillLibrary#listedAs}, as the messaging bots have. A pair added
	 * here is also watched for the venue's changes
	 * ({@code tau.tools.ComparedSkills}).</p>
	 */
	static final Map<String, String> STAND_INS = Map.ofEntries(
		// Asking the owner goes through Tau's Inbox.
		Map.entry("v/skills/agents/hitl", TauSkillsAdapter.HITL),
		// Convex as Tau reaches it: read-only queries here, and payments asked of Njord.
		Map.entry("v/skills/convex/convex", TauSkillsAdapter.CONVEX),
		// Tau's managed files, the vault and drives; and the lattice as Tau lays it out.
		Map.entry("v/skills/data/files", TauSkillsAdapter.FILES),
		Map.entry("v/skills/data/lattice", TauSkillsAdapter.LATTICE),
		// Reaching an outside agent the way the owner's assistant can: a linked agent first.
		Map.entry("v/skills/grid/a2a", TauSkillsAdapter.A2A),
		// The owner's named access tokens: lists them and never returns a key.
		Map.entry("v/skills/ops-tools/mcp-tokens", TauSkillsAdapter.MCP_TOKENS));

	private static EmbeddedVenue venue;

	@BeforeAll
	static void boot() {
		venue = shared.venue();
	}

	@Test
	void everyChildAFileNamesIsListedUnderItsParent() throws IOException {
		Set<String> leftOut = new HashSet<>();
		for (String path : SkillLibrary.unavailable(venue.engine())) leftOut.add(SkillLibrary.name(path));
		Set<String> lost = new TreeSet<>();
		Set<String> parents = new TreeSet<>();
		int listed = 0;
		for (String path : TauSkillsAdapter.SHIPPED) {
			String parent = SkillLibrary.name(path);
			if (!parents.add(parent)) continue;
			// A skill this venue leaves out is listed nowhere, so no assistant misses its children.
			if (leftOut.contains(parent)) continue;
			AVector<ACell> children = RT.ensureVector(RT.getIn(SkillShapeTest.read(parent), "skill", "skills"));
			if (children == null) continue;
			Set<String> names = new HashSet<>();
			for (ACell each : children) {
				String child = RT.ensureString(each).toString();
				String name = SkillLibrary.listedAs(child);
				assertTrue(names.add(name), parent + " names two children that would both be listed as " + name);
				if (venue.resolve(venue.did(), SkillLibrary.BRANCH + parent + "/" + name) != null) listed++;
				else if (!leftOut.contains(name)) lost.add(parent + " → " + child);
			}
		}
		assertTrue(lost.isEmpty(), "A skill file names each of these as a child and the venue lists none there, so an "
			+ "assistant that loads the parent is never shown it. The venue has no skill at that address: it was "
			+ "renamed or removed, or its adapter is not on this venue. " + lost);
		assertTrue(listed > 100, "the listings were found at all: " + listed);
	}

	@Test
	void oneSkillTakesAnothersPlaceOnlyWhereThisSaysSo() {
		TauSkillsAdapter adapter = (TauSkillsAdapter) venue.engine().getAdapter("tauskills");
		Map<String, String> meant = new TreeMap<>();
		STAND_INS.forEach((named, listed) -> {
			// A venue without the adapter that brings a skill has no such pair.
			if (venue.resolve(venue.did(), named) != null) meant.put(named, listed);
		});
		assertEquals(meant, new TreeMap<>(adapter.standIns()),
			"Two skills share a name, so only one of them is listed. See STAND_INS for what to do");
		for (String listed : STAND_INS.values()) {
			assertTrue(TauSkillsAdapter.SHIPPED.contains(listed), listed + " is no longer shipped, so its line in STAND_INS goes");
		}
	}

	@Test
	void aSkillTauStandsInForIsWatchedForChanges() {
		Set<String> unwatched = new TreeSet<>(STAND_INS.keySet());
		unwatched.removeAll(tau.tools.ComparedSkills.WATCHED.keySet());
		assertTrue(unwatched.isEmpty(), "Tau's skill takes the place of each of these, and nothing would say when Covia "
			+ "changes one. Add it to ComparedSkills.WATCHED and keep a copy of it with ComparedSkills --record: " + unwatched);
		Set<String> shipped = new HashSet<>();
		for (String path : TauSkillsAdapter.SHIPPED) shipped.add(SkillLibrary.name(path));
		tau.tools.ComparedSkills.WATCHED.forEach((covias, taus) -> assertTrue(shipped.contains(taus),
			taus + " is no longer shipped, so " + covias + " leaves ComparedSkills.WATCHED and its kept copy goes"));
	}
}
