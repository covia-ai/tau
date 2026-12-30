package tau.ui.agents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.formdev.flatlaf.util.UIScale;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;
import tau.ui.agents.AgentsScreen.Activity;
import tau.ui.agents.AgentsScreen.Kind;
import tau.ui.agents.AgentsScreen.RoomRef;
import tau.ui.agents.AgentsScreen.Row;
import tau.ui.orbit.OrbitLayout;
import tau.ui.orbit.OrbitPainter;
import tau.ui.orbit.OrbitPainter.Planet;
import tau.ui.orbit.OrbitPainter.State;
import tau.ui.orbit.RingMap;
import tau.ui.shell.ShellLayout;

/**
 * The Agents orbit map: your agents (but Tau, the centre) on the inner orbit,
 * connected tools under their token's name on the middle one, your rooms on
 * the outer one, each agent in the state the venue and the chat record; a
 * side panel beside the table from a 1440 window while every cell stays
 * whole and the main column keeps its floor, a band above the table
 * otherwise; and a click selecting the row without taking the keyboard.
 */
@ReadsLook
class RingMapTest {

	private final List<String> opened = new ArrayList<>();
	private final AgentsScreen screen = new AgentsScreen(new AgentsScreen.Host() {
		@Override public void open(Row a) { }
		@Override public void info(Row a) { }
		@Override public void delete(Row a) { }
		@Override public void createHere() { }
		@Override public void connectOutside() { }
		@Override public void manageAccess(Row a) { }
		@Override public void copy(String text) { }
		@Override public void openRoom(String name) { opened.add("room " + name); }
		@Override public void openRooms() { opened.add("rooms"); }
	});

	private final Row tau = new Row("Tau", "Tau", Kind.YOURS, "This computer", "Asleep", "Acts for you", null);
	private final Row scribe = new Row("scribe", "Scribe", Kind.YOURS, "This computer", "Asleep", "Acts for you", null);
	private final Row relay = new Row("relay", "relay", Kind.OUTSIDE_MCP, "A local client", "Token active", "Read only", null,
		"did:key:zRelayFingerprint");
	private final Row odin = new Row("odin", "Odin", Kind.VENUE, "This computer", "Asleep", "Runs this Home", "the administrator");

	private void resize(int screenWidth, int windowWidth) {
		screen.windowWidth = () -> UIScale.scale(windowWidth);
		screen.setSize(UIScale.scale(screenWidth), UIScale.scale(700));
		screen.dispatchEvent(new java.awt.event.ComponentEvent(screen, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
	}

	@Test
	@OnEventThread
	void yourAgentsToolsAndRoomsEachHaveTheirOrbit() {
		screen.setOwner("did:key:zMe");
		screen.setRows(List.of(tau, scribe, relay, odin), "Tau");
		screen.setActivity(new Activity(null, null, null, List.of(new RoomRef("launch-week", "launch-week", false))));
		OrbitPainter.Model m = screen.ring().model();
		assertEquals(List.of("agent:scribe"), m.of(OrbitPainter.Kind.AGENT).stream().map(Planet::id).toList(), "Tau is the centre");
		assertEquals("did:key:zMe/g/scribe", m.planet("agent:scribe").colourKey(), "keyed as the Peers map and With you key it");
		Planet tool = m.planet("client:relay");
		assertEquals(OrbitPainter.Kind.CLIENT, tool.kind());
		assertEquals("relay", tool.tokenName());
		assertEquals("token relay", tool.access());
		assertFalse(tool.spoken().contains("did:") || tool.name().contains("Fingerprint"), "a tool shows its token's name");
		assertEquals("private room", m.planet("room:launch-week").access());
		assertNull(m.planet("agent:odin"), "the venue's own agents are not drawn");
		assertEquals("Orbit map: Tau at the centre, 1 of your agents, 1 connected tool, 1 room. Peers are coming. "
			+ "The table lists the same.", screen.ring().getAccessibleContext().getAccessibleName());
	}

	@Test
	void eachAgentIsInTheStateTheVenueAndTheChatRecord() {
		Row a = new Row("a", "a", Kind.YOURS, "", "", "", null), b = new Row("b", "b", Kind.YOURS, "", "", "", null),
			c = new Row("c", "c", Kind.YOURS, "", "", "", null), d = new Row("d", "d", Kind.YOURS, "", "", "", null),
			e = new Row("e", "e", Kind.YOURS, "", "", "", null);
		Activity act = new Activity(Map.of("c", "RUNNING", "d", "SUSPENDED", "b", "RUNNING", "e", "SLEEPING"), Set.of("a"),
			Set.of("b"), List.of());
		OrbitPainter.Model m = AgentsScreen.orbitModel(List.of(tau, a, b, c, d, e), "Tau", "did:key:zMe", act);
		assertEquals(State.WAITING, m.planet("agent:a").state());
		assertEquals(State.ASKING, m.planet("agent:b").state(), "Tau asking outranks its own run state");
		assertEquals(State.WORKING, m.planet("agent:c").state());
		assertEquals(State.SUSPENDED, m.planet("agent:d").state());
		assertEquals(State.IDLE, m.planet("agent:e").state());
		assertEquals(List.of("agent:b"), m.routes().stream().map(OrbitPainter.Route::to).toList(), "light travels to the agent asked");
	}

	@Test
	void fromA1440WindowTheMapSitsBesideTheTableAndBelowItIsABand() throws Exception {
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			screen.setRows(List.of(tau, scribe, relay), "Tau");
			resize(1440 - ShellLayout.RAIL, 1440);
			assertTrue(screen.ringShown(), "beside the table at 1440");
			assertEquals(RingMap.Placement.PANEL, screen.ring().placement());
			assertTrue(screen.getWidth() - UIScale.scale(AgentsScreen.RING_BESIDE) >= UIScale.scale(ShellLayout.MAIN_FLOOR),
				"the main column keeps its floor");
			for (int w : new int[] { 1040, 1200, 1439 }) {
				resize(w - ShellLayout.RAIL, w);
				assertFalse(screen.ringShown(), "not beside the table at " + w);
				assertTrue(screen.bandShown(), "a band above the table at " + w);
				assertEquals(RingMap.Placement.BAND, screen.ring().placement());
			}
		});
	}

	@Test
	void theMapBecomesABandBeforeTheTableCutsACellShort() throws Exception {
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			screen.setRows(List.of(tau, scribe, relay), "Tau");
			int beside = UIScale.scale(AgentsScreen.RING_BESIDE);
			int need = Math.max(screen.tableNeed(), UIScale.scale(ShellLayout.MAIN_FLOOR));
			screen.windowWidth = () -> UIScale.scale(1600);
			screen.setSize(need + beside - 1, 600);
			screen.dispatchEvent(new java.awt.event.ComponentEvent(screen, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
			assertFalse(screen.ringShown(), "a cell would be cut short beside the map");
			assertTrue(screen.bandShown());
			screen.setSize(need + beside, 600);
			screen.dispatchEvent(new java.awt.event.ComponentEvent(screen, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
			// The measurements, for the failure seen once in a full run (tau#59).
			assertTrue(screen.ringShown(), () -> "need " + need + ", table needs " + screen.tableNeed() + " now, beside "
				+ beside + " then and " + UIScale.scale(AgentsScreen.RING_BESIDE) + " now, width " + screen.getWidth());
		});
	}

	@Test
	void besideTheMapALongAccessCellStaysWhole() throws Exception {
		Row writer = new Row("writer", "writer", Kind.OUTSIDE_MCP, "A local client", "Token active",
			"Collaborate · Posts in rooms and reads your workspace", null);
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			screen.setRows(List.of(tau, scribe, relay, writer), "Tau");
			screen.windowWidth = () -> UIScale.scale(1600);
			int beside = UIScale.scale(AgentsScreen.RING_BESIDE);
			int need = Math.max(screen.tableNeed(), UIScale.scale(ShellLayout.MAIN_FLOOR));
			for (int extra : new int[] { 0, 200, 600 }) {
				screen.setSize(need + beside + extra, 600);
				screen.dispatchEvent(new java.awt.event.ComponentEvent(screen, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
				assertTrue(screen.ringShown());
				assertEveryCellWhole(extra + " spare beside the map");
			}
			resize(1200 - ShellLayout.RAIL, 1200);
			assertTrue(screen.bandShown());
			assertEveryCellWhole("under the band at 1200");
		});
	}

	private void assertEveryCellWhole(String where) {
		layOut(screen);
		javax.swing.JTable t = JTableAccess.table(screen);
		for (int c = 0; c < t.getColumnCount(); c++) {
			int width = t.getColumnModel().getColumn(c).getWidth();
			for (int r = 0; r < t.getRowCount(); r++) {
				int cell = t.prepareRenderer(t.getCellRenderer(r, c), r, c).getPreferredSize().width;
				assertTrue(width >= cell, "column " + c + " row " + r + " is " + width + " wide for a " + cell + " cell, " + where);
			}
		}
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
			screen.setRows(List.of(tau), "Tau");
			resize(1600, 1800);
			assertFalse(screen.ringShown());
			assertFalse(screen.bandShown());
		});
	}

	@Test
	void aClickOnAPlanetSelectsItsRowAndARoomOpens() throws Exception {
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			screen.setRows(List.of(tau, scribe, relay), "Tau");
			screen.setActivity(new Activity(null, null, null, List.of(new RoomRef("launch-week", "launch-week", true))));
			resize(1440 - ShellLayout.RAIL, 1440);
			layOut(screen);
			RingMap ring = screen.ring();
			click(ring, "client:relay");
			assertEquals("relay", screen.selectedId());
			click(ring, "agent:scribe");
			assertEquals("scribe", screen.selectedId());
			click(ring, "room:launch-week");
			assertEquals(List.of("room launch-week"), opened);
			assertNull(screen.selectedId(), "Scribe's row does not stay chosen");
			assertEquals("room:launch-week", ring.marked(), "the room clicked is the one marked");
			click(ring, "agent:scribe");
			assertEquals("scribe", screen.selectedId());
			assertEquals("agent:scribe", ring.marked(), "and back to an agent, row and planet together");
		});
	}

	@Test
	void anAgentATokenAndARoomOfOneNameEachKeepTheirOwnPlanet() throws Exception {
		Row agent = new Row("scout", "Scout", Kind.YOURS, "This computer", "Asleep", "Acts for you", null);
		Row token = new Row("scout", "scout", Kind.OUTSIDE_MCP, "A local client", "Token active", "Read only", null);
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			screen.setRows(List.of(tau, agent, token), "Tau");
			screen.setActivity(new Activity(null, Set.of("scout"), null, List.of(new RoomRef("scout", "scout", false))));
			resize(1440 - ShellLayout.RAIL, 1440);
			layOut(screen);
			OrbitPainter.Model m = screen.ring().model();
			assertEquals(3, m.planets().size(), "three planets, one per kind");
			assertEquals(3, Set.copyOf(m.planets().stream().map(Planet::id).toList()).size(), "no two share an id");
			assertEquals(OrbitPainter.Kind.AGENT, m.planet("agent:scout").kind());
			assertEquals("Scout", m.planet("agent:scout").name(), "the label is still the display name");
			assertEquals(State.WAITING, m.planet("agent:scout").state());
			assertEquals(State.IDLE, m.planet("client:scout").state(), "the agent's state stays on the agent");
			assertEquals(OrbitPainter.Kind.ROOM, m.planet("room:scout").kind());
			RingMap ring = screen.ring();
			assertEquals(3, ring.frame().placed().size(), "each drawn in its own place");

			javax.swing.JTable table = JTableAccess.table(screen);
			for (int v = 0; v < table.getRowCount(); v++) {
				table.setRowSelectionInterval(v, v);
				Row r = screen.visibleRows().get(table.convertRowIndexToModel(v));
				if (r == tau) continue;
				assertEquals(r.kind() == Kind.OUTSIDE_MCP ? "client:scout" : "agent:scout", ring.marked(), "row " + r.kind());
			}
			click(ring, "client:scout");
			assertEquals(Kind.OUTSIDE_MCP, screen.visibleRows().get(table.convertRowIndexToModel(table.getSelectedRow())).kind(),
				"the token's planet selects the token's row");
			click(ring, "room:scout");
			assertEquals(List.of("room scout"), opened, "the room opens by its own name");
		});
	}

	@Test
	void twoAgentsWithOneDisplayNameAreTwoPlanets() {
		Row one = new Row("helper-1", "Helper", Kind.YOURS, "", "", "", null);
		Row two = new Row("helper-2", "Helper", Kind.YOURS, "", "", "", null);
		OrbitPainter.Model m = AgentsScreen.orbitModel(List.of(tau, one, two), "Tau", "did:key:zMe",
			new Activity(Map.of("helper-2", "RUNNING"), null, null, null));
		assertEquals(List.of("agent:helper-1", "agent:helper-2"), m.planets().stream().map(Planet::id).toList());
		assertEquals(List.of("Helper", "Helper"), m.planets().stream().map(Planet::name).toList());
		assertEquals(State.IDLE, m.planet("agent:helper-1").state());
		assertEquals(State.WORKING, m.planet("agent:helper-2").state(), "each keeps its own state");
		assertTrue(!m.planet("agent:helper-1").colourKey().equals(m.planet("agent:helper-2").colourKey()), "and its own colour");
	}

	@Test
	void anOrbitBeyondTwentyFourShowsTheRestFromItsCount() throws Exception {
		List<Row> rows = new ArrayList<>(List.of(tau));
		for (int i = 0; i < 30; i++) rows.add(new Row("a" + i, "a" + i, Kind.YOURS, "", "", "", null));
		rows.add(relay);
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			screen.setRows(rows, "Tau");
			resize(1040 - ShellLayout.RAIL, 1040);
			layOut(screen);
			RingMap ring = screen.ring();
			OrbitLayout.More more = ring.frame().more().get(0);
			double u = UIScale.getUserScaleFactor();
			for (var l : ring.getMouseListeners()) {
				l.mouseClicked(new MouseEvent(ring, MouseEvent.MOUSE_CLICKED, 0, 0, (int) Math.round(more.box().getCenterX() * u),
					(int) Math.round(more.box().getCenterY() * u), 1, false));
			}
			assertFalse(screen.visibleRows().stream().anyMatch(r -> r.kind() == Kind.OUTSIDE_MCP), "Yours shows your agents");
			assertEquals(31, screen.visibleRows().size());
		});
	}

	@Test
	void arrowsMarkPlanetsByAngleKeepingTheRowInStepAndEnterOpens() throws Exception {
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			screen.setRows(List.of(tau, scribe, relay), "Tau");
			screen.setActivity(new Activity(null, null, null, List.of(new RoomRef("launch-week", "launch-week", true))));
			resize(1440 - ShellLayout.RAIL, 1440);
			layOut(screen);
			RingMap ring = screen.ring();
			assertTrue(ring.isFocusable(), "the map is one focus stop");
			List<String> order = new ArrayList<>();
			for (int i = 0; i < 3; i++) {
				press(ring, java.awt.event.KeyEvent.VK_RIGHT);
				order.add(ring.marked());
			}
			assertEquals(Set.of("agent:scribe", "client:relay", "room:launch-week"), Set.copyOf(order), "each planet once");
			press(ring, java.awt.event.KeyEvent.VK_RIGHT);
			assertEquals(order.get(0), ring.marked(), "round again");
			press(ring, java.awt.event.KeyEvent.VK_LEFT);
			assertEquals(order.get(2), ring.marked(), "and back");
			// Marking an agent or a tool selects its row; a room is no row, so marking one clears the table's selection.
			while (!"client:relay".equals(ring.marked())) press(ring, java.awt.event.KeyEvent.VK_RIGHT);
			assertEquals("relay", screen.selectedId());
			while (!"room:launch-week".equals(ring.marked())) press(ring, java.awt.event.KeyEvent.VK_RIGHT);
			assertNull(screen.selectedId(), "no agent's row stays chosen while the map marks a room");
			assertEquals("room:launch-week", ring.marked(), "and the room keeps its mark");
			assertTrue(opened.isEmpty(), "marking a room does not open it");
			press(ring, java.awt.event.KeyEvent.VK_ENTER);
			assertEquals(List.of("room launch-week"), opened);
			assertTrue(ring.getInputMap(javax.swing.JComponent.WHEN_FOCUSED)
				.get(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0)) != null, "Esc leaves");
		});
	}

	@Test
	void aRowChosenInTheTableMarksItsPlanetAndTauMarksNone() throws Exception {
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			screen.setRows(List.of(tau, scribe, relay), "Tau");
			resize(1440 - ShellLayout.RAIL, 1440);
			layOut(screen);
			javax.swing.JTable table = JTableAccess.table(screen);
			RingMap ring = screen.ring();
			for (int v = 0; v < table.getRowCount(); v++) {
				table.setRowSelectionInterval(v, v);
				String id = screen.selectedId();
				String want = "Tau".equals(id) ? null : ("relay".equals(id) ? "client:" : "agent:") + id;
				assertEquals(want, ring.marked(), "row " + id);
			}
		});
	}

	@Test
	void eachPlanetIsAnAccessibleChildNamedAsTheTableNamesIt() throws Exception {
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			screen.setRows(List.of(tau, scribe, relay), "Tau");
			resize(1440 - ShellLayout.RAIL, 1440);
			layOut(screen);
			var ac = screen.ring().getAccessibleContext();
			assertEquals(2, ac.getAccessibleChildrenCount());
			List<String> names = new ArrayList<>();
			for (int i = 0; i < 2; i++) names.add(ac.getAccessibleChild(i).getAccessibleContext().getAccessibleName());
			assertTrue(names.contains("Scribe, your agent, acts for you"), names.toString());
			assertTrue(names.stream().anyMatch(n -> n.startsWith("relay, connected tool") && n.contains("token relay")), names.toString());
			List<Object> told = new ArrayList<>();
			ac.addPropertyChangeListener(e -> {
				if (javax.accessibility.AccessibleContext.ACCESSIBLE_ACTIVE_DESCENDANT_PROPERTY.equals(e.getPropertyName())) told.add(e.getNewValue());
			});
			press(screen.ring(), java.awt.event.KeyEvent.VK_RIGHT);
			assertEquals(1, told.size(), "the mark's move is announced");
		});
	}

	private static void press(RingMap ring, int key) {
		Object name = ring.getInputMap(javax.swing.JComponent.WHEN_FOCUSED).get(javax.swing.KeyStroke.getKeyStroke(key, 0));
		ring.getActionMap().get(name).actionPerformed(new java.awt.event.ActionEvent(ring, 0, String.valueOf(name)));
	}

	private static void click(RingMap ring, String id) {
		OrbitLayout.Placed p = ring.frame().placed(id);
		double u = UIScale.getUserScaleFactor();
		for (var l : ring.getMouseListeners()) {
			l.mouseClicked(new MouseEvent(ring, MouseEvent.MOUSE_CLICKED, 0, 0, (int) Math.round(p.x() * u),
				(int) Math.round(p.y() * u), 1, false));
		}
	}

	/** Reads the roster table. */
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
	}
}
