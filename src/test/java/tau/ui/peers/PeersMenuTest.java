package tau.ui.peers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.swing.JButton;
import javax.swing.JMenuItem;

import org.junit.jupiter.api.Test;

import tau.peers.HomePeers;
import tau.peers.MapSettings;
import tau.peers.Node;
import tau.peers.PeerGraph;
import tau.peers.PeerVisibility;
import tau.peers.MapSettingsStore;
import tau.peers.P2PSource;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;
import tau.ui.components.EntityLink;

@ReadsLook
@OnEventThread
class PeersMenuTest {
	@org.junit.jupiter.api.extension.RegisterExtension
	static final tau.SharedVenue shared = new tau.SharedVenue();
	private static final String HOME = "did:web:home.example", YOU = HOME + ":u:sam";
	private static final String AWAY = "did:web:away.example";
	private static final String PATH = "/g/scout";
	private final List<String> chats = new ArrayList<>();
	private final SolarMap map = new SolarMap(id -> {}, () -> {}, settings -> {});
	private final List<HomePeers.Agent> agents = List.of(new HomePeers.Agent("scout", "Scout", "RUNNING"));
	private final PeerGraph local = new PeerGraph(HomePeers.of(HOME, "Home", "Operator", agents, YOU, "Sam", agents, null));
	private final PeersMenu menu = new PeersMenu(map, local, new PeersScreen.Actions() {
		@Override public boolean actingAsOperator() { return false; }
		@Override public void actAs(boolean operator) { throw new AssertionError(); }
		@Override public void chat(boolean operator, String id) { chats.add((operator ? HOME : YOU) + "/g/" + id); }
	});

	private List<JMenuItem> links(String key) {
		return Arrays.stream(menu.build(key).getComponents()).filter(JMenuItem.class::isInstance)
			.map(JMenuItem.class::cast).filter(i -> i.getAction() instanceof EntityLink).toList();
	}

	@Test
	void peerNameCanArriveLateWithoutTheKeyBecomingPartOfTheLabel() {
		Node peer = new Node("did:key:other", "Observatory", Node.PEER, Node.UNKNOWN, Node.CONNECTED, null, null);
		Node unnamed = new Node(peer.key(), null, Node.PEER, Node.UNKNOWN, Node.NOT_CONNECTED, null, null);
		assertEquals("Unnamed peer", map.labelOf(unnamed));
		assertEquals(peer.name(), map.labelOf(peer));
	}

	@Test
	void peerMenuAndDetailsShareCommandsAndRememberVisibilityForTheActingPerson() {
		var peer = new Node("did:key:other", "Lab", Node.PEER, Node.UNKNOWN, Node.CONNECTED, null, null);
		var saved = new java.util.HashMap<String, PeerVisibility>();
		var actions = new PeersScreen.Actions() {
			@Override public boolean actingAsOperator() { return false; }
			@Override public void actAs(boolean operator) { throw new AssertionError(); }
			@Override public void chat(boolean operator, String agentId) { throw new AssertionError(); }
			@Override public PeerVisibility peerVisibility(String principal) {
				return saved.getOrDefault(principal, PeerVisibility.DEFAULT);
			}
			@Override public void savePeerVisibility(String principal, PeerVisibility visibility) {
				saved.put(principal, visibility);
			}
		};
		var screen = new PeersScreen(() -> new PeerGraph(List.of(peer)), new P2PSource(() -> null),
			() -> local, MapSettingsStore::memory, actions);
		SolarMap live = components(screen, SolarMap.class).getFirst();
		live.select(peer.key());
		var items = components(screen.menu().build(peer.key()), JMenuItem.class);
		var buttons = components(screen, JButton.class).stream().filter(b -> b.getAction() != null).toList();
		assertEquals(items.stream().map(JMenuItem::getText).toList(), buttons.stream().map(JButton::getText).toList());
		assertEquals(3, items.size());
		items.getFirst().doClick(0);
		assertEquals(peer.key(), live.tracking());
		assertEquals(components(screen.menu().build(peer.key()), JMenuItem.class).getFirst().getText(),
			components(screen, JButton.class).stream().filter(b -> b.getAction() != null).findFirst().orElseThrow().getText());
		items.getLast().doClick(0);
		assertEquals(java.util.Set.of(YOU), saved.keySet());
		assertTrue(saved.get(YOU).hidden(peer.key()));
		screen.reload();
		live.select(peer.key());
		components(screen, JButton.class).stream().filter(b -> b.getAction() != null).toList().getLast().doClick(0);
		assertEquals(PeerVisibility.DEFAULT, saved.get(YOU));
	}

	@Test
	void directoryActionsOnBothSurfacesFollowTheActingPrincipal() {
		String key = convex.auth.ucan.UCAN.toDIDKey(convex.core.data.AccountKey.dummy("ab")).toString();
		var peer = new Node(key, "Lab", Node.PEER, Node.UNKNOWN, Node.CONNECTED, null, null);
		var venue = shared.venue();
		var personal = venue.tau().peerDirectory(convex.core.data.Strings.create(venue.did() + ":u:menu-owner"));
		var operator = venue.tau().peerDirectory(convex.core.data.Strings.create(venue.did()));
		personal.save(key, "Library");
		var actions = new PeersScreen.Actions() {
			boolean asOperator;
			@Override public boolean actingAsOperator() { return asOperator; }
			@Override public void actAs(boolean operator) { asOperator = operator; }
			@Override public void chat(boolean operator, String id) { throw new AssertionError(); }
			@Override public tau.peers.PeerDirectory peerDirectory() { return asOperator ? operator : personal; }
		};
		var screen = new PeersScreen(() -> new PeerGraph(List.of(peer)), new P2PSource(() -> null),
			() -> local, MapSettingsStore::memory, actions);
		var live = components(screen, SolarMap.class).getFirst();
		for (boolean asOperator : List.of(false, true, false)) {
			actions.actAs(asOperator);
			screen.reload();
			live.select(key);
			var items = components(screen.menu().build(key), JMenuItem.class).stream().map(JMenuItem::getText).toList();
			assertEquals(items, components(screen, JButton.class).stream().filter(b -> b.getAction() != null)
				.map(JButton::getText).toList());
			assertEquals(asOperator ? 4 : 5, items.size(), "a saved peer has a separate forget action");
		}
	}

	private static <T> List<T> components(java.awt.Container parent, Class<T> type) {
		List<T> found = new ArrayList<>();
		for (var component : parent.getComponents()) {
			if (type.isInstance(component)) found.add(type.cast(component));
			if (component instanceof java.awt.Container nested) found.addAll(components(nested, type));
		}
		return found;
	}

	@Test
	void aConfiguredServiceCannotActAsALocalAgentWithTheSameName() {
		Node service = new Node(Node.Reference.local(Node.MCP, YOU, "server name", "scout"),
			"Scout", Node.MCP, Node.USES, Node.CONFIGURED, null, null);
		List<Node> nodes = new ArrayList<>(local.nodes());
		nodes.add(service);
		map.setData(new PeerGraph(nodes), MapSettings.DEFAULT, true);
		assertNull(menu.localAgent(service));
		assertTrue(links(service.key()).isEmpty());
		assertEquals(1, links(YOU + PATH).size());
	}

	@Test
	void aPeerOfferingALocalAddressCannotOpenTheLocalChat() {
		Node peer = new Node("did:key:other", "Home", Node.PEER, Node.UNKNOWN, Node.CONNECTED, null, null);
		Node offered = new Node(Node.Reference.local("p2p-agent", peer.key(), "agent address", YOU + PATH),
			"Scout", Node.AGENT, null, Node.ADVERTISED, peer.key(), null);
		List<Node> nodes = new ArrayList<>(local.nodes());
		nodes.add(peer);
		nodes.add(offered);
		map.setData(new PeerGraph(nodes), MapSettings.DEFAULT, true);
		assertNull(menu.localAgent(offered));
		assertTrue(links(offered.key()).isEmpty());
		assertEquals(1, links(YOU + PATH).size());
	}

	@Test
	void theCardFollowsTheSelectedKeyUntilItDisappears() {
		List<String> selections = new ArrayList<>();
		SolarMap live = new SolarMap(selections::add, () -> {}, settings -> {});
		String key = "did:key:other";
		Node unnamed = new Node(key, null, Node.PEER, Node.UNKNOWN, Node.NOT_CONNECTED, null, null);
		Node named = new Node(key, "Home", Node.PEER, Node.UNKNOWN, Node.CONNECTED, null, null);
		live.setData(new PeerGraph(List.of(unnamed)), MapSettings.DEFAULT, true);
		live.select(key);
		selections.clear();
		live.setData(new PeerGraph(List.of(named)), MapSettings.DEFAULT, false);
		assertEquals(List.of(key), selections);
		assertEquals(named, live.body(key).node);
		live.setData(PeerGraph.EMPTY, MapSettings.DEFAULT, false);
		assertEquals(2, selections.size());
		assertNull(selections.getLast());
	}

	@Test
	void identicalNamesAndIdsStayWithTheirOwnPrincipalAndSystem() {
		List<Node> nodes = new ArrayList<>(local.nodes());
		nodes.add(new Node(AWAY, "Other", Node.VENUE, Node.LINKED, Node.CONNECTED, null, null));
		nodes.add(new Node(AWAY + "#operator", "Operator", Node.PERSON, Node.OPERATOR, Node.CONNECTED, AWAY, null));
		nodes.add(new Node(AWAY + PATH, "Scout", Node.AGENT, null, Node.CONNECTED, AWAY + "#operator", null));
		// An extra source attaching a node under a local user does not make it a local agent.
		nodes.add(new Node(AWAY + ":u:sam" + PATH, "Scout", Node.AGENT, null, Node.CONNECTED, YOU, null));
		map.setData(new PeerGraph(nodes), MapSettings.DEFAULT, true);
		for (String did : List.of(YOU, HOME)) {
			var target = menu.localAgent(local.get(did + PATH));
			assertEquals(did + ":g:scout", target.did().toString());
			menu.chatLink(target).button().doClick(0);
			links(did + PATH).getFirst().doClick(0);
		}
		assertEquals(List.of(YOU + PATH, YOU + PATH, HOME + PATH, HOME + PATH), chats);
		for (String key : List.of(AWAY + PATH, AWAY + ":u:sam" + PATH)) {
			assertNull(menu.localAgent(map.body(key).node));
			assertTrue(links(key).isEmpty());
		}
	}
}
