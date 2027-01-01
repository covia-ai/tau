package tau.ui.inbox;

import java.awt.Dimension;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.ToIntFunction;

import javax.swing.ButtonGroup;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import net.miginfocom.swing.MigLayout;

import tau.ui.components.Borders;
import tau.ui.components.Buttons;
import tau.ui.components.Chip;
import tau.ui.components.Lucide;
import tau.ui.components.Theme;

/**
 * The bar above the Inbox: a search box, when the next request expires, and
 * below them a filter for each {@link InboxFilter kind} with how many there
 * are. With nothing in the Inbox it takes no room.
 */
@SuppressWarnings("serial")
final class InboxBar extends JPanel {

	private final JTextField search = new JTextField();
	/** When the next open request expires; hidden when none does. */
	private final Chip expires = new Chip(" ");
	private final Map<InboxFilter, JToggleButton> filters = new EnumMap<>(InboxFilter.class);
	private InboxFilter filter = InboxFilter.ALL;
	private final Runnable changed;
	/** Set while the bar puts itself back, which its host asked for and needs no telling of. */
	private boolean quiet;

	/** {@code changed} runs whenever the owner narrows the Inbox or widens it. */
	InboxBar(Runnable changed) {
		super(new MigLayout("insets 10 18 8 14, gap 0, fillx, hidemode 3", "[grow 1, 120:300:340][grow 100, push][]", "[32::][]"));
		this.changed = changed;
		setOpaque(false);
		setBorder(Borders.hairline(false, false, true, false));

		search.putClientProperty("JTextField.placeholderText", "Find a request or notice");
		search.putClientProperty("JTextField.leadingIcon", Lucide.icon("search", 14, Theme::muted));
		search.putClientProperty("JTextField.showClearButton", true);
		search.getAccessibleContext().setAccessibleName("Find a request or notice");
		search.getDocument().addDocumentListener(new DocumentListener() {
			@Override
			public void insertUpdate(DocumentEvent e) {
				tell();
			}

			@Override
			public void removeUpdate(DocumentEvent e) {
				tell();
			}

			@Override
			public void changedUpdate(DocumentEvent e) {
				// attributes only: the words are the same
			}
		});
		add(search, "growx");
		expires.setToolTipText("Requests waiting for your decision");
		add(expires, "skip 1");

		JPanel row = new JPanel(new MigLayout("insets 6 0 0 0, gap 4", "", ""));
		row.setOpaque(false);
		ButtonGroup group = new ButtonGroup();
		for (InboxFilter f : InboxFilter.values()) {
			JToggleButton b = Buttons.filter(f.label, f == filter);
			b.addActionListener(e -> {
				filter = f;
				tell();
			});
			group.add(b);
			filters.put(f, b);
			row.add(b, "wmin pref");
		}
		// Its own row whether or not a time shows: a hidden component's wrap counts for nothing.
		add(row, "newline, span, growx 0");
	}

	private void tell() {
		if (!quiet) changed.run();
	}

	InboxFilter filter() {
		return filter;
	}

	/** What is being looked for, or an empty string. */
	String query() {
		return search.getText().strip();
	}

	/** Whether the owner sees only part of the Inbox. */
	boolean narrowed() {
		return filter != InboxFilter.ALL || !query().isEmpty();
	}

	/** Back to everything, without telling the host. */
	void widen() {
		quiet = true;
		try {
			search.setText("");
			filter = InboxFilter.ALL;
			filters.get(filter).setSelected(true);
		} finally {
			quiet = false;
		}
	}

	/** Puts how many there are of each kind on its filter, whatever is being looked for. */
	void count(ToIntFunction<InboxFilter> of) {
		filters.forEach((f, b) -> b.setText(f.label + " " + of.applyAsInt(f)));
		setVisible(of.applyAsInt(InboxFilter.ALL) > 0);
	}

	/** "Next expires in 28 min", or null when nothing does. */
	void expires(String soonest) {
		expires.setText(soonest != null ? soonest : " ");
		expires.setVisible(soonest != null);
	}

	/** The search box, for tests and for where the keyboard is. */
	JTextField search() {
		return search;
	}

	/** One filter's button, for tests. */
	JToggleButton button(InboxFilter f) {
		return filters.get(f);
	}

	@Override
	public Dimension getMinimumSize() {
		return new Dimension(0, getPreferredSize().height);
	}
}
