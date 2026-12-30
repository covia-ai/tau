package tau.rooms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.grid.Job;
import covia.grid.Status;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.Identity;
import tau.SharedVenue;

/**
 * The Rooms screen's own wait on a room, given up on when the owner leaves
 * the room, ends its job: left running, it would hold the venue's close for
 * the whole shutdown grace, as at exit.
 */
class RoomWaitTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@Test
	void aWaitGivenUpOnEndsItsJob() throws Exception {
		AString me = Strings.create(Identity.of("rooms-wait-given-up").userDID(shared.venue().did()));
		engine().getVenueState().users().ensure(me.toString());
		var rooms = new Rooms(engine(), me.toString());
		String id = rooms.create("given-up", null, false, false).id();
		String observation = rooms.read(id, null, null, 1).observation();

		CompletableFuture<Job> started = new CompletableFuture<>();
		CompletableFuture<Rooms.Page> wait = rooms.await(id, observation, 60_000,
			started::complete);
		Job job = started.get(20, TimeUnit.SECONDS);
		assertFalse(job.isFinished(), "the room has no posts, so the wait waits");

		wait.cancel(true);
		assertEquals(Status.CANCELLED, job.getStatus(), "leaving the room ends the wait's job");
	}

	private static Engine engine() {
		return shared.venue().engine();
	}
}
