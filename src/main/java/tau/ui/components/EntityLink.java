package tau.ui.components;

import java.awt.event.ActionEvent;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import javax.swing.AbstractAction;
import javax.swing.JButton;
import javax.swing.JMenuItem;

import covia.venue.AgentAddress;
import tau.ui.orbit.Orbit;
import tau.ui.shell.Destination;

/**
 * One destination with several ways to present it. Bind the full identifiers
 * from the record once. A label or a selection is never used to find it again.
 */
@SuppressWarnings("serial")
public final class EntityLink extends AbstractAction {
	private final String id;
	private final String icon;
	private final Runnable open;

	private EntityLink(String id, String label, String icon, String tip, Runnable open) {
		super(label, Lucide.icon(icon, 14, Theme::muted));
		this.id = id;
		this.icon = icon;
		putValue(SHORT_DESCRIPTION, tip);
		this.open = open;
	}

	/** The same raw identifier for the field and its Copy button. */
	String id() {
		return id;
	}

	@Override
	public void actionPerformed(ActionEvent e) {
		open.run();
	}

	public static EntityLink job(String id, Consumer<String> open) {
		return new EntityLink(id, "Open in Jobs", Destination.JOBS.icon, "Job " + id, () -> open.accept(id));
	}

	public static EntityLink room(String id, Consumer<String> open) {
		return room(id, id, open);
	}

	public static EntityLink room(String id, String label, Consumer<String> open) {
		return new EntityLink(id, "Open room " + label, Destination.ROOMS.icon, id, () -> open.accept(id));
	}

	/** What is set to run on its own, where a job's schedule can be changed or cancelled. */
	public static EntityLink schedule(Runnable open) {
		return new EntityLink("schedule", "Open Schedule", "calendar-clock", null, open);
	}

	/** The identity stays fully qualified until the host chooses whose chat to open. */
	public static EntityLink agent(AgentAddress target, String as, Consumer<AgentAddress> open) {
		String did = target.did().toString();
		return new EntityLink(did, as == null ? "Open chat" : "Open chat as " + as, "messages-square", did,
			() -> open.accept(target));
	}

	/** A session id alone cannot identify a conversation across agents. */
	public static Optional<EntityLink> conversation(String agent, String session, BiConsumer<String, String> open) {
		if (agent == null || agent.isBlank() || session == null || session.isBlank()) return Optional.empty();
		return Optional.of(new EntityLink(session, "Open " + Orbit.agentName(agent) + "'s conversation", "message-square",
			"Open this chat with " + agent, () -> open.accept(agent, session)));
	}

	/** A skill asset or directory, by its path even when two have the same name. */
	public static Readout.Link skill(String path, Consumer<String> reveal) {
		return new Readout.Link(path, () -> reveal.accept(path));
	}

	public JButton button() {
		JButton button = Labels.plain(Buttons.action(""));
		button.setAction(this);
		button.setDisabledIcon(Lucide.icon(icon, 14, () -> Theme.fade(Theme.muted(), 0.4f)));
		return button;
	}

	public JMenuItem menuItem() {
		JMenuItem item = Labels.plain(new JMenuItem());
		item.setAction(this);
		return item;
	}
}
