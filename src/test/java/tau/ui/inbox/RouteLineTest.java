package tau.ui.inbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import tau.Inbox;
import tau.ui.ReadsLook;

/** An open request card leads with where the request came from; a resolved one does not. Headless. */
@ReadsLook
class RouteLineTest {

	static final String ME = "did:key:zMe";
	private static final RequestForm.Listener NONE = new RequestForm.Listener() {
		@Override
		public void onAnswer(Inbox.Request r, Inbox.Answer a) {
		}

		@Override
		public void onReject(Inbox.Request r, String reason) {
		}
	};

	static Inbox.Request request(String from, String status) {
		Inbox.Ask ask = new Inbox.Ask("ok", "approval", "Send it?", true, true, List.of(), List.of(), List.of());
		return new Inbox.Request("r1", from, "Release notes", "Send email", null, List.of(ask), status, 0, 0, null, ME);
	}

	@Test
	void anOpenRequestFromYourAgentShowsASolidRouteNamedForIt() {
		RequestCard card = new RequestCard(request(ME + ":g:release", covia.grid.hitl.Hitl.OPEN.toString()), NONE, true);
		assertNotNull(card.route());
		assertEquals("Release notes", card.route().asker().name());
		assertFalse(card.route().asker().dashed(), "a request records no token, so its line is solid");
		assertEquals("Asked by Release notes, your agent, waiting on you", card.route().getAccessibleContext().getAccessibleName());
		var img = new java.awt.image.BufferedImage(300, 60, java.awt.image.BufferedImage.TYPE_INT_ARGB);
		card.route().setSize(card.route().getPreferredSize());
		var g = img.createGraphics();
		card.route().paint(g);
		g.dispose();
	}

	@Test
	@org.junit.jupiter.api.parallel.ResourceLock("tau.ui.orbit.Orbit.names")
	void tausOwnRequestDrawsTauOnceAsTheCoreAndNamesAskersAsTheSidebarDoes() {
		try {
			tau.ui.orbit.Orbit.setAgents(ME, "Tau",
				List.of(new tau.model.AgentRef("Tau", "Tau"), new tau.model.AgentRef("named-scout", "Scout")));
			Inbox.Request fromTau = new Inbox.Request("r2", ME + ":g:Tau", "Tau", "Demo outline", null, List.of(), "OPEN", 0, 0,
				null, ME);
			RequestCard tau = new RequestCard(withStatus(fromTau), NONE, true);
			assertTrue(tau.route().askerIsTau(), "Tau's own request starts at the core");
			Inbox.Request fromScout = new Inbox.Request("r3", ME + ":g:named-scout", "named-scout", "Pick a pull request", null, List.of(),
				"OPEN", 0, 0, null, ME);
			RequestCard scout = new RequestCard(withStatus(fromScout), NONE, true);
			assertFalse(scout.route().askerIsTau());
			assertEquals("Asked by Scout, your agent, waiting on you", scout.route().getAccessibleContext().getAccessibleName());
			assertTrue(RequestForm.meta(withStatus(fromScout)).startsWith("Asked by Scout"), "the card's meta uses the display name");
		} finally {
			tau.ui.orbit.Orbit.setAgents(null, null, null);
		}
	}

	static Inbox.Request withStatus(Inbox.Request r) {
		return new Inbox.Request(r.id(), r.from(), r.agent(), r.title(), null, r.asks(), covia.grid.hitl.Hitl.OPEN.toString(), 0, 0,
			null, ME);
	}

	@Test
	void aResolvedRequestHasNoRoute() {
		assertNull(new RequestCard(request(ME, "answered"), NONE, false).route());
	}
}
