package tau.ui.shell;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import convex.core.data.ACell;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tau.EmbeddedVenue;
import tau.SessionHistory;
import tau.SkillIndex;
import tau.rooms.Rooms;
import tau.ui.chat.ConversationList;
import tau.ui.rooms.PlainText;
import tau.ui.shell.Commands.Command;
import tau.ui.shell.Found.Group;
import tau.ui.shell.Found.Thing;

/**
 * Reads what Search finds besides commands: the owner's agents, their chats,
 * the skills the open agent can find, and the rooms. Read afresh each time
 * Search opens, off the event thread, and let go when it closes, so no chat's
 * title is kept here. Every name is someone's own words, shown as plain text.
 */
public final class FoundReader {

	private static final Logger log = LoggerFactory.getLogger(FoundReader.class);

	/** An agent as Search lists it: {@code about} is its second line. */
	public record Agent(String id, String name, String about, String identity) {
	}

	/** What opening a result asks of the window. */
	public interface Opens {
		void agent(String id);

		void chat(String agent, String session);

		void skill(String path);

		void room(String id);
	}

	private FoundReader() {
	}

	/**
	 * Reads for {@code owner} in {@code venue} and hands the result to
	 * {@code done} on the event thread. One part that can't be read leaves the
	 * others.
	 *
	 * @param open the agent whose skills are listed, as the Skills screen does
	 */
	public static void read(EmbeddedVenue venue, String owner, List<Agent> agents, String open, Opens opens,
			Consumer<List<Thing>> done) {
		Thread t = new Thread(() -> {
			List<Thing> out = new ArrayList<>(agents(agents, opens));
			part("skills", () -> out.addAll(skills(SkillIndex.of(venue, owner, venue.agentRecord(owner, open)), opens)));
			for (Agent a : agents) {
				part("chats", () -> {
					ACell record = venue.agentRecord(owner, a.id());
					if (record != null) out.addAll(chats(a, SessionHistory.sessionsOf(record), opens));
				});
			}
			part("rooms", () -> out.addAll(rooms(Rooms.rooms(new Rooms(venue.engine(), owner).view()), opens)));
			javax.swing.SwingUtilities.invokeLater(() -> done.accept(List.copyOf(out)));
		}, "tau-search");
		t.setDaemon(true);
		t.start();
	}

	private static void part(String what, Runnable read) {
		try {
			read.run();
		} catch (RuntimeException e) {
			log.warn("Search could not read the {}", what, e);
		}
	}

	static List<Thing> agents(List<Agent> agents, Opens opens) {
		List<Thing> out = new ArrayList<>();
		for (Agent a : agents) {
			out.add(thing(Group.AGENTS, "agent:" + a.id(), a.name(), a.about(), a.name(), a.about(), "network", a.identity(),
				() -> opens.agent(a.id())));
		}
		return out;
	}

	/**
	 * One row for each skill, though the index has one for each way to reach it.
	 * An original that the owner changed or switched off is left to the one that
	 * stands for it.
	 */
	static List<Thing> skills(List<SkillIndex.Skill> index, Opens opens) {
		List<Thing> out = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		Set<String> replaced = new HashSet<>();
		for (SkillIndex.Skill s : index) if (s.origin() != null && !s.shadowed()) replaced.add(s.name());
		for (SkillIndex.Skill s : index) {
			if (s.shadowed() && replaced.contains(s.name())) continue;
			// Every unshadowed skill of one name is the same skill; a shadowed one is told apart by what it is for.
			if (!seen.add(s.name() + "\n" + (s.shadowed() ? "not used\n" + s.description() : ""))) continue;
			// Two skills of one name are told apart by which is used, in the words of the Skills screen.
			String state = s.off() ? "Off" : s.shadowed() ? "Not used: another skill has its name" : null;
			String what = (s.description() == null || s.description().isBlank()) ? "Skill" : s.description().strip();
			out.add(thing(Group.SKILLS, "skill:" + s.path(), s.name(), state == null ? what : state + " · " + what,
				s.name(), s.description(), "book-open", null, () -> opens.skill(s.path())));
		}
		return out;
	}

	static List<Thing> chats(Agent agent, List<SessionHistory.Session> sessions, Opens opens) {
		List<Thing> out = new ArrayList<>();
		for (SessionHistory.Session s : sessions) {
			String when = ConversationList.relativeTime(s.lastTs());
			String about = (s.task() ? "Task for " : "Chat with ") + agent.name() + (when.isEmpty() ? "" : " · " + when);
			String title = (s.title() == null || s.title().isBlank()) ? "Chat" : s.title();
			out.add(thing(Group.CHATS, "chat:" + agent.id() + "/" + s.sessionId(), title, about, title, null,
				s.task() ? "calendar-clock" : "messages-square", null, () -> opens.chat(agent.id(), s.sessionId())));
		}
		return out;
	}

	static List<Thing> rooms(List<Rooms.Room> rooms, Opens opens) {
		List<Thing> out = new ArrayList<>();
		for (Rooms.Room r : rooms) {
			String who = r.anyoneReads() ? (r.anyonePosts() ? "anyone can read and post" : "anyone can read") : r.anyonePosts()
				? "anyone can post" : "private";
			String about = "Room · " + who + (r.description() == null || r.description().isBlank() ? "" : " · " + r.description().strip());
			// Found by "room" and by its ID as well, as it has been.
			out.add(thing(Group.ROOMS, "room:" + r.id(), "# " + r.label(), about, r.name(), "room # " + r.label() + " " + r.id(),
				r.isPublic() ? "globe" : "lock", null, () -> opens.room(r.id())));
		}
		return out;
	}

	private static Thing thing(Group group, String id, String name, String about, String matched, String words, String icon,
			String identity, Runnable action) {
		return new Thing(group, new Command(id, line(name), line(about), null, null, List.of(), action), matched, words, icon, identity);
	}

	/** Someone's words on one line, as plain text with what can't be seen marked. */
	private static String line(String text) {
		return PlainText.visible(text.replaceAll("\\s+", " ").strip());
	}
}
