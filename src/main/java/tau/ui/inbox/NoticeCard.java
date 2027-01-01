package tau.ui.inbox;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Insets;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Date;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

import tau.Notifications.Kind;
import tau.Notifications.Notice;
import tau.ui.components.Buttons;
import tau.ui.components.Card;
import tau.ui.components.Disclosure;
import tau.ui.components.Labels;
import tau.ui.components.Panels;
import tau.ui.components.SelectableText;
import tau.ui.components.StatusBadge;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import tau.ui.components.Tone;
import tau.ui.orbit.Orbit;

/**
 * One notice in the Inbox column: the shape of a {@link RequestCard}, with
 * nothing to answer. The header says what happened, who says so and when; the
 * body holds the rest, an agent's reason quoted apart from the facts, and the
 * place the notice is about. Everything an agent wrote is shown as plain text.
 */
@SuppressWarnings("serial")
final class NoticeCard extends Card {

	/** What the owner can do with a notice. */
	interface Listener {
		/** Opens what the notice is about. Returns whether it could. */
		boolean open(Notice notice);

		/** The owner has acknowledged a security notice. */
		void seen(Notice notice);
	}

	private final Notice notice;
	private final boolean fresh;
	private final Disclosure disclosure;
	private final JPanel text = Panels.column();
	/** The notice's buttons: at the end of its line while folded, where they fit, and under its text once open. */
	private final JPanel buttons = Panels.row();
	private final JPanel tail = Panels.row();
	private final JPanel foot = Panels.row();
	/** Says that the notice's link didn't open, and gives its address; null until one doesn't. */
	private JPanel unopened;
	/** The security notice's acknowledgement, or null. */
	final JButton seen;
	/** Opens what the notice is about, or null when it names nowhere. */
	final JComponent open;

	/** {@code fresh}: marked as new, as it is for as long as the owner is looking at it for the first time. */
	NoticeCard(Notice notice, Listener listener, boolean fresh, boolean expanded) {
		super(Theme.cardArc());
		this.notice = notice;
		this.fresh = fresh;
		setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
		setAlignmentX(LEFT_ALIGNMENT);
		setBorder(BorderFactory.createEmptyBorder(1, 4, 1, 1));

		JLabel title = Labels.text(notice.title());
		title.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 2));
		if (fresh) Styles.classes(title, Styles.STRONG);
		text.add(title);
		text.add(Labels.small(from(notice) + "  ·  " + times(notice)));

		boolean pinned = pinned();
		seen = pinned ? Buttons.secondary("Seen") : null;
		if (seen != null) seen.addActionListener(e -> {
			seen.setEnabled(false);
			listener.seen(notice);
		});
		boolean leads = notice.place() != null || notice.connection() != null || notice.link() != null;
		open = leads ? Buttons.action(notice.action() != null ? notice.action() : "Open", () -> showUnopened(!listener.open(notice))) : null;

		JPanel body = Panels.column();
		body.setBorder(BorderFactory.createEmptyBorder(0, 18, 14, 18));
		if (notice.text() != null && !notice.text().isBlank()) body.add(left(new SelectableText(notice.text())));
		if (notice.reason() != null) {
			if (body.getComponentCount() > 0) body.add(Box.createVerticalStrut(8));
			body.add(left(Labels.small("The reason given")));
			body.add(left(new SelectableText("“" + notice.reason() + "”").italic()));
		}
		if (open != null || seen != null) {
			if (body.getComponentCount() > 0) body.add(Box.createVerticalStrut(10));
			if (seen != null) buttons.add(seen);
			if (open != null) {
				if (seen != null) buttons.add(Box.createHorizontalStrut(12));
				buttons.add(open);
			}
			foot.add(buttons);
			body.add(left(foot));
		}

		if (body.getComponentCount() == 0) {
			disclosure = null;
			JPanel plain = Panels.row();
			plain.setBorder(BorderFactory.createEmptyBorder(10, 34, 10, 12));
			plain.add(text);
			plain.add(Box.createHorizontalGlue());
			if (chip() != null) plain.add(chip());
			add(left(plain));
			return;
		}
		disclosure = new Disclosure(text, body);
		JLabel chip = chip();
		if (chip != null) tail.add(chip);
		disclosure.trailing(tail);
		// Its buttons are on the line too, and are named as themselves.
		disclosure.header().getAccessibleContext().setAccessibleName(notice.title() + ", " + from(notice) + ", " + times(notice)
			+ (chip == null ? "" : ", " + chip.getText()));
		disclosure.header().addComponentListener(new java.awt.event.ComponentAdapter() {
			@Override
			public void componentResized(java.awt.event.ComponentEvent e) {
				place();
			}
		});
		disclosure.onToggle(this::place);
		disclosure.header().setMargin(new Insets(10, 12, 10, 12));
		disclosure.header().setToolTipText("Show or hide this notice");
		disclosure.setExpanded(expanded);
		add(disclosure);
	}

	/**
	 * Shows, or takes away, what to do when the link didn't open. It is under
	 * the notice's line whether or not the notice is open, next to the button
	 * that was pressed.
	 */
	void showUnopened(boolean failed) {
		if (failed == (unopened != null)) return;
		if (failed) {
			unopened = Panels.column();
			unopened.setBorder(BorderFactory.createEmptyBorder(0, 18, 14, 18));
			unopened.add(left(new SelectableText("Your browser didn't open this page. Copy its address and paste it into your browser.")));
			if (notice.link() != null) {
				JPanel row = new JPanel(new java.awt.BorderLayout(8, 0));
				row.setOpaque(false);
				row.add(Buttons.copy("the address", notice::link), java.awt.BorderLayout.WEST);
				SelectableText address = SelectableText.technical(notice.link());
				address.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0)); // level with the icon
				row.add(address, java.awt.BorderLayout.CENTER);
				unopened.add(Box.createVerticalStrut(4));
				unopened.add(left(row));
			}
			add(left(unopened));
		} else {
			remove(unopened);
			unopened = null;
		}
		revalidate();
		repaint();
	}

	/** Whether it says that its link didn't open. */
	boolean unopened() {
		return unopened != null;
	}

	/** Puts the buttons where they are to be: never on a line too short for them and the whole title. */
	void place() {
		if (buttons.getComponentCount() == 0) return;
		boolean onLine = !expanded() && fits();
		if (onLine == (buttons.getParent() == tail)) return;
		if (onLine) {
			tail.add(buttons, 0);
			tail.add(Box.createHorizontalStrut(12), 1);
		} else {
			if (tail.getComponentCount() > 1) tail.remove(1);
			foot.add(buttons);
		}
		revalidate();
		repaint();
	}

	private boolean fits() {
		JComponent header = disclosure.header();
		Insets in = header.getInsets();
		int chip = (chip() == null) ? 0 : chip().getPreferredSize().width;
		int gaps = com.formdev.flatlaf.util.UIScale.scale(16 + 8 + 8 + 12 + 8); // the chevron, the gaps between, and some air
		return header.getWidth() >= in.left + text.getPreferredSize().width + buttons.getPreferredSize().width + chip + gaps + in.right;
	}

	/** Whether the buttons are on the folded line, for tests. */
	boolean buttonsOnLine() {
		return buttons.getParent() == tail;
	}

	/**
	 * When a notice arrived, led by its own time where that was well before:
	 * a reminder that came due while Tau was closed says when it was for.
	 */
	static String times(Notice notice) {
		String arrived = RequestForm.when(notice.created());
		String earlier = earlier(notice);
		return (earlier == null) ? arrived : earlier + "  ·  arrived " + arrived;
	}

	/**
	 * A notice's own time where it was well before its arrival, else null, said
	 * as what it is ("for 09:00") so it is not taken for the arrival: the clock
	 * time alone on the day it arrived, with the date on any other.
	 */
	static String earlier(Notice notice) {
		long then = notice.earlier();
		if (then == 0) return null;
		ZoneId zone = ZoneId.systemDefault();
		boolean sameDay = Instant.ofEpochMilli(then).atZone(zone).toLocalDate()
			.equals(Instant.ofEpochMilli(notice.created()).atZone(zone).toLocalDate());
		return "for " + (sameDay ? new SimpleDateFormat("HH:mm").format(new Date(then)) : RequestForm.when(then));
	}

	/**
	 * Who sent it, as the venue recorded it. An agent is always called one, as
	 * it may have any name, Tau's included, and only Tau's own say they are.
	 */
	static String from(Notice notice) {
		return switch (notice.sender()) {
			case TAU -> "From " + tau.Tau.APP_NAME;
			case GOD -> "From " + notice.agent();
			case AGENT -> "From your agent " + Orbit.nameOf(notice.owner() + "/g/" + notice.agent(), notice.agent());
			case OWNER -> "Sent as you, not by " + tau.Tau.APP_NAME;
			case OTHER -> "From " + notice.from();
		};
	}

	/** A security notice stays at the top until the owner has acknowledged it. */
	private boolean pinned() {
		return notice.kind() == Kind.SECURITY && notice.unread();
	}

	private JLabel chip() {
		if (pinned()) return new StatusBadge("Security", "circle-alert", Tone.ERROR);
		if (notice.kind() == Kind.FIX) return new StatusBadge("Needs fixing", "wrench", Tone.WARNING);
		return fresh ? new StatusBadge("New", null, Tone.ACCENT) : null;
	}

	private static JComponent left(JComponent c) {
		c.setAlignmentX(LEFT_ALIGNMENT);
		return c;
	}

	/** Gives the card's own line the keyboard, which acts on nothing. */
	void takeFocus() {
		if (disclosure != null) disclosure.header().requestFocusInWindow();
	}

	Notice notice() {
		return notice;
	}

	boolean fresh() {
		return fresh;
	}

	boolean expanded() {
		return disclosure != null && disclosure.isExpanded();
	}

	void setExpanded(boolean expanded) {
		if (disclosure != null) disclosure.setExpanded(expanded);
	}

	@Override
	public Dimension getMaximumSize() {
		return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
	}

	/** New ones on the card ground; the rest sit back on the panel, as ended requests do. */
	@Override
	protected Color fill() {
		return fresh || pinned() ? Theme.card() : Theme.panel();
	}

	@Override
	protected Color outline() {
		return pinned() ? Theme.error() : Theme.line();
	}
}
