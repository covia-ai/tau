package tau.ui.skills;

import java.awt.BorderLayout;
import java.awt.Component;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.JTree;
import javax.swing.ToolTipManager;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.UIScale;

import tau.SkillIndex;
import tau.ui.components.Chip;
import tau.ui.components.EmptyState;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.ScreenBar;
import tau.ui.components.Scrolls;
import tau.ui.components.Theme;
import tau.ui.components.Tone;

/**
 * The <b>Skills</b> screen: the skills the assistant can discover, as an
 * expandable tree — each skillset it searches at the root, the skills in it,
 * and under each skill what it leads to ({@link SkillTree}) — beside a
 * {@link SkillPage} for whatever is selected. Directories, skills not in use
 * and anything the index could not read are muted in the tree. The screen
 * is a {@link tau.ui.nav.NavPage}: each level of the tree down to what is
 * selected is a step, so it has an address and a breadcrumb.
 *
 * <p>Dumb: it shows the index it is given, which the app reads again on every
 * visit and whenever the skills may have changed. An index that says what the
 * last did changes nothing; another keeps what was expanded and selected, by
 * path.
 */
@SuppressWarnings("serial")
public final class SkillsScreen extends JPanel implements tau.ui.nav.NavPage {

	private static final int TREE_WIDTH = 340;

	private final ScreenBar header = new ScreenBar();
	/** Whose skills these are. */
	private final Chip agent = new Chip(" ");
	private final DefaultMutableTreeNode root = new DefaultMutableTreeNode();
	private final Map<String, DefaultMutableTreeNode> byPath = new HashMap<>();
	private final DefaultTreeModel model = new DefaultTreeModel(root);
	private final JTree tree = new JTree(model) {
		/** As wide as its side of the screen: a long name is cut at the edge, where otherwise choosing it would push every other name out of view. */
		@Override
		public boolean getScrollableTracksViewportWidth() {
			return true;
		}

		@Override
		public void scrollRectToVisible(java.awt.Rectangle r) {
			super.scrollRectToVisible(new java.awt.Rectangle(0, r.y, 1, r.height));
		}
	};
	private final JPanel detail = new JPanel(new BorderLayout());
	/** The page of what is selected, or null. */
	private SkillPage page;
	/** What the venue says of each tool a skill grants, by its reference. */
	private Map<String, SkillIndex.Tool> tools = Map.of();
	private Map<String, List<SkillIndex.Finder>> users = Map.of();
	/** Whether the selection is moving under the keys, as against the pointer or a link; a test says so itself. */
	java.util.function.BooleanSupplier byKeys = () -> java.awt.EventQueue.getCurrentEvent() instanceof java.awt.event.KeyEvent;
	private boolean shown;
	/** Whether the tree is being rebuilt, when what is selected goes and comes back without the owner moving. */
	private boolean rebuilding;
	/** A path asked for before the tree held it; shown once it does. */
	private String pendingReveal;

	public SkillsScreen() {
		super(new BorderLayout());
		agent.setToolTipText("These are the skills of the agent you are talking to. Another agent's may differ");
		agent.setVisible(false);
		header.detail(agent);
		add(header, BorderLayout.NORTH);

		tree.getAccessibleContext().setAccessibleName("Skills");
		tree.setRootVisible(false);
		tree.setShowsRootHandles(true);
		tree.setCellRenderer(new Renderer());
		tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
		tree.putClientProperty(FlatClientProperties.TREE_WIDE_SELECTION, true);
		tree.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));
		tree.addTreeSelectionListener(e -> {
			if (!showSelected()) return; // the owner stayed with what they were typing
			if (rebuilding) return; // put back after a rebuild: the owner went nowhere
			pendingReveal = null; // the owner has chosen something else
			// A skill opened with the pointer or from a row is a step in the window's history. Moving the
			// selection with the keys is looking down a list: the path along the top follows, with no step.
			if (byKeys.getAsBoolean()) tau.ui.nav.Navigator.settled(this);
			else tau.ui.nav.Navigator.moved(this);
		});
		ToolTipManager.sharedInstance().registerComponent(tree);

		detail.setOpaque(false);
		JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, Scrolls.vertical(tree), detail);
		split.setBorder(null);
		split.setContinuousLayout(true);
		split.setResizeWeight(0.0);
		split.setDividerLocation(UIScale.scale(TREE_WIDTH));
		boolean[] dragged = { false };
		split.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, e -> {
			if (java.awt.EventQueue.getCurrentEvent() instanceof java.awt.event.InputEvent) dragged[0] = true;
		});
		split.addComponentListener(new java.awt.event.ComponentAdapter() {
			/** A small window squeezes the list, and nothing widens it again with the window but this. One its owner moved, by mouse or keys, stays as they left it. */
			@Override
			public void componentResized(java.awt.event.ComponentEvent e) {
				if (!dragged[0]) split.setDividerLocation(Math.min(UIScale.scale(TREE_WIDTH), split.getMaximumDividerLocation()));
			}
		});
		add(split, BorderLayout.CENTER);
		showSelected();
	}

	/** What the tree was last built from: the agent's name, its skillsets and the index. */
	private List<Object> last;

	/**
	 * Replace the tree with {@code agentName}'s discoverable skills: its
	 * {@code skillsets} (the roots, in search order) over {@code index}.
	 * Nothing is rebuilt when all three are as they were last time.
	 */
	public void setSkills(String agentName, List<String> skillsets, List<SkillIndex.Skill> index) {
		setSkills(agentName, skillsets, index, Map.of());
	}

	/** As {@link #setSkills(String, List, List)}, with what the venue says of the {@code tools} the skills grant. */
	public void setSkills(String agentName, List<String> skillsets, List<SkillIndex.Skill> index,
			Map<String, SkillIndex.Tool> tools) {
		setSkills(agentName, skillsets, index, tools, Map.of());
	}

	/** As above, with {@code users}: the owner's agents that can find each skill, by the skill's path. */
	public void setSkills(String agentName, List<String> skillsets, List<SkillIndex.Skill> index,
			Map<String, SkillIndex.Tool> tools, Map<String, List<SkillIndex.Finder>> users) {
		// The screen is read again whenever what it follows changes; most changes leave the skills as they were.
		List<Object> read = java.util.Arrays.asList(agentName, List.copyOf(skillsets), List.copyOf(index), Map.copyOf(tools),
			Map.copyOf(users));
		if (read.equals(last)) return;
		last = read;
		this.tools = Map.copyOf(tools);
		this.users = Map.copyOf(users);
		agent.setText((agentName != null) ? "Skills " + agentName + " can find" : " ");
		agent.setVisible(agentName != null);
		Set<String> expanded = expandedPaths();
		List<String> selected = route();
		rebuilding = true;
		try {
			rebuild(skillsets, index, expanded, selected);
		} finally {
			rebuilding = false;
		}
		// A skill being changed is left as it is while the skills are read again under it: what was typed stays.
		if (page == null || !page.editing()) showSelected();
		// The same place under what may be another name, or the nearest thing left of it: no step.
		tau.ui.nav.Navigator.settled(this);
	}

	private void rebuild(List<String> skillsets, List<SkillIndex.Skill> index, Set<String> expanded, List<String> selected) {
		root.removeAllChildren();
		for (SkillTree.Node n : SkillTree.build(skillsets, index)) root.add(treeNode(n));
		byPath.clear();
		List<DefaultMutableTreeNode> all = new ArrayList<>();
		for (Enumeration<?> e = root.breadthFirstEnumeration(); e.hasMoreElements();) {
			if (e.nextElement() instanceof DefaultMutableTreeNode n && n != root) {
				all.add(n);
				byPath.putIfAbsent(nodeOf(n).path(), n);
			}
		}
		model.reload();
		if (!shown) {
			// First sight: the roots open, so the library is in view at once.
			for (int i = 0; i < root.getChildCount(); i++) tree.expandPath(pathTo((DefaultMutableTreeNode) root.getChildAt(i)));
			shown = true;
		} else {
			for (DefaultMutableTreeNode n : all) {
				if (expanded.contains(nodeOf(n).path())) tree.expandPath(pathTo(n));
			}
		}
		// What was open stays open where it was; if that has gone, the nearest thing above it that is left.
		for (List<String> r = selected; !r.isEmpty(); r = r.subList(0, r.size() - 1)) {
			if (select(at(r))) break;
		}
		if (pendingReveal != null && select(pendingReveal)) pendingReveal = null;
	}

	/**
	 * Brings the skill or directory at {@code path} into view, selected —
	 * now, or as soon as the tree next holds it. The shallowest of several
	 * places it appears is the one shown.
	 */
	public void reveal(String path) {
		if (path == null) return;
		if (select(path)) pendingReveal = null;
		else pendingReveal = path;
	}

	/** Selects and scrolls to the shallowest node at {@code path}, opening the way to it; false when there is none. */
	private boolean select(String path) {
		return select(byPath.get(path));
	}

	private boolean select(DefaultMutableTreeNode n) {
		if (n == null) return false;
		TreePath to = pathTo(n);
		tree.setSelectionPath(to);
		tree.scrollPathToVisible(to);
		return true;
	}

	private static DefaultMutableTreeNode treeNode(SkillTree.Node n) {
		DefaultMutableTreeNode t = new DefaultMutableTreeNode(n, !n.children().isEmpty());
		for (SkillTree.Node c : n.children()) t.add(treeNode(c));
		return t;
	}

	private static SkillTree.Node nodeOf(DefaultMutableTreeNode t) {
		return (SkillTree.Node) t.getUserObject();
	}

	private static TreePath pathTo(DefaultMutableTreeNode n) {
		return new TreePath(n.getPath());
	}

	/** The paths of the nodes open in the tree — by lattice path, so a refresh can reopen them. */
	private Set<String> expandedPaths() {
		Set<String> out = new HashSet<>();
		Enumeration<TreePath> open = tree.getExpandedDescendants(new TreePath(root));
		if (open == null) return out;
		while (open.hasMoreElements()) {
			if (open.nextElement().getLastPathComponent() instanceof DefaultMutableTreeNode n && n != root) {
				out.add(nodeOf(n).path());
			}
		}
		return out;
	}

	/** The tree node selected, or null: for tests, to tell a rebuilt tree from one left alone. */
	Object selectedNode() {
		return tree.getLastSelectedPathComponent();
	}

	String selectedPath() {
		TreePath p = tree.getSelectionPath();
		return (p != null && p.getLastPathComponent() instanceof DefaultMutableTreeNode n && n != root)
			? nodeOf(n).path() : null;
	}

	// ------------------------------------------------------------------
	// The selected node, described
	// ------------------------------------------------------------------

	/** Asks before what the owner typed is thrown away; tests answer for them. */
	java.util.function.Predicate<String> discard = name -> tau.ui.components.Dialogs.confirm(this, "Unsaved changes",
		"Your changes to " + name + " are not saved. Leave without saving them?", "Leave");
	private TreePath pageAt;

	/** Shows the page of what is selected. False when the owner chose to stay with an edit, and the selection was put back. */
	private boolean showSelected() {
		TreePath p = tree.getSelectionPath();
		DefaultMutableTreeNode t = (p != null && p.getLastPathComponent() instanceof DefaultMutableTreeNode n && n != root)
			? n : null;
		if (page != null && page.editing()) {
			if (rebuilding) return true;
			if (t != null && page.path().equals(nodeOf(t).path())) return true;
			if (page.dirty() && !discard.test(page.title())) {
				boolean was = rebuilding;
				rebuilding = true;
				try {
					boolean there = pageAt != null && pageAt.getLastPathComponent() instanceof DefaultMutableTreeNode n
						&& n.getRoot() == root;
					if (there) tree.setSelectionPath(pageAt);
					else select(page.path());
				} finally {
					rebuilding = was;
				}
				return false;
			}
		}
		pageAt = p;
		page = (t == null) ? null : new SkillPage(nodeOf(t), tools, child -> open(t, child), (host == null) ? null : edits,
			users.isEmpty() ? null : users.getOrDefault(nodeOf(t).path(), List.of()));
		JComponent view = (page == null) ? nothing() : Scrolls.vertical(page);
		detail.removeAll();
		detail.add(view, BorderLayout.CENTER);
		detail.revalidate();
		detail.repaint();
		return true;
	}

	/** Opens {@code child} where it sits beneath {@code parent}, so the way back up is the way the owner came. */
	private void open(DefaultMutableTreeNode parent, SkillTree.Node child) {
		for (int i = 0; i < parent.getChildCount(); i++) {
			DefaultMutableTreeNode c = (DefaultMutableTreeNode) parent.getChildAt(i);
			if (nodeOf(c) == child) {
				select(c);
				return;
			}
		}
	}

	/**
	 * Reading and writing skills where they are kept, as the owner. Both
	 * are called off the event thread and may take a moment; a refusal or a
	 * failure is thrown, with words fit to show.
	 */
	public interface Host {
		/** The value at {@code path}, or null when nothing is there. */
		convex.core.data.ACell read(String path) throws Exception;

		/** Puts {@code value} at {@code path} in one write, if what is there is still {@code base} (null: nothing). */
		void write(String path, convex.core.data.ACell base, convex.core.data.ACell value) throws Exception;

		/** Deletes what is at {@code path}, if it is still {@code base}. */
		void delete(String path, convex.core.data.ACell base) throws Exception;

		/** The skills may have changed: read them again. */
		void changed();

		/** The file on this computer the skill at {@code path} is read from at each start, or null when it is kept only in the venue. */
		default String file(String path) {
			return null;
		}
	}

	/** Asks before a skill of the owner's is deleted, saying what follows; tests answer for them. */
	java.util.function.BiPredicate<String, String> delete = (name, then) -> tau.ui.components.Dialogs.confirmDanger(this, "Delete skill",
		tau.ui.components.Dialogs.message("Delete your skill " + name + "?", then + " Its text can't be recovered."), "Delete");
	/** Asks before a note somebody has written in is taken away to switch a skill on; tests answer for them. */
	java.util.function.BiPredicate<String, String> switchOn = (name, then) -> tau.ui.components.Dialogs.confirm(this, "Switch on",
		tau.ui.components.Dialogs.message("Switch on " + name + "?", then), "Switch on");
	private Host host;
	/** For tests: the host's work is done where it is asked for, not on a thread of its own. */
	boolean inline;

	/** Lets the screen show a skill's own text and change the owner's own skills; null (the default) for neither. */
	public void setHost(Host host) {
		this.host = host;
		showSelected();
	}

	private final SkillPage.Edits edits = new SkillPage.Edits() {
		@Override
		public boolean own(String path) {
			// The owner's workspace is theirs to write; whether a write is allowed is still the venue's to say.
			return path.startsWith("w/skills/");
		}

		@Override
		public void read(String path, java.util.function.BiConsumer<convex.core.data.ACell, String> done) {
			Host h = host;
			work(() -> {
				convex.core.data.ACell value = h.read(path);
				if (value == null) throw new IllegalStateException("Nothing is kept at " + path + " now.");
				return value;
			}, done);
		}

		@Override
		public void write(String path, convex.core.data.ACell base, convex.core.data.ACell value,
				java.util.function.Consumer<String> done) {
			Host h = host;
			work(() -> {
				h.write(path, base, value);
				return null;
			}, (nothing, error) -> {
				if (error == null) h.changed();
				done.accept(error);
			});
		}

		@Override
		public void delete(String path, convex.core.data.ACell base, java.util.function.Consumer<String> done) {
			Host h = host;
			work(() -> {
				h.delete(path, base);
				return null;
			}, (nothing, error) -> {
				if (error == null) h.changed();
				done.accept(error);
			});
		}

		@Override
		public boolean mayDelete(String name, String then) {
			return delete.test(name, then);
		}

		@Override
		public boolean maySwitchOn(String name, String then) {
			return switchOn.test(name, then);
		}

		@Override
		public boolean open(String path) {
			return select(path);
		}

		@Override
		public void show(String path) {
			// Not there yet when the skills have still to be read again: it is opened when they are.
			if (!select(path)) pendingReveal = path;
		}

		@Override
		public void again(SkillPage from) {
			if (page != from) return; // the owner has gone elsewhere
			page = null;
			showSelected();
		}

		@Override
		public boolean current(SkillPage from) {
			return page == from;
		}

		@Override
		public String file(String path) {
			Host h = host;
			return (h == null) ? null : h.file(path);
		}

		@Override
		public String askName() {
			String name = tau.ui.components.Dialogs.prompt(SkillsScreen.this, "New skill",
				"A short name for the skill, in lowercase letters, digits and hyphens:", "");
			return (name == null || name.isBlank()) ? null : name.strip();
		}
	};

	private interface Work<T> {
		T run() throws Exception;
	}

	/** Runs {@code work} off the event thread and tells {@code done}, on it, what it gave or why it failed. */
	private <T> void work(Work<T> work, java.util.function.BiConsumer<T, String> done) {
		if (inline) {
			T value = null;
			String error = null;
			try {
				value = work.run();
			} catch (Exception e) {
				error = e.getMessage();
			}
			done.accept(value, error);
			return;
		}
		Thread.ofVirtual().name("tau-skill-edit").start(() -> {
			T value = null;
			String error = null;
			try {
				value = work.run();
			} catch (Exception e) {
				Throwable cause = (e instanceof java.util.concurrent.ExecutionException && e.getCause() != null) ? e.getCause() : e;
				error = (cause.getMessage() == null || cause.getMessage().isBlank()) ? cause.toString() : cause.getMessage();
			}
			T v = value;
			String why = error;
			javax.swing.SwingUtilities.invokeLater(() -> done.accept(v, why));
		});
	}

	/** The page of whatever is selected, or null: for tests. */
	SkillPage page() {
		return page;
	}

	private JComponent nothing() {
		return (root.getChildCount() == 0)
			? new EmptyState("book-open", Tone.MUTED, "No skills to discover",
				"The assistant names no skillsets, so there is nothing for it to discover.").withMark(104).bare()
			: new EmptyState("book-open", Tone.MUTED, "Nothing selected",
				"Choose a skill to see what it does, the tools it grants and what it reveals.").bare();
	}

	// ------------------------------------------------------------------
	// Where this is in the window: each level of the tree down to what is selected, by its lattice path
	// ------------------------------------------------------------------

	/** The lattice paths from a root of the tree down to what is selected; empty when nothing is. */
	private List<String> route() {
		TreePath p = tree.getSelectionPath();
		List<String> out = new ArrayList<>();
		if (p == null) return out;
		for (Object o : p.getPath()) if (o instanceof DefaultMutableTreeNode n && n != root) out.add(nodeOf(n).path());
		return out;
	}

	/** The tree node {@code route} leads to, or null when the tree has none there. */
	private DefaultMutableTreeNode at(List<String> route) {
		DefaultMutableTreeNode n = root;
		for (String step : route) {
			DefaultMutableTreeNode next = null;
			for (int i = 0; i < n.getChildCount() && next == null; i++) {
				DefaultMutableTreeNode c = (DefaultMutableTreeNode) n.getChildAt(i);
				if (nodeOf(c).path().equals(step)) next = c;
			}
			if (next == null) return null;
			n = next;
		}
		return (n == root) ? null : n;
	}

	private final Level top = new Level(List.of());

	@Override
	public String at() {
		return top.at();
	}

	@Override
	public void open(String step) {
		top.open(step);
	}

	@Override
	public String name(String step) {
		return top.name(step);
	}

	@Override
	public tau.ui.nav.NavPage inside(String step) {
		return top.inside(step);
	}

	/** A level of the tree as a page whose steps are what is beneath it: on the way to what is selected, or that itself. */
	private final class Level implements tau.ui.nav.NavPage {
		private final List<String> route;

		Level(List<String> route) {
			this.route = route;
		}

		private List<String> with(String step) {
			List<String> r = new ArrayList<>(route);
			r.add(step);
			return r;
		}

		@Override
		public String at() {
			List<String> selected = route();
			return (selected.size() > route.size() && selected.subList(0, route.size()).equals(route))
				? selected.get(route.size()) : null;
		}

		@Override
		public void open(String step) {
			if (step != null) select(SkillsScreen.this.at(with(step)));
			else if (route.isEmpty()) tree.clearSelection();
			else select(SkillsScreen.this.at(route));
		}

		@Override
		public String name(String step) {
			DefaultMutableTreeNode n = SkillsScreen.this.at(with(step));
			return (n == null) ? step : nodeOf(n).label();
		}

		@Override
		public tau.ui.nav.NavPage inside(String step) {
			return new Level(with(step));
		}
	}

	/** Names alone, no icons; directories, skills not in use and missing reveals muted. */
	private static final class Renderer extends DefaultTreeCellRenderer {
		private final Icon library = Lucide.icon("library", 16, Theme::muted);
		private final Icon skill = Lucide.icon("book-open", 16, Theme::muted);
		// Told apart by more than words, which a long name can push past the edge.
		private final Icon off = Lucide.icon("ban", 16, Theme::muted);
		private final Icon unused = Lucide.icon("layers", 16, Theme::muted);
		private final Icon missing = Lucide.icon("circle-alert", 16, Theme::warning);

		@Override
		public Component getTreeCellRendererComponent(JTree t, Object value, boolean selected, boolean expanded,
				boolean leaf, int row, boolean focus) {
			// Skill names and paths are often an agent's writing: shown literally, never as HTML.
			Labels.plain(this);
			super.getTreeCellRendererComponent(t, value, selected, expanded, leaf, row, focus);
			setIcon(null);
			if (value instanceof DefaultMutableTreeNode n && n.getUserObject() instanceof SkillTree.Node node) {
				// A library, a skill, or a path that didn't resolve, told apart at a glance.
				setIcon(switch (node.kind()) {
					case SKILLSET -> library;
					case SKILL -> SkillPage.off(node.skill()) ? off : node.skill().shadowed() ? unused : skill;
					case MISSING -> missing;
				});
				setIconTextGap(8);
				String standing = (node.kind() == SkillTree.Kind.SKILL) ? SkillTree.standing(node.skill()) : null;
				boolean plain = node.kind() == SkillTree.Kind.SKILL && standing == null;
				setText(plain ? node.label()
					: node.kind() == SkillTree.Kind.SKILLSET ? node.label() + "  ·  " + node.children().size()
					: node.kind() == SkillTree.Kind.MISSING ? node.path() + "  ·  not found"
					: node.label() + "  ·  " + Character.toLowerCase(standing.charAt(0)) + standing.substring(1));
				if (!selected) setForeground(plain ? Theme.foreground() : Theme.muted());
				String about = (node.kind() == SkillTree.Kind.SKILL) ? SkillTree.description(node.skill()) : node.path();
				setToolTipText(Labels.tip((standing == null) ? about : (about == null) ? standing : standing + ". " + about));
			}
			return this;
		}
	}
}
