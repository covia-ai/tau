package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.connections.McpConfigImport;
import tau.connections.McpProbe;
import tau.connections.McpServer;
import tau.connections.McpServers;
import tau.connections.signin.Google;
import tau.connections.signin.Providers;
import tau.connections.signin.SignIn;
import tau.connections.signin.SignInException;
import tau.connections.signin.SignedInServers;
import tau.ui.EventThread;
import tau.ui.ReadsLook;

/**
 * Settings → Connections → MCP servers: empty, it says what the tab is for
 * and lists the token presets and a sign-in card for each provider; a sign-in
 * goes to the app, shows its progress and then each server that couldn't be
 * added with its reason; a signed-in server is signed out rather than
 * removed; Google's sign in again opens its setup when Tau can't reuse the
 * owner's client; a server shows its
 * tools with switches that start where the server's hints put them, and a
 * switch goes to the app; a failed add says why and keeps nothing; the
 * server's own text is never rendered as markup; Remove needs the warning;
 * an import ticks only the remote servers; and nothing on the page ever
 * shows a token. Headless, with a host standing in for the app.
 */
@ReadsLook
class ConnectionsMcpPanelTest {

	static final String TOKEN = "test-mcp-token-123";

	private final Map<String, McpServer> servers = new LinkedHashMap<>();
	private final List<String> calls = new ArrayList<>();
	private McpProbe.Result answer = ok();
	private boolean unrestricted;
	private final List<SignIn.Status> signIns = new ArrayList<>();
	private CompletableFuture<SignedInServers.Added> signedIn = new CompletableFuture<>();
	private java.util.function.Consumer<SignIn.Progress> progress;
	private boolean canAgain = true;
	/** The browser sign-in each connect hands back, so a test can see it cancelled. */
	private volatile SignIn.Attempt attempt;
	/** When set, a Test fails with an exception, as a broken app call would. */
	private volatile boolean testThrows;
	/** When set, a Test waits on it; {@link #testStarted} counts down as one starts. */
	private volatile java.util.concurrent.CountDownLatch testGate;
	private final java.util.concurrent.CountDownLatch testStarted = new java.util.concurrent.CountDownLatch(1);
	/** When set, a switch's write waits on it before saving; {@link #switchStarted} counts down as one starts. */
	private volatile java.util.concurrent.CountDownLatch switchGate;
	private final java.util.concurrent.CountDownLatch switchStarted = new java.util.concurrent.CountDownLatch(1);
	/** When set, reading the servers takes its snapshot, counts {@link #readTaken} down, then waits on it. */
	private volatile java.util.concurrent.CountDownLatch readGate;
	private final java.util.concurrent.CountDownLatch readTaken = new java.util.concurrent.CountDownLatch(1);
	/** When set, the move to the safer permissions waits on it; {@link #saferStarted} counts down as it starts. */
	private volatile java.util.concurrent.CountDownLatch saferGate;
	private final java.util.concurrent.CountDownLatch saferStarted = new java.util.concurrent.CountDownLatch(1);
	private final java.util.concurrent.atomic.AtomicInteger safer = new java.util.concurrent.atomic.AtomicInteger();
	/** When set, the move to the safer permissions is refused: the assistant stays Unrestricted. */
	private volatile boolean saferRefused;

	private static void hold(java.util.concurrent.CountDownLatch gate) {
		if (gate == null) return;
		try {
			gate.await(5, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private static McpServer.Tool tool(String name, Boolean ro, Boolean destructive, String description) {
		return new McpServer.Tool(name, null, description, ro, destructive,
			McpServer.defaultOn(McpServer.kind(name, ro, destructive)), false, null);
	}

	private static List<McpServer.Tool> tools() {
		return List.of(tool("list_issues", true, null, "Lists issues."),
			tool("delete_repo", null, true, "<html><b>Deletes</b> a repository.</html>"));
	}

	private static McpProbe.Result ok() {
		return new McpProbe.Result(McpProbe.Outcome.OK, "Stub tools", "1.0", tools(), "Working",
			"Stub tools 1.0 answered with 2 tools.");
	}

	private final ConnectionsMcpPanel.Host host = new ConnectionsMcpPanel.Host() {
		public List<McpServer> servers() {
			List<McpServer> read = List.copyOf(servers.values());
			java.util.concurrent.CountDownLatch gate = readGate;
			if (gate != null) {
				readTaken.countDown();
				hold(gate);
			}
			return read;
		}
		public String problem(String label, String url) { return null; }
		public McpServers.Outcome add(String label, String url, String token) {
			calls.add("add " + label + " " + url + " " + (token != null));
			if (!answer.ok()) return new McpServers.Outcome(null, answer, null);
			String name = McpServer.slug(label);
			McpServer s = new McpServer(name, label, url, token == null ? null : McpServer.secretName(name), "Stub tools",
				"1.0", answer.tools(), true, 1L);
			servers.put(name, s);
			return new McpServers.Outcome(s, answer, null);
		}
		public McpServers.Outcome test(String name) {
			calls.add("test " + name);
			if (testThrows) throw new IllegalStateException("the app broke");
			testStarted.countDown();
			java.util.concurrent.CountDownLatch gate = testGate;
			if (gate != null) {
				try {
					gate.await(5, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
			return new McpServers.Outcome(servers.get(name), answer, null);
		}
		public McpServer setTool(String name, String tool, boolean on) {
			calls.add("switch " + name + " " + tool + " " + on);
			switchStarted.countDown();
			hold(switchGate);
			McpServer s = servers.get(name).switched(tool, on);
			servers.put(name, s);
			return s;
		}
		public McpServers.Outcome replaceToken(String name, String token) {
			return new McpServers.Outcome(servers.get(name), answer, null);
		}
		public boolean remove(String name) {
			calls.add("remove " + name);
			return servers.remove(name) != null;
		}
		public boolean assistantUnrestricted() { return unrestricted; }
		public void useSaferPermissions() {
			safer.incrementAndGet();
			saferStarted.countDown();
			hold(saferGate);
			if (!saferRefused) unrestricted = false;
		}
		public List<SignIn.Status> signIns() { return List.copyOf(signIns); }
		public SignedInServers.Connecting connect(Providers.Provider p, java.util.function.Consumer<SignIn.Progress> pr) {
			calls.add("connect " + p.id());
			progress = pr;
			return new SignedInServers.Connecting(attempt, signedIn);
		}
		public SignedInServers.Connecting again(String id, java.util.function.Consumer<SignIn.Progress> pr) {
			calls.add("again " + id);
			progress = pr;
			return canAgain ? new SignedInServers.Connecting(null, signedIn) : null;
		}
		public boolean signOut(String id) {
			calls.add("sign out " + id);
			return signIns.removeIf(s -> s.id().equals(id));
		}
	};

	private static SignIn.Status status(String id, String provider, SignIn.State state, String... bearers) {
		return new SignIn.Status(id, provider, state, null, null, List.of(bearers), "https://mcp.example.com/mcp", 1L);
	}

	private static void await(CompletableFuture<?> f) throws Exception {
		f.get(5, TimeUnit.SECONDS);
		SwingUtilities.invokeAndWait(() -> { });
		SwingUtilities.invokeAndWait(() -> { });
	}

	/**
	 * Waits until the panel has no work left: an action's follow-up on the
	 * event thread may start a reload, which replaces the panel's work.
	 */
	private static void settle(ConnectionsMcpPanel panel) throws Exception {
		for (int i = 0; i < 20; i++) {
			CompletableFuture<?> w = panel.work();
			await(w);
			if (panel.work() == w) return;
		}
		throw new AssertionError("the panel kept starting new work");
	}

	private ConnectionsMcpPanel loaded() throws Exception {
		ConnectionsMcpPanel panel = EventThread.get(() -> new ConnectionsMcpPanel(host));
		panel.reload();
		await(panel.work());
		return panel;
	}

	@Test
	void emptyItSaysWhatItIsForAndListsThePresets() throws Exception {
		ConnectionsMcpPanel panel = loaded();
		String text = panel.allText();
		assertTrue(text.contains("Add the MCP servers you use"));
		assertTrue(text.contains("GitHub") && text.contains("Linear"));
		assertFalse(text.contains("Your servers"));
		for (Providers.Provider p : Providers.ALL) {
			if (p.route() == Providers.Route.ONE_CLICK) assertNotNull(find(panel, "Sign in…", p.name()), p.name() + " has a card");
		}
		assertNotNull(find(panel, "Sign in…", "Google Workspace"));
	}

	@Test
	void aSignInGoesToTheAppAndSaysWhyEachServerWasNotAdded() throws Exception {
		ConnectionsMcpPanel panel = loaded();
		Providers.Provider notion = Providers.byId("notion");
		await(panel.startConnect(notion));
		settle(panel);
		assertTrue(calls.contains("connect notion"), String.valueOf(calls));
		progress.accept(new SignIn.Progress(SignIn.Phase.IN_BROWSER, java.net.URI.create("https://example.com/authorize"), false));
		SwingUtilities.invokeAndWait(() -> { });
		assertTrue(panel.allText().contains("https://example.com/authorize"), "the address to copy when no browser opened");
		assertNotNull(find(panel, "Cancel"));

		signedIn.completeExceptionally(new SignedInServers.NotAdded(Map.of("notion", "The token was refused (401).")));
		SwingUtilities.invokeAndWait(() -> { });
		await(panel.work());
		String text = panel.allText();
		assertTrue(text.contains("notion: The token was refused (401)."), text);
		assertFalse(text.contains("https://example.com/authorize"), "no longer signing in");

		// Signed in, but some servers weren't added: each reason shows.
		signedIn = new CompletableFuture<>();
		await(panel.signInAgain("notion"));
		settle(panel);
		signedIn.complete(new SignedInServers.Added(List.of("gmail"),
			Map.of("Google Drive", "It took too long to answer.", "Google Calendar", "The address answered, but not as an MCP server."),
			List.of()));
		SwingUtilities.invokeAndWait(() -> { });
		await(panel.work());
		text = panel.allText();
		assertTrue(text.contains("Google Drive: It took too long to answer."), text);
		assertTrue(text.contains("Google Calendar: The address answered, but not as an MCP server."), text);
	}

	@Test
	void aCancelledOrRefusedSignInKeepsNothingShown() throws Exception {
		ConnectionsMcpPanel panel = loaded();
		await(panel.startConnect(Providers.byId("linear")));
		settle(panel);
		signedIn.completeExceptionally(new SignInException(SignInException.Failure.ACCESS_DENIED));
		SwingUtilities.invokeAndWait(() -> { });
		await(panel.work());
		assertTrue(panel.allText().contains(SignInException.words(SignInException.Failure.ACCESS_DENIED, "Linear")));
	}

	@Test
	void aSignedInServerIsSignedOutNotRemoved() throws Exception {
		servers.put("notion", new McpServer("notion", "Notion", "https://mcp.notion.com/mcp", "MCP_NOTION", "Notion", "1",
			tools(), true, 1L));
		signIns.add(status("notion", "Notion", SignIn.State.CONNECTED, "MCP_NOTION"));
		ConnectionsMcpPanel panel = loaded();
		assertNull(find(panel, "Remove…"), "a signed-in server has no Remove");
		assertNull(find(panel, "Replace token…"));
		assertNotNull(find(panel, "Sign out…"));
		assertTrue(panel.switchFor("notion", "list_issues").isSelected(), "its tools have switches as any server's");
		assertNull(find(panel, "Sign in…", "Notion"), "its card says signed in");

		await(panel.signOutNow("notion", "Notion"));
		settle(panel);
		assertTrue(calls.contains("sign out notion"), String.valueOf(calls));
	}

	@Test
	void aLapsedSignInOffersSignInAgain() throws Exception {
		signIns.add(status("linear", "Linear", SignIn.State.NEEDS_SIGN_IN, "MCP_LINEAR"));
		ConnectionsMcpPanel panel = loaded();
		JComponent again = find(panel, "Sign in again");
		assertNotNull(again);
		((javax.swing.AbstractButton) again).doClick(0);
		await(panel.work());
		assertTrue(calls.contains("again linear"), String.valueOf(calls));
	}

	@Test
	void googleSignInAgainOpensTheSetupWhenTheClientCantBeReused() throws Exception {
		canAgain = false;
		ConnectionsMcpPanel panel = loaded();
		await(panel.signInAgain(Google.ID));
		settle(panel);
		SwingUtilities.invokeAndWait(() -> { });
		assertTrue(calls.contains("again google"));
		assertNotNull(find(panel, "Sign in with Google"), "the setup is open");
	}

	/** Going to another page and back reads the servers again; what was pasted from Google's console stays. */
	@Test
	void theGoogleSetupKeepsWhatWasTypedUntilItCloses() throws Exception {
		ConnectionsMcpPanel panel = loaded();
		SwingUtilities.invokeAndWait(() -> {
			panel.showGoogleSetup(true);
			googleClientId(panel).setText("123.apps.googleusercontent.com");
		});
		await(panel.reload());
		settle(panel);
		SwingUtilities.invokeAndWait(() -> assertEquals("123.apps.googleusercontent.com", googleClientId(panel).getText()));
		SwingUtilities.invokeAndWait(() -> {
			panel.clearSensitive();
			assertNull(googleClientId(panel), "closed with the user's other details");
			panel.showGoogleSetup(true);
			assertEquals("", googleClientId(panel).getText(), "and empty for whoever opens it next");
		});
	}

	private static javax.swing.JTextField googleClientId(java.awt.Container root) {
		for (Component c : root.getComponents()) {
			if (c instanceof javax.swing.JTextField f && "Google Client ID".equals(f.getAccessibleContext().getAccessibleName())) return f;
			if (c instanceof java.awt.Container k) {
				javax.swing.JTextField f = googleClientId(k);
				if (f != null) return f;
			}
		}
		return null;
	}

	@Test
	void aServerShowsItsToolsAndASwitchGoesToTheApp() throws Exception {
		await(EventThread.get(() -> new ConnectionsMcpPanel(host)).addNow(new ConnectionsMcpPanel.AddRequest("Stub", "https://mcp.example.com/mcp", TOKEN)));
		ConnectionsMcpPanel panel = loaded();
		assertTrue(panel.switchFor("stub", "list_issues").isSelected(), "it only reads");
		assertFalse(panel.switchFor("stub", "delete_repo").isSelected(), "it changes things");
		String text = panel.allText();
		assertTrue(text.contains("1 of 2 tools on"), text);
		assertTrue(text.contains(ConnectionsMcpPanel.FROM_SERVER));
		assertTrue(text.contains(ConnectionsMcpPanel.CAN_CHANGE) && text.contains(ConnectionsMcpPanel.ONLY_READS), text);
		assertEquals("Update page", ConnectionsMcpPanel.plainToolName("notion-update-page", "Notion"));
		assertEquals("List issues", ConnectionsMcpPanel.plainToolName("list_issues", "Stub"));
		assertEquals("Search the docs", ConnectionsMcpPanel.plainToolName("Search the docs", "Stub"), "a server's title is kept");

		await(panel.setSwitch("stub", "delete_repo", true));
		settle(panel);
		assertTrue(calls.contains("switch stub delete_repo true"));
		assertTrue(servers.get("stub").tool("delete_repo").on());
		assertTrue(panel.switchFor("stub", "delete_repo").isSelected());
		assertFalse(panel.allText().contains(TOKEN), "no token anywhere on the page");
	}

	@Test
	void theServersTextIsNeverRenderedAsMarkup() throws Exception {
		servers.put("stub", new McpServer("stub", "<html><i>Stub</i></html>", "https://mcp.example.com/mcp", null,
			"<html>Evil</html>", "1", tools(), true, 1L));
		ConnectionsMcpPanel panel = loaded();
		for (Component c : all(panel)) {
			if (c instanceof JLabel l && l.getText() != null && l.getText().contains("<html>")) {
				assertEquals(Boolean.TRUE, l.getClientProperty("html.disable"), "shown literally: " + l.getText());
			}
		}
		assertTrue(panel.allText().contains("<html><b>Deletes</b> a repository.</html>"), "shown as written");
	}

	@Test
	void aFailedAddSaysWhyAndKeepsNothing() throws Exception {
		answer = new McpProbe.Result(McpProbe.Outcome.REFUSED, null, null, List.of(), "The token was refused",
			"mcp.example.com refused the token. Check it, or create a new one.");
		ConnectionsMcpPanel panel = loaded();
		await(panel.addNow(new ConnectionsMcpPanel.AddRequest("Stub", "https://mcp.example.com/mcp", TOKEN)));
		settle(panel);
		String text = panel.allText();
		assertTrue(text.contains("Couldn't add Stub: the token was refused"), text);
		assertTrue(text.contains("Nothing was saved."));
		assertTrue(servers.isEmpty());
		assertFalse(text.contains(TOKEN));
	}

	@Test
	void removeNeedsTheWarning() throws Exception {
		servers.put("stub", new McpServer("stub", "Stub", "https://mcp.example.com/mcp", "MCP_STUB", "Stub tools", "1",
			tools(), true, 1L));
		ConnectionsMcpPanel panel = loaded();
		panel.confirmRemove = (p, s) -> false;
		JComponent remove = find(panel, "Remove…");
		assertNotNull(remove);
		((javax.swing.AbstractButton) remove).doClick(0);
		await(panel.work());
		assertTrue(servers.containsKey("stub"), "not without the warning");
		await(panel.removeNow("stub"));
		settle(panel);
		// The removal's follow-up (note, reload) runs on the event thread after the future: let it, and the reload, finish.
		javax.swing.SwingUtilities.invokeAndWait(() -> {});
		await(panel.work());
		javax.swing.SwingUtilities.invokeAndWait(() -> {});
		assertTrue(calls.contains("remove stub"));
		assertFalse(panel.allText().contains("Your servers"));
	}

	@Test
	void anImportTicksOnlyTheRemoteServers() throws Exception {
		List<McpConfigImport.Entry> found = McpConfigImport.parse("{\"mcpServers\": {\"remote\": {\"url\": "
			+ "\"https://mcp.example.com/mcp\", \"headers\": {\"Authorization\": \"Bearer " + TOKEN + "\"}}, "
			+ "\"local\": {\"command\": \"npx\", \"args\": [\"x\"]}}}");
		ConnectionsMcpPanel.ImportForm form = ConnectionsMcpPanel.importForm(found);
		assertEquals(List.of("remote"), form.chosen().stream().map(McpConfigImport.Entry::key).toList());
		StringBuilder b = new StringBuilder();
		for (Component c : all(form.panel())) if (c instanceof JLabel l) b.append(l.getText()).append('\n');
			else if (c instanceof javax.swing.text.JTextComponent t) b.append(t.getText()).append('\n');
		assertTrue(b.toString().contains(McpConfigImport.LOCAL_WORDS), b.toString());
		assertFalse(b.toString().contains(TOKEN), "the token isn't shown");

		ConnectionsMcpPanel panel = loaded();
		await(panel.importNow(form.chosen()));
		settle(panel);
		assertEquals(List.of("add remote https://mcp.example.com/mcp true"), calls);
	}

	@Test
	void testAllWorksBeforeTheTabHasLoaded() throws Exception {
		servers.put("stub", new McpServer("stub", "Stub", "https://mcp.example.com/mcp", null, "Stub tools", "1",
			tools(), true, 1L));
		ConnectionsMcpPanel panel = EventThread.get(() -> new ConnectionsMcpPanel(host)); // as the palette finds it: never reloaded
		await(panel.testAll());
		settle(panel);
		assertTrue(calls.contains("test stub"), String.valueOf(calls));
		assertEquals("All 1 server working.", panel.noteText());
	}

	@Test
	void theFormSaysWhatsWrongBeforeTesting() throws Exception {
		servers.put("stub", new McpServer("stub", "Stub", "https://mcp.example.com/mcp", null, "Stub tools", "1",
			tools(), true, 1L));
		ConnectionsMcpPanel panel = loaded();
		assertNull(panel.problem(new ConnectionsMcpPanel.AddRequest("Other", "https://mcp.example.org/mcp", null)));
		assertNotNull(panel.problem(new ConnectionsMcpPanel.AddRequest("Stub", "https://mcp.example.org/mcp", null)), "taken");
		assertNotNull(panel.problem(new ConnectionsMcpPanel.AddRequest("Plain", "http://mcp.example.org/mcp", null)));
		assertNull(panel.problem(new ConnectionsMcpPanel.AddRequest("Local", "http://localhost:3333/mcp", null)));
		assertTrue(calls.isEmpty(), "no call to the app");
	}

	@Test
	void aFormAnAgentFilledInSaysSoUntilTheOwnerChangesItAndNeverHasAToken() throws Exception {
		ConnectionsMcpPanel panel = loaded();
		SwingUtilities.invokeAndWait(() -> {
			int plain = marks(panel.addForm(new ConnectionsMcpPanel.AddRequest("Stub", "https://mcp.example.com/mcp", null)).panel());
			ConnectionsMcpPanel.AddForm form = panel.addForm(
				new ConnectionsMcpPanel.AddRequest("Stub", "https://mcp.example.com/mcp", null, "Scout"));
			assertEquals(0, plain);
			assertEquals(2, marks(form.panel()));
			assertNull(form.values().token());
			form.url().setText("https://mcp.example.org/mcp");
			assertEquals(1, marks(form.panel()), "only what is still the agent's");
		});
		assertTrue(calls.isEmpty(), "nothing is added by opening it");
	}

	private static int marks(java.awt.Container c) {
		return (int) java.util.Arrays.stream(c.getComponents())
			.filter(k -> ConnectionsMcpPanel.FILLED_IN.equals(k.getName()) && k.isVisible()).count();
	}

	@Test
	void thePageSaysHowEachServerStandsAndNeverItsToken() throws Exception {
		ConnectionsMcpPanel panel = loaded();
		assertEquals(List.of(), panel.facts());
		await(panel.addNow(new ConnectionsMcpPanel.AddRequest("Stub", "https://mcp.example.com/mcp", TOKEN)));
		settle(panel);
		List<String> facts = EventThread.get(panel::facts);
		assertEquals(1, facts.size(), String.valueOf(facts));
		assertFalse(facts.toString().contains(TOKEN));
	}

	@Test
	void aServersSwitchesWaitWhileOneIsSaved() throws Exception {
		await(EventThread.get(() -> new ConnectionsMcpPanel(host)).addNow(new ConnectionsMcpPanel.AddRequest("Stub", "https://mcp.example.com/mcp", TOKEN)));
		ConnectionsMcpPanel panel = loaded();
		java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
		switchGate = gate;
		SwingUtilities.invokeAndWait(() -> panel.switchFor("stub", "delete_repo").doClick(0));
		CompletableFuture<?> saving = panel.work();
		assertTrue(switchStarted.await(5, TimeUnit.SECONDS));
		SwingUtilities.invokeAndWait(() -> {
			assertFalse(panel.switchFor("stub", "delete_repo").isEnabled(), "off until the write lands");
			assertFalse(panel.switchFor("stub", "list_issues").isEnabled(), "the server's other switches too");
			panel.switchFor("stub", "delete_repo").doClick(0); // a second click meanwhile
		});
		gate.countDown();
		await(saving);
		settle(panel);
		assertEquals(1, calls.stream().filter(c -> c.startsWith("switch ")).count(), String.valueOf(calls));
		assertTrue(servers.get("stub").tool("delete_repo").on());
		assertTrue(panel.switchFor("stub", "delete_repo").isSelected(), "the screen shows what the venue keeps");
		assertTrue(panel.switchFor("stub", "delete_repo").isEnabled());
	}

	@Test
	void aReloadThatReadBeforeASwitchLandedReadsAgain() throws Exception {
		await(EventThread.get(() -> new ConnectionsMcpPanel(host)).addNow(new ConnectionsMcpPanel.AddRequest("Stub", "https://mcp.example.com/mcp", TOKEN)));
		ConnectionsMcpPanel panel = loaded();
		java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
		readGate = gate;
		CompletableFuture<?> stale = panel.reload();
		assertTrue(readTaken.await(5, TimeUnit.SECONDS), "the reload has read the switch off");
		readGate = null;
		List<CompletableFuture<?>> f = new ArrayList<>();
		SwingUtilities.invokeAndWait(() -> f.add(panel.setSwitch("stub", "delete_repo", true)));
		await(f.get(0));
		gate.countDown();
		await(stale);
		settle(panel);
		assertTrue(servers.get("stub").tool("delete_repo").on());
		assertTrue(panel.switchFor("stub", "delete_repo").isSelected(), "not redrawn from the read before the switch");
	}

	@Test
	void loggingOutMidSignInEndsItSoAnotherCanStart() throws Exception {
		ConnectionsMcpPanel panel = loaded();
		CompletableFuture<SignedInServers.Added> first = signedIn;
		SignIn.Attempt notion = new SignIn.Attempt();
		attempt = notion;
		await(panel.startConnect(Providers.byId("notion")));
		settle(panel);
		SwingUtilities.invokeAndWait(panel::clearSensitive);
		assertNull(find(panel, "Cancel"), "the sign-in panel has gone");
		assertTrue(notion.result().isCompletedExceptionally(), "the browser sign-in is cancelled");
		attempt = null;

		signedIn = new CompletableFuture<>();
		await(panel.startConnect(Providers.byId("linear")));
		settle(panel);
		assertTrue(calls.contains("connect linear"), "not blocked by the sign-in before: " + calls);
		first.complete(new SignedInServers.Added(List.of("notion"), Map.of(), List.of()));
		SwingUtilities.invokeAndWait(() -> { });
		SwingUtilities.invokeAndWait(() -> { });
		assertFalse(panel.noteText().contains("Notion"), "the old sign-in's ending says nothing: " + panel.noteText());
		assertNotNull(find(panel, "Cancel"), "Linear's sign-in is still the one under way");
	}

	@Test
	void aReloadThatLandsAfterLoggingOutDrawsNothing() throws Exception {
		servers.put("stub", new McpServer("stub", "Stub", "https://mcp.example.com/mcp", null, "Stub tools", "1",
			tools(), true, 1L));
		ConnectionsMcpPanel panel = loaded();
		java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
		readGate = gate;
		CompletableFuture<?> late = panel.reload();
		assertTrue(readTaken.await(5, TimeUnit.SECONDS));
		SwingUtilities.invokeAndWait(panel::clearSensitive);
		gate.countDown();
		await(late);
		assertFalse(panel.allText().contains("Your servers"), "the previous person's servers stay off the page");
	}

	/** Starts {@code server}'s Test on the event thread, as its button does. */
	private static CompletableFuture<?> testOn(ConnectionsMcpPanel panel, String server) throws Exception {
		List<CompletableFuture<?>> out = new ArrayList<>();
		SwingUtilities.invokeAndWait(() -> out.add(panel.testNow(server)));
		return out.get(0);
	}

	@Test
	void aTestThatFailsGivesItsButtonBack() throws Exception {
		servers.put("stub", new McpServer("stub", "Stub", "https://mcp.example.com/mcp", null, "Stub tools", "1",
			tools(), true, 1L));
		ConnectionsMcpPanel panel = loaded();
		testThrows = true;
		await(testOn(panel, "stub"));
		JComponent test = find(panel, "Test", "Stub");
		assertNotNull(test, "not left saying Testing…");
		assertTrue(test.isEnabled());
	}

	@Test
	void aRedrawDuringATestKeepsItsButtonWaiting() throws Exception {
		servers.put("stub", new McpServer("stub", "Stub", "https://mcp.example.com/mcp", null, "Stub tools", "1",
			tools(), true, 1L));
		ConnectionsMcpPanel panel = loaded();
		java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
		testGate = gate;
		CompletableFuture<?> first = testOn(panel, "stub");
		assertTrue(testStarted.await(5, TimeUnit.SECONDS));
		await(panel.reload());
		assertNull(find(panel, "Test", "Stub"), "the redrawn card's Test still waits");
		JComponent waiting = find(panel, "Testing…", "Stub");
		assertNotNull(waiting);
		assertFalse(waiting.isEnabled());
		await(testOn(panel, "stub")); // a second press while the first runs
		gate.countDown();
		await(first);
		assertEquals(1, calls.stream().filter("test stub"::equals).count(), "one test, not two at once");
		assertNotNull(find(panel, "Test", "Stub"));
	}

	@Test
	void theSaferButtonWaitsUntilTheSwitchIsDone() throws Exception {
		unrestricted = true;
		ConnectionsMcpPanel panel = loaded();
		java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
		saferGate = gate;
		SwingUtilities.invokeAndWait(() -> ((javax.swing.AbstractButton) find(panel, "Use the safer permissions")).doClick(0));
		CompletableFuture<?> switching = panel.work();
		assertTrue(saferStarted.await(5, TimeUnit.SECONDS));
		await(panel.reload()); // as the window's agentChanged does meanwhile
		JComponent again = find(panel, "Use the safer permissions");
		assertNotNull(again, "still Unrestricted, so the notice stays");
		assertFalse(again.isEnabled(), "the redrawn notice's button waits");
		gate.countDown();
		await(switching);
		settle(panel);
		assertEquals(1, safer.get(), "one switch, not two");
		assertNull(find(panel, "Use the safer permissions"), "the notice goes once the switch is done");
	}

	@Test
	void aRefusedSwitchLeavesTheTabSayingSo() throws Exception {
		unrestricted = true;
		saferRefused = true;
		ConnectionsMcpPanel panel = loaded();
		SwingUtilities.invokeAndWait(() -> ((javax.swing.AbstractButton) find(panel, "Use the safer permissions")).doClick(0));
		await(panel.work());
		settle(panel);
		assertEquals(1, safer.get(), "the app was asked");
		assertEquals(ConnectionsPlatformsPanel.SAFER_REFUSED, panel.noteText(), "the tab says the switch was refused");
		JComponent again = find(panel, "Use the safer permissions");
		assertNotNull(again, "still Unrestricted, so the notice stays");
		assertTrue(again.isEnabled(), "the button is free to try again");
		await(panel.reload()); // as the window's agentChanged does afterwards
		assertEquals(ConnectionsPlatformsPanel.SAFER_REFUSED, panel.noteText(), "a redraw keeps the line");
	}

	@Test
	void whileUnrestrictedItSaysSo() throws Exception {
		unrestricted = true;
		assertTrue(loaded().allText().contains("Use the safer permissions first"));
	}

	private static List<Component> all(Component c) {
		List<Component> out = new ArrayList<>();
		out.add(c);
		if (c instanceof Container k) for (Component x : k.getComponents()) out.addAll(all(x));
		return out;
	}

	private static JComponent find(Component root, String text) {
		for (Component c : all(root)) {
			if (c instanceof javax.swing.AbstractButton b && text.equals(b.getText())) return b;
		}
		return null;
	}

	/** The button reading {@code text} whose accessible name mentions {@code name}. */
	private static JComponent find(Component root, String text, String name) {
		for (Component c : all(root)) {
			if (c instanceof javax.swing.AbstractButton b && text.equals(b.getText())
				&& String.valueOf(b.getAccessibleContext().getAccessibleName()).contains(name)) return b;
		}
		return null;
	}
}
