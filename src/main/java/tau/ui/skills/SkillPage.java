package tau.ui.skills;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import javax.swing.JComponent;
import javax.swing.JPanel;

import net.miginfocom.swing.MigLayout;
import tau.JobList;
import tau.SkillIndex;
import tau.ui.components.Chip;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.OpenRow;
import tau.ui.components.PageHeader;
import tau.ui.components.Section;
import tau.ui.components.SelectableText;
import tau.ui.components.StatTile;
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
		super(new MigLayout("insets 20 24 24 24, fillx, wrap 1, gapy 14", "[grow,fill]", ""));
		setOpaque(false);
		header = switch (node.kind()) {
			case SKILL -> skill(node, tools, open);
			case SKILLSET -> directory(node, open);
			case MISSING -> missing(node);
		};
	}

	private PageHeader skill(SkillTree.Node node, Map<String, SkillIndex.Tool> tools, Consumer<SkillTree.Node> open) {
		SkillIndex.Skill s = node.skill();
		PageHeader top = new PageHeader("book-open", s.name(), s.path(), true,
			s.shadowed() ? new Chip("Shadowed", "layers", Tone.WARNING) : null);
		add(top);
		int leads = s.children().size();
		add(summary(
			new StatTile(s.shadowed() ? "layers" : "circle-check", s.shadowed() ? Tone.WARNING : Tone.SUCCESS, "State",
				s.shadowed() ? "Shadowed" : "Available", s.shadowed() ? "Another skill has its name"
					: "The assistant can load it"),
			new StatTile("wrench", Tone.MUTED, "Tools", number(s.tools().size()), "It can use them once loaded"),
			new StatTile("book-open", Tone.MUTED, "Leads to", number(leads),
				(leads == 1) ? "more skill, once loaded" : "more skills, once loaded")));
		if (s.shadowed()) {
			add(new SelectableText("An earlier directory has a skill of this name, which the assistant sees in place of "
				+ "this one.").muted().small());
		}
		Section about = new Section("What it is for", "Its description: the one line the assistant sees before "
			+ "loading the skill.", -1);
		boolean described = s.description() != null && !s.description().isBlank();
		if (described) about.row(new SelectableText(s.description()));
		else about.note("No description.");
		add(about);

		Section grants = new Section("Tools it grants", "Operations the assistant can call once the skill is loaded, "
			+ "and not before.", s.tools().size());
		if (s.tools().isEmpty()) grants.note("None: it teaches judgement and has no tools of its own.");
		for (String tool : s.tools()) grants.row(tool(tool, tools.get(tool)));
		add(grants);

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
		PageHeader top = new PageHeader("library", node.label(), node.path(), true, null);
		add(top);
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

	/** The figures that say what this is at a glance, side by side. */
	private static JComponent summary(JComponent... tiles) {
		JPanel p = new JPanel(new MigLayout("insets 0, fillx, gapx 12", "[grow,fill,sg]".repeat(tiles.length), ""));
		p.setOpaque(false);
		for (JComponent t : tiles) p.add(t, "wmin 0");
		return p;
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
			case SKILL -> child.skill().shadowed() ? "Shadowed by an earlier skill of this name"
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
