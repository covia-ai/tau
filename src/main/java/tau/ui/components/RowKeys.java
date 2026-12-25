package tau.ui.components;

import java.awt.Component;
import java.awt.Container;
import java.awt.FocusTraversalPolicy;
import java.awt.KeyboardFocusManager;
import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;

import javax.swing.AbstractAction;
import javax.swing.AbstractButton;
import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;

/**
 * Makes a column of row buttons (the sidebar, the Settings sections, the
 * chats) one stop for the keyboard. Tab enters at the selected row, or the
 * first, and leaves for whatever follows the column. Up, Down, Home and End
 * move between the rows, and Enter or Space opens one, as for any button.
 */
public final class RowKeys {

	private static final String ID = "tau.rowKeys.id";
	private static final String NAME = "rowKeys.";

	private RowKeys() {
	}

	/** Treats every button in {@code column}, however deep and whenever added, as one of its rows. */
	public static void install(JComponent column) {
		column.setFocusTraversalPolicy(new OneStop());
		column.setFocusTraversalPolicyProvider(true);
		bind(column, "UP", i -> i - 1);
		bind(column, "DOWN", i -> i + 1);
		bind(column, "HOME", i -> 0);
		bind(column, "END", i -> Integer.MAX_VALUE);
	}

	/**
	 * Lets the arrow keys reach the column {@code button} stands in. Swing
	 * keeps them on a toggle button for the others in its group, so without
	 * this they would stop there. Outside a column nothing changes.
	 */
	public static void row(JToggleButton button) {
		for (String key : new String[] { "UP", "DOWN" }) {
			String name = NAME + key;
			button.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key), name);
			button.getActionMap().put(name, new AbstractAction() {
				private static final long serialVersionUID = 1L;

				@Override
				public boolean accept(Object sender) {
					return move() != null;
				}

				@Override
				public void actionPerformed(ActionEvent e) {
					Action move = move();
					if (move != null) move.actionPerformed(e);
				}

				private Action move() {
					for (Container c = button.getParent(); c != null; c = c.getParent()) {
						if (c instanceof JComponent j && j.getActionMap().get(name) instanceof Action a) return a;
					}
					return null;
				}
			});
		}
	}

	/** Names {@code row} by what it stands for, so {@link #rebuild} can find its replacement. */
	public static <C extends JComponent> C id(C row, String id) {
		row.putClientProperty(ID, id);
		return row;
	}

	/**
	 * Runs {@code build}, which replaces the rows of {@code column}, and keeps
	 * the keyboard on the row it was on when the new rows still have it.
	 */
	public static void rebuild(JComponent column, Runnable build) {
		Component owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
		Object id = (owner instanceof JComponent c && column.isAncestorOf(c)) ? c.getClientProperty(ID) : null;
		build.run();
		if (id == null) return;
		for (AbstractButton row : rows(column)) {
			if (id.equals(row.getClientProperty(ID))) {
				row.requestFocusInWindow();
				return;
			}
		}
	}

	private static void bind(JComponent column, String key, IntUnaryOperator to) {
		String name = NAME + key;
		column.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(key), name);
		column.getActionMap().put(name, new AbstractAction() {
			private static final long serialVersionUID = 1L;

			@Override
			public void actionPerformed(ActionEvent e) {
				Component owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
				Component next = next(column, owner, to);
				if (next != null) next.requestFocusInWindow();
			}
		});
	}

	/** The row {@code to} leads to from {@code from}, stopping at either end; null when {@code from} is not a row. */
	static Component next(Container column, Component from, IntUnaryOperator to) {
		List<AbstractButton> rows = rows(column);
		int at = rows.indexOf(from);
		return (at < 0) ? null : rows.get(Math.clamp(to.applyAsInt(at), 0, rows.size() - 1));
	}

	/** The rows the keyboard can be on, in the order they stand. */
	static List<AbstractButton> rows(Container column) {
		List<AbstractButton> out = new ArrayList<>();
		collect(column, out);
		return out;
	}

	private static void collect(Container in, List<AbstractButton> out) {
		for (Component c : in.getComponents()) {
			if (!c.isVisible()) continue;
			if (c instanceof AbstractButton b) {
				if (b.isEnabled() && b.isFocusable()) out.add(b);
			} else if (c instanceof Container k) {
				collect(k, out);
			}
		}
	}

	/** One stop: into the column at the selected row, and out of it from any row. */
	private static final class OneStop extends FocusTraversalPolicy {
		@Override
		public Component getComponentAfter(Container column, Component c) {
			return null; // the next stop is outside, which the window's own policy finds
		}

		@Override
		public Component getComponentBefore(Container column, Component c) {
			return null;
		}

		@Override
		public Component getFirstComponent(Container column) {
			return getDefaultComponent(column);
		}

		@Override
		public Component getLastComponent(Container column) {
			return getDefaultComponent(column);
		}

		@Override
		public Component getDefaultComponent(Container column) {
			List<AbstractButton> rows = rows(column);
			for (AbstractButton b : rows) if (b.isSelected()) return b;
			return rows.isEmpty() ? null : rows.getFirst();
		}
	}
}
