package tau.ui.files;

import static tau.Tau.APP_NAME;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import javax.swing.JCheckBox;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

import tau.files.FileSource.Root;
import tau.ui.components.Dialogs;
import tau.ui.components.Fields;
import tau.ui.components.Labels;
import tau.ui.components.Styles;
import net.miginfocom.swing.MigLayout;

/**
 * Adding and managing the places files live, from the Files sidebar. A
 * personal drive made, renamed or deleted, or a folder on this computer added,
 * made read-only or removed, takes effect at once.
 */
final class PlaceActions {

	private final FileBrowser browser;
	private final Places places;
	/** The folders as saved, as last read; empty until read. */
	private Map<String, Boolean> saved = Map.of();

	PlaceActions(FileBrowser browser, Places places) {
		this.browser = browser;
		this.places = places;
	}

	/** The sidebar's + menu. */
	JPopupMenu addMenu() {
		JPopupMenu menu = new JPopupMenu();
		JMenuItem folder = new JMenuItem("Folder on this computer…");
		folder.addActionListener(e -> addFolder());
		menu.add(folder);
		JMenuItem drive = new JMenuItem("Personal drive…");
		drive.addActionListener(e -> newDrive());
		menu.add(drive);
		return menu;
	}

	/** Adds to a location's menu what can be changed about the location itself: a drive's name, a folder's access. */
	void extend(JPopupMenu menu, Root root) {
		if (root.id().startsWith("dlfs:")) {
			extendDrive(menu, root.name());
			return;
		}
		Boolean readOnly = saved.get(root.name());
		if (!root.id().startsWith("file:") || readOnly == null) return;
		String name = root.name();
		menu.addSeparator();
		JCheckBoxMenuItem ro = new JCheckBoxMenuItem("Read only", readOnly);
		ro.addActionListener(e -> {
			boolean selected = ro.isSelected();
			change(p -> p.setReadOnly(name, selected), "“" + name + "” is now " + (selected ? "read-only" : "writable"), null);
		});
		menu.add(ro);
		JMenuItem remove = new JMenuItem("Remove from " + APP_NAME + "…");
		remove.addActionListener(e -> {
			if (!Dialogs.confirmDanger(browser, "Remove folder", column(
				Labels.text("Remove “" + name + "” from " + APP_NAME + "?"),
				Labels.small("Its files stay on this computer. Your assistant loses access to them.")))) return;
			change(p -> p.removeFolder(name), "“" + name + "” removed", null);
		});
		menu.add(remove);
	}

	private void extendDrive(JPopupMenu menu, String name) {
		menu.addSeparator();
		if (!places.driveKeepsName(name)) {
			JMenuItem rename = new JMenuItem("Rename drive…");
			rename.addActionListener(e -> renameDrive(name));
			menu.add(rename);
		}
		JMenuItem delete = new JMenuItem("Delete drive…");
		delete.addActionListener(e -> {
			Places.Drives drives = places.drives();
			if (drives == null || !Dialogs.confirmDanger(browser, "Delete drive", column(
				Labels.text("Delete “" + name + "” and everything in it?"),
				Labels.small("Your agents lose it too. This can't be undone.")), "Delete")) return;
			change(p -> drives.delete(name), "“" + name + "” deleted", null);
		});
		menu.add(delete);
	}

	/** Reads the saved folders again, as the browser refreshes; a failure leaves the menus as they were. */
	void reload() {
		run(p -> { }, () -> { }, true);
	}

	void addFolder() {
		JFileChooser chooser = new JFileChooser();
		chooser.setDialogTitle("Add a folder on this computer");
		chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
		chooser.setAcceptAllFileFilterUsed(false);
		if (chooser.showDialog(browser, "Choose") != JFileChooser.APPROVE_OPTION) return;
		Path folder = chooser.getSelectedFile().toPath();
		JTextField field = Labels.plain(new JTextField(places.suggestFolderName(folder), 24));
		JCheckBox readOnly = new JCheckBox("Read only: your assistant can look but not change", true);
		readOnly.setOpaque(false);
		JLabel problem = Labels.small(" ", Styles.ERROR);
		problem.setVisible(false);
		JPanel form = column(Labels.small(folder.toString()), Labels.text("Name your assistant will use"), field, problem, readOnly);
		while (Dialogs.form(browser, "Add a folder", form)) {
			String name = field.getText().strip();
			String why = places.folderNameProblem(name);
			if (why == null && saved.keySet().stream().anyMatch(name::equalsIgnoreCase)) why = "That name is already in use.";
			if (why == null) {
				boolean ro = readOnly.isSelected();
				change(p -> p.addFolder(name, folder, ro), "“" + name + "” added", "file:" + name);
				return;
			}
			flag(problem, why, field);
		}
	}

	void newDrive() {
		Places.Drives drives = places.drives();
		if (drives == null) return;
		nameDrive("New personal drive", null, "Stored inside " + APP_NAME + ", for you and your agents.",
			name -> run(p -> drives.create(name), () -> browser.refreshTo("dlfs:" + name), false));
	}

	private void renameDrive(String from) {
		Places.Drives drives = places.drives();
		if (drives == null) return;
		nameDrive("Rename drive", from, "Its files stay as they are. Your agents find it under the new name.",
			name -> run(p -> drives.rename(from, name), () -> {
				browser.refreshRenamed("dlfs:" + from, "dlfs:" + name);
				browser.sidebarToast("“" + from + "” is now “" + name + "”");
			}, false));
	}

	/** Asks for a drive's name until it can be used or the person gives up; keeping {@code current}, if any, does nothing. */
	private void nameDrive(String title, String current, String note, Consumer<String> named) {
		JTextField field = Labels.plain(new JTextField(current, 24));
		JLabel problem = Labels.small(" ", Styles.ERROR);
		problem.setVisible(false);
		JPanel form = column(Labels.text("Name"), field, problem,
			Labels.small(note));
		List<String> drives = browser.roots().stream().filter(r -> r.id().startsWith("dlfs:")).map(Root::name).toList();
		while (Dialogs.form(browser, title, form)) {
			String name = field.getText().strip();
			if (name.equals(current)) return;
			String why = places.driveNameProblem(name);
			if (why == null && drives.contains(name)) why = "That drive already exists.";
			if (why == null) {
				named.accept(name);
				return;
			}
			flag(problem, why, field);
		}
	}

	/** A folder change, saved and applied: the sidebar reads the places again and opens {@code open}, if given. */
	private void change(Step step, String toast, String open) {
		run(step, () -> {
			if (open == null) browser.refresh(); else browser.refreshTo(open);
			browser.sidebarToast(toast);
		}, false);
	}

	/**
	 * Runs {@code work} off the event thread, reads the saved folders again,
	 * then does {@code then} on it; a failure is reported unless {@code quiet}.
	 */
	private void run(Step work, Runnable then, boolean quiet) {
		Thread.ofVirtual().start(() -> {
			try {
				work.run(places);
				Map<String, Boolean> now = places.savedFolders();
				SwingUtilities.invokeLater(() -> {
					saved = now;
					then.run();
				});
			} catch (Exception e) {
				if (!quiet) SwingUtilities.invokeLater(() -> Dialogs.warn(browser, "Couldn't change storage", Labels.text(reason(e))));
			}
		});
	}

	private static void flag(JLabel problem, String why, JTextField field) {
		problem.setText(why);
		problem.setVisible(true);
		Fields.flag(field);
	}

	private static JPanel column(java.awt.Component... parts) {
		JPanel p = new JPanel(new MigLayout("insets 0, wrap 1, gapy 6, fillx", "[grow,fill]"));
		p.setOpaque(false);
		for (java.awt.Component c : parts) p.add(c);
		return p;
	}

	private static String reason(Throwable error) {
		return tau.ui.Problems.fileLine(error);
	}

	private interface Step { void run(Places places) throws Exception; }
}
