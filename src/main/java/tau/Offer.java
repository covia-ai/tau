package tau;

import java.util.ArrayList;
import java.util.List;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import convex.core.util.JSON;
import tau.connections.Catalogue;
import tau.connections.McpServer;
import tau.connections.Platform;
import tau.ui.nav.NavPoint;
import tau.ui.nav.Place;

/**
 * Something an agent offers the owner to press, as a card in its chat: a place
 * in the window, or one of Tau's own forms with what the agent may fill in
 * ({@code docs/NAVIGATION.md}, "What an agent can offer"). Exactly one of
 * {@code place}, {@code connect} and {@code server} is set. It is read from
 * the call when made and from the chat's record when drawn, by the same
 * checks, so a card can offer only what is here. No Swing here.
 *
 * @param place   the address of the place to go to
 * @param connect the id of the platform whose Connect form to open; nothing in it can be filled in
 * @param server  the MCP server whose Add form to open, filled in but for its token
 * @param reason  why, in the agent's own words, shown as its own
 */
public record Offer(NavPoint place, String connect, Server server, String reason) {

	/** The name and address filled in on the Add an MCP server form. */
	public record Server(String name, String address) {
	}

	/** The tool's name in a chat's record, under either address of the operation. */
	private static final List<String> TOOLS = List.of("tau_show", "brightside_show");
	static final int MAX_REASON = 200, MAX_NAME = 60, MAX_ADDRESS = 500;

	public static final AString K_PLACE = Strings.intern("place");
	public static final AString K_CONNECT = Strings.intern("connect");
	public static final AString K_MCP_SERVER = Strings.intern("mcpServer");
	public static final AString K_NAME = Strings.intern("name");
	public static final AString K_ADDRESS = Strings.intern("address");
	public static final AString K_REASON = Strings.intern("reason");

	/**
	 * The offer {@code input} makes.
	 *
	 * @throws IllegalArgumentException saying what is wrong with it, for the agent
	 */
	public static Offer of(ACell input) {
		ACell place = RT.getIn(input, K_PLACE), connect = RT.getIn(input, K_CONNECT), server = RT.getIn(input, K_MCP_SERVER);
		int given = ((place == null) ? 0 : 1) + ((connect == null) ? 0 : 1) + ((server == null) ? 0 : 1);
		if (given != 1) throw new IllegalArgumentException("Give exactly one of place, connect and mcpServer");
		String reason = text(RT.getIn(input, K_REASON), "reason", MAX_REASON);
		if (place != null) {
			String address = address(place, "place");
			try {
				return new Offer(NavPoint.parse(address), null, null, reason);
			} catch (IllegalArgumentException e) {
				throw new IllegalArgumentException("place is an address as v/ops/tau/window gives it with map: true, such as settings/theme");
			}
		}
		if (connect != null) return new Offer(null, platform(text(connect, "connect", MAX_NAME)), null, reason);
		String name = text(RT.getIn(server, K_NAME), "mcpServer.name", MAX_NAME);
		if (!McpServer.validName(McpServer.slug(name))) {
			throw new IllegalArgumentException("mcpServer.name needs letters or digits");
		}
		String address = address(RT.getIn(server, K_ADDRESS), "mcpServer.address");
		return new Offer(null, null, new Server(name, McpServer.checkUrl(address)), reason);
	}

	/** The offer {@code step} put in its chat, or null when it is not one. */
	public static Offer of(SessionHistory.Step step) {
		if (!step.tool() || step.error() || step.detail() == null || !TOOLS.contains(step.title())) return null;
		try {
			return of(JSON.parse(step.detail()));
		} catch (RuntimeException e) {
			return null; // not one this Tau can make good
		}
	}

	/** This offer as {@link #of(ACell)} reads it. */
	public AMap<AString, ACell> toCell() {
		AMap<AString, ACell> out = Maps.of(K_REASON, Strings.create(reason));
		if (place != null) return out.assoc(K_PLACE, Strings.create(place.address()));
		if (connect != null) return out.assoc(K_CONNECT, Strings.create(connect));
		return out.assoc(K_MCP_SERVER, Maps.of(K_NAME, Strings.create(server.name()), K_ADDRESS, Strings.create(server.address())));
	}

	private static String platform(String id) {
		Platform p = Catalogue.get().byId(id);
		if (p == null) {
			throw new IllegalArgumentException("No service " + id + " to connect. There are: "
				+ String.join(", ", Catalogue.get().platforms().stream().map(Platform::id).toList()));
		}
		return switch (p.route()) {
			case TOKEN -> p.id();
			case SIGN_IN -> throw new IllegalArgumentException(p.name() + " is signed in to in the browser: offer the place "
				+ "settings/connections/mcp-servers instead");
			case TAB -> throw new IllegalArgumentException(p.name() + " is set up on a tab of its own: offer the place "
				+ "settings/connections/" + p.tab() + " instead");
		};
	}

	/**
	 * The names on screen down to {@code point}, or null when {@code places},
	 * the window's map, has no such place. A job, a room, a folder or a skill is not on
	 * the map, so one is taken as given: one that has gone opens the list it was on.
	 */
	public static String names(List<Place> places, NavPoint point) {
		List<String> names = new ArrayList<>();
		List<Place> level = places;
		NavPoint at = null;
		for (String step : point.steps()) {
			at = (at == null) ? NavPoint.of(step) : at.to(step);
			String address = at.address();
			Place p = level.stream().filter(x -> x.address().equals(address)).findFirst().orElse(null);
			if (p == null && (names.isEmpty() || !HOLDS_ITEMS.contains(point.place()))) return null;
			names.add((p == null) ? step : p.name());
			level = (p == null) ? List.of() : p.places();
		}
		return String.join(" → ", names);
	}

	private static final List<String> HOLDS_ITEMS = List.of("jobs", "rooms", NavPoint.FILES, "skills");

	/** An address, which must be exact: one holding a character that doesn't show is refused rather than tidied. */
	private static String address(ACell cell, String field) {
		if (cell instanceof AString s && INVISIBLE.matcher(s.toString()).find()) {
			throw new IllegalArgumentException(field + " holds a character that doesn't show. Write it out plainly");
		}
		return text(cell, field, MAX_ADDRESS);
	}

	/** Formatting characters that don't show, such as a zero-width space or a right-to-left mark. */
	private static final java.util.regex.Pattern INVISIBLE = java.util.regex.Pattern.compile("\\p{Cf}");

	/**
	 * One line of text, and never a key: what is on a card stays in the chat.
	 * Characters that don't show are taken out first, not made spaces, so none
	 * can hide a key or turn a card's words round.
	 */
	private static String text(ACell cell, String field, int max) {
		if (!(cell instanceof AString s) || s.toString().isBlank()) throw new IllegalArgumentException(field + " is needed, as text");
		String line = INVISIBLE.matcher(s.toString()).replaceAll("").replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
		if (line.isEmpty()) throw new IllegalArgumentException(field + " is needed, as text");
		if (line.length() > max) throw new IllegalArgumentException(field + " is over " + max + " characters");
		if (KeyShapes.find(line) != null) {
			throw new IllegalArgumentException(field + " looks like it holds a key. The owner types those into the form themselves");
		}
		return line;
	}
}
