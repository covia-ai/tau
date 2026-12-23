package tau.ui.nav;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Where the owner is in the window: a place, then a page, a tab or an item on
 * it, as ids and never as content. Its {@link #address()} reads as the
 * breadcrumb does ({@code settings/connections/mcp-servers/google}) and is the
 * same in either layout, so an agent can name a screen and the history can
 * return to it ({@code docs/NAVIGATION.md}).
 */
public record NavPoint(List<String> steps) {

	public static final String SETTINGS = "settings";
	public static final String HOME = "home";
	/** The Files screen, whose steps are a place files live, then each folder down to the one open. */
	public static final String FILES = "files";
	/** On {@link #HOME}: the chat with its Overview, Context and Agent views. */
	public static final String INSPECT = "inspect";

	public NavPoint {
		steps = List.copyOf(steps);
		if (steps.isEmpty()) throw new IllegalArgumentException("A place is needed");
		for (String s : steps) if (s.isEmpty()) throw new IllegalArgumentException("An empty step in " + steps);
	}

	public static NavPoint of(String... steps) {
		return new NavPoint(List.of(steps));
	}

	/** The place {@link #address()} names; refused when it is empty or has an empty step. */
	public static NavPoint parse(String address) {
		List<String> steps = new ArrayList<>();
		for (String s : address.strip().split("/", -1)) steps.add(s.replace("%2F", "/").replace("%25", "%"));
		return new NavPoint(steps);
	}

	/** A label on screen as a step: "MCP servers" is {@code mcp-servers}. */
	public static String slug(String label) {
		return label.strip().toLowerCase(Locale.ROOT).replace(' ', '-');
	}

	/** The place: a screen of the sidebar, or Settings. */
	public String place() {
		return steps.get(0);
	}

	/** Step {@code i}, or null when this is not that deep; step 0 is the place. */
	public String step(int i) {
		return (i < steps.size()) ? steps.get(i) : null;
	}

	/** One level further in. */
	public NavPoint to(String step) {
		List<String> s = new ArrayList<>(steps);
		s.add(step);
		return new NavPoint(s);
	}

	/** One level out, or null for a place. */
	public NavPoint parent() {
		return (steps.size() == 1) ? null : new NavPoint(steps.subList(0, steps.size() - 1));
	}

	/** Whether this is {@code outer} or somewhere inside it. */
	public boolean within(NavPoint outer) {
		return steps.size() >= outer.steps.size() && steps.subList(0, outer.steps.size()).equals(outer.steps);
	}

	/** The steps joined by {@code /}, one inside a step written {@code %2F}. */
	public String address() {
		return String.join("/", steps.stream().map(s -> s.replace("%", "%25").replace("/", "%2F")).toList());
	}

	@Override
	public String toString() {
		return address();
	}
}
