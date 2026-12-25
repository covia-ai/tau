package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JPanel;
import javax.swing.JTextField;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;
import tau.ui.components.Breadcrumbs;
import tau.ui.components.HistoryButton;
import tau.ui.components.PressButton;
import tau.ui.nav.NavPage;
import tau.ui.nav.NavPoint;
import tau.ui.nav.Navigator;
import tau.ui.nav.Place;

/**
 * Finding the way around Connections: each tab and Google's setup is a step
 * Back returns from, with the breadcrumbs saying where it is, and the setup
 * keeps what was pasted until it is cancelled.
 */
@ReadsLook
@OnEventThread
class ConnectionsNavigationTest {

	private static final NavPoint CONNECTIONS = NavPoint.of("connections"), SERVERS = CONNECTIONS.to(IntegrationsPanel.MCP_SERVERS),
		DISCORD = CONNECTIONS.to(IntegrationsPanel.DISCORD), GOOGLE = SERVERS.to("google");

	private final IntegrationsPanel connections = new IntegrationsPanel(null, ConnectionsMcpPanel.Host.NONE, null, null, null);
	private final HistoryButton back = HistoryButton.back(), forward = HistoryButton.forward();
	private final Breadcrumbs crumbs = new Breadcrumbs(() -> { });
	private final Navigator nav = new Navigator(new NavPage() {
		@Override public String at() { return "connections"; }
		@Override public void open(String step) { }
		@Override public String name(String step) { return "Connections"; }
		@Override public List<String> steps() { return List.of("connections"); }
		@Override public NavPage inside(String step) { return connections; }
	});

	ConnectionsNavigationTest() {
		JPanel window = new JPanel(new BorderLayout());
		window.add(back, BorderLayout.WEST);
		window.add(forward, BorderLayout.EAST);
		window.add(crumbs, BorderLayout.NORTH);
		window.add(connections, BorderLayout.CENTER);
		nav.install(window);
		back.addNotify();
		forward.addNotify();
		crumbs.addNotify();
	}

	@Test
	void everyTabHasAnAddressThatOpensIt() {
		for (String tab : connections.steps()) {
			nav.go(CONNECTIONS.to(tab));
			assertEquals(tab, connections.showing());
			assertEquals(CONNECTIONS.to(tab), nav.current());
		}
	}

	@Test
	void theMapListsEachPlaceOnceWithThoseInsideIt() {
		Place root = nav.places().getFirst();
		assertEquals(connections.steps(), root.places().stream().map(p -> p.address().substring("connections/".length())).toList());
		assertEquals(GOOGLE.address(), root.places().get(1).places().getFirst().address());
	}

	@Test
	void googlesSetupIsAPageBackLeavesAndForwardFindsAsItWas() {
		nav.go(DISCORD);
		connections.show(IntegrationsPanel.MCP_SERVERS);
		assertEquals(SERVERS, nav.current(), "a tab chosen on the page is a step");
		connections.mcp().showGoogleSetup(true);
		assertEquals(GOOGLE, nav.current());
		clientId().setText("123.apps.googleusercontent.com");
		nav.back();
		assertEquals(SERVERS, nav.current());
		assertFalse(find(connections, JTextField.class).stream().anyMatch(ConnectionsNavigationTest::isClientId), "the servers are on view");
		nav.back();
		assertEquals(DISCORD, nav.current());
		nav.forward();
		nav.forward();
		assertEquals("123.apps.googleusercontent.com", clientId().getText());
	}

	@Test
	void aCancelledSetupIsNotReturnedTo() {
		nav.go(DISCORD);
		nav.go(SERVERS);
		connections.mcp().showGoogleSetup(true);
		find(connections, PressButton.class).stream()
			.filter(b -> "Cancel the Google setup".equals(b.getAccessibleContext().getAccessibleName())).findFirst().orElseThrow().doClick();
		assertEquals(SERVERS, nav.current());
		nav.back();
		assertEquals(DISCORD, nav.current());
	}

	@Test
	void backReturnsAndTheBreadcrumbsLeadUp() {
		assertTrue(back.isVisible());
		assertFalse(back.isEnabled(), "nowhere to return to yet");
		nav.go(GOOGLE);
		assertTrue(back.isEnabled());
		List<PressButton> above = find(crumbs, PressButton.class);
		assertEquals(4, above.size(), "the root, Connections and MCP servers, then the page itself");
		above.get(2).doClick();
		assertEquals(SERVERS, nav.current());
		assertFalse(forward.isEnabled(), "nothing to go forward to yet");
		back.doClick();
		assertEquals(GOOGLE, nav.current());
		forward.doClick();
		assertEquals(SERVERS, nav.current());
	}

	private JTextField clientId() {
		JTextField f = find(connections, JTextField.class).stream().filter(ConnectionsNavigationTest::isClientId).findFirst().orElse(null);
		assertNotNull(f, "Google's setup is on view");
		return f;
	}

	private static boolean isClientId(JTextField f) {
		return "Google Client ID".equals(f.getAccessibleContext().getAccessibleName());
	}

	private static <T extends Component> List<T> find(Container root, Class<T> type) {
		List<T> out = new ArrayList<>();
		for (Component c : root.getComponents()) {
			if (type.isInstance(c)) out.add(type.cast(c));
			if (c instanceof Container k) out.addAll(find(k, type));
		}
		return out;
	}
}
