package tau.ui.orbit;

import java.awt.Color;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import javax.swing.JLabel;
import javax.swing.JPanel;

import net.miginfocom.swing.MigLayout;
import tau.ui.components.Labels;
import tau.ui.peers.Colours;

/**
 * The orbit strip with its caption beneath, as Home and Rooms show it. It
 * hides when there are no nodes, so an empty chat or a room with only your
 * own posts draws nothing at all.
 */
@SuppressWarnings("serial")
public final class OrbitBar extends JPanel {

	private final OrbitStrip strip = new OrbitStrip();
	private final JLabel caption = Labels.small(" ");

	public OrbitBar() {
		super(new MigLayout("insets 8 18 6 18, wrap 1, gapy 0, hidemode 3", "[left]", ""));
		setOpaque(false);
		strip.setColours(n -> Colours.of(n.colourKey()));
		add(strip, "w 240:420:420, h 62!");
		add(caption, "wmin 0");
		setVisible(false);
	}

	/** Shows the nodes under a caption, or hides when there are none. */
	public void show(List<Orbit.Node> nodes, String caption) {
		strip.setNodes(nodes);
		this.caption.setText((caption == null || caption.isBlank()) ? " " : caption);
		strip.setLabel(caption);
		setVisible(!strip.nodes().isEmpty());
		revalidate();
		repaint();
	}

	public void onOpen(Consumer<Orbit.Node> open) {
		strip.onOpen(open);
	}

	public void setColours(Function<Orbit.Node, Color> colours) {
		strip.setColours(colours);
	}

	public OrbitStrip strip() {
		return strip;
	}

	public String caption() {
		return caption.getText();
	}
}
