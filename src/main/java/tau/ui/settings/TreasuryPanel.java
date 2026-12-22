package tau.ui.settings;

import java.awt.BorderLayout;

import javax.swing.JPanel;

import tau.ui.components.Labels;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import net.miginfocom.swing.MigLayout;

/**
 * Settings → Treasury: the owner's own money, the budgets their agents spend
 * from and their Convex coins, which Njord, the treasurer, looks after. It says
 * where to ask until it shows them itself (docs/TREASURY.md). The Tau plan is
 * bought from Covia and has nothing to do with it: that is {@link PlanPanel}.
 */
@SuppressWarnings("serial")
public final class TreasuryPanel extends JPanel {

	public TreasuryPanel() {
		super(new BorderLayout());
		JPanel form = new JPanel(new MigLayout("insets 24 28 20 28, fillx, wrap 1", "[grow,fill]", ""));
		form.setOpaque(false);
		form.add(Styles.classes(Labels.text("Your budgets and coins"), Styles.SECTION));
		form.add(SelectableText.description("Njord, the treasurer, looks after your budgets and your Convex coins, "
			+ "and records every payment your agents make through him. This page doesn't show them yet: "
			+ "ask your assistant for a balance, a budget, or a payment.").small(), "wmin 0, w 10::");
		JPanel wrap = new JPanel(new BorderLayout());
		wrap.setOpaque(false);
		wrap.add(form, BorderLayout.NORTH);
		add(tau.ui.components.Scrolls.vertical(wrap), BorderLayout.CENTER);
	}
}
