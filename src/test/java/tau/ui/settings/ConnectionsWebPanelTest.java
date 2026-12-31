package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.TrustedSites;
import tau.WebGateway;
import tau.ui.EventThread;
import tau.ui.ReadsLook;

/**
 * Settings → Connections → Web reading, headless, with a host standing in
 * for the app: Add site goes to the app only once what was typed is a site
 * name, and an address, a port, a wildcard or an IP address never reaches it;
 * Remove asks first; the search card leads to the provider's card on
 * Platforms; each chat's allowed sites show with their pages and characters,
 * and Forget goes to the app for that chat; the tab sits after MCP servers.
 */
@ReadsLook
class ConnectionsWebPanelTest {

	private final List<String> trusted = new ArrayList<>(List.of("en.wikipedia.org"));
	private final List<String> calls = new ArrayList<>();
	private String provider = "Tavily";
	private List<WebGateway.ChatSites> allowed = List.of(new WebGateway.ChatSites("owner|Tau|01", "Tau", false, 1L,
		List.of(new WebGateway.SiteUse("docs.python.org", 3, 1_234))));

	/** When set, reading the trusted sites takes its snapshot, counts {@link #readTaken} down, then waits on it. */
	private volatile java.util.concurrent.CountDownLatch readGate;
	private final java.util.concurrent.CountDownLatch readTaken = new java.util.concurrent.CountDownLatch(1);

	private final ConnectionsWebPanel.Host host = new ConnectionsWebPanel.Host() {
		public List<String> trustedSites() {
			List<String> read = List.copyOf(trusted);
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
		public String addTrusted(String site) { calls.add("add " + site); trusted.add(site); return null; }
		public String removeTrusted(String site) { calls.add("remove " + site); trusted.remove(site); return null; }
		public String searchProvider() { return provider; }
		public List<WebGateway.ChatSites> allowed() { return allowed; }
		public String forget(String chat) { calls.add("forget " + chat); allowed = List.of(); return null; }
		public void openPlatforms(String p) { calls.add("platforms " + p); }
	};

	private static void await(CompletableFuture<?> f) throws Exception {
		f.get(5, TimeUnit.SECONDS);
		SwingUtilities.invokeAndWait(() -> { });
		SwingUtilities.invokeAndWait(() -> { });
	}

	/** Waits until the panel has no work left: an action's follow-up starts a reload. */
	private static void settle(ConnectionsWebPanel panel) throws Exception {
		for (int i = 0; i < 20; i++) {
			CompletableFuture<?> w = panel.work();
			await(w);
			if (panel.work() == w) return;
		}
		throw new AssertionError("the panel kept starting new work");
	}

	private ConnectionsWebPanel loaded() throws Exception {
		ConnectionsWebPanel panel = EventThread.get(() -> new ConnectionsWebPanel(host));
		await(panel.reload());
		return panel;
	}

	@Test
	void addSiteGoesToTheAppOnlyForASiteName() throws Exception {
		ConnectionsWebPanel panel = loaded();
		for (String bad : List.of("https://docs.python.org/3/", "docs.python.org:8080", "*.python.org", "127.0.0.1",
			"me:secret@docs.python.org", "localhost", "co.uk", "github.io")) {
			await(panel.addNow(bad));
			assertEquals(TrustedSites.problem(bad), panel.noteText(), bad);
		}
		assertEquals(List.of(), calls, "nothing refused reached the app");

		panel.askSite = parent -> "Docs.Python.org";
		SwingUtilities.invokeAndWait(() -> panel.primary.doClick(0));
		settle(panel);
		assertEquals(List.of("add docs.python.org"), calls);
		assertNotNull(panel.removeFor("docs.python.org"), "listed once added");

		// A cancelled dialog adds nothing.
		panel.askSite = parent -> null;
		SwingUtilities.invokeAndWait(() -> panel.primary.doClick(0));
		assertEquals(1, calls.size());
	}

	@Test
	void aReloadThatLandsAfterLoggingOutDrawsNothing() throws Exception {
		ConnectionsWebPanel panel = loaded();
		assertNotNull(panel.removeFor("en.wikipedia.org"), "shown before");
		java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
		readGate = gate;
		CompletableFuture<?> late = panel.reload();
		assertTrue(readTaken.await(5, TimeUnit.SECONDS));
		SwingUtilities.invokeAndWait(panel::clearSensitive);
		gate.countDown();
		await(late);
		assertNull(panel.removeFor("en.wikipedia.org"), "the previous person's sites stay off the page");
	}

	@Test
	void removeAsksFirst() throws Exception {
		ConnectionsWebPanel panel = loaded();
		panel.confirmRemove = (parent, site) -> false;
		SwingUtilities.invokeAndWait(() -> panel.removeFor("en.wikipedia.org").doClick(0));
		assertEquals(List.of(), calls, "declined: nothing removed");
		panel.confirmRemove = (parent, site) -> true;
		SwingUtilities.invokeAndWait(() -> panel.removeFor("en.wikipedia.org").doClick(0));
		settle(panel);
		assertEquals(List.of("remove en.wikipedia.org"), calls);
		assertNull(panel.removeFor("en.wikipedia.org"));
		assertTrue(panel.allText().contains("No trusted sites yet"), "empty again");
	}

	@Test
	void theSearchCardLeadsToItsProviderOnPlatforms() throws Exception {
		ConnectionsWebPanel panel = loaded();
		click(panel, "Open on Platforms");
		assertEquals(List.of("platforms Tavily"), calls);
		provider = null;
		calls.clear();
		await(panel.reload());
		click(panel, "Add a key on Platforms");
		assertEquals(List.of("platforms null"), calls);
	}

	@Test
	void eachChatsAllowedSitesShowWithWhatTheySentAndForgetGoesToTheApp() throws Exception {
		ConnectionsWebPanel panel = loaded();
		assertTrue(panel.allText().contains(ConnectionsWebPanel.usage(new WebGateway.SiteUse("docs.python.org", 3, 1_234))));
		assertEquals("3 pages · 1,234 characters sent", ConnectionsWebPanel.usage(new WebGateway.SiteUse("x", 3, 1_234)));
		assertEquals("1 page · 1 character sent", ConnectionsWebPanel.usage(new WebGateway.SiteUse("x", 1, 1)));
		List<String> asked = new ArrayList<>();
		panel.confirmForget = (parent, title) -> !asked.add(title);
		SwingUtilities.invokeAndWait(() -> panel.forgetFor("owner|Tau|01").doClick(0));
		assertEquals(List.of("Tau, a chat"), asked);
		assertEquals(List.of(), calls, "declined: nothing forgotten");
		panel.confirmForget = (parent, title) -> true;
		SwingUtilities.invokeAndWait(() -> panel.forgetFor("owner|Tau|01").doClick(0));
		settle(panel);
		assertEquals(List.of("forget owner|Tau|01"), calls);
		assertNull(panel.forgetFor("owner|Tau|01"));
		assertTrue(panel.allText().contains(ConnectionsWebPanel.ALLOWED_EMPTY));
	}

	@Test
	void theTabSitsAfterMcpServers() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			IntegrationsPanel p = new IntegrationsPanel(null, ConnectionsMcpPanel.Host.NONE, host, null, null, null);
			p.show(IntegrationsPanel.WEB_READING);
			assertEquals(IntegrationsPanel.WEB_READING, p.showing());
			assertEquals(List.of(IntegrationsPanel.PLATFORMS, IntegrationsPanel.MCP_SERVERS, IntegrationsPanel.WEB_READING),
				List.of(IntegrationsPanel.TABS).subList(0, 3));
		});
	}

	private static void click(ConnectionsWebPanel panel, String text) throws Exception {
		javax.swing.AbstractButton b = find(panel, text);
		assertNotNull(b, text);
		assertFalse(!b.isEnabled(), text);
		SwingUtilities.invokeAndWait(b::doClick);
	}

	private static javax.swing.AbstractButton find(java.awt.Container c, String text) {
		for (java.awt.Component k : c.getComponents()) {
			if (k instanceof javax.swing.AbstractButton b && text.equals(b.getText())) return b;
			if (k instanceof java.awt.Container sub) {
				javax.swing.AbstractButton found = find(sub, text);
				if (found != null) return found;
			}
		}
		return null;
	}
}
