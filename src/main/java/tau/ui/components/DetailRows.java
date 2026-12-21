package tau.ui.components;

import java.util.Locale;

import javax.swing.JPanel;

import net.miginfocom.swing.MigLayout;

/** Fields in a two-column detail view. The screen chooses the fields and their order. */
public final class DetailRows {
	private final JPanel panel;

	public DetailRows(JPanel panel) {
		this.panel = panel;
	}

	public void text(String label, String value) {
		value(label, value, null, false, null);
	}

	public void copyable(String label, String value) {
		copyable(label, value, value);
	}

	/** The name a person recognises, with Copy for the original value. */
	public void copyable(String label, String shown, String original) {
		value(label, shown, original, false, null);
	}

	public void code(String label, String value) {
		value(label, value, value, true, null);
	}

	public void reference(String label, EntityLink link) {
		value(label, link.id(), link.id(), true, link);
	}

	public void link(String label, EntityLink link) {
		panel.add(Labels.small(label), "aligny top");
		panel.add(link.button(), "growx 0");
	}

	private void value(String label, String shown, String original, boolean mono, EntityLink link) {
		if (shown == null) return;
		panel.add(Labels.small(label), "aligny top");
		JPanel line = new JPanel(new MigLayout("insets 0, fillx, gap 4", "[grow,fill][][]", "[top]"));
		line.setOpaque(false);
		SelectableText text = new SelectableText(shown);
		if (mono) text.mono();
		line.add(text, "growx, wmin 0");
		if (original != null) line.add(Buttons.copy("the " + label.toLowerCase(Locale.ROOT), () -> original));
		if (link != null) line.add(link.button());
		panel.add(line, "growx, wmin 0");
	}
}
