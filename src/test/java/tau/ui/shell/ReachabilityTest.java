package tau.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.swing.JComponent;
import javax.swing.JRootPane;
import javax.swing.KeyStroke;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;
import tau.ui.shell.ShellCommands.Page;

/**
 * Nothing reachable today is lost: one test per row of the reachability
 * table. Each drives the new paths (the sidebar or Settings path, the menu
 * and the palette, which share one registry) and asserts the target the
 * window is asked to open. Headless: the window's side is a recording
 * {@link ShellCommands.Actions}, and the sidebar is built without a frame.
 */
@ReadsLook
class ReachabilityTest {

	private final List<String> calls = new ArrayList<>();
	private final Commands commands = ShellCommands.build(new Recorder());

	/** Laid out at their own width the icons sat beyond the edge, and the collapsed bar was blank. */
	@Test
	@OnEventThread
	void theCollapsedSidebarKeepsItsIconsInView() {
		Rail rail = new Rail(new Rail.Host() {
			@Override public void go(Destination d) { }
			@Override public void openSettings() { }
		});
		rail.setCollapsed(true);
		rail.setSize(ShellLayout.RAIL_ICONS, 400); // too short for them all, so the scroll bar shows too
		for (int pass = 0; pass < 3; pass++) layout(rail);
		for (Destination d : Destination.values()) {
			int right = javax.swing.SwingUtilities.convertPoint(rail.item(d), rail.item(d).getWidth(), 0, rail).x;
			assertTrue(right <= ShellLayout.RAIL_ICONS, d + " ends at " + right);
		}
	}

	private static void layout(java.awt.Container c) {
		c.doLayout();
		for (java.awt.Component child : c.getComponents()) if (child instanceof java.awt.Container k) layout(k);
	}

	@Test
	void homeChat() {
		assertRuns("go:home", "go HOME");
		assertRuns("new-chat", "newChat");
		assertKey("new-chat", KeyEvent.VK_N);
		assertPalette("Home", "go:home");
		assertInMenu("new-chat", ShellCommands.FILE);
	}

	@Test
	void chatsListAndAgentsColumn() {
		assertRuns("toggle-chats", "toggleChatsList");
		assertRuns("toggle-home-steps", "toggleHomeSteps");
		assertKey("toggle-chats", KeyEvent.VK_BACK_SLASH);
		assertRuns("go:agents", "go AGENTS");
		assertPalette("Sessions", "toggle-chats");
		assertPalette("Chats", "toggle-chats");
		assertInMenu("toggle-chats", ShellCommands.VIEW);
	}

	@Test
	void newAgentDialog() {
		assertRuns("new-agent", "newAgent");
		assertPalette("New agent", "new-agent");
		assertInMenu("new-agent", ShellCommands.FILE);
	}

	@Test
	void sessionViewTabsAndAgentInfo() {
		// The Chat, Overview, Context and Agent tabs: Cmd I, Cmd Shift I for Context → Raw, and the palette.
		assertRuns("inspect", "inspect");
		assertKey("inspect", KeyEvent.VK_I);
		assertRuns("inspect-raw", "inspectRaw");
		assertInMenu("inspect-raw", ShellCommands.DEVELOPER);
		assertPalette("Context", "inspect");
		assertPalette("Agent info", "inspect");
		assertPalette("Raw", "inspect-raw");
		assertPalette("Agents", "go:agents");
	}

	@Test
	void filesSkillsPeersInbox() {
		assertRuns("go:files", "go FILES");
		assertRuns("add-folder", "go FILES");
		assertRuns("go:skills", "go SKILLS");
		assertRuns("go:peers", "go PEERS");
		assertPalette("Constellation", "go:peers");
		assertRuns("go:inbox", "go INBOX");
		assertPalette("Inbox", "go:inbox");
	}

	@Test
	void settingsShellAndEveryPage() {
		assertRuns("settings", "openSettings");
		assertKey("settings", KeyEvent.VK_COMMA);
		for (Page p : Page.values()) {
			if (p == Page.PLAN) continue; // there only while the plan is on, below
			assertRuns("settings:" + p.name().toLowerCase(), "settings " + p);
			assertPalette(p.label, "settings:" + p.name().toLowerCase());
		}
	}

	@Test
	void thePlanIsFoundOnlyWhileItIsOn() {
		assertTrue(commands.search("Plan").stream().noneMatch(c -> c.id().equals("settings:plan")));
		commands.extras(() -> List.of(ShellCommands.plan(new Recorder())));
		assertPalette("Plan", "settings:plan");
	}

	@Test
	void identityGeneralAndDeveloper() {
		assertRuns("copy-identity", "copyMyIdentity");
		assertRuns("lock", "lock");
		assertKey("lock", KeyEvent.VK_L);
		assertRuns("relaunch", "relaunch");
		assertInMenu("relaunch", ShellCommands.TAU);
		assertPalette("restart", "relaunch");
		assertRuns("quit", "quit");
		assertKey("quit", KeyEvent.VK_Q);
		for (String id : List.of("dashboard", "settings-file", "logs", "copy-address", "copy-did")) {
			assertInMenu(id, ShellCommands.DEVELOPER);
		}
		assertRuns("dashboard", "openDashboard");
		assertRuns("settings-file", "openSettingsFile");
		assertRuns("logs", "openLogsFolder");
		assertRuns("copy-address", "copyLocalAddress");
		assertRuns("about", "about");
		assertInMenu("about", ShellCommands.TAU);
	}

	@Test
	void themeModelIntegrationsSchedule() {
		assertRuns("theme-dark", "setMode true");
		assertRuns("theme-light", "setMode false");
		assertRuns("theme-system", "matchSystem");
		assertPalette("Model", "settings:model");
		assertPalette("Discord", "integrations-discord");
		assertPalette("Moltbook", "integrations-moltbook");
		assertRuns("integrations-discord", "connections discord");
		assertRuns("integrations-moltbook", "connections moltbook");
		assertPalette("Web reading", "integrations-web-reading");
		assertRuns("integrations-web-reading", "connections web-reading");
		assertRuns("schedule", "settings SCHEDULE");
		assertInMenu("schedule", ShellCommands.FILE);
	}

	@Test
	void connectionsAnswerToTheOldNameAndEachPlatform() {
		assertPalette("Connections", "settings:integrations");
		assertPalette("Integrations", "settings:integrations");
		assertRuns("settings:integrations", "settings INTEGRATIONS");
		assertPalette("Test connections", "test-connections");
		assertRuns("test-connections", "testConnections");
		for (tau.connections.Platform p : tau.connections.Catalogue.get().platforms()) {
			if (p.route() == tau.connections.Platform.Route.SIGN_IN) {
				assertNull(commands.get("connect:" + p.id()), p.id() + " has nothing to connect yet");
				continue;
			}
			assertPalette("Connect " + p.name(), "connect:" + p.id());
			assertRuns("connect:" + p.id(), "connectPlatform " + p.id());
		}
	}

	@Test
	void movedPagesAnswerToTheirOldNames() {
		assertRuns("go:jobs", "go JOBS");
		assertPalette("Jobs", "go:jobs", "settings:jobs");
		assertRuns("go:vault", "go VAULT");
		assertPalette("Secrets", "settings:secrets", "go:vault");
		assertPalette("Access", "settings:access", "go:vault");
		assertPalette("Vault", "go:vault", "settings:vault");
		assertRuns("new-access", "settings ACCESS");
	}

	@Test
	void globalShortcutsKeptAndShownInTheMenus() {
		for (String id : List.of("new-chat", "refresh", "quit")) {
			assertNotNull(commands.get(id).menu(), id + " is in a menu");
		}
		assertKey("refresh", KeyEvent.VK_R);
		assertKey("hide", KeyEvent.VK_H);
		assertKey("palette", KeyEvent.VK_K);
	}

	@Test
	void everyDestinationHasItsShortcutAndMenuItem() {
		for (Destination d : Destination.values()) {
			Commands.Command c = commands.get("go:" + d.name().toLowerCase());
			assertNotNull(c, d.name());
			assertEquals(d.keyStroke(Keys.menu()), c.key(), d.name());
			assertEquals(ShellCommands.VIEW, c.menu());
		}
		assertEquals(Destination.values().length,
			Arrays.stream(Destination.values()).map(d -> d.key).distinct().count(), "shortcuts are distinct");
	}

	@Test
	void roomsFromTheSidebarShortcutMenusAndPalette() {
		assertRuns("go:rooms", "go ROOMS");
		KeyStroke rooms = commands.get("go:rooms").key();
		assertEquals(KeyEvent.VK_R, rooms.getKeyCode(), "⌘⇧R");
		assertEquals(Keys.menu() | InputEvent.SHIFT_DOWN_MASK, rooms.getModifiers() & (Keys.menu() | InputEvent.SHIFT_DOWN_MASK));
		assertInMenu("go:rooms", ShellCommands.VIEW);
		assertPalette("Rooms", "go:rooms");
		assertRuns("new-room", "newRoom");
		assertInMenu("new-room", ShellCommands.FILE);
		assertPalette("New room", "new-room");
		assertRuns("room-settings", "roomSettings");
		assertPalette("Room settings", "room-settings");
		// Each room, under # in the palette.
		commands.extras(() -> List.of(new Commands.Command("room:standup", "# standup", "Room", null, null,
			List.of("standup"), () -> calls.add("open standup"))));
		assertPalette("standup", "room:standup");
		assertPalette("# standup", "room:standup");
	}

	@Test
	@OnEventThread
	void withoutMenusEveryCommandIsSearchableAndItsShortcutRunsTheSameAction() {
		JRootPane root = new JRootPane();
		commands.bindShortcuts(root);
		for (Commands.Command c : commands.all()) {
			if (c.menu() != null) assertPalette(c.name(), c.id());
			if (c.key() == null) continue;
			Object id = root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(c.key());
			assertEquals(c.id(), id, c.key().toString());
			calls.clear();
			c.action().run();
			List<String> expected = List.copyOf(calls);
			calls.clear();
			root.getActionMap().get(id).actionPerformed(null);
			assertEquals(expected, calls, c.id());
		}
	}

	@Test
	void everyMenuCommandIsInAKnownMenu() {
		List<String> menus = Arrays.asList(ShellCommands.MENUS);
		for (Commands.Command c : commands.all()) {
			if (c.menu() != null) assertTrue(menus.contains(c.menu()), c.id() + " in " + c.menu());
			assertFalse(c.where() == null || c.where().isBlank(), c.id() + " says where it lives");
		}
	}

	@Test
	void withYouRowsAreReachableByKeyboardAndNamedForScreenReaders() {
		List<String> opened = new ArrayList<>();
		Rail rail = new Rail(new Rail.Host() {
			@Override public void go(Destination d) { opened.add("go " + d.name()); }
			@Override public void openSettings() { }
			@Override public void openAgent(String id) { opened.add("open " + id); }
		});
		assertTrue(rail.withYouRows().isEmpty(), "nothing to show, no rows");
		List<tau.model.AgentRef> agents = new ArrayList<>(List.of(new tau.model.AgentRef("tau", "Tau")));
		java.util.Map<String, String> states = new java.util.HashMap<>();
		for (int i = 0; i < 6; i++) {
			agents.add(new tau.model.AgentRef("a" + i, "scout " + i));
			states.put("a" + i, "RUNNING");
		}
		rail.setWithYou(WithYou.of("did:key:z6MkOwner", "tau", agents, states, List.of()));
		assertEquals(WithYou.MAX, rail.withYouRows().size());
		for (javax.swing.JButton row : rail.withYouRows()) {
			assertTrue(row.isFocusable(), "a row takes keyboard focus");
		}
		assertEquals("scout 0, at work", rail.withYouRows().get(1).getAccessibleContext().getAccessibleName());
		rail.withYouRows().get(1).doClick(0);
		assertEquals("open a0", opened.get(opened.size() - 1));
		assertTrue(rail.withYouMore().getText().contains("2 more"));
		rail.withYouMore().doClick(0);
		assertEquals("go AGENTS", opened.get(opened.size() - 1));
		// Collapsed, the rows are a stack of nodes, each still named.
		rail.setCollapsed(true);
		assertEquals("scout 0, at work", rail.withYouRows().get(1).getToolTipText());
		assertEquals("scout 0, at work", rail.withYouRows().get(1).getAccessibleContext().getAccessibleName());
	}

	@Test
	void theSidebarHasEveryDestinationAndSettings() {
		List<String> went = new ArrayList<>();
		Rail rail = new Rail(new Rail.Host() {
			@Override public void go(Destination d) { went.add(d.name()); }
			@Override public void openSettings() { went.add("settings"); }
		});
		for (Destination d : Destination.values()) {
			assertNotNull(rail.item(d), d.name());
			assertTrue(rail.item(d).getAccessibleContext().getAccessibleName().startsWith(d.label));
			rail.item(d).doClick(0);
			assertEquals(d, rail.active());
		}
		rail.settingsButton().doClick(0);
		assertEquals(null, rail.active(), "Settings is the one marked, as a place would be");
		assertTrue(rail.settingsButton().isSelected());
		for (Destination d : Destination.values()) assertTrue(!rail.item(d).isSelected(), d.name());
		assertEquals("settings", went.get(went.size() - 1));
		assertEquals(Destination.values().length + 1, went.size());
		// Collapsed, each label moves to the tooltip and the accessible name.
		rail.setCollapsed(true);
		for (Destination d : Destination.values()) {
			assertEquals(null, rail.item(d).getText());
			assertTrue(rail.item(d).getToolTipText().startsWith(d.label));
			assertTrue(rail.item(d).getAccessibleContext().getAccessibleName().startsWith(d.label));
		}
		// Public and private screens say so in words, never by colour alone.
		assertTrue(rail.item(Destination.RECORD).getAccessibleContext().getAccessibleName().contains("Private"));
		assertTrue(rail.item(Destination.FEED).getAccessibleContext().getAccessibleName().contains("Public"));
		rail.setInboxCount(3);
		assertTrue(rail.item(Destination.INBOX).getAccessibleContext().getAccessibleName().contains("3 waiting"));
	}

	@Test
	void theStatusSlotIsThereOnlyWhileDecisionsWait() {
		Rail rail = new Rail(new Rail.Host() {
			@Override public void go(Destination d) { }
			@Override public void openSettings() { }
		});
		StatusSlot slot = rail.slot();
		assertFalse(slot.isVisible(), "no empty card while nothing waits");
		assertNull(slot.text());
		int foot = slot.getParent().getPreferredSize().height;
		slot.setWaiting(2);
		assertTrue(slot.isVisible());
		assertTrue(slot.getParent().getPreferredSize().height > foot, "it takes room only while it shows");
		assertTrue(slot.text() != null && slot.text().contains("2"), "the count, in words");
		slot.setCollapsed(true);
		assertTrue(slot.getToolTipText().contains(slot.text()), "collapsed, the words are the tooltip");
		slot.setWaiting(0);
		assertFalse(slot.isVisible());
		assertNull(slot.text());
		assertEquals(foot, slot.getParent().getPreferredSize().height, "and leaves no gap");
	}

	private void assertRuns(String id, String call) {
		Commands.Command c = commands.get(id);
		assertNotNull(c, "no command " + id);
		calls.clear();
		c.action().run();
		assertEquals(List.of(call), calls, id);
	}

	private void assertKey(String id, int keyCode) {
		Commands.Command c = commands.get(id);
		assertNotNull(c, id);
		assertNotNull(c.key(), id + " has a shortcut");
		assertEquals(keyCode, c.key().getKeyCode(), id);
		assertEquals(Keys.menu(), c.key().getModifiers() & Keys.menu(), id + " uses the menu shortcut key");
	}

	private void assertInMenu(String id, String menu) {
		assertEquals(menu, commands.get(id).menu(), id);
	}

	/** The palette finds {@code query} and one of {@code ids} is among the first few rows. */
	private void assertPalette(String query, String... ids) {
		List<Commands.Command> hits = commands.search(query);
		List<String> top = hits.stream().limit(5).map(Commands.Command::id).toList();
		for (String id : ids) {
			if (top.contains(id)) return;
		}
		throw new AssertionError("palette \"" + query + "\" top rows " + top + " miss " + Arrays.toString(ids));
	}

	private final class Recorder implements ShellCommands.Actions {
		@Override public void back() { calls.add("back"); }
		@Override public void forward() { calls.add("forward"); }
		@Override public void go(Destination d) { calls.add("go " + d); }
		@Override public void settings(Page page) { calls.add("settings " + page); }
		@Override public void connections(String tab) { calls.add("connections " + tab); }
		@Override public void connectPlatform(String id) { calls.add("connectPlatform " + id); }
		@Override public void testConnections() { calls.add("testConnections"); }
		@Override public void openSettings() { calls.add("openSettings"); }
		@Override public void newChat() { calls.add("newChat"); }
		@Override public void newAgent() { calls.add("newAgent"); }
		@Override public void newRoom() { calls.add("newRoom"); }
		@Override public void roomSettings() { calls.add("roomSettings"); }
		@Override public void refresh() { calls.add("refresh"); }
		@Override public boolean hasTray() { return true; }
		@Override public void hideToTray() { calls.add("hideToTray"); }
		@Override public void lock() { calls.add("lock"); }
		@Override public void relaunch() { calls.add("relaunch"); }
		@Override public void quit() { calls.add("quit"); }
		@Override public void about() { calls.add("about"); }
		@Override public void openPalette() { calls.add("openPalette"); }
		@Override public void toggleRail() { calls.add("toggleRail"); }
		@Override public void toggleChatsList() { calls.add("toggleChatsList"); }
		@Override public void toggleHomeSteps() { calls.add("toggleHomeSteps"); }
		@Override public void setDensity(boolean compact) { calls.add("setDensity " + compact); }
		@Override public void setMode(boolean dark) { calls.add("setMode " + dark); }
		@Override public void matchSystem() { calls.add("matchSystem"); }
		@Override public void setShell(boolean rail) { calls.add("setShell " + rail); }
		@Override public void openDashboard() { calls.add("openDashboard"); }
		@Override public void openSettingsFile() { calls.add("openSettingsFile"); }
		@Override public void openLogsFolder() { calls.add("openLogsFolder"); }
		@Override public void copyLocalAddress() { calls.add("copyLocalAddress"); }
		@Override public void copyMyIdentity() { calls.add("copyMyIdentity"); }
		@Override public void showShortcuts() { calls.add("showShortcuts"); }
		@Override public void inspect() { calls.add("inspect"); }
		@Override public void inspectRaw() { calls.add("inspectRaw"); }
	}
}
