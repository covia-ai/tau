package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.swing.JPasswordField;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.connections.Catalogue;
import tau.connections.Platform;
import tau.connections.PlatformTest;
import tau.connections.Records;
import tau.ui.EventThread;
import tau.ui.ReadsLook;

/**
 * Settings → Connections → Platforms: with nothing connected it leads with
 * the most used platforms; a stored secret shows its platform as connected,
 * with who as after a good Test and "Check this" after a failed one or when
 * the assistant may not use the token yet. Connect hands the app what the
 * owner typed, which becomes the stored form for raw, prefixed and basic
 * tokens; Remove deletes after the warning and not without it; nothing on
 * the page ever shows a token; and while the assistant is Unrestricted the
 * page says so and offers the switch. Headless, with a host standing in for
 * the app.
 */
@ReadsLook
class ConnectionsPlatformsPanelTest {

	static final String TOKEN = "test-token-123";

	private final Map<String, String> store = new HashMap<>();
	private final List<String> removed = new ArrayList<>();
	private PlatformTest.Result answer = new PlatformTest.Result(PlatformTest.Outcome.CONNECTED, "@stub",
		"Connected as @stub.", null, null, "read", null);
	private boolean unrestricted;
	private boolean usable = true;
	private boolean safer;
	/** When set, the move to the safer permissions is refused: the assistant stays Unrestricted. */
	private volatile boolean saferRefused;
	/** When set, a Test fails with an exception, as a broken app call would. */
	private volatile boolean testThrows;
	private final List<String> tested = new java.util.concurrent.CopyOnWriteArrayList<>();
	/** When set, the move to the safer permissions waits on it; {@link #saferStarted} counts down as it starts. */
	private volatile java.util.concurrent.CountDownLatch saferGate;
	private final java.util.concurrent.CountDownLatch saferStarted = new java.util.concurrent.CountDownLatch(1);
	/** When set, reading the secret names takes its snapshot, counts {@link #readTaken} down, then waits on it. */
	/** What connecting would give an Unrestricted agent, what the owner accepted, and where tokens are kept to. */
	private volatile String warning, acceptedWarning;
	private final Map<String, String> kept = new java.util.concurrent.ConcurrentHashMap<>();
	private volatile java.util.concurrent.CountDownLatch readGate;
	private final java.util.concurrent.CountDownLatch readTaken = new java.util.concurrent.CountDownLatch(1);

	private final ConnectionsPlatformsPanel.Host host = new ConnectionsPlatformsPanel.Host() {
		public List<String> secretNames() {
			List<String> read = List.copyOf(store.keySet());
			java.util.concurrent.CountDownLatch gate = readGate;
			if (gate != null) {
				readTaken.countDown();
				try {
					gate.await(5, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
			return read;
		}
		public Records.Record record(Platform p) { return null; }
		public String connectWarning(Platform p) { return warning; }
		public String keptTo(Platform p) { return kept.get(p.id()); }
		public boolean stopKeeping(Platform p) { return kept.remove(p.id()) != null; }
		public String connect(Platform p, Map<String, String> inputs, String accepted) {
			acceptedWarning = accepted;
			// As the app does: the platform turns what was typed into what is stored.
			store.putAll(p.secretValues(inputs));
			return null;
		}
		public PlatformTest.Result test(Platform p) {
			tested.add(p.id());
			if (testThrows) throw new IllegalStateException("the app broke");
			return answer;
		}
		public boolean remove(Platform p) {
			removed.add(p.id());
			return p.secretNames().stream().map(store::remove).anyMatch(v -> v != null);
		}
		public boolean assistantUnrestricted() { return unrestricted; }
		public boolean usable(Platform p) { return usable; }
		public void useSaferPermissions() {
			safer = true;
			saferStarted.countDown();
			java.util.concurrent.CountDownLatch gate = saferGate;
			if (gate != null) {
				try {
					gate.await(5, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
			if (!saferRefused) unrestricted = false;
		}
	};

	private static Platform platform(String id) {
		return Catalogue.get().byId(id);
	}

	private static void await(java.util.concurrent.CompletableFuture<?> f) throws Exception {
		f.get(5, TimeUnit.SECONDS);
		SwingUtilities.invokeAndWait(() -> { }); // the redraw queued after it
	}

	/** Waits until the panel's work stops starting more (a switch, then its reload). */
	private static void settle(ConnectionsPlatformsPanel panel) throws Exception {
		for (int i = 0; i < 20; i++) {
			java.util.concurrent.CompletableFuture<?> w = panel.work();
			await(w);
			if (panel.work() == w) return;
		}
		throw new AssertionError("the panel kept starting new work");
	}

	private ConnectionsPlatformsPanel loaded() throws Exception {
		ConnectionsPlatformsPanel panel = EventThread.get(() -> new ConnectionsPlatformsPanel(host));
		panel.reload();
		await(panel.work());
		return panel;
	}

	@Test
	void nothingConnectedLeadsWithTheMostUsed() throws Exception {
		ConnectionsPlatformsPanel panel = loaded();
		List<String> shown = panel.shown();
		List<String> popular = Catalogue.get().popular().stream().map(Platform::name).toList();
		assertEquals(popular, shown.subList(0, popular.size()), "the most used come first");
		assertEquals("Connect…", panel.primaryFor("github").getText());
		assertNull(panel.chipFor("github"));
		assertNull(panel.chipFor("gmail"));
		assertEquals("Sign in…", panel.primaryFor("gmail").getText(), "a sign-in platform leads to the MCP servers tab");
		assertTrue(panel.allText().contains("Connect the tools you already use"));
	}

	@Test
	void aStoredSecretShowsConnectedAndATestSaysWhoAs() throws Exception {
		store.put("GITHUB_TOKEN", TOKEN);
		ConnectionsPlatformsPanel panel = loaded();
		assertEquals("GitHub", panel.shown().get(0), "connected platforms lead");
		assertEquals("Test", panel.primaryFor("github").getText());
		assertEquals("Connected", panel.chipFor("github"));
		await(panel.testNow(platform("github")));
		assertEquals("Connected as @stub", panel.chipFor("github"));

		answer = new PlatformTest.Result(PlatformTest.Outcome.INVALID, null, "GitHub didn't accept the token.",
			"Create a new token and replace it.", "https://github.com/settings/tokens", null, null);
		await(panel.testNow(platform("github")));
		assertEquals("Check this", panel.chipFor("github"));
		assertTrue(panel.allText().contains("didn't accept"), "the plain reason is shown");
	}

	@Test
	void aTestThatFailsGivesItsButtonBack() throws Exception {
		store.put("GITHUB_TOKEN", TOKEN);
		ConnectionsPlatformsPanel panel = loaded();
		testThrows = true;
		List<java.util.concurrent.CompletableFuture<?>> f = new ArrayList<>();
		SwingUtilities.invokeAndWait(() -> f.add(panel.testNow(platform("github"))));
		await(f.get(0));
		assertEquals("Test", panel.primaryFor("github").getText(), "not left saying Testing…");
		assertTrue(panel.primaryFor("github").isEnabled());
	}

	@Test
	void aReloadThatLandsAfterLoggingOutDrawsNothing() throws Exception {
		store.put("GITHUB_TOKEN", TOKEN);
		ConnectionsPlatformsPanel panel = loaded();
		java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
		readGate = gate;
		panel.reload();
		java.util.concurrent.CompletableFuture<?> late = panel.work();
		assertTrue(readTaken.await(5, TimeUnit.SECONDS));
		SwingUtilities.invokeAndWait(panel::clearSensitive);
		gate.countDown();
		await(late);
		assertNull(panel.chipFor("github"), "the previous person's connection stays off the page");
	}

	@Test
	void testAllFromThePaletteReadsWhatIsConnectedFirst() throws Exception {
		store.put("GITHUB_TOKEN", TOKEN);
		ConnectionsPlatformsPanel panel = EventThread.get(() -> new ConnectionsPlatformsPanel(host)); // its first reload not yet landed
		List<java.util.concurrent.CompletableFuture<?>> f = new ArrayList<>();
		SwingUtilities.invokeAndWait(() -> {
			f.add(panel.testAll());
			assertFalse(panel.primary.isEnabled(), "waits from the read on, so a second press starts nothing");
		});
		await(f.get(0));
		assertTrue(panel.primary.isEnabled());
		assertEquals(List.of("github"), tested, "the connected platform is tested");
		assertEquals("Connected as @stub", panel.chipFor("github"));
	}

	@Test
	void connectFromThePaletteOpensTheFormBesideAnUnrestrictedAssistantToo() throws Exception {
		unrestricted = true;
		ConnectionsPlatformsPanel panel = EventThread.get(() -> new ConnectionsPlatformsPanel(host)); // its first reload not yet landed
		List<String> asked = new java.util.concurrent.CopyOnWriteArrayList<>();
		panel.askConnect = p -> {
			asked.add(p.id());
			return null;
		};
		SwingUtilities.invokeAndWait(() -> assertTrue(panel.openConnect("github")));
		await(panel.work());
		SwingUtilities.invokeAndWait(() -> { });
		assertEquals(List.of("github"), asked);
	}

	@Test
	void connectingBesideAnUnrestrictedAgentIsTheOwnersToAccept() throws Exception {
		unrestricted = true;
		warning = "Helper could use it";
		ConnectionsPlatformsPanel panel = loaded();
		List<String> read = new java.util.concurrent.CopyOnWriteArrayList<>();
		panel.accept = (p, words) -> {
			read.add(words);
			return read.size() > 1;
		};
		await(panel.connectChecked(platform("github"), Map.of("token", TOKEN)));
		settle(panel);
		assertEquals(List.of(warning), read);
		assertTrue(store.isEmpty(), "declined, so nothing is saved");

		await(panel.connectChecked(platform("github"), Map.of("token", TOKEN)));
		settle(panel);
		assertEquals(TOKEN, store.get("GITHUB_TOKEN"));
		assertEquals(warning, acceptedWarning, "the app is told what was accepted");
	}

	@Test
	void aTokenKeptToItsSiteSaysSoAndTheOwnerCanStopThat() throws Exception {
		store.put("GITHUB_TOKEN", TOKEN);
		kept.put("github", "api.github.example");
		ConnectionsPlatformsPanel panel = loaded();
		assertTrue(panel.allText().contains("api.github.example"));
		assertNotNull(find(panel, ConnectionsPlatformsPanel.STOP_KEEPING));
		await(panel.testNow(platform("github")));
		assertTrue(panel.allText().contains("api.github.example"), "a Test keeps the line");
		await(panel.stopKeepingNow(platform("github")));
		settle(panel);
		assertFalse(panel.allText().contains("api.github.example"));
		assertNull(find(panel, ConnectionsPlatformsPanel.STOP_KEEPING));
	}

	@Test
	void aTokenTheAssistantCannotUseYetNeedsALook() throws Exception {
		store.put("GITHUB_TOKEN", TOKEN);
		usable = false;
		ConnectionsPlatformsPanel panel = loaded();
		assertEquals("Check this", panel.chipFor("github"));
		assertTrue(panel.allText().contains(ConnectionsPlatformsPanel.UNUSABLE));
	}

	@Test
	void connectStoresTheFormEachPlatformExpects() throws Exception {
		ConnectionsPlatformsPanel panel = loaded();
		await(panel.connectNow(platform("github"), Map.of("token", TOKEN)));
		assertEquals(TOKEN, store.get("GITHUB_TOKEN"), "raw");
		await(panel.connectNow(platform("pagerduty"), Map.of("token", TOKEN)));
		assertEquals("Token token=" + TOKEN, store.get("PAGERDUTY_TOKEN"), "prefixed");
		await(panel.connectNow(platform("jira"), Map.of("site", "example", "email", "sam@example.com", "token", TOKEN)));
		assertEquals("Basic " + Base64.getEncoder().encodeToString(("sam@example.com:" + TOKEN).getBytes()),
			store.get("ATLASSIAN_AUTH"), "basic");
		await(panel.connectNow(platform("slack"), Map.of("token", "xoxp-" + TOKEN)));
		assertEquals("xoxp-" + TOKEN, store.get("SLACK_USER_TOKEN"), "a user token by its prefix");
		assertFalse(store.containsKey("SLACK_BOT_TOKEN"));
		assertEquals("Connected as @stub", panel.chipFor("github"), "tested at once");
	}

	@Test
	void theFormStartsEmptyAndRefusesWhatWontDo() {
		ConnectionsPlatformsPanel panel = EventThread.get(() -> new ConnectionsPlatformsPanel(host));
		Platform jira = platform("jira");
		ConnectionsPlatformsPanel.Form form = panel.form(jira);
		assertTrue(form.fields().get("token") instanceof JPasswordField, "a token is typed out of sight");
		assertTrue(form.values().values().stream().allMatch(String::isEmpty), "nothing is filled in, Replace included");
		assertNotNull(ConnectionsPlatformsPanel.problem(jira, Map.of("site", "", "email", "a@b.c", "token", TOKEN)));
		assertNotNull(ConnectionsPlatformsPanel.problem(jira,
			Map.of("site", "https://evil.example/", "email", "a@b.c", "token", TOKEN)), "a site that isn't the platform's");
		assertNull(ConnectionsPlatformsPanel.problem(jira, Map.of("site", "example", "email", "a@b.c", "token", TOKEN)));
		form.fields().get("token").setText(TOKEN);
		form.clear();
		assertEquals("", form.values().get("token"), "nothing typed outlives the dialog");
	}

	@Test
	void removeAsksFirstAndDeletes() throws Exception {
		store.put("GITHUB_TOKEN", TOKEN);
		ConnectionsPlatformsPanel panel = loaded();
		panel.confirmRemove = (parent, p) -> false;
		SwingUtilities.invokeAndWait(() -> panel.requestRemove(platform("github")));
		assertTrue(removed.isEmpty());
		await(panel.removeNow(platform("github")));
		assertEquals(List.of("github"), removed);
		assertFalse(store.containsKey("GITHUB_TOKEN"));
		assertNull(panel.chipFor("github"));
		assertEquals("Connect…", panel.primaryFor("github").getText());
	}

	@Test
	void noTokenIsEverOnThePage() throws Exception {
		ConnectionsPlatformsPanel panel = loaded();
		await(panel.connectNow(platform("github"), Map.of("token", TOKEN)));
		await(panel.testAll());
		assertFalse(panel.allText().contains(TOKEN));
	}

	@Test
	void anUnrestrictedAssistantIsSaidWithTheSwitchBesideIt() throws Exception {
		unrestricted = true;
		ConnectionsPlatformsPanel panel = loaded();
		assertTrue(panel.unrestricted());
		assertTrue(panel.allText().contains("Use the safer permissions"));
		assertTrue(panel.primaryFor("github").isEnabled(), "connecting stays the owner's choice");
		javax.swing.AbstractButton button = find(panel, "Use the safer permissions");
		assertNotNull(button);
		SwingUtilities.invokeAndWait(button::doClick);
		await(panel.work());
		assertTrue(safer, "one click asks the app to switch");
	}

	@Test
	void theSaferButtonWaitsUntilTheSwitchIsDone() throws Exception {
		unrestricted = true;
		ConnectionsPlatformsPanel panel = loaded();
		java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
		saferGate = gate;
		SwingUtilities.invokeAndWait(() -> find(panel, "Use the safer permissions").doClick(0));
		java.util.concurrent.CompletableFuture<?> switching = panel.work();
		assertTrue(saferStarted.await(5, TimeUnit.SECONDS));
		panel.reload(); // as the window's agentChanged does meanwhile
		await(panel.work());
		javax.swing.AbstractButton again = find(panel, "Use the safer permissions");
		assertNotNull(again, "still Unrestricted, so the notice stays");
		assertFalse(again.isEnabled(), "the redrawn notice's button waits");
		gate.countDown();
		await(switching);
		await(panel.work());
		assertFalse(panel.unrestricted(), "read again once the switch is done");
		assertNull(find(panel, "Use the safer permissions"));
	}

	@Test
	void aRefusedSwitchLeavesTheTabSayingSo() throws Exception {
		unrestricted = true;
		saferRefused = true;
		ConnectionsPlatformsPanel panel = loaded();
		SwingUtilities.invokeAndWait(() -> find(panel, "Use the safer permissions").doClick(0));
		settle(panel); // the switch, then the reload after it
		assertTrue(safer, "the app was asked");
		assertTrue(panel.unrestricted(), "still Unrestricted");
		assertEquals(ConnectionsPlatformsPanel.SAFER_REFUSED, panel.noteText(), "the tab says the switch was refused");
		assertTrue(find(panel, "Use the safer permissions").isEnabled(), "the button is free to try again");
		panel.reload(); // as the window's agentChanged does afterwards
		await(panel.work());
		assertEquals(ConnectionsPlatformsPanel.SAFER_REFUSED, panel.noteText(), "a redraw keeps the line");
	}

	@Test
	void aSwitchThatLandsClearsTheTabsNote() throws Exception {
		unrestricted = true;
		ConnectionsPlatformsPanel panel = loaded();
		SwingUtilities.invokeAndWait(() -> find(panel, "Use the safer permissions").doClick(0));
		settle(panel);
		assertFalse(panel.unrestricted());
		assertTrue(panel.noteText().isBlank(), "nothing to say once it is done");
	}

	private static javax.swing.AbstractButton find(java.awt.Container c, String text) {
		for (java.awt.Component k : c.getComponents()) {
			if (k instanceof javax.swing.AbstractButton b && text.equals(b.getText())) return b;
			if (k instanceof java.awt.Container inner) {
				javax.swing.AbstractButton b = find(inner, text);
				if (b != null) return b;
			}
		}
		return null;
	}

	@Test
	void inANarrowWindowTheTestButtonNeverCoversTheCard() throws Exception {
		store.put("TAVILY_API_KEY", TOKEN);
		ConnectionsPlatformsPanel panel = loaded();
		await(panel.testNow(platform("tavily")));
		SwingUtilities.invokeAndWait(() -> {
			javax.swing.JButton test = panel.primaryFor("tavily");
			java.awt.Container row = test.getParent();
			for (int pass = 0; pass < 3; pass++) {
				panel.setSize(420, Math.max(400, panel.getPreferredSize().height));
				layout(panel);
			}
			java.awt.Component text = null;
			for (java.awt.Component c : row.getComponents()) {
				if (c instanceof javax.swing.JPanel) text = c;
			}
			assertNotNull(text);
			java.awt.Component chip = find(text, tau.ui.components.Chip.class);
			assertNotNull(chip, "the Connected chip");
			int chipRight = SwingUtilities.convertPoint(chip.getParent(), chip.getX() + chip.getWidth(), 0, row).x;
			assertTrue(chipRight <= test.getX(), "the chip ends at " + chipRight + ", the button starts at " + test.getX());
			assertTrue(text.getX() + text.getWidth() <= test.getX(),
				"the card's text ends at " + (text.getX() + text.getWidth()) + ", the button starts at " + test.getX());
			int right = SwingUtilities.convertPoint(row, test.getX() + test.getWidth(), 0, panel).x;
			assertTrue(right <= 421, "the button stays inside the window: its right edge is at " + right + " of 420");
		});
	}

	private static java.awt.Component find(java.awt.Component c, Class<?> type) {
		if (type.isInstance(c)) return c;
		if (c instanceof java.awt.Container k) {
			for (java.awt.Component child : k.getComponents()) {
				java.awt.Component f = find(child, type);
				if (f != null) return f;
			}
		}
		return null;
	}

	private static void layout(java.awt.Component c) {
		c.invalidate();
		c.validate();
		if (c instanceof java.awt.Container k) {
			k.doLayout();
			for (java.awt.Component child : k.getComponents()) layout(child);
		}
	}
}
