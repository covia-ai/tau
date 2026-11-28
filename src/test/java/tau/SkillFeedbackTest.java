package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import convex.core.data.ACell;
import convex.core.data.Maps;
import convex.core.lang.RT;
import covia.grid.Venue;

/**
 * The skill-feedback backlog read from a principal's workspace: what
 * {@code report-skill-feedback} appends is read back, open entries before
 * resolved ones, and a status written later moves an entry to resolved.
 */
@Execution(ExecutionMode.CONCURRENT)
class SkillFeedbackTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@Test
	void readsReportsOpenFirstAndFollowsResolution() throws Exception {
		EmbeddedVenue venue = shared.venue();
		String did = Identity.of("feedback-reader").userDID(venue.did());
		Venue user = venue.clientAs(did);
		assertTrue(SkillFeedback.of(venue.workspace(did).value()).isEmpty(), "nothing reported yet");

		ACell first = user.run("v/ops/tau/report-skill-feedback",
			Maps.of("category", "missing-skill", "summary", "first", "failedAction", "load x")).get(10, TimeUnit.SECONDS);
		user.run("v/ops/tau/report-skill-feedback",
			Maps.of("category", "missing-skill", "summary", "second")).get(10, TimeUnit.SECONDS);
		String firstId = RT.str(RT.getIn(first, "id")).toString();

		List<SkillFeedback.Entry> entries = SkillFeedback.of(venue.workspace(did).value());
		assertEquals(2, entries.size());
		assertTrue(entries.stream().allMatch(SkillFeedback.Entry::open), "both open");
		SkillFeedback.Entry reported = entries.stream().filter(e -> e.id().equals(firstId)).findFirst().orElseThrow();
		assertEquals("load x", reported.failedAction());
		assertTrue(reported.created() > 0, "stamped when reported");
		assertNotNull(reported.reporter());

		user.run("v/ops/covia/write", Maps.of("path", "w/skill-feedback/" + firstId + "/status", "value", "resolved"))
			.get(10, TimeUnit.SECONDS);
		entries = SkillFeedback.of(venue.workspace(did).value());
		assertTrue(entries.get(0).open(), "the open entry comes first");
		SkillFeedback.Entry resolved = entries.get(1);
		assertEquals(firstId, resolved.id());
		assertFalse(resolved.open());
		assertEquals("resolved", resolved.status());
	}
}
