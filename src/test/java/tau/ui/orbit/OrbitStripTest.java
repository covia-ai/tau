package tau.ui.orbit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.List;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.ui.ReadsLook;
import tau.ui.character.Motion;

/** The orbit strip: hidden when empty, one focus stop with arrows and Enter, named for screen readers, and still under reduced motion. */
@ReadsLook
class OrbitStripTest {

	static Orbit.Node node(String id, String token) {
		return new Orbit.Node(id, id, token == null ? "your agent" : "outside agent", token, "did:key:zMe/g/" + id);
	}

	static void onEdt(Runnable r) throws Exception {
		SwingUtilities.invokeAndWait(r);
	}

	static void act(OrbitStrip s, String name) {
		s.getActionMap().get(name).actionPerformed(new ActionEvent(s, ActionEvent.ACTION_PERFORMED, name));
	}

	@Test
	void theBarHidesWithNoNodesAndShowsWithSome() throws Exception {
		onEdt(() -> {
			OrbitBar bar = new OrbitBar();
			bar.show(List.of(), "Agents Tau asked for help in this chat");
			assertFalse(bar.isVisible());
			bar.show(List.of(node("scout", null)), "Agents Tau asked for help in this chat");
			assertTrue(bar.isVisible());
			assertEquals("Agents Tau asked for help in this chat", bar.caption());
			bar.show(List.of(), "x");
			assertFalse(bar.isVisible());
		});
	}

	@Test
	void arrowsMoveBetweenNodesAndEnterOpensTheMarkedOne() throws Exception {
		onEdt(() -> {
			OrbitStrip s = new OrbitStrip();
			List<Orbit.Node> opened = new ArrayList<>();
			s.onOpen(opened::add);
			s.setLabel("Agents");
			s.setNodes(List.of(node("scout", null), node("relay", "relay-bot"), node("writer", null)));
			assertTrue(s.isFocusable());
			assertEquals("Agents: scout, your agent, 1 of 3", s.getAccessibleContext().getAccessibleName());
			act(s, "next");
			act(s, "next");
			assertEquals(2, s.marked());
			act(s, "next");
			assertEquals(0, s.marked(), "wraps round");
			act(s, "previous");
			assertEquals("writer", s.nodes().get(s.marked()).id());
			act(s, "open");
			assertEquals(List.of("writer"), opened.stream().map(Orbit.Node::id).toList());
		});
	}

	@Test
	void theStripDrawsAtMostFourAndCountsTheRest() throws Exception {
		onEdt(() -> {
			OrbitStrip s = new OrbitStrip();
			List<Orbit.Node> many = new ArrayList<>();
			for (int i = 0; i < 9; i++) many.add(node("a" + i, null));
			s.setLabel("Agents");
			s.setNodes(many);
			assertEquals(4, OrbitStrip.MOST);
			assertEquals(OrbitStrip.MOST, s.drawnIds().size());
			assertTrue(s.getAccessibleContext().getAccessibleName().endsWith("and 5 more"));
		});
	}

	@Test
	void atItsNarrowestAndWidestEveryNodeFitsAndNoneOverlap() throws Exception {
		onEdt(() -> {
			OrbitStrip s = new OrbitStrip();
			float node = com.formdev.flatlaf.util.UIScale.scale(tau.ui.components.OrbitMarks.NODE);
			for (java.awt.Dimension size : List.of(s.getMinimumSize(), s.getPreferredSize())) {
				s.setSize(size);
				for (int n = 1; n <= 9; n++) {
					List<Orbit.Node> nodes = new ArrayList<>();
					for (int i = 0; i < n; i++) nodes.add(node("a" + i, null));
					s.setNodes(nodes);
					int drawn = s.drawnIds().size();
					for (int i = 0; i < drawn; i++) {
						assertTrue(s.nodeX(i) - node / 2 >= 0 && s.nodeX(i) + node / 2 <= size.width,
							n + " nodes at " + size.width + " px: node " + i + " runs off the strip");
						if (i > 0) assertTrue(s.nodeX(i) - s.nodeX(i - 1) >= node, n + " nodes at " + size.width + " px overlap");
					}
				}
			}
		});
	}

	@Test
	void aClickOnANodeOpensItAndHoverNamesIt() throws Exception {
		onEdt(() -> {
			OrbitStrip s = new OrbitStrip();
			s.setSize(s.getPreferredSize());
			List<Orbit.Node> opened = new ArrayList<>();
			s.onOpen(opened::add);
			s.setNodes(List.of(node("scout", null), node("relay", "relay-bot")));
			int x = Math.round(s.nodeX(1)), y = com.formdev.flatlaf.util.UIScale.scale(26);
			assertEquals(1, s.nodeAt(x, y));
			assertEquals(-1, s.nodeAt(2, 2));
			var hover = new java.awt.event.MouseEvent(s, java.awt.event.MouseEvent.MOUSE_MOVED, 0, 0, x, y, 0, false);
			assertEquals("relay, outside agent, via relay-bot", s.getToolTipText(hover));
			assertNull(s.getToolTipText(new java.awt.event.MouseEvent(s, java.awt.event.MouseEvent.MOUSE_MOVED, 0, 0, 2, 2, 0, false)));
			for (var l : s.getMouseListeners()) {
				l.mouseClicked(new java.awt.event.MouseEvent(s, java.awt.event.MouseEvent.MOUSE_CLICKED, 0, 0, x, y, 1, false));
			}
			assertEquals(List.of("relay"), opened.stream().map(Orbit.Node::id).toList());
		});
	}

	@Test
	void aJoiningNodeFadesInOnlyUnderFullMotion() throws Exception {
		onEdt(() -> {
			OrbitStrip s = new OrbitStrip();
			s.motion = () -> Motion.FULL;
			s.setNodes(List.of(node("scout", null)));
			assertFalse(s.fading(), "the first nodes draw at once");
			s.setNodes(List.of(node("scout", null), node("relay", null)));
			assertTrue(s.fading(), "a node that joins fades in");

			for (Motion still : List.of(Motion.REDUCED, Motion.OFF)) {
				OrbitStrip r = new OrbitStrip();
				r.motion = () -> still;
				r.setNodes(List.of(node("scout", null)));
				r.setNodes(List.of(node("scout", null), node("relay", null)));
				assertFalse(r.fading(), still + " holds still");
			}
		});
	}

	@Test
	void paintingNeverThrowsEmptyOrFull() throws Exception {
		onEdt(() -> {
			OrbitStrip s = new OrbitStrip();
			s.setSize(s.getPreferredSize());
			var img = new java.awt.image.BufferedImage(s.getWidth(), s.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
			var g = img.createGraphics();
			s.paint(g);
			s.setNodes(List.of(node("a-very-long-agent-name-indeed", null), node("relay", "relay-bot")));
			s.paint(g);
			g.dispose();
		});
	}

	@Test
	void eachStateShowsInWordsUnderItsName() throws Exception {
		onEdt(() -> {
			OrbitStrip s = new OrbitStrip();
			s.setSize(s.getPreferredSize());
			s.setLabel("Agents");
			Orbit.Node scout = node("scout", null), scribe = node("scribe", null), relay = node("relay", "relay-bot"),
				notes = node("notes", null);
			s.setNodes(List.of(scout, scribe, relay, notes));
			s.setStates(n -> n == scribe ? OrbitPainter.State.WORKING : n == relay ? OrbitPainter.State.WAITING : OrbitPainter.State.IDLE);
			s.setActivity(java.util.Set.of(scout.colourKey()), java.util.Map.of(notes.colourKey(), "agent/request"));
			OrbitLayout.Frame f = s.frame();
			java.util.Map<String, OrbitLayout.Label> byId = new java.util.HashMap<>();
			for (OrbitLayout.Label l : f.labels()) byId.put(l.id(), l);
			assertEquals("Tau asked for help", byId.get(scout.colourKey()).pill());
			assertEquals("working", byId.get(scribe.colourKey()).pill());
			assertEquals("waiting on you", byId.get(relay.colourKey()).pill());
			assertTrue(byId.get(relay.colourKey()).amber(), "waiting wears amber");
			assertEquals("refused: agent/request", byId.get(notes.colourKey()).pill());
			assertEquals(List.of(scout.colourKey()), s.model().routes().stream().map(OrbitPainter.Route::to).toList(),
				"light travels to the agent Tau is asking");
			assertEquals("Agents: scout, your agent, Tau asked for help, 1 of 4", s.getAccessibleContext().getAccessibleName());
			for (int i = 1; i < f.labels().size(); i++) {
				assertFalse(f.labels().get(i).box().intersects(f.labels().get(i - 1).box()), "labels stay apart");
			}
		});
	}

	@Test
	void waitingOnYouOutranksBeingAsked() throws Exception {
		onEdt(() -> {
			OrbitStrip s = new OrbitStrip();
			Orbit.Node scout = node("scout", null);
			s.setNodes(List.of(scout));
			s.setStates(n -> OrbitPainter.State.WAITING);
			s.setActivity(java.util.Set.of(scout.colourKey()), java.util.Map.of());
			assertEquals(OrbitPainter.State.WAITING, s.planet(scout).state());
		});
	}
}
