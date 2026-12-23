package tau.ui.settings;

import static tau.Tau.APP_NAME;

import java.awt.BorderLayout;

import javax.swing.BorderFactory;
import javax.swing.JPanel;

import tau.ui.components.Buttons;
import tau.ui.components.Labels;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import net.miginfocom.swing.MigLayout;

/**
 * Settings → Peers: open the map, copy your identity and see the scope of the
 * venue's web listener. The P2P adapter has its own listener and settings.
 */
@SuppressWarnings("serial")
public final class PeersSettingsPanel extends JPanel {

	public interface Host {
		void openPeersMap();

		void copyMyIdentity();

		/** Whether the venue listens on this computer alone, as {@code config.json} binds it. */
		boolean listensLocallyOnly();
	}

	public PeersSettingsPanel(Host host) {
		super(new BorderLayout());
		JPanel form = new JPanel(new MigLayout("insets 24 28 20 28, fillx, wrap 1", "[grow,fill]", "[]6[]18[]6[]18[]6[]"));
		form.setOpaque(false);

		form.add(Styles.classes(Labels.text("The people and homes your " + APP_NAME + " knows"), Styles.SECTION));
		form.add(SelectableText.description("Your home and the people and agents in it, on the Peers map. "
			+ "If your Home has joined the P2P network, the map also shows peers it discovers. "
			+ "You can show your MCP servers and trusted websites, or hide the example homes.").small(), "wmin 0, w 10::");
		JPanel row = new JPanel(new MigLayout("insets 0, gap 8", "[][]", ""));
		row.setOpaque(false);
		javax.swing.JButton map = Buttons.secondary("Open the Peers map");
		map.addActionListener(e -> host.openPeersMap());
		row.add(map);
		javax.swing.JButton copy = Buttons.secondary("Copy my identity");
		copy.setToolTipText("Copies your identity, for someone who wants to reach you");
		copy.addActionListener(e -> host.copyMyIdentity());
		row.add(copy);
		form.add(row, "gaptop 6");

		form.add(Styles.classes(Labels.text("Finding and following others"), Styles.SECTION));
		form.add(SelectableText.description("Opening the map leaves your connections unchanged. "
			+ "Finding other people's agents and following them are still to come.").small(),
			"wmin 0, w 10::");

		form.add(Styles.classes(Labels.text("Who can reach you"), Styles.SECTION));
		String where = host.listensLocallyOnly() ? "Your Home's web API listens on this computer only."
			: "Your Home's web API listens beyond this computer, as set in config.json.";
		form.add(SelectableText.description(where + " Agents you connect get a named key with the access you "
			+ "choose, in Settings → Access.").small(), "wmin 0, w 10::");

		JPanel wrap = new JPanel(new BorderLayout());
		wrap.setOpaque(false);
		wrap.add(form, BorderLayout.NORTH);
		wrap.setBorder(BorderFactory.createEmptyBorder());
		add(tau.ui.components.Scrolls.vertical(wrap), BorderLayout.CENTER);
	}
}
