package tau.ui.shell;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import tau.ui.rooms.PlainText;
import tau.ui.shell.Commands.Command;

/**
 * What Search shows for some words, under headings. The commands come from
 * {@link Commands}. The owner's own things, such as a skill, an agent, a chat
 * or a room, are read when Search opens ({@link FoundReader}) and matched here.
 *
 * <p>Results are in order of how well they match, and a heading stands where
 * its best result does. Where a command and one of the owner's things match
 * equally well the command is first, so Enter on a screen's name opens that
 * screen whatever skills or chats share it.
 */
public final class Found {

	/** The headings. */
	public enum Group {
		AGENTS("Agents"), SKILLS("Skills"), CHATS("Chats"), ROOMS("Rooms"), DO("Do something"), GO("Go to"),
		SETTINGS("Settings"), ASK("Ask");

		public final String label;

		Group(String label) {
			this.label = label;
		}
	}

	/**
	 * One of the owner's things.
	 *
	 * @param command  its row: the name and the second line, as they show, and what choosing it does
	 * @param name     its name alone, which is what the words are matched with
	 * @param words    other words it is found by, each from its start, such as what a skill is for; or null
	 * @param icon     its {@link tau.ui.components.Lucide} icon
	 * @param identity an agent's identity, for its mark in place of the icon; or null
	 */
	public record Thing(Group group, Command command, String name, String words, String icon, String identity) {

		int score(String q) {
			// Below a command that matches in the same way, and above one that matches less well.
			int byName = Math.max(Commands.Command.match(name, q), group == Group.ROOMS ? Commands.Command.match(command.name(), q) : 0); // "#" lists the rooms
			int byWords = atAWord(words, q) ? 32 : 0;
			// A chat's title is a whole sentence, and letters in order can be found in almost any.
			if (group == Group.CHATS && byName <= Commands.SCATTERED) byName = 0;
			return Math.max(byName, byWords) - (Math.max(byName, byWords) > 0 ? 2 : 0);
		}

		private static boolean atAWord(String words, String q) {
			if (words == null || q.length() < 3) return false;
			String t = words.toLowerCase(Locale.ROOT);
			for (int i = t.indexOf(q); i >= 0; i = t.indexOf(q, i + 1)) {
				if (i == 0 || !Character.isLetterOrDigit(t.charAt(i - 1))) return true;
			}
			return false;
		}
	}

	/** One row: the command it runs, with its icon or an agent's identity. */
	public record Row(Command command, String icon, String identity) {
	}

	/** A heading and its rows. {@code more}: how many others matched and are not listed. */
	public record Section(Group group, String label, List<Row> rows, int more) {
	}

	/** The most of the owner's things listed under one heading: more words narrow them down. */
	static final int MOST = 6;

	private Found() {
	}

	/**
	 * The results for {@code query}.
	 *
	 * @param ask what asks the assistant about the words, shown last; null for none
	 */
	public static List<Section> of(Commands commands, List<Thing> things, String query, Command ask) {
		String q = query.strip().toLowerCase(Locale.ROOT);
		if (q.isEmpty()) return opening(commands, things);
		record Hit(Group group, Row row, int score) {
		}
		List<Hit> hits = new ArrayList<>();
		for (Command c : commands.search(query)) hits.add(new Hit(group(c), row(c), c.score(query)));
		for (Thing t : things) {
			int score = t.score(q);
			if (score > 0) hits.add(new Hit(t.group(), row(t), score));
		}
		hits.sort((a, b) -> Integer.compare(b.score(), a.score())); // ties stay as they were: commands first
		// Letters in order but apart ("nwc" for "New chat") are a last resort, not more results below good ones.
		boolean good = !hits.isEmpty() && hits.getFirst().score() > Commands.SCATTERED;
		Map<Group, List<Row>> rows = new LinkedHashMap<>();
		for (Hit h : hits) {
			if (good && h.score() <= Commands.SCATTERED) break;
			rows.computeIfAbsent(h.group(), g -> new ArrayList<>()).add(h.row());
		}
		List<Section> out = new ArrayList<>();
		rows.forEach((g, all) -> {
			int most = ownersOwn(g) ? Math.min(MOST, all.size()) : all.size();
			out.add(new Section(g, g.label, List.copyOf(all.subList(0, most)), all.size() - most));
		});
		if (ask != null) out.add(new Section(Group.ASK, ask.aliases().getFirst(), List.of(row(ask)), 0));
		return out;
	}

	/** Before any words: what there is to do, the screens, and the rest, with every command there. */
	private static List<Section> opening(Commands commands, List<Thing> things) {
		Map<Group, List<Row>> rows = new LinkedHashMap<>();
		for (Group g : List.of(Group.DO, Group.GO, Group.ROOMS, Group.SETTINGS)) rows.put(g, new ArrayList<>());
		for (String id : FIRST) {
			Command c = commands.get(id);
			if (c != null) rows.get(Group.DO).add(row(c));
		}
		for (Command c : commands.search("")) if (!FIRST.contains(c.id())) rows.get(group(c)).add(row(c));
		for (Thing t : things) if (t.group() == Group.ROOMS) rows.get(Group.ROOMS).add(row(t));
		List<Section> out = new ArrayList<>();
		rows.forEach((g, all) -> {
			if (!all.isEmpty()) out.add(new Section(g, g.label, List.copyOf(all), 0));
		});
		return out;
	}

	/** What is offered first before any words. */
	private static final List<String> FIRST = List.of("new-chat", "new-agent", "schedule", "lock");

	private static boolean ownersOwn(Group g) {
		return g == Group.AGENTS || g == Group.SKILLS || g == Group.CHATS || g == Group.ROOMS;
	}

	private static Row row(Command c) {
		return new Row(c, iconOf(c.id()), null);
	}

	private static Row row(Thing t) {
		return new Row(t.command(), t.icon(), t.identity());
	}

	/** The row that puts {@code words} in {@code agent}'s message box. Its other name is its heading. */
	public static Command ask(String agent, String words, Runnable action) {
		String said = PlainText.visible(words.strip());
		String name = PlainText.visible(agent);
		return new Command("ask", "Ask " + name + " about “" + said + "”", "Puts it in the message box for you to send", null, null,
			List.of("Ask " + name), action);
	}

	/** The heading a command belongs under. */
	static Group group(Command c) {
		String id = c.id();
		if (id.startsWith("go:") || id.equals("back") || id.equals("forward")) return Group.GO;
		if (id.startsWith("room:")) return Group.ROOMS;
		if (id.equals("settings") || id.startsWith("settings:") || id.startsWith("integrations-")) return Group.SETTINGS;
		return Group.DO;
	}

	/** A command's icon. */
	static String iconOf(String id) {
		if (id.startsWith("go:")) return Destination.valueOf(id.substring(3).toUpperCase(Locale.ROOT)).icon;
		if (id.startsWith("connect:") || id.startsWith("integrations-")) return "plug";
		if (id.startsWith("density-")) return "layers";
		return switch (id) {
			case "ask" -> "message-square-text";
			case "new-chat" -> "plus";
			case "new-agent" -> "network";
			case "schedule", "settings:schedule" -> "calendar-clock";
			case "add-folder" -> "hard-drive";
			case "new-room" -> "messages-square";
			case "lock", "settings:vault" -> "lock";
			case "refresh" -> "refresh-cw";
			case "relaunch" -> "rotate-ccw";
			case "quit" -> "x";
			case "hide" -> "eye-off";
			case "about", "inspect", "inspect-raw" -> "info";
			case "copy-identity", "copy-did", "copy-address" -> "copy";
			case "back" -> "arrow-left";
			case "forward" -> "arrow-right";
			case "toggle-rail", "shell-rail", "shell-classic" -> "panel-right";
			case "toggle-chats" -> "messages-square";
			case "toggle-home-steps" -> "list-checks";
			case "theme-dark" -> "moon";
			case "theme-light", "theme-system", "settings:theme" -> "palette";
			case "palette" -> "search";
			case "shortcuts" -> "command";
			case "dashboard" -> "globe";
			case "settings-file" -> "file-braces";
			case "logs" -> "folder";
			case "new-access", "settings:access" -> "ticket";
			case "test-connections", "add-mcp-server", "test-mcp-servers", "settings:integrations" -> "plug";
			case "settings:profile" -> "fingerprint";
			case "settings:model" -> "cpu";
			case "settings:plan" -> "wallet";
			case "settings:peers" -> "orbit";
			case "settings:treasury" -> "credit-card";
			case "settings:general" -> "sliders-horizontal";
			case "settings:feedback" -> "message-square-text";
			case "settings:jobs" -> "scroll-text";
			case "settings:secrets" -> "key-round";
			case "settings:developer" -> "wrench";
			default -> "settings";
		};
	}
}
