package tau.ui.skills;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import javax.swing.Icon;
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
import tau.ui.components.Card;
import tau.ui.components.Disclosure;
import tau.ui.components.IdentityMark;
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
			List<SkillIndex.Finder> users) {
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

		/** Asks the owner before the note that keeps a skill off is taken away with what somebody has written in it since. */
		boolean maySwitchOn(String name, String then);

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
	private final List<SkillIndex.Finder> users;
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
		PageHeader top = new PageHeader("book-open", s.name(), s.path(), true, null);
		add(top);
		boolean off = off(s);
		// Switched off, the page says what the skill is when on: the note in its place says only that it is off.
		SkillCopies.Was was = s.off() ? s.origin().was() : null;
		String description = (was != null) ? was.description() : s.description();
		List<String> granted = (was != null) ? was.tools() : s.tools(), led = (was != null) ? was.children() : s.children();
		JComponent buttons = buttons(s);
		if (buttons != null) add(buttons);
		status.setName("skill-status");
		status.setVisible(false);
		add(status, "hidemode 3");
		String file = (edits != null && edits.own(s.path())) ? edits.file(s.path()) : null;
		if (file != null) say("Read at each start from " + file + ". Change it there.", false);
		JComponent stands = stands(s);
		if (stands != null) add(stands);
		int leads = led.size();
		add(summary(state(s),
			new StatTile("wrench", Tone.MUTED, "Tools", number(granted.size()), granted.isEmpty() ? "It brings none" : "Once it is loaded"),
			new StatTile("book-open", Tone.MUTED, "Leads to", number(leads), (leads == 0) ? "Nothing further" : "More, once loaded")));
		if (s.origin() != null && s.origin().changed() && edits != null) add(moved(s.origin().path()));
		about = new Section("What it is for", "Its description: the one line the assistant sees before "
			+ "loading the skill.", -1);
		boolean described = description != null && !description.isBlank();
		if (described) about.row(off ? new SelectableText(description).muted() : new SelectableText(description));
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
					instructions(s, body::setText);
				}
			});
			instructions.row(fold);
			add(instructions);
		}

		Section grants = new Section("Tools it grants", "Operations the assistant can call once the skill is loaded, "
			+ "and not before.", granted.size());
		if (granted.isEmpty()) grants.note(gone(s) ? "Not known: the skill has gone." : "None: it teaches judgement and has no tools of its own.");
		for (String tool : granted) grants.row(tool(tool, tools.get(tool)));
		add(grants);
		if (users != null || s.shadowed()) {
			List<SkillIndex.Finder> who = (users == null) ? List.of() : users;
			Section agents = new Section(s.off() ? "Agents told it is off" : "Agents that can find it", "Your agents whose skill libraries lead "
				+ (s.off() ? "to the note that it is off." : "to this skill.") + " One given the skill directly in its configuration is not counted.",
				who.size());
			if (who.isEmpty()) agents.note(!s.shadowed() ? "None of your agents, through their libraries." : switch (why(s)) {
				case OFF -> "None: they are told that it is switched off.";
				case COPY -> "None: they find your copy.";
				case NAME -> "None: a skill of the same name is found in its place.";
			});
			for (SkillIndex.Finder agent : who) {
				JComponent row = named(IdentityMark.icon(agent.did(), 14), agent.name(), null, null);
				row.setName("agent-" + agent.name());
				agents.row(row);
			}
			add(agents);
		}

		Section more = new Section("What it leads to", "Skills and directories the assistant can see only once this "
			+ "one is loaded.", leads);
		if (led.isEmpty()) more.note(gone(s) ? "Not known: the skill has gone." : "Nothing further.");
		else if (node.children().isEmpty()) {
			// Not in use, or a route that has come back to this skill: named, with nothing to open here.
			for (String child : led) more.row(named(muted("book-open"), childName(child), null, child));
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
			+ "name wins, and a later one of the same name is not used.", node.children().size());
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

	/** Whether the skill this page is about is switched off, whether this is the note that says so or the skill it stands in place of. */
	static boolean off(SkillIndex.Skill s) {
		return s.off() || (s.shadowed() && why(s) == SkillIndex.Why.OFF);
	}

	/** Whether what is switched off is no longer anywhere to describe. */
	private static boolean gone(SkillIndex.Skill s) {
		return s.off() && s.origin().was() == null;
	}

	/** Why a shadowed skill is not the one found. */
	private static SkillIndex.Why why(SkillIndex.Skill s) {
		return (s.instead() == null) ? SkillIndex.Why.NAME : s.instead().why();
	}

	/** The tile that says how the skill stands. */
	private static StatTile state(SkillIndex.Skill s) {
		if (off(s)) return new StatTile("ban", Tone.WARNING, "State", "Switched off", "Agents are told so");
		if (!s.shadowed()) return new StatTile("circle-check", Tone.SUCCESS, "State", "Available", "Agents can load it");
		return new StatTile("layers", Tone.WARNING, "State", "Not in use",
			(why(s) == SkillIndex.Why.COPY) ? "Your copy is used" : "Another is used");
	}

	/** What the owner can do with the skill, in a line under its name; null when there is nothing. */
	private JComponent buttons(SkillIndex.Skill s) {
		boolean own = edits != null && edits.own(s.path());
		// A skill read from a file at each start is changed in that file: a change made here would be undone.
		if (edits == null || (own && edits.file(s.path()) != null)) return null;
		JPanel p = new JPanel(new MigLayout("insets 0, gapx 8", "", ""));
		p.setOpaque(false);
		String found = (s.instead() == null) ? null : s.instead().path();
		if (off(s)) {
			p.add(button("Switch on", "circle-check", "switch-on-skill", "Let your agents find this skill again",
				() -> switchOn(s.off() ? s.path() : found)));
			return p;
		}
		if (s.shadowed() && why(s) == SkillIndex.Why.COPY) {
			p.add(button("Open my copy", "book-open", "open-copy", "Your copy, which your agents use", () -> openInUse(found)));
			return p;
		}
		if (found != null) p.add(button("Open the one in use", "book-open", "open-in-use", found, () -> openInUse(found)));
		else if (!s.shadowed()) {
			p.add(button("Switch off", "ban", "switch-off-skill", own ? "Tell your agents not to use it. Its text is kept for when you switch it on"
				: "Tell your agents not to use it", this::switchOff));
		}
		// The owner's library holds one skill of a name: with theirs already there, a copy would have nowhere to go.
		if (own || found == null || !edits.own(found)) {
			JButton change = Buttons.withIcon(Buttons.action(own ? "Edit" : "Copy to edit"), own ? "file-text" : "copy",
				own ? this::edit : this::copy);
			change.setName("edit-skill");
			this.change = change;
			change.setToolTipText(own ? "Change what this skill says"
				: "Make a copy in Your skills, which the assistant uses in place of this one, and change that");
			p.add(change);
		}
		if (own) {
			p.add(button(s.origin() == null ? "Delete…" : "Delete my copy…", "trash-2", "delete-skill",
				s.origin() == null ? "Delete this skill of yours" : "Delete your copy, so the original is used again", this::remove));
		}
		if (s.shadowed()) return p;
		JPanel both = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 6", "[grow,fill]", ""));
		both.setOpaque(false);
		both.add(p);
		both.add(new SelectableText("Switch off is for every agent that uses Your skills. A chat that has already loaded it keeps it.")
			.muted().small(), "wmin 0");
		return both;
	}

	/** Opens the skill found in place of this one. */
	private void openInUse(String path) {
		if (!edits.open(path)) say("It isn't among the skills found now. It is kept at " + path + ".", false);
	}

	/** What this skill has to do with another of its name, in a sentence or two; null when it has nothing to. */
	private JComponent stands(SkillIndex.Skill s) {
		if (off(s)) {
			String more = !s.off() ? "" : gone(s) ? " The skill itself has gone, so only the note that it is off is left."
				: s.origin().was().kept() ? " Your text is kept, and comes back when you switch it on." : "";
			return remark("Switched off for your agents. A chat that has already loaded it keeps it." + more, null);
		}
		if (s.shadowed()) {
			return remark(why(s) == SkillIndex.Why.COPY ? "You have your own copy, and your agents use that one."
				: "Another skill has this name, and your agents use that one, because its directory is searched first.", null);
		}
		// A copy whose original has changed says so at more length.
		if (s.origin() == null || (s.origin().changed() && edits != null)) return null;
		return remark("This is your copy. Your agents use it in place of the original.", (edits == null) ? null : original(s.origin().path()));
	}

	/** A sentence about the skill as a whole, on a card of its own, with a button at its end or none. */
	private static JComponent remark(String words, JButton button) {
		Card c = new Card();
		c.setName("skill-remark");
		c.setLayout(new MigLayout("insets 10 14 10 14, fillx", "[grow,fill]12[]", "[center]"));
		c.add(new SelectableText(words), "wmin 0");
		if (button != null) c.add(button);
		return c;
	}

	private JButton original(String path) {
		return button("See the original", "book-open", "see-original", path, () -> openInUse(path));
	}

	/** Reads the skill's instructions for {@code show}: one switched off shows its own, as they will be when it is on. */
	private void instructions(SkillIndex.Skill s, Consumer<String> show) {
		edits.read(s.path(), (value, error) -> {
			ACell mine = SkillCopies.kept(value);
			if (error != null) show.accept(error);
			else if (!SkillCopies.isOff(value) || mine != null) show.accept(text(mine != null ? mine : value));
			else if (gone(s)) show.accept("The skill has gone.");
			else edits.read(s.origin().path(), (was, failed) -> show.accept((failed != null) ? failed : text(was)));
		});
	}

	/** A skill or directory named by its path alone, in as few words as tell it. */
	private static String childName(String path) {
		String name = SkillTree.directoryName(path);
		return name.equals(path) ? key(path) : name;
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
		p.add(original(original));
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

	/** Puts a note in Your skills in place of this skill, which its agents then find instead. One of the owner's own is kept inside the note. */
	private void switchOff() {
		SkillIndex.Skill s = node.skill();
		String at = s.path();
		if (busy || editing()) return;
		if (edits.own(at)) {
			busy = true;
			edits.read(at, (mine, error) -> {
				if (error != null) ended(error);
				else if (SkillCopies.isOff(mine)) ended("This skill is switched off already.");
				else edits.write(at, mine, SkillCopies.off(key(at), at, mine), this::ended);
			});
			return;
		}
		String name = libraryName(s);
		if (name == null) return;
		busy = true;
		edits.write("w/skills/" + name, null, SkillCopies.off(name, at), error -> {
			ended(error);
			if (error == null && edits.current(this)) edits.show("w/skills/" + name);
		});
	}

	/** Takes away the note at {@code path} that keeps this skill off, and puts back what it keeps of the owner's. */
	private void switchOn(String path) {
		if (busy) return;
		busy = true;
		edits.read(path, (note, error) -> {
			busy = false;
			if (error != null || !SkillCopies.isOff(note)) {
				say((error != null) ? error : "This skill is not switched off now.", true);
				return;
			}
			// A note nobody has added to holds nothing to lose. Anything else goes only on the owner's word.
			if (!SkillCopies.untouched(key(path), note)) {
				List<String> added = SkillCopies.added(note);
				if (!edits.maySwitchOn(node.label(), "The note that keeps it off has been changed since, and those changes go."
					+ (added.isEmpty() ? "" : " So do the skills added inside it: " + String.join(", ", added) + "."))) return;
			}
			ACell mine = SkillCopies.kept(note);
			busy = true;
			Consumer<String> done = refused -> {
				ended(refused);
				if (refused == null && edits.current(this)) edits.show((mine != null || node.skill().origin() == null) ? node.path() : node.skill().origin().path());
			};
			if (mine != null) edits.write(path, note, mine, done);
			else edits.delete(path, note, done);
		});
	}

	/** Deletes this skill of the owner's; one that stood in place of another gives way to it again. */
	private void remove() {
		if (busy || editing()) return;
		SkillCopies.Origin from = node.skill().origin();
		busy = true;
		edits.read(node.path(), (value, error) -> {
			busy = false;
			if (error != null) {
				say(error, true);
				return;
			}
			// It goes only on the owner's word, told of all that goes with it.
			List<String> inside = SkillCopies.inside(value);
			String then = ((from == null) ? "Your agents go on without it, or with the one of the same name they were given, if there is one."
				: "If the skill it stands in place of is still there, your agents use that one again.")
				+ (inside.isEmpty() ? "" : " The skills kept inside it go too: " + String.join(", ", inside) + ".");
			if (!edits.mayDelete(node.label(), then)) return;
			busy = true;
			edits.delete(node.path(), value, refused -> {
				ended(refused);
				if (refused == null && from != null && edits.current(this)) edits.show(from.path());
			});
		});
	}

	/** The last part of {@code path}, which a skill is found by. */
	private static String key(String path) {
		return path.substring(path.lastIndexOf('/') + 1);
	}

	/** The name {@code s} is loaded by, which is the last part of where it is kept, or null, having said so, when the owner's library can't hold it. */
	private String libraryName(SkillIndex.Skill s) {
		String name = key(s.path());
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
		return named(muted("wrench"), (name == null) ? reference : name, does, (name == null) ? null : reference);
	}

	private static Icon muted(String icon) {
		return Lucide.icon(icon, 14, Theme::muted);
	}

	/** One thing named and not opened: its name, a line on it, and its address as the detail. */
	private static JComponent named(Icon icon, String name, String line, String address) {
		JPanel p = new JPanel(new MigLayout("insets 2 0 2 0, fillx, gapy 0", "[]10[grow,fill]12[]", ""));
		p.setOpaque(false);
		p.add(Labels.icon(icon), "aligny top, gaptop 2");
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
			case SKILL -> child.skill().off() || child.skill().shadowed() ? SkillTree.standing(child.skill())
				: firstSentence(child.skill().description());
			case SKILLSET -> child.path();
			case MISSING -> "Not found";
		};
		OpenRow row = new OpenRow(icon, child.label(), about, figures(child),
			child.kind() == SkillTree.Kind.MISSING, () -> open.accept(child));
		String tip = (child.skill() == null) ? null : SkillTree.description(child.skill());
		row.setToolTipText(Labels.tip((tip != null) ? tip : child.path()));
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
