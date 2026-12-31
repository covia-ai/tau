package tau.rooms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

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

	/** The form turns longer ones away in its own words, so its limits must be the venue's. */
	@Test
	void theLongestNameAndDescriptionAreTheVenuesOwn() throws Exception {
		AString me = Strings.create(Identity.of("rooms-longest-name").userDID(shared.venue().did()));
		engine().getVenueState().users().ensure(me.toString());
		var rooms = new Rooms(engine(), me.toString());
		assertEquals("n".repeat(Rooms.MAX_NAME_BYTES), rooms.create("n".repeat(Rooms.MAX_NAME_BYTES), null, false, false).name());
		Exception refused = assertThrows(Exception.class, () -> rooms.create("n".repeat(Rooms.MAX_NAME_BYTES + 1), null, false, false));
		assertEquals(Rooms.Kind.INVALID, Rooms.failure(refused).kind());
		assertEquals(Rooms.MAX_DESCRIPTION_BYTES,
			rooms.create("d", "d".repeat(Rooms.MAX_DESCRIPTION_BYTES), false, false).description().length());
		refused = assertThrows(Exception.class, () -> rooms.create("d", "d".repeat(Rooms.MAX_DESCRIPTION_BYTES + 1), false, false));
		assertEquals(Rooms.Kind.INVALID, Rooms.failure(refused).kind());
	}

	private static Engine engine() {
		return shared.venue().engine();
	}
}
