package tau;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import covia.venue.Engine;
import covia.venue.RequestContext;

/**
 * A room's rights are its owner's to give: another user, acting in person,
 * reads and posts in a private room only with the owner's grant, and the
 * rooms view shows each caller only the rooms they may read.
 */
class RoomRightsTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@Test
	void anotherUserNeitherReadsNorPostsInAPrivateRoom() throws Exception {
		AString owner = user("rights-owner");
		AString other = user("rights-other");
		String id = convex.core.lang.RT.getIn(internal("create", Maps.of("name", "rights-private"), RequestContext.of(owner)), "room").toString();
		internal("post", Maps.of("room", id, "text", "for the owner's people"), RequestContext.of(owner));
		assertThrows(Exception.class, () -> internal("read", Maps.of("room", id), RequestContext.of(other)));
		assertThrows(Exception.class,
			() -> internal("post", Maps.of("room", id, "text", "hello"), RequestContext.of(other)));
		assertNotNull(internal("read", Maps.of("room", id), RequestContext.of(owner)), "the owner still reads");
	}

	@Test
	void theRoomsViewShowsOnlyWhatTheCallerMayRead() throws Exception {
		AString owner = user("view-owner");
		AString other = user("view-other");
		String hidden = convex.core.lang.RT.getIn(internal("create", Maps.of("name", "view-private"), RequestContext.of(owner)), "room").toString();
		String open = convex.core.lang.RT.getIn(internal("create", Maps.of("name", "view-open", "public", Vectors.of(Strings.create("read"))), RequestContext.of(owner)), "room").toString();
		ACell mine = shared.venue().resolve(owner.toString(), "x/social/room");
		assertNotNull(convex.core.lang.RT.getIn(mine, hidden), "the owner sees their own room");
		ACell theirs = shared.venue().resolve(other.toString(), "x/social/room");
		assertNull(convex.core.lang.RT.getIn(theirs, hidden), "another user does not");
		assertNotNull(convex.core.lang.RT.getIn(theirs, open), "a room anyone may read shows");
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
