package tau.ui.inspect;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JPanel;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.api.Fields;
import net.miginfocom.swing.MigLayout;
import tau.chat.ChatSession;
import tau.chat.SetupDefaults.Part;
import tau.ui.components.Dialogs;
import tau.ui.components.Labels;
import tau.ui.components.Scrolls;
import tau.ui.components.TextArea;

/**
 * Changing the lists an agent is set up with, from its page: its always-on
 * tools, where it finds skills, the skills always loaded, and what it reads in
 * every turn. Each form ends in the change to the agent's configuration, for
 * {@code agent:update} to merge in, or in none when nothing was changed. None
 * of this widens what the agent may do, which is its permissions; but what is
 * in every turn is read for it as its owner, whatever it may read itself.
 */
final class SetupEditor {

	private static final AString K_SKILL = Strings.intern("skill"), K_LABEL = Strings.intern("label"), K_OP = Strings.intern("op");

	private SetupEditor() {
	}

	/** Asks for the tools {@code name} always has, one to a line, and whether it reads the workspace without them. */
	static void tools(JComponent parent, String name, ACell config, Consumer<AMap<AString, ACell>> save) {
		TextArea area = area(lines(RT.getIn(config, Part.TOOLS.key)));
		JCheckBox workspace = new JCheckBox("Read-only workspace access", on(config, Part.WORKSPACE));
		JPanel form = form("Its always-on tools, one to a line, each by its address, such as v/ops/http/get. The fewer there are, the better "
			+ "it chooses among them. What it may do with one is still its permissions.", area);
		form.add(workspace);
		if (Dialogs.form(parent, name + "'s always-on tools", form)) {
			give(tools(config, area.getText(), workspace.isSelected()), save);
		}
	}

	/** Asks where {@code name} finds skills: its libraries in the order it searches them, and any single skills. */
	static void libraries(JComponent parent, String name, ACell config, Consumer<AMap<AString, ACell>> save) {
		TextArea sets = area(lines(RT.getIn(config, Part.LIBRARIES.key))), skills = area(lines(RT.getIn(config, Part.SKILLS.key)));
		JPanel form = form("The libraries it searches for skills, one to a line, in order: the first skill of a name wins. "
			+ "Without " + ChatSession.USER_SKILLSET + " it doesn't find your own skills.", sets);
		form.add(Labels.small("Single skills it can load besides, one to a line:"));
		form.add(Scrolls.vertical(skills), "wmin 0, hmin 90");
		if (Dialogs.form(parent, name + "'s skill libraries", form)) {
			give(list(config, Part.LIBRARIES.key, sets.getText()).merge(list(config, Part.SKILLS.key, skills.getText())), save);
		}
	}

	/** Asks what {@code name} has in every turn: the skills always loaded, and which of the rest to keep. */
	static void everyTurn(JComponent parent, String name, ACell config, Consumer<AMap<AString, ACell>> save) {
		TextArea skills = area(pinnedSkills(config));
		Map<String, JCheckBox> keep = new LinkedHashMap<>();
		if (Dialogs.form(parent, "What " + name + " has in every turn", everyTurnForm(config, skills, keep))) {
			Set<String> dropped = new LinkedHashSet<>();
			keep.forEach((key, box) -> {
				if (!box.isSelected()) dropped.add(key);
			});
			give(everyTurn(config, skills.getText(), dropped), save);
		}
	}

	/** The form of {@link #everyTurn}: {@code skills}, then a box for each of {@link #others}, put in {@code keep} by its key. */
	static JPanel everyTurnForm(ACell config, TextArea skills, Map<String, JCheckBox> keep) {
		JPanel form = form("The skills always loaded, one to a line, each by its address, such as " + ChatSession.USER_SKILLSET
			+ "/weekly-report. Each takes room in every turn, and is given to it whatever it may read itself. With one of your own, "
			+ "all its chats count as private, so it asks you before it uses a new website or searches.", skills);
		for (Map.Entry<String, String> e : others(config).entrySet()) {
			JCheckBox box = new JCheckBox((String) null, true);
			box.getAccessibleContext().setAccessibleName(e.getValue());
			box.putClientProperty(K_LABEL, e.getValue());
			keep.put(e.getKey(), box);
		}
		if (!keep.isEmpty()) {
			form.add(Labels.small("Also read in every turn. Clear one to leave it out:"));
			for (JCheckBox box : keep.values()) {
				// Its label can be a sentence or more, so it wraps beside the box.
				form.add(box, "split 2, growx 0, aligny top");
				form.add(tau.ui.components.SelectableText.description(String.valueOf(box.getClientProperty(K_LABEL))).small(), "growx, wmin 0, w 420::");
			}
		}
		return form;
	}

	private static void give(AMap<AString, ACell> change, Consumer<AMap<AString, ACell>> save) {
		if (!change.isEmpty()) save.accept(change);
	}

	/** The change that makes the always-on tools those {@code text} lists, and sets the workspace access. */
	static AMap<AString, ACell> tools(ACell config, String text, boolean workspace) {
		AMap<AString, ACell> change = list(config, Part.TOOLS.key, text);
		return (workspace == on(config, Part.WORKSPACE)) ? change : change.assoc(Part.WORKSPACE.key, CVMBool.of(workspace));
	}

	/** The change that makes the list at {@code key} what {@code text} lists. An entry that is no plain address is kept, after the rest. */
	static AMap<AString, ACell> list(ACell config, AString key, String text) {
		ACell now = RT.getIn(config, key);
		if (read(text).equals(lines(now))) return Maps.empty();
		AVector<ACell> next = Vectors.empty();
		for (String line : read(text)) next = next.conj(Strings.create(line));
		for (ACell entry : entries(now)) if (!(entry instanceof AString)) next = next.conj(entry);
		return Maps.of(key, next);
	}

	/**
	 * The change that has the skills {@code text} lists always loaded, and
	 * leaves out the {@code dropped} of {@link #others}. An update merges, so a
	 * pin is taken away by a null, which Covia reads as none.
	 */
	static AMap<AString, ACell> everyTurn(ACell config, String text, Set<String> dropped) {
		List<String> now = pinnedSkills(config), wanted = read(text);
		AMap<AString, ACell> loads = Maps.empty(), change = Maps.empty();
		for (String path : now) if (!wanted.contains(path)) loads = loads.assoc(Strings.create(path), null);
		for (String path : wanted) {
			if (now.contains(path)) continue;
			loads = loads.assoc(Strings.create(path), Maps.of(K_SKILL, CVMBool.TRUE, "budget", 8000L,
				K_LABEL, path.substring(path.lastIndexOf('/') + 1)));
		}
		AVector<ACell> context = Vectors.empty();
		int at = 0;
		for (ACell entry : entries(RT.getIn(config, Part.CONTEXT.key))) if (!dropped.contains(CONTEXT + at++)) context = context.conj(entry);
		if (context.count() != at) change = change.assoc(Part.CONTEXT.key, context);
		for (String key : dropped) if (!key.startsWith(CONTEXT)) loads = loads.assoc(Strings.create(key), null);
		return loads.isEmpty() ? change : change.assoc(Fields.LOADS, loads);
	}

	/** What marks an entry of the context list among {@link #others}: no load has such a key. */
	private static final String CONTEXT = "context ";

	/**
	 * What is read in every turn besides skills, by a key for each, against
	 * what to call it. Tau's own context load is left out: it is put back at
	 * each start, since it tells the agent its model and whose it is.
	 */
	static Map<String, String> others(ACell config) {
		Map<String, String> out = new LinkedHashMap<>();
		int at = 0;
		for (ACell entry : entries(RT.getIn(config, Part.CONTEXT.key))) out.put(CONTEXT + at++, called(entry, null));
		AMap<AString, ACell> loads = RT.ensureMap(RT.getIn(config, Fields.LOADS));
		if (loads != null) for (Map.Entry<AString, ACell> e : loads.entrySet()) {
			String key = e.getKey().toString();
			if (e.getValue() == null || skill(e.getValue()) || key.equals(ChatSession.CONTEXT_LOAD_KEY)
				|| e.getKey().equals(tau.OlderInstall.CONTEXT_LOAD_KEY)) continue;
			out.put(key, called(e.getValue(), key));
		}
		return out;
	}

	private static String called(ACell entry, String key) {
		ACell label = RT.getIn(entry, K_LABEL), op = RT.getIn(entry, K_OP);
		return String.valueOf((label != null) ? label : (key != null) ? key : (op != null) ? op : entry);
	}

	/** The addresses of the skills always loaded, as the agent's configuration holds them. */
	static List<String> pinnedSkills(ACell config) {
		List<String> out = new ArrayList<>();
		AMap<AString, ACell> loads = RT.ensureMap(RT.getIn(config, Fields.LOADS));
		if (loads != null) for (Map.Entry<AString, ACell> e : loads.entrySet()) if (skill(e.getValue())) out.add(e.getKey().toString());
		return out;
	}

	private static boolean skill(ACell load) {
		return CVMBool.TRUE.equals(RT.getIn(load, K_SKILL));
	}

	private static boolean on(ACell config, Part part) {
		return CVMBool.TRUE.equals(RT.getIn(config, part.key));
	}

	private static List<ACell> entries(ACell list) {
		List<ACell> out = new ArrayList<>();
		if (list instanceof AVector<?> v) for (long i = 0; i < v.count(); i++) out.add((ACell) v.get(i));
		return out;
	}

	/** The plain addresses in {@code list}. */
	private static List<String> lines(ACell list) {
		return entries(list).stream().filter(AString.class::isInstance).map(Objects::toString).toList();
	}

	/** What {@code text} lists: a line each, without blanks or repeats. */
	private static List<String> read(String text) {
		return text.lines().map(String::strip).filter(l -> !l.isEmpty()).distinct().toList();
	}

	static TextArea area(List<String> lines) {
		TextArea area = new TextArea(Math.max(4, Math.min(10, lines.size() + 2)), 56);
		area.setText(String.join("\n", lines));
		area.setCaretPosition(0);
		return area;
	}

	private static JPanel form(String words, TextArea area) {
		JPanel form = new JPanel(new MigLayout("insets 8, fillx, wrap 1, gapy 6", "[grow,fill]", ""));
		form.setOpaque(false);
		form.add(tau.ui.components.SelectableText.description(words).small(), "wmin 0, w 460::");
		form.add(Scrolls.vertical(area), "wmin 0, hmin 90");
		return form;
	}
}
