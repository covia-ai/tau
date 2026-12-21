package tau.ui.components;

import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;

import tau.JobList;

/** An operation asset as named by the venue and addressed by its full reference. */
public record OperationRef(String name, String path) {
	public String shown() {
		return describe(JobList.onScreen(name));
	}

	/** A job's audit field preserves the logged name alongside the reference. */
	public String recorded() {
		return describe(name);
	}

	private String describe(String label) {
		if (label == null || label.isBlank()) return path;
		return path == null || path.isBlank() || path.equals(name) ? label : label + "  (" + path + ")";
	}

	/** Copy just the reference for use elsewhere, even when two operations have the same name. */
	public void addCopyTo(JPopupMenu menu, JComponent near) {
		if (path == null || path.isBlank()) return;
		JMenuItem copy = new JMenuItem("Copy operation", Lucide.icon("copy", 14, Theme::muted));
		copy.addActionListener(e -> Clipboard.copy(path, near));
		menu.add(copy);
	}
}
