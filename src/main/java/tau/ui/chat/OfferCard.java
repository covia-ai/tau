package tau.ui.chat;

import java.awt.Component;

import javax.swing.JButton;

import net.miginfocom.swing.MigLayout;
import tau.Offer;
import tau.connections.Catalogue;
import tau.ui.components.Buttons;
import tau.ui.components.Card;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.components.Theme;

/**
 * The card an agent puts in its chat with {@code v/ops/tau/show}: what
 * pressing it does, in Tau's words, then why, in the agent's own and under its
 * name, and one button. Nothing happens until the owner presses it
 * ({@code docs/NAVIGATION.md}, "What an agent can offer").
 */
final class OfferCard {

	static final String GO = "Go there";
	static final String OPEN = "Open the form…";
	static final String GONE = "This place isn't in the window any more.";
	private static final int WIDTH = 420;

	private OfferCard() {
	}

	/**
	 * @param agent who offers it, as the chat names them
	 * @param place the names on screen of the place it goes to, or null for a form or when there is no such place
	 * @param take  what the button does
	 */
	static Component of(Offer offer, String agent, String place, Runnable take) {
		Card card = new Card().outline(Theme::line);
		card.setLayout(new MigLayout("insets 10 14 12 14, wrap 1, gapy 4", "[]", ""));
		card.setName("offer");
		card.setAlignmentX(Component.LEFT_ALIGNMENT);
		String title, words;
		if (offer.server() != null) {
			title = "Add the MCP server " + offer.server().name();
			words = "Opens Tau's form with this name and address filled in by " + agent + ". Check the address: that server "
				+ "gets any token you paste. Nothing is added until you say so.";
		} else if (offer.connect() != null) {
			title = "Connect " + Catalogue.get().byId(offer.connect()).name();
			words = "Opens Tau's form. Paste the token there, never in the chat.";
		} else {
			title = (place == null) ? offer.place().address() : "Go to " + place;
			words = (place == null) ? GONE : null;
		}
		card.add(text(title).bold());
		if (offer.server() != null) card.add(text(offer.server().address()).mono().small());
		card.add(text(agent + ": “" + offer.reason() + "”"));
		if (words != null) card.add(text(words).muted().small());
		if (offer.place() == null || place != null) {
			JButton button = Buttons.primary(offer.place() != null ? GO : OPEN);
			button.setName("offer-take");
			button.getAccessibleContext().setAccessibleName(title);
			button.addActionListener(e -> take.run());
			card.add(button, "gaptop 6");
		}
		return card;
	}

	private static SelectableText text(String words) {
		return new SelectableText(words).unfocusable().wrapAt(WIDTH);
	}
}
