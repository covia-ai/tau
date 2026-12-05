package tau.ui.agents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.event.MouseEvent;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.formdev.flatlaf.util.UIScale;

import tau.ui.ReadsLook;
import tau.ui.agents.AgentsScreen.Kind;
import tau.ui.agents.AgentsScreen.Row;
import tau.ui.character.Motion;
import tau.ui.orbit.Orbit;
import tau.ui.orbit.RingMap;
import tau.ui.shell.ShellLayout;

/**
 * The Agents ring map: your agents (but Tau, at the centre) on the inner
 * ring, connected tools dashed on the outer one, a click selecting the row,
 * and the map shown only while the table keeps the main column's floor.
 */
@ReadsLook
class RingMapTest {

	private final AgentsScreen screen = new AgentsScreen(new AgentsScreen.Host() {
		@Override public void open(Row a) { }
		@Override public void info(Row a) { }
		@Override public void delete(Row a) { }
		@Override public void createHere() { }
		@Override public void connectOutside() { }
		@Override public void manageAccess(Row a) { }
		@Override public void copy(String text) { }
	});

	private final Row tau = new Row("Tau", "Tau", Kind.YOURS, "This computer", "Ready", "Acts for you", null);
	private final Row scribe = new Row("scribe", "Scribe", Kind.YOURS, "This computer", "Ready", "Acts for you", null);
	private final Row relay = new Row("relay", "relay", Kind.OUTSIDE_MCP, "A local client", "Token active", "Read only", null);
	private final Row odin = new Row("odin", "Odin", Kind.VENUE, "This computer", "Ready", "Runs this Home", "the administrator");

	@Test
	void yourAgentsCircleTauAndConnectedToolsSitOutsideDashed() {
		screen.setOwner("did:key:zMe");
		screen.setRows(List.of(tau, scribe, relay, odin), "Tau");
		RingMap ring = screen.ring();
		assertEquals(List.of("scribe"), ring.inner().stream().map(Orbit.Node::id).toList(), "Tau is the centre, not a node");
		assertEquals("did:key:zMe/g/scribe", ring.inner().get(0).colourKey(), "keyed as the Peers map and With you key it");
		assertEquals(List.of("relay"), ring.outer().stream().map(Orbit.Node::id).toList());
		assertTrue(ring.outer().get(0).dashed());
		assertFalse(ring.isFocusable(), "the table carries everything; the map takes no focus");
		assertEquals("Map of your agents: Tau at the centre, 1 agent of yours and 1 connected tool",
			ring.getAccessibleContext().getAccessibleName());
	}

	@Test
	void theMapShowsOnlyWhileTheTableKeepsTheMainColumnsFloor() throws Exception {
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			int floor = UIScale.scale(ShellLayout.MAIN_FLOOR);
			int beside = UIScale.scale(AgentsScreen.RING_BESIDE);
			assertFalse(AgentsScreen.ringFits(floor + beside - 1));
			assertTrue(AgentsScreen.ringFits(floor + beside));
			screen.setRows(List.of(tau, scribe), "Tau");
			screen.setSize(floor + beside - 1, 600);
			screen.dispatchEvent(new java.awt.event.ComponentEvent(screen, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
			assertFalse(screen.ringShown());
			screen.setSize(floor + beside + 40, 600);
			screen.dispatchEvent(new java.awt.event.ComponentEvent(screen, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
			assertTrue(screen.ringShown());
		});
	}

	@Test
	void theMapGivesWayBeforeTheTableCutsACellShort() throws Exception {
		// On the event thread, as the app runs it: the table's renderers are shared, so sizing them off it races.
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			screen.setRows(List.of(tau, scribe, relay), "Tau");
			int beside = UIScale.scale(AgentsScreen.RING_BESIDE);
			int need = Math.max(screen.tableNeed(), UIScale.scale(ShellLayout.MAIN_FLOOR));
			screen.setSize(need + beside - 1, 600);
			screen.dispatchEvent(new java.awt.event.ComponentEvent(screen, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
			assertFalse(screen.ringShown(), "a cell would be cut short beside the map");
			screen.setSize(need + beside, 600);
			screen.dispatchEvent(new java.awt.event.ComponentEvent(screen, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
			assertTrue(screen.ringShown());
		});
	}

	@Test
	void besideTheMapALongAccessCellStaysWhole() throws Exception {
		Row writer = new Row("writer", "writer", Kind.OUTSIDE_MCP, "A local client", "Token active",
			"Collaborate · Posts in rooms and reads your workspace", null);
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			screen.setRows(List.of(tau, scribe, relay, writer), "Tau");
			int beside = UIScale.scale(AgentsScreen.RING_BESIDE);
			int need = Math.max(screen.tableNeed(), UIScale.scale(ShellLayout.MAIN_FLOOR));
			for (int extra : new int[] { 0, 200, 600 }) {
				screen.setSize(need + beside + extra, 600);
				screen.dispatchEvent(new java.awt.event.ComponentEvent(screen, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
				assertTrue(screen.ringShown());
				layOut(screen);
				javax.swing.JTable t = JTableAccess.table(screen);
				for (int c = 0; c < t.getColumnCount(); c++) {
					int width = t.getColumnModel().getColumn(c).getWidth();
					for (int r = 0; r < t.getRowCount(); r++) {
						int cell = t.prepareRenderer(t.getCellRenderer(r, c), r, c).getPreferredSize().width;
						assertTrue(width >= cell, "column " + c + " row " + r + " is " + width + " wide for a " + cell
							+ " cell, at " + extra + " spare");
					}
				}
			}
		});
	}

	private static void layOut(java.awt.Container c) {
		c.doLayout();
		for (java.awt.Component k : c.getComponents()) {
			if (k instanceof java.awt.Container kc) layOut(kc);
		}
	}

	@Test
	void withNobodyButTauTheMapHides() throws Exception {
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			screen.setSize(1400, 800);
			screen.setRows(List.of(tau), "Tau");
			screen.dispatchEvent(new java.awt.event.ComponentEvent(screen, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
			assertFalse(screen.ringShown());
		});
	}

	@Test
	void aClickOnANodeSelectsItsRow() {
		screen.setRows(List.of(tau, scribe, relay), "Tau");
		RingMap ring = screen.ring();
		ring.setSize(ring.getPreferredSize());
		// The inner ring's only node sits straight above the centre.
		int x = ring.getWidth() / 2, y = ring.getHeight() / 2 - UIScale.scale(50);
		for (var l : ring.getMouseListeners()) {
			l.mouseClicked(new MouseEvent(ring, MouseEvent.MOUSE_CLICKED, 0, 0, x, y, 1, false));
		}
		JTableAccess.assertSelected(screen, "scribe");
	}

	@Test
	void aJoiningNodeFadesInOnlyUnderFullMotion() {
		RingMap full = new RingMap();
		setMotion(full, Motion.FULL);
		full.setNodes(List.of(node("a")), List.of());
		assertFalse(fading(full), "the first nodes draw at once");
		full.setNodes(List.of(node("a"), node("b")), List.of());
		assertTrue(fading(full), "a node that joins fades in");
		RingMap still = new RingMap();
		still.setNodes(List.of(node("a")), List.of());
		setMotion(still, Motion.REDUCED);
		still.setNodes(List.of(node("a"), node("b")), List.of());
		assertFalse(fading(still));
	}

	static Orbit.Node node(String id) {
		return new Orbit.Node(id, id, "your agent", null, "k/" + id);
	}

	static void setMotion(RingMap m, Motion motion) {
		try {
			var f = RingMap.class.getDeclaredField("motion");
			f.setAccessible(true);
			f.set(m, (java.util.function.Supplier<Motion>) () -> motion);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}

	static boolean fading(RingMap m) {
		try {
			var f = RingMap.class.getDeclaredMethod("fading");
			f.setAccessible(true);
			return (boolean) f.invoke(m);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}

	/** Reads the roster table's selection. */
	static final class JTableAccess {
		static javax.swing.JTable table(AgentsScreen screen) {
			try {
				var f = AgentsScreen.class.getDeclaredField("table");
				f.setAccessible(true);
				return (javax.swing.JTable) f.get(screen);
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(e);
			}
		}
		static void assertSelected(AgentsScreen screen, String id) {
			try {
				var f = AgentsScreen.class.getDeclaredField("table");
				f.setAccessible(true);
				javax.swing.JTable t = (javax.swing.JTable) f.get(screen);
				int r = t.getSelectedRow();
				assertTrue(r >= 0, "a row is selected");
				assertEquals(id, screen.visibleRows().get(t.convertRowIndexToModel(r)).id());
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(e);
			}
		}
	}
}
