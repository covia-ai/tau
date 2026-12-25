package tau.ui.peers;

import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.util.List;
import java.util.function.Function;

import javax.swing.Action;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;

import convex.core.data.Strings;
import covia.exception.InvalidInputException;
import covia.venue.AgentAddress;
import tau.peers.HomePeers;
import tau.peers.MapLayout;
import tau.peers.Node;
import tau.peers.PeerGraph;
import tau.ui.components.EntityLink;
import tau.ui.components.Lucide;
import tau.ui.components.Theme;

/**
 * The Peers map's right-click menu, by what was clicked: chat with your own
 * users and their agents (switching who you act as when that is needed),
 * switch user, visit a body with others round it, follow a body with the
 * view, put a moved body back, copy its identifier; and, on the sky, the views and
 * the map's own controls.
 */
final class PeersMenu {

	private final SolarMap map;
	/** The embedded venue's snapshot alone. Other sources can supply bodies, never local actions. */
	private final PeerGraph local;
	private final PeersScreen.Actions actions;
	private final Function<Node, List<Action>> peerActions;

	PeersMenu(SolarMap map, PeerGraph local, PeersScreen.Actions actions) {
		this(map, local, actions, null);
	}

	PeersMenu(SolarMap map, PeerGraph local, PeersScreen.Actions actions, Function<Node, List<Action>> peerActions) {
		this.peerActions = peerActions;
		this.map = map;
		this.local = local;
		this.actions = actions;
	}

	/** The planet of whoever you are acting as on your venue: its operator, or the named user; null if not drawn. */
	static String actingPlanet(PeerGraph graph, boolean operator) {
		Node home = graph.home();
		if (home == null) return null;
		String relation = operator ? Node.OPERATOR : Node.SELF;
		for (Node n : graph.partsOf(home.key())) if (n.is(Node.PERSON) && relation.equals(n.relation())) return n.key();
		return null;
	}

	/**
	 * The menu for {@code key}, or for the sky when null. What it offers
	 * follows from the data, not from where the body sits: chat as one of your
	 * own users or with one of their agents, visit anything with bodies round
	 * it, and track, put back or copy anything.
	 */
	JPopupMenu build(String key) {
		JPopupMenu m = new JPopupMenu();
		MapLayout.Body b = (key == null) ? null : map.body(key);
		if (b == null) {
			sky(m);
			return m;
		}
		Node n = b.node;
		if (n.is(Node.PEER) && peerActions != null) {
			for (Action action : peerActions.apply(n)) m.add(action);
			return m;
		}
		Boolean operator = principal(n);
		AgentAddress agent = localAgent(n);
		boolean any = false;
		if (operator != null) {
			// One of your own users: chat as it, or become it.
			m.add(item(operator ? "Chat as " + n.label() : "Chat", "messages-square", () -> actions.chat(operator, null)));
			if (operator != actions.actingAsOperator()) {
				m.add(item("Switch to " + n.label(), "repeat", () -> actions.actAs(operator)));
			}
			any = true;
		} else if (agent != null) {
			m.add(chatLink(agent).menuItem());
			any = true;
		} else if (n.is(Node.PERSON)) {
			JMenuItem message = item("Message", "messages-square", () -> {
			});
			message.setEnabled(false);
			message.setToolTipText("Arrives with federation; this is a preview");
			m.add(message);
			any = true;
		}
		if (!b.children.isEmpty()) {
			m.add(item("Visit", "telescope", () -> map.visit(n.key())));
			any = true;
		}
		if (any) m.addSeparator();
		track(m, n);
		putBack(m, n);
		if (agent != null) {
			copy(m, "Copy id", agent.agentId().toString());
			copy(m, "Copy Agent ID (DID)", agent.did().toString());
		} else copy(m, "Copy " + n.reference().label(), n.reference().value());
		return m;
	}

	private void sky(JPopupMenu m) {
		m.add(item("Home", "house", map::home));
		m.add(item("Whole universe", "telescope", map::universe));
		String you = map.acting();
		if (map.tracking() != null) {
			m.add(item("Stop tracking", "orbit", () -> map.track(null)));
		} else if (you != null) {
			m.add(item("Track your planet", "orbit", () -> map.track(you)));
		}
		m.addSeparator();
		m.add(item(map.isPaused() ? "Set turning" : "Hold still", map.isPaused() ? "play" : "circle-pause",
			map::togglePaused));
		JMenuItem reset = item("Reset layout", "rotate-ccw", map::resetLayout);
		reset.setEnabled(map.rearranged());
		m.add(reset);
	}

	/**
	 * For a user on your own venue, which principal it is: true for the
	 * operator, false for the named user; null for anyone else.
	 */
	private Boolean principal(Node n) {
		if (n == null || !n.is(Node.PERSON) || !n.equals(local.get(n.key()))) return null;
		Node home = local.home();
		if (home == null || !home.key().equals(n.belongsTo())) return null;
		if (Node.OPERATOR.equals(n.relation()) && n.key().equals(home.key() + HomePeers.OPERATOR_FRAGMENT)) return true;
		if (Node.SELF.equals(n.relation())) return false;
		return null;
	}

	/** An agent must be listed locally and its address must name the principal it orbits. */
	AgentAddress localAgent(Node n) {
		if (!n.is(Node.AGENT) || !n.equals(local.get(n.key()))) return null;
		Node owner = local.owner(n);
		Boolean operator = principal(owner);
		if (operator == null) return null;
		String did = operator ? local.home().key() : owner.key();
		try {
			AgentAddress agent = AgentAddress.parse(null, Strings.create(n.key()));
			return did.equals(agent.owner().toString()) ? agent : null;
		} catch (InvalidInputException | IllegalArgumentException e) {
			return null;
		}
	}

	EntityLink chatLink(AgentAddress agent) {
		boolean operator = local.home().key().equals(agent.owner().toString());
		Node owner = local.get(actingPlanet(local, operator));
		String as = operator == actions.actingAsOperator() ? null : owner.label();
		return EntityLink.agent(agent, as, target -> actions.chat(operator, target.agentId().toString()));
	}

	private void track(JPopupMenu m, Node n) {
		JCheckBoxMenuItem t = new JCheckBoxMenuItem("Track", n.key().equals(map.tracking()));
		t.setIcon(Lucide.icon("orbit", 14, Theme::muted));
		t.setToolTipText("Keep " + n.label() + " in view as it moves; pan to hold it somewhere else");
		t.addActionListener(e -> map.track(t.isSelected() ? n.key() : null));
		m.add(t);
	}

	private void putBack(JPopupMenu m, Node n) {
		if (!map.placed(n.key())) return;
		m.add(item("Put back", "rotate-ccw", () -> map.unplace(n.key())));
	}

	private static void copy(JPopupMenu m, String label, String text) {
		m.add(item(label, "copy",
			() -> Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null)));
	}

	private static JMenuItem item(String text, String icon, Runnable action) {
		JMenuItem i = new JMenuItem(text, Lucide.icon(icon, 14, Theme::muted));
		i.addActionListener(e -> action.run());
		return i;
	}
}
