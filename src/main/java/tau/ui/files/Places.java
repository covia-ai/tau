package tau.ui.files;

import java.nio.file.Path;
import java.util.Map;

/**
 * Where files can live, as the person manages them from the Files screen:
 * folders on this computer and personal drives, each applied at once. Methods that throw may touch
 * disk or the venue, so run off the event thread.
 */
public interface Places {

	/** The folders as saved, by name: true where read-only. */
	Map<String, Boolean> savedFolders() throws Exception;

	void addFolder(String name, Path folder, boolean readOnly) throws Exception;

	void setReadOnly(String name, boolean readOnly) throws Exception;

	/** Takes the folder away from Tau; its files stay on this computer. */
	void removeFolder(String name) throws Exception;

	/**
	 * The drives of the person whose files are on screen now, or null when
	 * nobody's are. Asked for on the event thread before a dialog opens, so
	 * that what it changes is what they were looking at.
	 */
	Drives drives();

	/** One person's drives; every method runs off the event thread. */
	interface Drives {
		void create(String name) throws Exception;

		/** Renames a drive, with everything in it. */
		void rename(String from, String to) throws Exception;

		/** Deletes a drive and everything in it. */
		void delete(String name) throws Exception;
	}

	/** Whether the drive has to keep its name, because Tau finds it by that. */
	boolean driveKeepsName(String name);

	/** Why {@code name} can't name a folder, or null when it can. */
	String folderNameProblem(String name);

	/** Why {@code name} can't name a drive, or null when it can. */
	String driveNameProblem(String name);

	/** A name for {@code folder}, from its own. */
	String suggestFolderName(Path folder);
}
