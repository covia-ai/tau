package tau.ui.skills;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;

import net.miginfocom.swing.MigLayout;
import tau.JobList;
import tau.SkillCopies;
import tau.SkillIndex;
import tau.ui.components.Buttons;
import tau.ui.components.Chip;
import tau.ui.components.Disclosure;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.OpenRow;
import tau.ui.components.PageHeader;
import tau.ui.components.Section;
import tau.ui.components.Scrolls;
import tau.ui.components.SelectableText;
import tau.ui.components.StatTile;
import tau.ui.components.Styles;
import tau.ui.components.TextArea;
import tau.ui.components.Theme;
import tau.ui.components.Tone;

/**
 * One place in the skills an agent can discover, as a page: a skill, a
 * directory of skills, or something a skill leads to that was not found. It
 * leads with what the thing is ({@link PageHeader}), sums a skill up in a few
 * figures ({@link StatTile}), then says what it is for, the tools it grants,
 * and what is beneath it as rows that open ({@link Section}, {@link OpenRow}).
 * Drawn from the {@link SkillTree.Node} it is given and nothing else;
 * {@link SkillsScreen} makes another when that changes.
 */
@SuppressWarnings("serial")
final class SkillPage extends JPanel {

	private final List<OpenRow> rows = new ArrayList<>();
	private final PageHeader header;

	/**
	 * {@code node} as a page. {@code tools} is what the venue says of the
	 * tools skills grant, by reference; a press on one of the rows beneath
	 * hands that child to {@code open}.
	 */
	SkillPage(SkillTree.Node node, Map<String, SkillIndex.Tool> tools, Consumer<SkillTree.Node> open) {
		this(node, tools, open, null);
	}

	/** As above, with {@code edits} to read a skill's own text and, where it is the owner's, change it; null for neither. */
	SkillPage(SkillTree.Node node, Map<String, SkillIndex.Tool> tools, Consumer<SkillTree.Node> open, Edits edits) {
		this(node, tools, open, edits, null);
	}

	/** As above, with {@code users}: the owner's agents that can find this skill, or null when that is not known. */
	SkillPage(SkillTree.Node node, Map<String, SkillIndex.Tool> tools, Consumer<SkillTree.Node> open, Edits edits,
			java.util.List<String> users) {
		super(new MigLayout("insets 20 24 24 24, fillx, wrap 1, gapy 14", "[grow,fill]", ""));
		setOpaque(false);
		this.node = node;
		this.edits = edits;
		this.users = users;
		header = switch (node.kind()) {
			case SKILL -> skill(node, tools, open);
			case SKILLSET -> directory(node, open);
			case MISSING -> missing(node);
		};
	}

	/**
	 * Reading and changing a skill where it is kept. Every call is made as
	 * the owner and answers on the event thread; whether a change is allowed
	 * is the venue's to say, and its refusal is what {@code done} is told.
	 */
	interface Edits {
		/** Whether the skill at {@code path} is the owner's own, to change where it is; any other is copied first. */
		boolean own(String path);

		/** The value kept at {@code path}, or null with why it could not be read. */
		void read(String path, java.util.function.BiConsumer<ACell, String> done);

		/**
		 * Puts {@code value} at {@code path} in one write, if what is kept
		 * there is still {@code base} (null: nothing). {@code done} is told
		 * null, or why nothing was written.
		 */
		void write(String path, ACell base, ACell value, Consumer<String> done);

		/** Deletes what is at {@code path}, if it is still {@code base}; {@code done} is told null, or why nothing was deleted. */
		void delete(String path, ACell base, Consumer<String> done);

		/** Asks the owner before a skill of theirs is deleted. */
		boolean mayDelete(String name, String then);

		/** Opens the skill at {@code path} if it is among those shown; false when it isn't. */
		boolean open(String path);

		/** Opens the skill now at {@code path}, once the skills read again hold it. */
		void show(String path);

		/** Makes {@code from}'s page again from what is kept now, if the owner is still on it. */
		void again(SkillPage from);

		/** Whether {@code from} is still the page on view. */
		boolean current(SkillPage from);

		/** The file on this computer the skill at {@code path} is read from at each start, or null. */
		String file(String path);

		/** Asks the owner for a name for a new skill; null when they give none. */
		String askName();
	}

	/** A name the owner's library can hold: lowercase letters, digits and hyphens, 64 at most. */
	private static final java.util.regex.Pattern NAME = java.util.regex.Pattern.compile("(?=.{1,64}$)[a-z0-9]+(-[a-z0-9]+)*");
	private final SkillTree.Node node;
	private final Edits edits;
	private final java.util.List<String> users;
	/** The parts of a skill's page that editing replaces, and the editor while one is open. */
	private Section about;
	private Section instructions;
	private JComponent editor;
	private JButton change;
	private final JLabel status = Labels.small(" ", Styles.MUTED);
	/** The skill's value as last read, which an edit starts from. */
	private ACell kept;

	/** Whether the owner is part-way through changing this skill: the page is then left as it is. */
	boolean editing() {
		return editor != null;
	}

	/** Whether the open editor holds something that has not been saved. */
	boolean dirty() {
		return editor != null && !(what.getText().equals(whatWas) && body.getText().equals(bodyWas));
	}

	private TextArea what;
	private TextArea body;
	private String whatWas;
	private String bodyWas;
	private boolean busy;
	private final List<JButton> waiting = new ArrayList<>();

	/** The path of what this page shows. */
	String path() {
		return node.path();
	}

	private PageHeader skill(SkillTree.Node node, Map<String, SkillIndex.Tool> tools, Consumer<SkillTree.Node> open) {
		SkillIndex.Skill s = node.skill();
		PageHeader top = new PageHeader("book-open", s.name(), s.path(), true, aside(s));
		add(top);
		status.setName("skill-status");
		status.setVisible(false);
		add(status, "hidemode 3");
		String file = (edits != null && edits.own(s.path())) ? edits.file(s.path()) : null;
		if (file != null) say("Read at each start from " + file + ". Change it there.", false);
		int leads = s.children().size();
		add(summary(
			s.off() ? new StatTile("ban", Tone.WARNING, "State", "Switched off", "Agents that look for it are told so")
				: new StatTile(s.shadowed() ? "layers" : "circle-check", s.shadowed() ? Tone.WARNING : Tone.SUCCESS, "State",
					s.shadowed() ? "Shadowed" : "Available", s.shadowed() ? "Another skill has its name"
						: "The assistant can load it"),
			new StatTile("wrench", Tone.MUTED, "Tools", number(s.tools().size()), "It can use them once loaded"),
			new StatTile("book-open", Tone.MUTED, "Leads to", number(leads),
				(leads == 1) ? "more skill, once loaded" : "more skills, once loaded")));
		if (s.shadowed()) {
			add(new SelectableText("An earlier directory has a skill of this name, which the assistant sees in place of "
				+ "this one.").muted().small());
		}
		if (s.origin() != null && s.origin().changed() && edits != null) add(moved(s.origin().path()));
		about = new Section("What it is for", "Its description: the one line the assistant sees before "
			+ "loading the skill.", -1);
		boolean described = s.description() != null && !s.description().isBlank();
		if (described) about.row(new SelectableText(s.description()));
		else about.note("No description.");
		add(about);
		if (edits != null) {
			// The skill's own text is long, so it stays folded, and is read only when someone opens it.
			instructions = new Section("Instructions", "What the assistant reads when it loads the skill.", -1);
			SelectableText body = new SelectableText("").mono().small();
			Disclosure fold = new Disclosure(Labels.small("Show the instructions"), body).compact();
			fold.onToggle(() -> {
				if (fold.isExpanded() && body.getText().isEmpty()) {
					body.setText("Reading…");
					edits.read(s.path(), (value, error) -> body.setText((error != null) ? error : text(value)));
				}
			});
			instructions.row(fold);
			add(instructions);
		}

		Section grants = new Section("Tools it grants", "Operations the assistant can call once the skill is loaded, "
			+ "and not before.", s.tools().size());
		if (s.tools().isEmpty()) grants.note("None: it teaches judgement and has no tools of its own.");
		for (String tool : s.tools()) grants.row(tool(tool, tools.get(tool)));
		add(grants);
		if (users != null || s.shadowed()) {
			java.util.List<String> who = (users == null) ? java.util.List.<String>of() : users;
			Section agents = new Section("Agents that can find it", "Your agents whose skill libraries lead to this skill. One given the skill "
				+ "directly in its configuration is not counted.",
				who.size());
			if (who.isEmpty()) agents.note(s.shadowed() ? "None: a skill of the same name is found in its place."
				: "None of your agents, through their libraries.");
			for (String agent : who) {
				JComponent row = named("bot", agent, null, null);
				row.setName("agent-" + agent);
				agents.row(row);
			}
			add(agents);
		}

		Section more = new Section("What it leads to", "Skills and directories the assistant can see only once this "
			+ "one is loaded.", leads);
		if (s.children().isEmpty()) more.note("Nothing further.");
		else if (node.children().isEmpty()) {
			// Shadowed, or a route that has come back to this skill: named, with nothing to open here.
			for (String child : s.children()) more.row(named("book-open", child, null, child));
		}
		for (SkillTree.Node child : node.children()) more.row(row(child, open));
		add(more);

		return top;
	}

	private PageHeader directory(SkillTree.Node node, Consumer<SkillTree.Node> open) {
		JComponent make = null;
		if (edits != null && edits.own(node.path() + "/")) {
			make = Buttons.withIcon(Buttons.action("New skill…"), "plus", this::create);
			make.setName("new-skill");
		}
		PageHeader top = new PageHeader("library", node.label(), node.path(), true, make);
		add(top);
		status.setName("skill-status");
		status.setVisible(false);
		if (make != null) add(status, "hidemode 3");
		Section skills = new Section("Skills", "The assistant searches its directories in order; the first skill of a "
			+ "name wins, and a later one of the same name is shadowed.", node.children().size());
		if (node.children().isEmpty()) skills.note("None yet.");
		for (SkillTree.Node child : node.children()) skills.row(row(child, open));
		add(skills);
		return top;
	}

	private PageHeader missing(SkillTree.Node node) {
		PageHeader top = new PageHeader("circle-alert", node.path(), "Not found", false, null);
		add(top);
		add(new SelectableText("The assistant could not find or read this skill or directory.").muted().small());
		return top;
	}

	/** What stands at the end of a skill's header: that it is shadowed, and the way to change it. */
	private JComponent aside(SkillIndex.Skill s) {
		JPanel p = new JPanel(new MigLayout("insets 0, gapx 8", "", ""));
		p.setOpaque(false);
		if (s.shadowed()) p.add(new Chip("Shadowed", "layers", Tone.WARNING));
		// A skill read from a file at each start is changed in that file: a change made here would be undone.
		if (edits != null && !(edits.own(s.path()) && edits.file(s.path()) != null)) {
			boolean own = edits.own(s.path());
			if (s.off()) {
				p.add(button("Switch on", "circle-check", "switch-on-skill", "Take your note away, so the original is found again", this::remove));
				return p;
			}
			if (own) p.add(button("Delete…", "trash-2", "delete-skill", "Delete this skill of yours", this::remove));
			else if (!s.shadowed()) p.add(button("Switch off", "ban", "switch-off-skill",
				"Put a note in Your skills in its place, telling your agents not to use it", this::switchOff));
			JButton change = Buttons.withIcon(Buttons.action(own ? "Edit" : "Copy to edit"), own ? "file-text" : "copy",
				own ? this::edit : this::copy);
			change.setName("edit-skill");
			this.change = change;
			change.setToolTipText(own ? "Change what this skill says"
				: "Make a copy in Your skills, which the assistant uses in place of this one, and change that");
			p.add(change);
		}
		return (p.getComponentCount() == 0) ? null : p;
	}

	/** A button that waits while the skill is being edited, since what it does would change or lose what is being typed over. */
	private JButton button(String words, String icon, String name, String tip, Runnable press) {
		JButton b = Buttons.withIcon(Buttons.action(words), icon, press);
		b.setName(name);
		waiting.add(b);
		b.setToolTipText(tip);
		return b;
	}

	/** That the skill this one was copied from is another now, with a way to see it and one to be told no more. */
	private JComponent moved(String original) {
		Section s = new Section("The original has changed", "This is your copy, and your agents go on using it. The skill it was copied from "
			+ "is different now.", -1);
		JPanel p = new JPanel(new MigLayout("insets 0, gapx 8", "", ""));
		p.setOpaque(false);
		p.add(button("See the original", "book-open", "see-original", original, () -> {
			if (!edits.open(original)) say("It isn't among the skills found now. It is kept at " + original + ".", false);
		}));
		p.add(button("Keep mine", "circle-check", "keep-copy", "Say nothing more until the original changes again", () -> {
			if (busy || editing()) return;
			busy = true;
			edits.read(original, (now, error) -> {
				if (error != null) {
					ended(error);
					return;
				}
				edits.read(node.path(), (mine, failed) -> {
					if (failed != null || !(mine instanceof AMap)) ended((failed != null) ? failed : "This skill can't be changed here.");
					else edits.write(node.path(), mine, SkillCopies.of(original, now, mine), this::ended);
				});
			});
		}));
		s.row(p);
		return s;
	}

	/** What was being done has ended: {@code error} says why it wasn't done, or is null. */
	private void ended(String error) {
		busy = false;
		say(error, error != null);
	}

	/** Puts a note in Your skills in place of this skill, which its agents then find instead. */
	private void switchOff() {
		SkillIndex.Skill s = node.skill();
		String name = libraryName(s);
		if (busy || name == null) return;
		busy = true;
		edits.write("w/skills/" + name, null, SkillCopies.off(name, s.path()), error -> {
			ended(error);
			if (error == null && edits.current(this)) edits.show("w/skills/" + name);
		});
	}

	/** Deletes this skill of the owner's; one that stood in place of another gives way to it again. */
	private void remove() {
		if (busy || editing()) return;
		SkillIndex.Skill s = node.skill();
		SkillCopies.Origin from = s.origin();
		busy = true;
		edits.read(node.path(), (value, error) -> {
			busy = false;
			if (error != null) {
				say(error, true);
				return;
			}
			// A note nobody has added to holds nothing to lose. Anything else goes only on the owner's word, told of all that goes with it.
			boolean note = s.off() && value.equals(SkillCopies.off(s.path().substring(s.path().lastIndexOf('/') + 1), from.path()));
			List<String> inside = SkillCopies.inside(value);
			String then = ((from == null) ? "Your agents go on without it, or with the one of the same name they were given, if there is one."
				: "If the skill it stands in place of is still there, your agents use that one again.")
				+ (inside.isEmpty() ? "" : " The skills kept inside it go too: " + String.join(", ", inside) + ".");
			if (!note && !edits.mayDelete(node.label(), then)) return;
			busy = true;
			edits.delete(node.path(), value, refused -> {
				ended(refused);
				if (refused == null && from != null && edits.current(this)) edits.show(from.path());
			});
		});
	}

	/** The name {@code s} is loaded by, which is the last part of where it is kept, or null, having said so, when the owner's library can't hold it. */
	private String libraryName(SkillIndex.Skill s) {
		String name = s.path().substring(s.path().lastIndexOf('/') + 1);
		if (NAME.matcher(name).matches()) return name;
		say("This skill's name can't be used in Your skills. Make a new skill and paste its text.", true);
		return null;
	}

	/** The instructions a skill's value holds, or what it points at when they are kept elsewhere. */
	static String text(ACell value) {
		ACell content = RT.getIn(value, "content");
		if (RT.getIn(content, "inline") instanceof AString inline) return inline.toString();
		if (content instanceof AString ref) return "Kept at " + ref;
		if (value instanceof AString ref) return "Kept at " + ref;
		return "This skill has no instructions of its own.";
	}

	private void say(String text, boolean error) {
		status.setText((text == null || text.isBlank()) ? " " : text);
		status.setVisible(text != null && !text.isBlank());
		Styles.classes(status, Styles.SMALL, error ? Styles.ERROR : Styles.MUTED);
	}

	/** Opens the editor on the skill as it is kept now. */
	private void edit() {
		if (editing() || busy) return;
		busy = true;
		change.setEnabled(false);
		say("Reading…", false);
		edits.read(node.path(), (value, error) -> {
			busy = false;
			if (error != null || !(value instanceof AMap)) {
				change.setEnabled(true);
				say((error != null) ? error : "This skill is kept elsewhere and can't be changed here.", true);
				return;
			}
			say(null, false);
			open(value);
		});
	}

	@SuppressWarnings("unchecked")
	private void open(ACell value) {
		kept = value;
		AMap<AString, ACell> map = (AMap<AString, ACell>) value;
		boolean inline = RT.getIn(value, "content", "inline") instanceof AString
			|| RT.getIn(value, "content") == null;
		what = new TextArea(3, 40);
		what.setName("edit-description");
		what.setLineWrap(true);
		what.setWrapStyleWord(true);
		what.setText(RT.getIn(value, "description") instanceof AString d ? d.toString() : "");
		body = new TextArea(18, 40);
		body.setName("edit-instructions");
		body.setLineWrap(true);
		body.setWrapStyleWord(true);
		body.setText(inline && RT.getIn(value, "content", "inline") instanceof AString t ? t.toString() : "");
		body.setEditable(inline);
		whatWas = what.getText();
		bodyWas = body.getText();

		Section form = new Section("Editing " + node.label(), null, -1);
		form.row(Labels.small("What it is for: one line the assistant sees before loading it", Styles.MUTED));
		form.row(Scrolls.vertical(what));
		form.row(Labels.small(inline ? "Instructions: what the assistant reads when it loads the skill"
			: "Its instructions are kept elsewhere and can't be changed here", Styles.MUTED));
		if (inline) form.row(Scrolls.vertical(body));
		JButton save = Buttons.primary("Save");
		save.setName("save-skill");
		JButton cancel = Buttons.secondary("Cancel");
		cancel.setName("cancel-edit");
		JPanel buttons = new JPanel(new MigLayout("insets 4 0 0 0, gapx 8", "[][]16[grow,fill]", ""));
		buttons.setOpaque(false);
		buttons.add(save);
		buttons.add(cancel);
		buttons.add(status, "wmin 0");
		form.row(buttons);
		cancel.addActionListener(e -> close());
		save.addActionListener(e -> {
			// One line: it is what the assistant sees in a list of skills.
			AMap<AString, ACell> next = map.assoc(Strings.create("description"),
				Strings.create(what.getText().strip().replaceAll("\\s*\\R\\s*", " ")));
			if (inline) {
				AMap<AString, ACell> content = (RT.getIn(value, "content") instanceof AMap<?, ?> c)
					? (AMap<AString, ACell>) c : Maps.of("contentType", "text/markdown");
				next = next.assoc(Strings.create("content"), content.assoc(Strings.create("inline"), Strings.create(body.getText())));
			}
			if (next.equals(kept)) {
				close();
				return;
			}
			save.setEnabled(false);
			cancel.setEnabled(false);
			say("Saving…", false);
			// One write of the whole skill: it is all saved or none of it, and the page then follows the value.
			edits.write(node.path(), kept, next, error -> {
				save.setEnabled(true);
				cancel.setEnabled(true);
				if (error != null) say(error, true);
				else close();
			});
		});
		editor = form;
		for (JButton b : waiting) b.setEnabled(false);
		int at = getComponentZOrder(about);
		remove(about);
		if (instructions != null) remove(instructions);
		add(form, at);
		revalidate();
		repaint();
		what.requestFocusInWindow();
	}

	/** Leaves the editor: the page is made again from what is kept now, so it shows no more than the venue holds. */
	private void close() {
		if (editor == null) return;
		remove(editor);
		editor = null;
		revalidate();
		repaint();
		edits.again(this);
	}

	/** Copies a skill the owner cannot change into their own skills, where a skill of the same name takes its place. */
	private void copy() {
		SkillIndex.Skill s = node.skill();
		if (busy) return;
		String name = libraryName(s);
		if (name == null) return;
		String to = "w/skills/" + name;
		busy = true;
		change.setEnabled(false);
		say("Copying…", false);
		edits.read(s.path(), (value, error) -> {
			if (error != null || !(value instanceof AMap)) {
				busy = false;
				change.setEnabled(true);
				say((error != null) ? error : "This skill is kept elsewhere and can't be copied from here.", true);
				return;
			}
			edits.write(to, null, SkillCopies.of(s.path(), value, value), refused -> {
				busy = false;
				change.setEnabled(true);
				if (refused != null) say(refused, true);
				else {
					say("Copied to Your skills as " + name + ".", false);
					if (edits.current(this)) edits.show(to);
				}
			});
		});
	}

	/** Makes a new, empty skill of the owner's and shows it. */
	private void create() {
		String name = edits.askName();
		if (name == null) return;
		if (!NAME.matcher(name).matches()) {
			say("A skill's name is lowercase letters, digits and hyphens, such as weekly-report.", true);
			return;
		}
		String to = node.path() + "/" + name;
		ACell value = Maps.of("name", name, "description", "",
			"content", Maps.of("contentType", "text/markdown", "inline", ""));
		say("Making " + name + "…", false);
		edits.write(to, null, value, refused -> {
			if (refused != null) say(refused, true);
			else {
				say(null, false);
				if (edits.current(this)) edits.show(to);
			}
		});
	}

	/** The figures that say what this is at a glance, side by side. */
	private static JComponent summary(StatTile... tiles) {
		return StatTile.row(tiles);
	}

	private static String number(int n) {
		return (n == 0) ? "None" : Integer.toString(n);
	}

	/** A tool by the name the venue gives it, what it does, and its reference as the detail. */
	private static JComponent tool(String reference, SkillIndex.Tool known) {
		String name = (known == null || known.name() == null || known.name().isBlank()) ? null
			: JobList.onScreen(known.name());
		String does = (known == null) ? null : known.description();
		return named("wrench", (name == null) ? reference : name, does, (name == null) ? null : reference);
	}

	/** One thing named and not opened: its name, a line on it, and its address as the detail. */
	private static JComponent named(String icon, String name, String line, String address) {
		JPanel p = new JPanel(new MigLayout("insets 2 0 2 0, fillx, gapy 0", "[]10[grow,fill]12[]", ""));
		p.setOpaque(false);
		p.add(Labels.icon(Lucide.icon(icon, 14, Theme::muted)), "aligny top, gaptop 2");
		p.add(Labels.plain(Labels.text(name)), "wmin 0");
		if (address != null && !address.equals(name)) p.add(new SelectableText(address).mono().muted().small(), "aligny top");
		if (line != null && !line.isBlank()) {
			p.add(new SelectableText(line.strip()).muted().small(), "newline, skip 1, spanx 2, growx, wmin 0");
		}
		return p;
	}

	/** One thing beneath this one, as a row that opens it. */
	private OpenRow row(SkillTree.Node child, Consumer<SkillTree.Node> open) {
		String icon = switch (child.kind()) {
			case SKILL -> "book-open";
			case SKILLSET -> "library";
			case MISSING -> "circle-alert";
		};
		String about = switch (child.kind()) {
			case SKILL -> child.skill().off() ? "Switched off" : child.skill().shadowed() ? "Shadowed by an earlier skill of this name"
				: firstSentence(child.skill().description());
			case SKILLSET -> child.path();
			case MISSING -> "Not found";
		};
		OpenRow row = new OpenRow(icon, child.label(), about, figures(child),
			child.kind() == SkillTree.Kind.MISSING, () -> open.accept(child));
		row.setToolTipText(Labels.tip(child.kind() == SkillTree.Kind.SKILL && child.skill().description() != null
			? child.skill().description() : child.path()));
		rows.add(row);
		return row;
	}

	/** What a child holds, in a few words: its own tools and how many skills are beneath it. */
	private static String figures(SkillTree.Node child) {
		if (child.kind() == SkillTree.Kind.MISSING) return null;
		List<String> out = new ArrayList<>();
		int tools = (child.skill() != null) ? child.skill().tools().size() : 0;
		int beneath = child.children().size();
		if (tools > 0) out.add(tools == 1 ? "1 tool" : tools + " tools");
		if (beneath > 0) out.add(beneath == 1 ? "1 skill" : beneath + " skills");
		return out.isEmpty() ? null : String.join("  ·  ", out);
	}

	/** The opening sentence of a description: what the skill is for, without when to load it. */
	static String firstSentence(String description) {
		if (description == null) return "";
		String text = description.replace('\n', ' ').strip();
		int end = text.indexOf(". ");
		return (end < 0) ? text : text.substring(0, end + 1);
	}

	/** The name at the top of the page: for tests. */
	String title() {
		return header.title();
	}

	/** The rows that open what is beneath this page, in order: for tests. */
	List<OpenRow> rows() {
		return List.copyOf(rows);
	}
}
