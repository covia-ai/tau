package tau.ui.components;

import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Container;

import javax.swing.JComponent;
import javax.swing.JPanel;

/** Pages of which one is on view, chosen by name, and only that one laid out: each is on a {@link Sheet}. */
@SuppressWarnings("serial")
public final class Deck extends JPanel {

	private final CardLayout cards;

	public Deck() {
		super(new CardLayout());
		cards = (CardLayout) getLayout();
	}

	/** Brings the page added as {@code name} on view. */
	public void show(String name) {
		cards.show(this, name);
	}

	@Override
	protected void addImpl(Component page, Object name, int index) {
		super.addImpl(new Place((JComponent) page), name, index);
	}

	/** One page's place in the deck, which goes when its page is moved elsewhere. */
	private static final class Place extends Sheet {

		Place(JComponent page) {
			super(page);
		}

		@Override
		public void remove(int index) {
			super.remove(index);
			Container deck = getParent();
			if (getComponentCount() == 0 && deck != null) deck.remove(this);
		}
	}
}
