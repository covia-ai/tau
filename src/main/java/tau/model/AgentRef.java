package tau.model;

import static tau.Tau.APP_NAME;

import java.text.Normalizer;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.lang.RT;

/** A chat agent the user can pick in the agents pane: its {@code id} (path segment) and display {@code name}. */
public record AgentRef(String id, String name) {

	/**
	 * The name to show for agent {@code id}, whose record is {@code record}
	 * (or null): the name configured on it; for the owner's standard
	 * assistant ({@code standardId}, or null for none) without one, the app's
	 * own name, since that assistant is the app to its owner; otherwise the id.
	 */
	public static String displayName(ACell record, String id, String standardId) {
		AString name = (record == null) ? null : RT.ensureString(RT.getIn(record, "config", "name"));
		if (name != null && !name.toString().isBlank()) return name.toString().trim();
		return (id != null && id.equals(standardId)) ? APP_NAME : id;
	}

	/** The one of {@code agents} shown by exactly {@code name}, or null when none is. */
	public static AgentRef named(List<AgentRef> agents, String name) {
		for (AgentRef agent : agents) if (name.equals(agent.name())) return agent;
		return null;
	}

	/** The id of a new agent whose name has no letter or digit an id can hold. */
	private static final String UNNAMED = "agent";

	/** Letters that are not a plain letter with an accent, as they are usually written without them. */
	private static final Map<String, String> LETTERS = Map.ofEntries(
		Map.entry("ß", "ss"), Map.entry("æ", "ae"), Map.entry("Æ", "Ae"), Map.entry("œ", "oe"), Map.entry("Œ", "Oe"),
		Map.entry("ø", "o"), Map.entry("Ø", "O"), Map.entry("ł", "l"), Map.entry("Ł", "L"), Map.entry("đ", "d"),
		Map.entry("Đ", "D"), Map.entry("ð", "d"), Map.entry("Ð", "D"), Map.entry("þ", "th"), Map.entry("Þ", "Th"),
		Map.entry("ı", "i"));

	/**
	 * An id for a new agent the owner calls {@code name}, which its record
	 * keeps as typed. Covia allows an id only plain letters, digits, {@code .},
	 * {@code -} and {@code _}: case is kept, accents are dropped, anything else
	 * becomes {@code -}, and a number is added while {@code taken} says that
	 * another agent has the id.
	 */
	public static String newId(String name, Predicate<String> taken) {
		String plain = Normalizer.normalize(name, Normalizer.Form.NFKD).replaceAll("\\p{M}+", "");
		for (Map.Entry<String, String> letter : LETTERS.entrySet()) plain = plain.replace(letter.getKey(), letter.getValue());
		String id = plain.replaceAll("[^A-Za-z0-9._-]+", "-").replaceAll("^[.-]+|[.-]+$", "");
		if (!id.matches(".*[A-Za-z0-9].*")) id = UNNAMED;
		String free = id;
		for (int n = 2; taken.test(free); n++) free = id + "-" + n;
		return free;
	}
}
