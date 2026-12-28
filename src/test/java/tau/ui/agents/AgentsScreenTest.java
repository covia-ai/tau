package tau.ui.agents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;

import org.junit.jupiter.api.Test;

import tau.AgentInfo;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;
import tau.ui.agents.AgentsScreen.Kind;
import tau.ui.components.IdentityMark;
import tau.ui.agents.AgentsScreen.Row;

/**
 * The Agents roster keeps every action today's agents column has (Open,
 * Agent info, Delete… except for the standard agent), offers every source an
 * agent can come from with the network ones marked as coming, and gives
 * outside agents their own actions. Headless: no window.
 */
@ReadsLook
@OnEventThread
class AgentsScreenTest {

	private final List<String> calls = new ArrayList<>();
	private final AgentsScreen screen = new AgentsScreen(new AgentsScreen.Host() {
		@Override public void open(Row a) { calls.add("open " + a.id()); }
		@Override public void info(Row a) { calls.add("info " + a.id()); }
		@Override public void delete(Row a) { calls.add("delete " + a.id()); }
		@Override public void createHere() { calls.add("create"); }
		@Override public void connectOutside() { calls.add("outside"); }
		@Override public void linkAgent() { calls.add("link"); }
		@Override public void manageAccess(Row a) { calls.add("manage " + a.id()); }
		@Override public void copy(String text) { calls.add("copy " + text); }
	});

	private final Row tau = new Row("Tau", "Tau", Kind.YOURS, "This computer", "Ready", "Acts for you", null);
	private final Row scribe = new Row("scribe", "Scribe", Kind.YOURS, "This computer", "Ready", "Acts for you", null);
	private final Row relay = new Row("relay", "relay", Kind.OUTSIDE_MCP, "A local client", "Token active", "Read only", null);

	@Test
	void everyAgentShowsAndTheTabsFilter() {
		screen.setRows(List.of(tau, scribe, relay), "Tau");
		assertEquals(3, screen.visibleRows().size());
	}

	/** The agents' rows and the tools' rows change apart, and the selection stays on its agent through both. */
	@Test
	void theSelectionFollowsItsAgentWhenTheRowsChange() {
		screen.setRows(List.of(tau, scribe, relay), "Tau");
		screen.selectAt(1);
		assertEquals("scribe", screen.selectedId());

		Row amy = new Row("amy", "Amy", Kind.YOURS, "This computer", "Ready", "Acts for you", null);
		screen.setAgentRows(List.of(tau, amy, scribe), "Tau");
		assertEquals(List.of("Tau", "amy", "scribe", "relay"), screen.visibleRows().stream().map(Row::id).toList());
		assertEquals("scribe", screen.selectedId(), "a row arriving above it does not move the selection off the agent");

		screen.setToolRows(List.of());
		assertEquals(List.of("Tau", "amy", "scribe"), screen.visibleRows().stream().map(Row::id).toList());
		assertEquals("scribe", screen.selectedId());

		screen.setAgentRows(List.of(tau, amy), "Tau");
		assertEquals(null, screen.selectedId(), "a deleted agent leaves nothing selected");
	}

	@Test
	void todaysAgentActionsAreKept() {
		screen.setRows(List.of(tau, scribe, relay), "Tau");
		JPopupMenu menu = screen.menuFor(scribe);
		assertEquals(List.of("Open", "Agent info", "Permissions…", "Copy id", "Delete…"), labels(menu));
		assertFalse(item(screen.menuFor(tau), "Delete…").isEnabled(), "the standard agent can't be deleted");
		item(menu, "Open").doClick(0);
		item(menu, "Agent info").doClick(0);
		assertEquals(List.of("open scribe", "info scribe"), calls);
	}

	@Test
	void pickerMenuProtectsTheStandardAgentBeforeTheRosterHasOpened() {
		JPopupMenu menu = screen.menuFor(tau, tau.id());
		assertFalse(item(menu, "Delete…").isEnabled());
		item(menu, "Open").doClick(0);
		item(screen.menuFor(scribe, tau.id()), "Copy id").doClick(0);
		assertEquals(List.of("open Tau", "copy scribe"), calls);
	}

	@Test
	void switchingOwnersDropsTheOldRosterAndActivityBeforeTheNextRead() {
		screen.setOwner("did:web:home.example:u:sam");
		screen.setRows(List.of(scribe, relay), tau.id());
		screen.setActivity(new AgentsScreen.Activity(null, java.util.Set.of(scribe.id()), null, null));
		screen.setOwner("did:web:home.example");
		assertTrue(screen.visibleRows().isEmpty());
		assertTrue(screen.ring().model().planets().isEmpty());
		screen.setRows(List.of(scribe), tau.id());
		assertEquals(scribe.state(), screen.stateAt(0));
	}

	@Test
	void aTokenWithTheSameIdAsAnAgentNeverOpensItsChat() {
		Row token = new Row(scribe.id(), scribe.name(), Kind.OUTSIDE_MCP, null, null, null, null);
		screen.setRows(List.of(scribe, token), tau.id());
		var table = RingMapTest.JTableAccess.table(screen);
		table.setSize(640, 300);
		table.setRowSelectionInterval(1, 1);
		table.getActionMap().get("open").actionPerformed(null);
		table.setRowSelectionInterval(0, 0);
		for (int y : List.of(table.getRowHeight() + 1, 1, 250)) {
			table.dispatchEvent(new MouseEvent(table, MouseEvent.MOUSE_CLICKED, 0, 0, 5, y, 2, false, MouseEvent.BUTTON1));
		}
		table.dispatchEvent(new MouseEvent(table, MouseEvent.MOUSE_CLICKED, 0, 0, 5, 1, 2, false, MouseEvent.BUTTON3));
		assertEquals(List.of("manage scribe", "manage scribe", "open scribe"), calls);
	}

	@Test
	void outsideAgentsAreManagedThroughTheirAccess() {
		screen.setRows(List.of(tau, relay), "Tau");
		JPopupMenu menu = screen.menuFor(relay);
		assertEquals(List.of("Manage its access", "Copy id"), labels(menu));
		item(menu, "Manage its access").doClick(0);
		assertEquals(List.of("manage relay"), calls);
	}

	/** A linked agent is a group of its own: it opens its chat as an agent of yours does, and has no permissions here to set. */
	@Test
	void aLinkedAgentHasItsOwnFilterOpensItsChatAndOffersNoPermissions() {
		Row mina = new Row("mina", "Mina", Kind.LINKED, "agents.example.org", "Asleep", "You and your agents", null);
		screen.setRows(List.of(tau, scribe, mina, relay), "Tau");
		screen.showFilter("Linked");
		assertEquals(List.of(mina), screen.visibleRows());
		screen.showFilter("Yours");
		assertEquals(List.of(tau, scribe), screen.visibleRows(), "Yours is the agents that live here");
		screen.showFilter("Connected");
		assertEquals(List.of(relay), screen.visibleRows());
		screen.showFilter("All");
		assertEquals(4, screen.visibleRows().size());
		JPopupMenu menu = screen.menuFor(mina);
		assertEquals(List.of("Open", "Agent info", "Copy id", "Delete…"), labels(menu),
			"its permissions are not the owner's to set here");
		assertTrue(AgentsScreen.deleteQuestion(mina).contains("key stays in your Secrets"), "deleting says what it leaves");
		assertFalse(AgentsScreen.deleteQuestion(scribe).contains("Secrets"));
		item(menu, "Open").doClick(0);
		assertEquals(List.of("open mina"), calls);
	}

	@Test
	void addAnAgentOffersEverySourceAndMarksTheComingOnes() {
		JPopupMenu menu = screen.addMenu();
		List<String> l = labels(menu);
		assertEquals(4, l.size());
		assertTrue(item(menu, "Create here").isEnabled());
		assertTrue(l.get(1).startsWith("Connected · MCP"));
		assertTrue(l.get(2).startsWith("Linked · A2A"));
		assertTrue(((JMenuItem) menu.getComponent(2)).isEnabled());
		assertFalse(((JMenuItem) menu.getComponent(3)).isEnabled());
		assertTrue(l.get(3).contains("coming"));
		item(menu, "Create here").doClick(0);
		((JMenuItem) menu.getComponent(1)).doClick(0);
		((JMenuItem) menu.getComponent(2)).doClick(0);
		assertEquals(List.of("create", "outside", "link"), calls);
	}

	@Test
	void agentsWithAnIdentityShowAFingerprintAndCanCopyIt() {
		String did = "did:key:z6MkSample/g/scribe";
		Row withId = new Row("scribe", "Scribe", Kind.YOURS, "This computer", "Ready", "Acts for you", null, did);
		String fp = IdentityMark.fingerprint(did);
		assertTrue(fp.matches("[0-9a-f]{4}…[0-9a-f]{3}"), fp);
		assertEquals(fp, IdentityMark.fingerprint(did), "the same identity, the same fingerprint");
		assertTrue(!fp.equals(IdentityMark.fingerprint(did + "x")));
		screen.setRows(List.of(withId), "Tau");
		item(screen.menuFor(withId), "Copy Agent ID (DID)").doClick(0);
		assertEquals(List.of("copy " + did), calls);
	}

	/**
	 * QA V-15: while an agent has an open question the map and the sidebar say
	 * it is waiting on you, so the State column says so too, whatever its run
	 * state, and goes back to the run state once the question is answered.
	 */
	@Test
	void anAgentWithAnOpenQuestionIsWaitingOnYouInTheTable() {
		Row asleep = new Row("Tau", "Tau", Kind.YOURS, "This computer", "Asleep", "Acts for you", null);
		Row scout = new Row("scout", "Scout", Kind.YOURS, "This computer", "Asleep", "Acts for you", null);
		Row token = new Row("scout", "scout", Kind.OUTSIDE_MCP, "A local client", "Token active", "Read only", null);
		screen.setRows(List.of(asleep, scout, scribe, token), "Tau");
		screen.setActivity(new AgentsScreen.Activity(null, java.util.Set.of("Tau", "scout"), null, null));
		assertEquals(AgentsScreen.WAITING_ON_YOU, state(Kind.YOURS, "Tau"), "the main agent, which the map draws at its centre");
		assertEquals(AgentsScreen.WAITING_ON_YOU, state(Kind.YOURS, "scout"));
		assertEquals("Ready", state(Kind.YOURS, "scribe"), "an agent with nothing open keeps its run state");
		assertEquals("Token active", state(Kind.OUTSIDE_MCP, "scout"), "a token of the same name is not the agent");
		screen.setActivity(AgentsScreen.Activity.NONE);
		assertEquals("Asleep", state(Kind.YOURS, "Tau"), "answered: back to its run state");
	}

	@Test
	void theWaitingStateHoldsWhicheverArrivesFirst() {
		screen.setActivity(new AgentsScreen.Activity(null, java.util.Set.of("scribe"), null, null));
		screen.setRows(List.of(tau, scribe), "Tau");
		assertEquals(AgentsScreen.WAITING_ON_YOU, state(Kind.YOURS, "scribe"));
		assertEquals("Ready", state(Kind.YOURS, "Tau"));
	}

	private String state(Kind kind, String id) {
		List<Row> rows = screen.visibleRows();
		for (int r = 0; r < rows.size(); r++) {
			if (rows.get(r).kind() == kind && rows.get(r).id().equals(id)) return String.valueOf(screen.stateAt(r));
		}
		throw new AssertionError("no row " + kind + " " + id);
	}

	private static List<String> labels(JPopupMenu menu) {
		List<String> out = new ArrayList<>();
		for (var c : menu.getComponents()) if (c instanceof JMenuItem i) out.add(i.getText());
		return out;
	}

	/** The mark comes from the run state the venue names, and waiting on the owner comes before it. */
	@Test
	void aStateLeadsWithItsMark() {
		for (String status : List.of("RUNNING", "SLEEPING", "SUSPENDED", "TERMINATED")) {
			assertTrue(AgentsScreen.StateMark.of(status) != null, status);
		}
		assertEquals(null, AgentsScreen.StateMark.of(null));
		assertEquals(null, AgentsScreen.StateMark.of("SOMETHING_NEW"));

		Row asleep = new Row("scribe", "Scribe", Kind.YOURS, "This computer", "Asleep", "Acts for you", null, null, "SLEEPING");
		assertEquals(AgentsScreen.StateMark.of("SLEEPING"), AgentsScreen.stateMark(asleep, AgentsScreen.Activity.NONE));
		assertEquals(null, AgentsScreen.stateMark(relay, AgentsScreen.Activity.NONE), "an outside agent has no run state");
	}

	/** The State column follows the run states being watched, not what the row said when it was read. */
	@Test
	void theStateFollowsTheActivityWhileTheRowStaysAsRead() {
		Row asleep = new Row("scribe", "Scribe", Kind.YOURS, "This computer", "Asleep", "Acts for you", null, null, "SLEEPING");
		AgentsScreen.Activity running = new AgentsScreen.Activity(java.util.Map.of("scribe", "RUNNING"), null, null, null, null);
		assertEquals(AgentInfo.state("RUNNING"), AgentsScreen.stateWords(asleep, running));
		assertEquals(AgentsScreen.StateMark.of("RUNNING"), AgentsScreen.stateMark(asleep, running));
		assertEquals(AgentInfo.state("SLEEPING"), AgentsScreen.stateWords(asleep, AgentsScreen.Activity.NONE));
		assertEquals("Token active", AgentsScreen.stateWords(relay, running), "an outside agent keeps its own words");
	}

	private static JMenuItem item(JPopupMenu menu, String text) {
		for (var c : menu.getComponents()) if (c instanceof JMenuItem i && i.getText().equals(text)) return i;
		throw new AssertionError("no item " + text);
	}
}
