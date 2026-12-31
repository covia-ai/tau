package tau.ui.rooms;

import java.awt.Component;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javax.swing.JCheckBox;
import javax.swing.JPanel;
import javax.swing.JTextField;

import net.miginfocom.swing.MigLayout;
import tau.rooms.Rooms;
import tau.ui.components.Dialogs;
import tau.ui.components.Labels;

/** The venue assigns identity. The title is editable and may match another room. */
final class RoomDialogs {
	private RoomDialogs() {}

	static void edit(Component parent, Rooms rooms, Rooms.Room room, Consumer<String> made) {
		boolean create = room == null;
		String heading = create ? "New room" : "Room settings";
		JTextField title = new JTextField(create ? "" : room.name(), 24);
		JTextField description = new JTextField(create ? "" : room.description(), 24);
		JCheckBox read = new JCheckBox("Anyone can read", !create && room.anyoneReads());
		JCheckBox post = new JCheckBox("Anyone can post", !create && room.anyonePosts());
		JPanel form = form();
		form.add(Labels.text("Name"));
		form.add(title, "growx");
		form.add(Labels.text("Description"));
		form.add(description, "growx");
		form.add(Labels.text("Who can take part"));
		form.add(read, "split 2");
		form.add(post);
		form.add(Labels.small("Public access applies to anyone who can reach this Home."), "skip, wmin 0");
		save(() -> Dialogs.confirm(parent, heading, form, create ? "Create room" : "Save"), () -> problem(title.getText(), description.getText()), () -> {
			String name = title.getText().strip(), text = description.getText();
			boolean anyoneReads = read.isSelected(), anyonePosts = post.isSelected();
			return () -> create ? rooms.create(name, text, anyoneReads, anyonePosts)
				: rooms.update(room.id(), name, text, anyoneReads, anyonePosts);
		}, updated -> made.accept(updated.id()), why -> Dialogs.warn(parent, heading, why), parent::isShowing);
	}

	/**
	 * Asks with a form until it is cancelled or what it holds is saved. A save
	 * that fails says why and asks again, with what was typed still in the
	 * form, unless the room has gone or its owner has left the screen.
	 *
	 * @param accepted shows the form; false when it is cancelled
	 * @param problem  what is wrong with what it holds, before it is saved; null for nothing
	 * @param call     reads the form, on the event thread, into the call to make off it
	 */
	static void save(BooleanSupplier accepted, Supplier<String> problem, Supplier<Background.Call<Rooms.Room>> call,
			Consumer<Rooms.Room> saved, Consumer<String> warn, BooleanSupplier stillHere) {
		while (accepted.getAsBoolean()) {
			String wrong = problem.get();
			if (wrong != null) {
				warn.accept(wrong);
				continue;
			}
			Background.run("tau-room-edit", call.get(), saved, e -> {
				if (!stillHere.getAsBoolean()) return;
				warn.accept(words(e));
				if (Rooms.failure(e).kind() != Rooms.Kind.GONE && stillHere.getAsBoolean()) {
					save(accepted, problem, call, saved, warn, stillHere);
				}
			});
			return;
		}
	}

	/** Why a room can't have this name and description, in words to act on; null when it can. The venue's own limits count UTF-8 bytes. */
	static String problem(String name, String description) {
		if (name.isBlank()) return "Give the room a name.";
		if (bytes(name) > Rooms.MAX_NAME_BYTES) return "That name is too long. Shorten it and try again.";
		if (bytes(description) > Rooms.MAX_DESCRIPTION_BYTES) return "That description is too long. Shorten it and try again.";
		return null;
	}

	private static int bytes(String text) {
		return text.strip().getBytes(StandardCharsets.UTF_8).length;
	}

	static void delete(Component parent, Rooms rooms, Rooms.Room room, Runnable after) {
		JTextField typed = new JTextField(20);
		JPanel form = form();
		form.add(Labels.small("The room and its " + room.kept() + (room.kept() == 1 ? " post" : " posts")
			+ " will be removed from this Home. This cannot be undone."), "span 2, wmin 0, w 360");
		String code = Rooms.shortID(room.id());
		form.add(PlainText.label(room.label()), "span 2");
		form.add(Labels.text("Type " + code + " to confirm"), "span 2");
		form.add(typed, "span 2, growx");
		while (Dialogs.confirmDanger(parent, "Delete room?", form)) {
			if (!code.equals(typed.getText().strip())) {
				Dialogs.warn(parent, "Delete room", "Type " + code + " to delete this room.");
				continue;
			}
			Background.run("tau-room-delete", () -> {
				rooms.delete(room.id());
				return room.name();
			}, deleted -> after.run(), e -> Dialogs.warn(parent, "Delete room", words(e)));
			return;
		}
	}

	static boolean confirmCancel(Component parent, String room, int waits) {
		return Dialogs.choose(parent, "Cancel " + waits + (waits == 1 ? " wait" : " waits") + " on " + room + "?",
			"They stop waiting for new posts. What they posted stays in the room.", "Cancel waits", "Keep them");
	}

	// ------------------------------------------------------------------

	private static JPanel form() {
		return new JPanel(new MigLayout("insets 0, wrap 2, gapy 8", "[]14[grow,fill]", ""));
	}

	private static String words(Exception e) {
		Rooms.Failure f = Rooms.failure(e);
		return switch (f.kind()) {
			case REFUSED -> "Refused" + (f.ability() == null ? "." : ": " + f.ability() + ".");
			case GONE -> "That room is no longer there.";
			case INVALID -> f.message() == null ? "That wasn't accepted." : f.message() + ".";
			default -> "The room didn't answer: your Home isn't ready. Nothing was changed.";
		};
	}
}
