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

	@Test
	void theAcceptanceTableReadsAsRequestsAndRoutes() throws Exception {
		List<Case> cases = RoutingCheck.cases(Files.readString(Path.of("docs/SKILL_DISCOVERY.md")));
		assertTrue(cases.size() >= 20, "every row is read: " + cases.size());
		assertEquals(List.of(), cases.get(0).expected(), "plain chat expects no load");
		Case vault = cases.stream().filter(c -> c.request().startsWith("Save this in my document vault")).findFirst().orElseThrow();
		assertEquals(List.of("work", "files", "vault"), vault.expected());
		Case two = cases.stream().filter(c -> c.request().startsWith("Research this")).findFirst().orElseThrow();
		assertEquals(List.of("work", "research", "writing"), two.expected(), "a second route adds its steps");

		// A route starts at an entry point, so a renamed entry cannot leave a stale row behind.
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
