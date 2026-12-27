package tau.ui.files;

import java.nio.file.Path;
import java.util.Map;

/**
 * Where files can live, as the person manages them from the Files screen:
 * folders on this computer and personal drives, each applied at once. Every method but {@link #folderNameProblem} may touch disk or
 * the venue, so runs off the event thread.
 */
public interface Places {

	/** The folders as saved, by name: true where read-only. */
	Map<String, Boolean> savedFolders() throws Exception;

	void addFolder(String name, Path folder, boolean readOnly) throws Exception;

	void setReadOnly(String name, boolean readOnly) throws Exception;

	/** Takes the folder away from Tau; its files stay on this computer. */
	void removeFolder(String name) throws Exception;

	void createDrive(String name) throws Exception;

	/** Renames a drive, with everything in it. */
	void renameDrive(String from, String to) throws Exception;

	/** Deletes a drive and everything in it. */
	void deleteDrive(String name) throws Exception;

	/** Whether the drive has to keep its name, because Tau finds it by that. */
	boolean driveKeepsName(String name);

	/** Why {@code name} can't name a folder, or null when it can. */
	String folderNameProblem(String name);

	/** Why {@code name} can't name a drive, or null when it can. */
	String driveNameProblem(String name);

	/** A name for {@code folder}, from its own. */
	String suggestFolderName(Path folder);
}
