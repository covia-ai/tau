package tau.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tau.TauSkillsAdapter;
import tau.tools.RoutingCheck.Case;
import tau.tools.RoutingCheck.Result;

/**
 * The routing check's own parts that need no model: it reads the acceptance
 * table as written, and judges a run against it. The check itself asks a real
 * model and is run by hand.
 */
class RoutingCheckTest {

	private static final String TABLE = """
		## Acceptance checks

		| Owner's request | Expected route | Check |
		|---|---|---|
		| “What is a prime number?” | No load | Plain chat stays small. |
		| “Save this.” | `work → files → vault` | Use the `intended` store. |
		| “Research this, then write.” | `work → research`, then `writing` | Reuse the parent. |
		| “Open that page”, “copy that” | `system → interface` | Two requests, one route. |

		### After the table

		| “Not a case.” | `system` | Outside the section. |
		""";

	@Test
	void aTableReadsAsRequestsAndRoutes() {
		List<Case> cases = RoutingCheck.cases(TABLE);
		assertEquals(5, cases.size(), "the section's requests and no others");
		assertEquals(new Case("What is a prime number?", List.of()), cases.get(0), "plain chat expects no load");
		assertEquals(List.of("work", "files", "vault"), cases.get(1).expected(), "the check's own words are not part of the route");
		assertEquals(List.of("work", "research", "writing"), cases.get(2).expected(), "a second route adds its steps");
		assertEquals(new Case("Open that page", List.of("system", "interface")), cases.get(3), "a row of two requests is two cases");
		assertEquals(new Case("copy that", List.of("system", "interface")), cases.get(4), "each with the row's route");
	}

	@Test
	void everyRouteInTheDocumentStartsAtAnEntryPoint() throws Exception {
		List<Case> cases = RoutingCheck.cases(Files.readString(Path.of("docs/SKILL_DISCOVERY.md")));
		assertFalse(cases.isEmpty());
		for (Case c : cases) {
			assertFalse(c.request().contains("“") || c.request().contains("”"), c.request() + " is one request, as the owner would say it");
		}
		// So a renamed entry cannot leave a stale row behind.
		Set<String> entries = new HashSet<>();
		for (String path : TauSkillsAdapter.ENTRIES) entries.add(path.substring(path.lastIndexOf('/') + 1));
		for (Case c : cases) {
			if (!c.expected().isEmpty()) assertTrue(entries.contains(c.expected().get(0)), c.request() + " starts at " + c.expected());
		}
	}

	@Test
	void aRunIsJudgedByWhatTheRouteNeeds() {
		Case route = new Case("Note this", List.of("work", "notes"));
		assertTrue(new Result(route, List.of("work", "notes", "files")).hit(), "a further load is no miss");
		assertFalse(new Result(route, List.of("work")).hit());
		Case plain = new Case("What is a prime number?", List.of());
		assertTrue(new Result(plain, List.of()).hit());
		assertFalse(new Result(plain, List.of("work")).hit(), "plain chat stays small");
		assertTrue(RoutingCheck.report("m", List.of(new Result(route, List.of("work")))).endsWith("0 of 1 as expected."));
	}
}
