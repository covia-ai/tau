package tau.ui.rooms;

import java.awt.KeyboardFocusManager;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import convex.core.data.ACell;
import convex.core.lang.RT;
import covia.api.Fields;
import net.miginfocom.swing.MigLayout;
import tau.Ids;
import tau.rooms.Asked;
import tau.rooms.Rooms;
import tau.ui.Problems;
import tau.ui.components.Buttons;

/**
 * Who was asked by name in a room and has not posted since, and beneath, for
 * each of your own agents among them, a button that has it answer, or how that
 * is going. A mention alone wakes nobody (docs/ROOMS.md, Asked by name), so
 * the press is what starts the agent. Hidden while nobody is waited on.
 */
@SuppressWarnings("serial")
final class AskedLine extends JPanel {

	/** One name waited on: {@code reach} is null for anyone but your own agents, and {@code turn} until it is asked here. */
	record Row(Asked.Ask ask, Rooms.Reach reach, Turn turn) {
	}

	/**
	 * An agent asked to answer, from the press until it posts. {@code session}
	 * is its chat, null until known, and {@code ended} says why no post came of
	 * it, null while the agent is still at it.
	 */
	record Turn(String session, String ended) {

		static Turn starting() {
			return new Turn(null, null);
		}

		static Turn working(String session) {
			return new Turn(session, null);
		}

		/** The turn finished, with {@code waiting} still waited on, or null when the room can't be read; null when {@code ask} is not among them, since the agent has posted. */
		static Turn finished(String session, Asked.Ask ask, List<Asked.Ask> waiting) {
			if (waiting == null) return new Turn(session, "finished, but the room can't be read to see whether it posted.");
			return waiting.contains(ask) ? new Turn(session, "finished without posting here.") : null;
		}

		static Turn failed(String session, Throwable e) {
			return new Turn(session, e instanceof CancellationException ? "was stopped before it answered."
				: "couldn't answer. " + Problems.describe(e).line());
		}

		boolean working() {
			return ended == null;
		}
	}

	private final Consumer<Asked.Ask> ask;
	private final BiConsumer<String, String> openChat;
	private final JLabel names = PlainText.small("");
	private List<Row> shown = List.of();

	/**
	 * @param ask      has an agent answer the post that asked it
	 * @param openChat opens an agent's chat, by the agent and the session
	 */
	AskedLine(Consumer<Asked.Ask> ask, BiConsumer<String, String> openChat) {
		super(new MigLayout("insets 0, fillx, wrap 1, gapy 2, hidemode 3", "[grow,fill]", ""));
		this.ask = ask;
		this.openChat = openChat;
		setOpaque(false);
		setVisible(false);
	}

	/**
	 * Shows {@code rows}, leaving the line as it is when nothing changed, so
	 * the keyboard keeps its place in it.
	 *
	 * @return whether the button the keyboard was on has gone
	 */
	boolean show(List<Row> rows) {
		if (rows.equals(shown)) return false;
		shown = List.copyOf(rows);
		var focused = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
		boolean held = focused != null && SwingUtilities.isDescendingFrom(focused, this);
		removeAll();
		names.setText(PlainText.visible(text()));
		add(names, "wmin 0");
		for (Row r : rows) {
			if (r.reach() == null) continue;
			if (r.turn() != null) add(turn(r), "wmin 0");
			if (r.reach() != Rooms.Reach.CAN) add(cannot(r), "wmin 0");
			else if (r.turn() == null) add(line(null, Buttons.action("Ask " + r.ask().name() + " to answer", () -> ask.accept(r.ask()))), "wmin 0");
		}
		setVisible(!rows.isEmpty());
		revalidate();
		repaint();
		return held;
	}

	private String text() {
		List<String> waiting = new ArrayList<>();
		for (Row r : shown) {
			waiting.add((r.ask().kind() == Asked.Kind.OWNER ? "you" : r.ask().name()) + " (#" + Rooms.shortID(r.ask().post()) + ")");
		}
		return "Asked by name, not posted since: " + String.join(", ", waiting);
	}

	/** Why an agent isn't offered. */
	private static JComponent cannot(Row r) {
		return line(r.ask().name() + (r.reach() == Rooms.Reach.ELSEWHERE ? " lives elsewhere, so it can't read this room."
			: " isn't allowed to read and post here. Its page has its permissions."));
	}

	/** How an agent asked here is getting on. */
	private JComponent turn(Row r) {
		String agent = r.ask().name();
		Turn turn = r.turn();
		List<JComponent> does = new ArrayList<>();
		if (turn.session() != null) does.add(Buttons.quiet("Open its chat", () -> openChat.accept(agent, turn.session())));
		if (!turn.working() && r.reach() == Rooms.Reach.CAN) does.add(Buttons.quiet("Ask again", () -> ask.accept(r.ask())));
		return line(turn.working() ? agent + " is answering…" : agent + " " + turn.ended(), does.toArray(JComponent[]::new));
	}

	private static JComponent line(String text, JComponent... does) {
		JPanel p = new JPanel(new MigLayout("insets 0, gapx 8", "", ""));
		p.setOpaque(false);
		if (text != null) p.add(PlainText.small(text), "wmin 0");
		for (JComponent c : does) p.add(c, "w pref!");
		return p;
	}

	/** The names line, for tests: null when none shows. */
	String shownText() {
		return isVisible() ? names.getText() : null;
	}

	/** The chat a turn runs in, from its job's record or its result; null when it names none yet. */
	static String session(ACell record) {
		return Ids.text(RT.getIn(record, Fields.SESSION_ID));
	}
}
