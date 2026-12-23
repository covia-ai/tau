package tau;

import java.util.concurrent.CompletableFuture;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Strings;
import covia.exception.AuthException;
import covia.exception.ConflictException;
import covia.exception.InvalidInputException;
import covia.venue.RequestContext;

/**
 * The show operation ({@code v/ops/tau/show}): an agent offers its owner a
 * place in the window, or one of Tau's own forms, as a card in the chat they
 * share ({@code docs/NAVIGATION.md}). It checks the offer and answers with it.
 * The chat draws the card from that answer in its own record, and nothing on
 * screen moves until the owner presses it, so this changes nothing itself.
 */
final class ShowOperation {

	static final AString K_CARD = Strings.intern("card");
	private static final AString K_OPENS = Strings.intern("opens");
	private static final AString SHOWN = Strings.intern("In this chat, in Tau's window, for the owner to press");

	private final TauAdapter.App app;

	ShowOperation(TauAdapter.App app) {
		this.app = app;
	}

	CompletableFuture<ACell> invoke(RequestContext ctx, ACell input) {
		if (ctx == null || ctx.getAgentId() == null || ctx.getSessionId() == null) {
			throw new AuthException("A card goes in the chat an agent is having with its owner, so only an agent in a chat can show one");
		}
		Offer offer;
		try {
			offer = Offer.of(input);
		} catch (IllegalArgumentException e) {
			throw new InvalidInputException(e.getMessage());
		}
		return WindowOperation.read(app, ctx).thenApply(view -> {
			if (view.principal() == null) throw new ConflictException("Tau is locked, so there is no chat on screen to show a card in");
			String opens = (offer.connect() != null) ? "The Connect form for " + offer.connect()
				: (offer.server() != null) ? "The Add an MCP server form" : Offer.names(view.places(), offer.place());
			if (opens == null) {
				throw new InvalidInputException("There is no place " + offer.place() + ". v/ops/tau/window with map: true lists them");
			}
			return offer.toCell().assoc(K_CARD, SHOWN).assoc(K_OPENS, Strings.create(opens));
		});
	}
}
