package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Index;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.grid.Job;
import covia.grid.Status;
import covia.venue.Engine;
import covia.venue.RequestContext;

/**
 * What the Rooms screen stands on: reading {@code x/social/room} gives the owner, in
 * person, every room on the venue, so no list operation is needed; a wait made
 * as an ordinary invocation (an outside agent over MCP, or an agent's wait past
 * its tool-call limit) is a job the owner sees in Jobs and can cancel there,
 * while the screen's own wait, made in process, leaves no job.
 */
class RoomListingAndWaitsTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@Test
	void theRoomsViewShowsTheOwnerTheRoomsTheyMayRead() throws Exception {
		AString me = user("rooms-list-me");
		AString other = user("rooms-list-other");
		String mine = convex.core.lang.RT.getIn(internal("create", Maps.of("name", "list-mine"), RequestContext.of(me)), "room").toString();
		String theirs = convex.core.lang.RT.getIn(internal("create", Maps.of("name", "list-theirs"), RequestContext.of(other)), "room").toString();

		ACell view = shared.venue().resolve(me.toString(), "x/social/room");
		assertNotNull(view, "the owner reads the rooms view");
		assertNotNull(RT.getIn(view, mine), "their own room");
		assertNull(RT.getIn(view, theirs), "not another user's private room, which needs that user's grant");
		assertNotNull(RT.getIn(view, mine, "owner"), "each with its owner, so the screen can tell whose it is");
	}

	@Test
	void aRecordedWaitIsAJobTheOwnerCanCancelAndTheScreensOwnWaitIsNot() throws Exception {
		AString me = user("rooms-wait-me");
		RequestContext ctx = RequestContext.of(me);
		String id = convex.core.lang.RT.getIn(internal("create", Maps.of("name", "wait-jobs"), ctx), "room").toString();

		ACell observation = RT.getIn(internal("read", Maps.of("room", id), ctx), "observation");
		Job recorded = engine().jobs().invokeOperation("v/ops/social/room/wait",
			Maps.of("room", id, "observation", observation, "timeout", 60_000L), ctx);
		assertTrue(jobs(ctx).containsKey(recorded.getID()), "a recorded wait shows in Jobs");
		engine().jobs().cancelJob(recorded.getID(), ctx);
		assertEquals(Status.CANCELLED, RT.getIn(engine().jobs().getJobData(recorded.getID(), ctx), "status"),
			"and Jobs cancels it");

		long before = jobs(ctx).count();
		// Waiting from the empty snapshot: the room has no posts yet, and its first is what the screen wants.
		CompletableFuture<ACell> own = engine().jobs().invokeInternal("v/ops/social/room/wait",
			Maps.of("room", id, "observation", observation, "timeout", 60_000L), ctx);
		assertEquals(before, jobs(ctx).count(), "the screen's own wait leaves no job");
		internal("post", Maps.of("room", id, "text", "wakes it"), ctx);
		assertFalse(RT.ensureVector(RT.getIn(own.get(20, TimeUnit.SECONDS), "posts")).isEmpty(), "and a post answers it");
	}

	private static Index<?, ?> jobs(RequestContext ctx) {
		return engine().jobs().getJobs(ctx);
	}

	private static ACell internal(String op, ACell input, RequestContext ctx) throws Exception {
		return engine().jobs().invokeInternal("v/ops/social/room/" + op, input, ctx).get(20, TimeUnit.SECONDS);
	}

	private static Engine engine() {
		return shared.venue().engine();
	}

	private static AString user(String name) {
		AString did = Strings.create(Identity.of(name).userDID(shared.venue().did()));
		engine().getVenueState().users().ensure(did.toString());
		return did;
	}
}
