package tau.ui.inbox;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Insets;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;

import tau.Inbox;
import tau.ui.components.Card;
import tau.ui.components.StatusBadge;
import tau.ui.components.Disclosure;
import tau.ui.components.Labels;
import tau.ui.components.Panels;
import tau.ui.components.StatusLabel;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import tau.ui.components.Tone;

/**
 * One request as a decision card in the Inbox column: a rounded card on the
 * card ground with a 3 px bar while it is open, resolved ones sit quietly on
 * the panel, holding a
 * {@link Disclosure} whose header (chevron, title, who and when, a status chip)
 * is all that shows until it is opened, and then the body, the
 * {@link RequestForm}. Which card is open is the {@link InboxScreen}'s to say:
 * one request at a time.
 */
@SuppressWarnings("serial")
final class RequestCard extends Card {

	private final Inbox.Request request;
	private final RequestForm form;
	private final Disclosure disclosure;
	/** Who asks an open request, for its route line; null when there is none to draw. */
	private final tau.ui.orbit.Orbit.Node asker;
	/** Holds the route line once the card has been open. */
	private final JPanel line = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0)) {
		@Override
		public Dimension getMaximumSize() {
			return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
		}
	};
	private final JLabel title;
	private final JLabel meta;
	/** Marks one that ran out while the owner was away, until they have seen it. */
	private final JLabel isNew = new StatusBadge("New", null, Tone.ACCENT);
	private tau.ui.orbit.RouteLine route;

	RequestCard(Inbox.Request request, RequestForm.Listener listener, boolean expanded) {
		super(tau.ui.components.Theme.cardArc());
		this.request = request;
		setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
		setAlignmentX(LEFT_ALIGNMENT);
		// Room for the 3 px bar on the left of an open request.
		setBorder(BorderFactory.createEmptyBorder(1, 4, 1, 1));

		title = Labels.text(request.title());
		// Two points of slack, so a width rounded down never cuts the title's last letter.
		title.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 2));
		if (request.open()) Styles.classes(title, Styles.STRONG);
		JPanel text = Panels.column();
		text.add(title);
		text.add(meta = Labels.small(RequestForm.meta(request)));

		form = new RequestForm(request, listener);
		form.setBorder(BorderFactory.createEmptyBorder(0, 18, 14, 18));

		// Where an open request came from: the asker's node, a line, then yours. It folds away with the rest.
		asker = request.open() ? tau.ui.orbit.Orbit.asker(request, request.owner()) : null;
		line.setOpaque(false);
		line.setAlignmentX(LEFT_ALIGNMENT);
		line.setBorder(BorderFactory.createEmptyBorder(0, 18, 8, 12));
		line.setVisible(asker != null);
		form.setAlignmentX(LEFT_ALIGNMENT);
		JPanel body = Panels.column();
		body.add(line);
		body.add(form);

		JPanel marks = Panels.row();
		isNew.setVisible(false);
		marks.add(isNew);
		marks.add(chip(request));
		disclosure = new Disclosure(text, body).trailing(marks);
		disclosure.header().setMargin(new Insets(10, 12, 10, 12));
		disclosure.header().setToolTipText(request.open() ? "Show or hide this request" : "Show or hide the resolved request");
		onToggle(null);
		disclosure.setExpanded(expanded);
		add(disclosure);
	}

	/** Draws the route line as the card first opens, so its light travels then rather than while it is folded. */
	private void drawRoute() {
		if (asker != null && route == null) line.add(route = new tau.ui.orbit.RouteLine(asker));
	}

	/** The route line of an open request that has been opened, or null. */
	tau.ui.orbit.RouteLine route() {
		return route;
	}

	/** Whether to mark one that has ended as new, as a notice is. */
	void setFresh(boolean fresh) {
		if (request.open()) return;
		isNew.setVisible(fresh);
		if (fresh) Styles.classes(title, Styles.STRONG);
		else Styles.classes(title);
	}

	/** Whether it is marked as new, for tests. */
	boolean fresh() {
		return isNew.isVisible();
	}

	/** Says again how long is left, which is all of a card that changes as time passes. */
	void tick(long at) {
		String now = RequestForm.meta(request, at);
		if (!now.equals(meta.getText())) meta.setText(now);
	}

	/** Gives the card's own line the keyboard, which chooses nothing. */
	void takeFocus() {
		disclosure.header().requestFocusInWindow();
	}

	Inbox.Request request() {
		return request;
	}

	RequestForm form() {
		return form;
	}

	/** Runs {@code action} after the card folds or unfolds. */
	void onToggle(Runnable action) {
		disclosure.onToggle(() -> {
			if (expanded()) drawRoute();
			if (action != null) action.run();
		});
	}

	boolean expanded() {
		return disclosure.isExpanded();
	}

	void setExpanded(boolean expanded) {
		disclosure.setExpanded(expanded);
	}

	/** The amber "Waiting on you" badge while open; otherwise the outcome, quietly, with its icon. */
	private static JLabel chip(Inbox.Request r) {
		if (r.open()) return StatusBadge.waiting();
		StatusLabel outcome = switch (r.status() == null ? "" : r.status()) {
			case "answered" -> new StatusLabel("Answered", "circle-check", Tone.MUTED);
			case "rejected" -> new StatusLabel("Rejected", "circle-x", Tone.MUTED);
			case "expired" -> new StatusLabel("Expired", "hourglass", Tone.MUTED);
			case "cancelled" -> new StatusLabel("Withdrawn", "circle-x", Tone.MUTED);
			default -> new StatusLabel(String.valueOf(r.status()), "history", Tone.MUTED);
		};
		Styles.classes(outcome, Styles.SMALL);
		outcome.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 0));
		return outcome;
	}

	@Override
	public Dimension getMaximumSize() {
		return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
	}

	/**
	 * A decision card: the card ground (white on Light, raised navy on Dark)
	 * with a hairline edge; resolved requests sit back on the panel.
	 */
	@Override
	protected Color fill() {
		return request.open() ? Theme.card() : Theme.panel();
	}

	@Override
	protected Color outline() {
		return Theme.line();
	}

	/** An open request carries a 3 px bar on its left, in the theme's accent bar colour. */
	@Override
	protected void paintComponent(java.awt.Graphics g) {
		super.paintComponent(g);
		if (!request.open()) return;
		java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
		try {
			com.formdev.flatlaf.ui.FlatUIUtils.setRenderingHints(g2);
			int w = com.formdev.flatlaf.util.UIScale.scale(3);
			int inset = com.formdev.flatlaf.util.UIScale.scale(8);
			g2.setColor(Theme.sidebarBar());
			g2.fillRoundRect(0, inset, w, getHeight() - 2 * inset, w, w);
		} finally {
			g2.dispose();
		}
	}
}
