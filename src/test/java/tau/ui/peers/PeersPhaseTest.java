package tau.ui.peers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.AbstractButton;
import javax.swing.JButton;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.peers.PeerLayer;
import tau.peers.PeerSource;
import tau.peers.MapSettingsStore;
import tau.peers.PeerGraph;
import tau.peers.SamplePeerSource;
import tau.ui.ChangesLook;
import tau.ui.LAF;

/**
 * The Peers map: the examples can be hidden, the gods are named, the header's
 * buttons carry words on a wide window, and the map's ink follows the theme.
 * Headless.
 */
@ChangesLook
class PeersPhaseTest {

	@Test
	void hiddenExamplesReportNothingAndTellFollowers() {
		PeerLayer ex = new PeerLayer(PeerLayer.EXAMPLES, new SamplePeerSource(), true);
		assertTrue(ex.sample());
		assertFalse(ex.graph().nodes().isEmpty());
		AtomicInteger told = new AtomicInteger();
		ex.onChange(told::incrementAndGet);
		ex.setShown(false);
		assertEquals(PeerGraph.EMPTY, ex.graph());
		assertFalse(ex.sample());
		assertEquals(1, told.get());
		ex.setShown(false);
		assertEquals(1, told.get(), "no change, no word");
	}

	@Test
	void theCombinedSourceKeepsHoldOfTheExamples() {
		PeerLayer ex = new PeerLayer(PeerLayer.EXAMPLES, new SamplePeerSource(), false);
		var joined = PeerSource.combined(ex);
		assertEquals(List.of(ex), joined.layers());
		assertTrue(new SamplePeerSource().layers().isEmpty());
	}

	@Test
	void theGodsHeadingReadsAsWritten() {
		assertEquals("Tau's own agents (The Gods)", PeersScreen.godsHeading().getText());
	}

	@Test
	void eachGodHasItsRole() {
		assertEquals("the administrator", tau.AgentInfo.godRole("Odin"));
		assertEquals("the guardian", tau.AgentInfo.godRole("Thor"));
		assertEquals("the treasurer", tau.AgentInfo.godRole("Njord"));
		assertEquals("the healer", tau.AgentInfo.godRole("Eir"));
		assertNull(tau.AgentInfo.godRole("Robin"));
	}

	@Test
	void theMapsInkFollowsTheTheme() {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		Color dark = SolarMap.ink();
		LAF.init(LAF.TAU_LIGHT, null, null, false, null);
		Color light = SolarMap.ink();
		assertEquals(Color.WHITE, dark);
		assertNotEquals(dark, light);
		LAF.init(LAF.TAU_DARK, null, null, false, null);
	}

	@Test
	void theHeaderCarriesWordsOnAWideWindowOnly() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		PeersScreen[] s = new PeersScreen[1];
		SwingUtilities.invokeAndWait(() -> {
			s[0] = new PeersScreen(PeerSource.combined(new PeerLayer(PeerLayer.EXAMPLES, new SamplePeerSource(), true)),
				MapSettingsStore::memory);
			s[0].setSize(1440, 900);
			s[0].doLayout();
			for (var l : s[0].getComponentListeners()) l.componentResized(null);
		});
		assertTrue(s[0].labelsShown());
		assertTrue(texts(s[0]).containsAll(List.of("Zoom out", "Zoom in", "Your system", "Whole map", "Reset")));
		assertTrue(checkbox(s[0], "Show examples"));
		SwingUtilities.invokeAndWait(() -> {
			s[0].setSize(900, 700);
			for (var l : s[0].getComponentListeners()) l.componentResized(null);
		});
		assertFalse(s[0].labelsShown());
		assertFalse(texts(s[0]).contains("Zoom out"));
	}

	@Test
	void discoveryIsTemporaryAndDoesNotChangeLayerPreferences() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			var examples = new PeerLayer(PeerLayer.EXAMPLES, new SamplePeerSource(), true);
			var screen = new PeersScreen(examples, new tau.peers.P2PSource(() -> null),
				() -> PeerGraph.EMPTY, MapSettingsStore::memory, PeersScreen.Actions.NONE);
			var toggle = find(screen, javax.swing.JCheckBox.class);
			var search = find(screen, javax.swing.JTextField.class);
			assertFalse(toggle.isSelected());
			assertFalse(search.getParent().isVisible());
			toggle.doClick(0);
			assertTrue(search.getParent().isVisible());
			search.setText("did:key:other");
			screen.reload();
			assertFalse(toggle.isSelected());
			assertTrue(search.getText().isEmpty());
			assertFalse(search.getParent().isVisible());
			assertTrue(examples.shown());
		});
	}

	@Test
	void theTrackButtonStopsWhateverIsTrackedThenTracksYou() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			String home = "did:web:home.example", you = home + ":u:sam";
			var agents = List.of(new tau.peers.HomePeers.Agent("scout", "Scout", "RUNNING"));
			var graph = new PeerGraph(tau.peers.HomePeers.of(home, "Home", "Operator", agents, you, "Sam", agents, null));
			var screen = new PeersScreen(new tau.peers.PeerSource() {
				@Override public PeerGraph graph() { return graph; }
				@Override public AutoCloseable onChange(Runnable r) { return () -> { }; }
			}, () -> graph, MapSettingsStore::memory, PeersScreen.Actions.NONE);
			screen.reload();
			SolarMap map = find(screen, SolarMap.class);
			map.track(home);
			JButton track = tipped(screen, "Stop tracking");
			track.doClick(0);
			org.junit.jupiter.api.Assertions.assertNull(map.tracking(), "it stops, as it says");
			org.junit.jupiter.api.Assertions.assertEquals("Track your planet", track.getToolTipText());
			track.doClick(0);
			org.junit.jupiter.api.Assertions.assertEquals(you, map.tracking());
		});
	}

	private static JButton tipped(Container c, String tip) {
		for (Component k : c.getComponents()) {
			if (k instanceof JButton b && tip.equals(b.getToolTipText())) return b;
			if (k instanceof Container kc && tipped(kc, tip) != null) return tipped(kc, tip);
		}
		return null;
	}

	private static <T extends Component> T find(Container parent, Class<T> type) {
		for (Component c : parent.getComponents()) {
			if (type.isInstance(c)) return type.cast(c);
			if (c instanceof Container nested) {
				T match = find(nested, type);
				if (match != null) return match;
			}
		}
		return null;
	}

	private static List<String> texts(Container c) {
		List<String> out = new ArrayList<>();
		for (Component k : c.getComponents()) {
			if (k instanceof JButton b && b.getText() != null) out.add(b.getText());
			if (k instanceof Container kc) out.addAll(texts(kc));
		}
		return out;
	}

	private static boolean checkbox(Container c, String text) {
		for (Component k : c.getComponents()) {
			if (k instanceof AbstractButton b && !(k instanceof JButton) && text.equals(b.getText())) return true;
			if (k instanceof Container kc && checkbox(kc, text)) return true;
		}
		return false;
	}
}
