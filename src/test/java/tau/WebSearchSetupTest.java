package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.venue.RequestContext;

/**
 * With no search provider key and no search address, a search says web
 * search isn't set up, sends nothing, and "Left this computer" has no search
 * host. Run as a user on the shared venue, which sets no search address.
 */
class WebSearchSetupTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@Test
	void withNeitherAKeyNorAnAddressSearchSaysItIsNotSetUp() {
		EmbeddedVenue venue = shared.venue();
		AString owner = Strings.create(Identity.of("web-search-setup").userDID(venue.did()));
		venue.engine().getVenueState().users().ensure(owner.toString());
		Exception e = assertThrows(Exception.class, () -> venue.engine().jobs()
			.invokeInternal(WebGateway.SEARCH_OP, Maps.of("query", "anything"), RequestContext.of(owner))
			.get(30, TimeUnit.SECONDS));
		Throwable c = e;
		while (c.getCause() != null && c.getCause() != c) c = c.getCause();
		assertEquals(WebGateway.NO_SEARCH, c.getMessage());
		assertTrue(c.getMessage().endsWith(WebGateway.NOTHING_SENT), "Left this computer leaves it out");
		assertNull(WebGateway.searchHost(venue.engine(), owner.toString()));
	}
}
