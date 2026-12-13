package tau;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import covia.grid.Job;
import covia.grid.Venue;

/**
 * Who may put a task to a god: this Tau's owner (in person, or through their
 * agents and tokens) and the venue itself. Any other user of the venue is
 * refused before the bridge lends anything.
 */
class GodAskersTest {

	private static final long TIMEOUT = 30;
	private static final String TASK_LLM = "v/test/ops/taskllm";

	private static Path home;
	private static EmbeddedVenue venue;
	private static String ownerDID;

	@BeforeAll
	static void boot() throws Exception {
		home = Files.createTempDirectory("god-askers");
		venue = EmbeddedVenue.launch(SharedVenue.config(home));
		ownerDID = Identity.of("god-askers-owner").userDID(venue.did());
		venue.tau().saveOwner(Identity.of("god-askers-owner").toCell());
		Odin.ensure(venue, TASK_LLM);
	}

	@AfterAll
	static void stop() {
		if (venue != null) venue.close();
	}

	@Test
	void theOwnerMayAskOdin() throws Exception {
		assertNotNull(run(venue.clientAs(ownerDID), Odin.OP_ASK, Maps.of("request", "Hello Odin.")));
	}

	@Test
	void anotherUserMayNot() {
		String other = Identity.of("god-askers-other").userDID(venue.did());
		assertThrows(Exception.class, () -> run(venue.clientAs(other), Odin.OP_ASK,
			Maps.of("request", "Hello Odin.", "timeout", 0L)), "only the owner and the venue task the gods");
	}

	private static ACell run(Venue client, String op, AMap<AString, ACell> input) throws Exception {
		Job job = client.invoke(op, input).get(TIMEOUT, TimeUnit.SECONDS);
		return job.future().get(TIMEOUT, TimeUnit.SECONDS);
	}
}
