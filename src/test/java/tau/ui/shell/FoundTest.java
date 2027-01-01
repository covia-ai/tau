package tau.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tau.SessionHistory.Session;
import tau.SkillIndex.Skill;
import tau.rooms.Rooms.Room;
import tau.ui.shell.Commands.Command;
import tau.ui.shell.Found.Group;
import tau.ui.shell.Found.Row;
import tau.ui.shell.Found.Section;
import tau.ui.shell.Found.Thing;

/** What Search finds, and in what order: commands as they always were, and the owner's own things beside them. */
class FoundTest {

	private static final String ROOM = "0123456789abcdef0123456789abcdef";
	private final List<String> opened = new ArrayList<>();
	private final Commands commands = ShellCommands.build(actions());
	private final FoundReader.Opens opens = new FoundReader.Opens() {
		@Override public void agent(String id) { opened.add("agent " + id); }
		@Override public void chat(String agent, String session) { opened.add("chat " + agent + " " + session); }
		@Override public void skill(String path) { opened.add("skill " + path); }
		@Override public void room(String id) { opened.add("room " + id); }
	};

	/** Does nothing: what each command runs is ReachabilityTest's to check. */
	private static ShellCommands.Actions actions() {
		return (ShellCommands.Actions) java.lang.reflect.Proxy.newProxyInstance(FoundTest.class.getClassLoader(),
			new Class<?>[] { ShellCommands.Actions.class }, (p, m, a) -> m.getReturnType() == boolean.class ? true : null);
	}

	private static Skill skill(String name, String path, String description, boolean shadowed) {
		return new Skill(name, path, "s", description, List.of(), List.of(), shadowed);
	}

	private static FoundReader.Agent agent(String name) {
		return new FoundReader.Agent(name.toLowerCase(), name, "ID 41c0…b2e · Lives on this computer · Acts for you", "did:key:z6Mk" + name);
	}

	private static Room room(String name, String description, boolean read, boolean post) {
		return new Room(ROOM, name, "did:key:z6MkOwner", description, read, post, 0, 0);
	}

	/** One of each, all called {@code name}. */
	private List<Thing> called(String name) {
		List<Thing> out = new ArrayList<>(FoundReader.agents(List.of(agent(name)), opens));
		out.addAll(FoundReader.skills(List.of(skill(name, "s/" + name, name + " for you", false)), opens));
		out.addAll(FoundReader.chats(agent("Scout"), List.of(new Session("c1", name, 0, false)), opens));
		out.addAll(FoundReader.rooms(List.of(room(name, name, false, false)), opens));
		return out;
	}

	private List<Section> find(List<Thing> things, String query) {
		return Found.of(commands, things, query, Found.ask("Tau", query, () -> opened.add("ask " + query)));
	}

	private static List<Group> groups(List<Section> sections) {
		return sections.stream().map(Section::group).toList();
	}

	private static List<String> ids(List<Section> sections) {
		return sections.stream().flatMap(s -> s.rows().stream()).map(r -> r.command().id()).toList();
	}

	@Test
	void enterRunsWhatItAlwaysDidWhateverElseHasTheName() {
		List<String> names = new ArrayList<>();
		for (Command c : commands.all()) {
			names.add(c.name());
			names.addAll(c.aliases());
		}
		for (String name : names) {
			String was = commands.search(name).getFirst().id();
			assertEquals(was, ids(find(called(name), name)).getFirst(), name);
		}
		// As each screen's name is typed, too, from the first three letters.
		for (Destination d : Destination.values()) {
			for (int n = 3; n < d.label.length(); n++) {
				String typed = d.label.substring(0, n);
				assertEquals(commands.search(typed).getFirst().id(), ids(find(called(d.label), typed)).getFirst(), typed);
			}
		}
	}

	@Test
	void findsAnAgentAChatASkillAndARoomByPartOfTheName() {
		List<Thing> things = called("Harbour plans");
		for (String typed : List.of("harbour", "HARB", "plans", "Harbour plans")) {
			List<Section> found = find(things, typed);
			assertTrue(groups(found).containsAll(List.of(Group.AGENTS, Group.SKILLS, Group.CHATS, Group.ROOMS)), typed);
		}
		for (Section s : find(things, "harbour")) s.rows().getFirst().command().action().run();
		assertEquals(Set.of("agent harbour plans", "skill s/Harbour plans", "chat scout c1", "room " + ROOM, "ask harbour"),
			new HashSet<>(opened));
	}

	@Test
	void anAgentIsFoundByTheStartOfItsId() {
		assertEquals("agent:scout", ids(find(FoundReader.agents(List.of(agent("Scout")), opens), "41c0")).getFirst());
	}

	@Test
	void aSkillIsFoundByWhatItIsFor() {
		List<Thing> things = FoundReader.skills(List.of(skill("ledger", "s/ledger", "Split a restaurant bill", false)), opens);
		assertEquals("skill:s/ledger", ids(find(things, "restaurant")).getFirst());
		assertEquals(List.of("ask"), ids(find(things, "estaurant")), "from the start of a word");
	}

	@Test
	void roomsAreFoundAsBefore() {
		List<Thing> things = FoundReader.rooms(List.of(room("standup", "What everyone is doing", true, false)), opens);
		for (String typed : List.of("standup", "stand", "#", "#s", "# standup", "room", ROOM)) {
			assertTrue(ids(find(things, typed)).contains("room:" + ROOM), typed);
		}
		Row row = find(things, "standup").getFirst().rows().getFirst();
		assertEquals("# standup · " + tau.rooms.Rooms.shortID(ROOM), row.command().name());
		assertEquals("Room · anyone can read · What everyone is doing", row.command().where());
		assertEquals("globe", row.icon());
	}

	@Test
	void nothingFoundStillOffersToAsk() {
		List<Section> found = find(called("Harbour"), "zzz");
		assertEquals(List.of(Group.ASK), groups(found));
		assertEquals("Ask Tau", found.getFirst().label());
		Command ask = found.getFirst().rows().getFirst().command();
		assertEquals("Ask Tau about “zzz”", ask.name());
		assertEquals("Puts it in the message box for you to send", ask.where());
		// It is last when something is found.
		assertEquals(Group.ASK, groups(find(called("Harbour"), "harbour")).getLast());
	}

	@Test
	void lettersApartAreALastResort() {
		assertTrue(ids(find(List.of(), "nwc")).contains("new-chat"), "as it has been");
		for (Section s : find(called("Scout"), "scout")) {
			for (Row r : s.rows()) {
				Command c = r.command();
				assertTrue((c.name() + c.where() + c.aliases()).toLowerCase().contains("scout"), c.name());
			}
		}
	}

	@Test
	void beforeAnyWordsEveryCommandIsThereOnce() {
		List<Section> found = Found.of(commands, called("Harbour"), "  ", null);
		List<String> ids = ids(found);
		assertEquals("new-chat", ids.getFirst());
		assertEquals(ids.size(), new HashSet<>(ids).size(), "once each");
		for (Command c : commands.all()) assertTrue(ids.contains(c.id()), c.id());
		assertTrue(ids.contains("room:" + ROOM), "rooms were listed before any words, and are");
		assertEquals(List.of(Group.DO, Group.GO, Group.ROOMS, Group.SETTINGS), groups(found));
	}

	@Test
	void manyMatchesAreCountedAndTheCommandsStayInReach() {
		List<Skill> many = new ArrayList<>();
		for (int i = 0; i < 20; i++) many.add(skill("harbour " + i, "s/" + i, "", false));
		Section s = find(FoundReader.skills(many, opens), "harbour").getFirst();
		assertEquals(Found.MOST, s.rows().size());
		assertEquals(20 - Found.MOST, s.more());
	}

	@Test
	void oneSkillIsOneRowAndSaysWhenItIsNotUsed() {
		List<Thing> things = FoundReader.skills(List.of(skill("notes", "a/notes", "Keep notes", false),
			skill("notes", "b/c/notes", "Keep notes", false), skill("notes", "b/notes", "Mine", true),
			skill("notes", "d/notes", "Mine", true),
			new Skill("lists", "a/lists", "a", "Keep lists", List.of(), List.of(), false, null)), opens);
		assertEquals(3, things.size());
		assertEquals("Keep notes", things.get(0).command().where());
		assertEquals("Not used: another skill has its name · Mine", things.get(1).command().where());
	}

	@Test
	void aSkillSwitchedOffIsOneRowThatSaysSo() {
		List<Thing> things = FoundReader.skills(List.of(
			new Skill("backups", "w/backups", "w", "Back up Tau", List.of(), List.of(), false, new tau.SkillCopies.Origin("v/backups", true, false)),
			skill("backups", "v/backups", "Back up Tau", true)), opens);
		assertEquals(1, things.size());
		assertEquals("Off · Back up Tau", things.getFirst().command().where());
		things.getFirst().command().action().run();
		assertEquals(List.of("skill w/backups"), opened);
	}

	@Test
	void aChatSaysWhoseItIsAndATaskSaysSo() {
		List<Thing> things = FoundReader.chats(agent("Scout"), List.of(new Session("c1", "Packing list", 0, false),
			new Session("c2", "Weekly summary", 0, true), new Session("c3", null, 0, false)), opens);
		assertEquals("Chat with Scout", things.get(0).command().where());
		assertEquals("Task for Scout", things.get(1).command().where());
		assertEquals("Chat", things.get(2).command().name());
	}

	@Test
	void everyNameIsPlainText() {
		String bad = "<html><b>x</b>\u202Eabc\n second";
		for (Thing t : called(bad)) {
			for (String shown : List.of(t.command().name(), t.command().where())) {
				assertFalse(shown.contains("\u202E"), shown);
				assertFalse(shown.contains("\n"), shown);
			}
			assertTrue(t.command().name().contains("‹RLO›"), t.command().name());
		}
		assertFalse(Found.ask(bad, "a\u202Eb", () -> { }).name().contains("\u202E"));
	}

	@Test
	void everyCommandHasAnIconOfItsOwn() {
		List<Command> every = new ArrayList<>(commands.all());
		every.add(ShellCommands.plan(actions()));
		every.add(Found.ask("Tau", "x", () -> { }));
		for (Command c : every) {
			String icon = Found.iconOf(c.id());
			assertNotNull(FoundTest.class.getResource("/icons/lucide/" + icon + ".svg"), c.id() + ": " + icon);
			if (!Set.of("settings", "room-settings").contains(c.id())) assertFalse(icon.equals("settings"), c.id() + " has none");
		}
	}
}
