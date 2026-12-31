package tau.ui.inspect;

import static tau.Tau.APP_NAME;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JRadioButton;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.lang.RT;
import covia.api.Fields;
import com.formdev.flatlaf.util.UIScale;

import net.miginfocom.swing.MigLayout;
import tau.AgentInfo;
import tau.AllowedChange;
import tau.chat.SetupDefaults;
import tau.model.AgentPermissions;
import tau.model.LinkedAgent;
import tau.model.PrivateAgent;
import tau.model.TurnLimit;
import tau.ui.components.Buttons;
import tau.ui.components.Chip;
import tau.ui.components.ClampedText;
import tau.ui.components.Dialogs;
import tau.ui.components.Disclosure;
import tau.ui.components.IconTile;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.PressButton;
import tau.ui.components.Readout;
import tau.ui.components.Reveal;
import tau.ui.components.SelectableText;
import tau.ui.components.SettingCard;
import tau.ui.components.Styles;
import tau.ui.components.Tone;
import tau.ui.components.TwoLines;
import tau.ui.skills.SkillTree;

/**
 * What an agent's page says under its header: a {@link SettingCard} for each
 * thing its owner can make their own (how it works, what it may do, its model,
 * what it always knows, its tools and skills), each with the button that
 * changes it, then a fold with everything technical. A linked agent, which
 * lives elsewhere, has cards for its address, its key and who may message it.
 *
 * <p>The cards use plain words. Where Tau's own setup carries words meant for
 * the agent, or addresses, the card names the thing plainly and the fold has
 * it exactly; what the owner added is shown as it is kept.
 */
final class AgentCards {

	/** What the owner can change from the page, each null where it isn't offered. See {@link AgentInspector#view}. */
	record Actions(BiConsumer<String, String> saveInstructions, AgentInspector.Choice choice, Consumer<AllowedChange> askAgain,
			Consumer<Long> saveLimit, Runnable changeModel, Consumer<SetupDefaults.Part> restore, Consumer<Boolean> searchFreely,
			BiConsumer<ACell, AMap<AString, ACell>> changeSetup) {
		static final Actions NONE = new Actions(null, null, null, null, null, null, null, null);
	}

	/** Something on the page that opens and closes, by a name that is the same in the next reading. */
	record Fold(java.util.function.BooleanSupplier open, Consumer<Boolean> set) {
	}

	/** The foot of the page, and the row that shows a card's list. */
	static final String TECHNICAL = "Technical details", LIST = "the list";
	static final String EDIT = "Edit", CHOOSE = "Choose", CHANGE = "Change", CHANGE_TOOLS = "Change tools", CHANGE_SKILLS = "Change skills",
		REPLACE = "Replace", CHANGE_LIMIT = "Change limit";
	/** How much of the instructions shows before Show more. */
	private static final int LINES = 4;

	private final AgentInfo.Summary a;
	private final String name;
	private final ACell config;
	private final Actions can;
	private final boolean envoy;
	private final JPanel page;
	private final Map<AgentSetting, SettingCard> cards = new EnumMap<>(AgentSetting.class);
	private final Map<String, Fold> folds = new LinkedHashMap<>();
	private Reveal permissionList;
	private JPanel limit;

	/** Puts the cards of {@code a} on {@code page}, a column. */
	AgentCards(JPanel page, AgentInfo.Summary a, Actions can) {
		this.page = page;
		this.a = a;
		this.name = AgentInspector.shownName(a);
		this.config = RT.getIn(AgentInspector.record(a), Fields.CONFIG);
		this.envoy = AgentInfo.envoy(config);
		this.can = can;
	}

	/** The cards of an agent that lives here. */
	AgentCards build() {
		trouble();
		// Only the gods' instructions can't be changed: Tau keeps the whole of their setup.
		boolean kept = can.saveInstructions() == null && !a.standard();
		heading(kept ? "How " + name + " is set up" : "Make " + name + " yours");
		if (kept) {
			page.add(SelectableText.description(name + " is one of " + APP_NAME + "'s own agents, so " + APP_NAME
				+ " looks after its instructions, permissions, model, tools, and skills.").small().unfocusable(), ROW + ", gapbottom 6");
		}
		instructions();
		permissions();
		model();
		knows();
		tools();
		technical();
		return this;
	}

	/** The cards of an agent that lives elsewhere. */
	AgentCards buildLinked(AgentInspector.LinkActions actions) {
		trouble();
		heading("How " + name + " is linked");
		link(actions);
		technical();
		return this;
	}

	private static final String ROW = "growx, wmin 0, w 10::760";

	private void heading(String words) {
		page.add(new SelectableText(words).size(3).unfocusable(), ROW + ", gaptop 14, gapbottom 8");
	}

	private void card(AgentSetting setting, SettingCard card) {
		if (setting != null) cards.put(setting, card);
		page.add(card, ROW + ", gapbottom 10");
	}

	/** What is wrong with it stays in view, above everything. */
	private void trouble() {
		if (a.error() == null && a.unavailable().isEmpty()) return;
		Readout d = flat();
		if (a.error() != null) {
			d.pair("Last error", a.error(), Styles.ERROR).tip("What stopped the agent, as the venue reports it.");
		}
		if (!a.unavailable().isEmpty()) {
			d.section("Unavailable", Styles.ERROR).tip("Configured entries that did not resolve.");
			for (String s : a.unavailable()) d.prose(s);
		}
		page.add(d, ROW + ", gaptop 12");
	}

	// ------------------------------------------------------------------
	// How it works
	// ------------------------------------------------------------------

	private void instructions() {
		SettingCard card = new SettingCard(IconTile.Concept.INSTRUCTIONS, "How " + name + " works",
			"The instructions that open every turn: the agent's identity and role.");
		boolean blank = a.systemPrompt() == null || a.systemPrompt().isBlank();
		if (blank) card.says("It has no instructions yet.");
		else {
			ClampedText text = new ClampedText(new SelectableText(a.systemPrompt().strip()).unfocusable(), LINES);
			folds.put("instructions", new Fold(text::isOpen, open -> {
				if (open != text.isOpen()) text.flip();
			}));
			card.adds(text);
			if (can.saveInstructions() != null) {
				card.note(AgentInspector.ownInstructions(a) ? AgentInspector.OWN_INSTRUCTIONS : AgentInspector.DEFAULT_INSTRUCTIONS);
			}
		}
		if (can.saveInstructions() != null) {
			card.action(EDIT, "Edit how " + name + " works", this::edit);
		}
		card(AgentSetting.INSTRUCTIONS, card);
	}

	private InstructionsEditor editor;
	/** Runs once the editor is closed without a save: the page has gone unread meanwhile. */
	private Runnable closed;
	/** Asks whether to leave unsaved words, by the agent's name. */
	private java.util.function.Predicate<String> leave = n -> true;

	/** Opens the instructions on their own card, to be changed there. */
	void edit() {
		if (editor != null) return;
		editor = new InstructionsEditor(name, a.systemPrompt(), AgentInspector.defaultInstructions(a),
			text -> can.saveInstructions().accept(a.systemPrompt(), text), this::stopEditing, this::close);
		cards.get(AgentSetting.INSTRUCTIONS).edit(editor);
		editor.start();
	}

	/** Whether the instructions are being changed: the page is then left as it is. */
	boolean editing() {
		return editor != null;
	}

	InstructionsEditor editor() {
		return editor;
	}

	void whileEditing(java.util.function.Predicate<String> leave, Runnable closed) {
		this.leave = leave;
		this.closed = closed;
	}

	/** Closes the editor, asking first when there are unsaved words in it; false when the owner stays with them. */
	boolean stopEditing() {
		if (editor == null) return true;
		if (editor.dirty() && !leave.test(name)) return false;
		close();
		return true;
	}

	private void close() {
		if (editor == null) return;
		SettingCard card = cards.get(AgentSetting.INSTRUCTIONS);
		// Nothing has the keyboard just after a question was answered: that is where it goes back to as well.
		java.awt.Component owner = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
		boolean focused = owner == null || javax.swing.SwingUtilities.isDescendingFrom(owner, editor);
		card.edit(null);
		editor = null;
		if (focused) card.buttons().getFirst().requestFocusInWindow();
		if (closed != null) closed.run();
	}

	// ------------------------------------------------------------------
	// What it may do
	// ------------------------------------------------------------------

	private void permissions() {
		boolean wide = AgentInspector.unrestricted(a);
		// An envoy's permissions are its remote agent's terms, set where it was made.
		AgentInspector.Choice choice = envoy ? null : can.choice();
		SettingCard card = new SettingCard(IconTile.Concept.CAPABILITY, "What " + name + " may do",
			"Its permissions, as the venue checks them on every call. Overwrites and deletes that ask you first wait for your "
				+ "approval in the Inbox.");
		Chip reach = new Chip(wide ? "Unrestricted" : "Scoped", wide ? "circle-alert" : "circle-check", wide ? Tone.WARNING : Tone.SUCCESS);
		reach.setToolTipText(AgentInspector.permissionsTip(wide, a.always()));
		card.addsOwn(reach);
		card.says(wide ? "Its deletes and overwrites don't ask you first, scheduled runs included." : "It can do only what is on its list.");
		card.adds(reach(wide));

		String privacy = AgentInspector.privacyLine(a.privacy());
		if (privacy != null) {
			SelectableText line = new SelectableText(privacy).small().unfocusable()
				.tone(a.privacy() == PrivateAgent.State.PRIVATE ? Styles.SUCCESS : Styles.WARNING);
			line.setToolTipText("Made from the private template: it stays on this computer while its permissions are the template's "
				+ "(or fewer) and its model is an Ollama model here.");
			card.adds(line);
		}
		if (AgentInspector.maker(a) != null) card.note(AgentInspector.madeBy(name, AgentInspector.maker(a)));
		if (choice != null && wide && choice.beside() != null) {
			card.adds(new SelectableText("Your connections").small().bold().unfocusable());
			card.note(choice.beside());
		}
		if (envoy) card.note("These are the terms it was made with for the agent it speaks for, so they can't be changed here.");

		permissionList = new Reveal(LIST, permissionList(card, wide, choice));
		fold("permissions", permissionList, "what " + name + " may do");
		card.addsRow(permissionList);

		if (choice != null && choice.rights() != null) {
			Runnable choose = AgentInspector.choosing(card, a, choice);
			if (choose != null) card.action(CHOOSE, "Choose what " + name + " may do", choose);
		}
		card(AgentSetting.PERMISSIONS, card);
	}

	/** How many things it asks about first, web searches among them where it asks about those. */
	private int asks() {
		int n = Boolean.FALSE.equals(a.searchesFreely()) ? 1 : 0;
		if (a.permissions() != null) for (AgentPermissions.Grant p : a.permissions()) if (p.asksFirst() != null) n++;
		return n;
	}

	/** How far its permissions reach, at a glance: how much it does alone, and how much waits for its owner. */
	private JComponent reach(boolean wide) {
		int asks = asks(), alone = 0;
		if (a.permissions() != null) for (AgentPermissions.Grant p : a.permissions()) if (p.asksFirst() == null) alone++;
		List<JComponent> figures = new ArrayList<>(), words = new ArrayList<>();
		// Under the figure where beside it they would be broken into letters.
		TwoLines p = new TwoLines(new MigLayout("insets 6 0 4 0, fillx, gapy 4", "[]8[]6[grow,fill]", "[center]"), width -> {
			int figure = 0;
			for (JComponent f : figures) figure = Math.max(figure, f.getPreferredSize().width);
			return width - figure - UIScale.scale(30) < 7 * words.getFirst().getFontMetrics(words.getFirst().getFont()).charWidth('m');
		}, (layout, two) -> {
			for (JComponent w : words) layout.setComponentConstraints(w, (two ? "newline, skip 1, spanx 2, " : "") + "growx, wmin 0, w 10::, wrap");
		});
		if (wide) line(p, figures, words, "circle-alert", Tone.WARNING, "Everything", "you can do, without asking you");
		else line(p, figures, words, "check", alone == 0 ? Tone.MUTED : Tone.SUCCESS, count(alone), "without asking you");
		line(p, figures, words, "hourglass", asks == 0 ? Tone.MUTED : Tone.WARNING, count(asks),
			(asks == 0) ? "waits for you" : (asks == 1 ? "waits" : "wait") + " for your yes in the Inbox");
		return p;
	}

	private static void line(JPanel p, List<JComponent> figures, List<JComponent> texts, String icon, Tone tone, String figure, String words) {
		p.add(Labels.icon(Lucide.icon(icon, 16, tone::colour)));
		figures.add(Labels.lead(figure));
		texts.add(new SelectableText(words).unfocusable());
		p.add(figures.getLast());
		p.add(texts.getLast(), "growx, wmin 0, w 10::, wrap");
	}

	private static String count(int n) {
		return (n == 0) ? "Nothing" : n + (n == 1 ? " thing" : " things");
	}

	/** Every permission, then what is always allowed, what the assistant's set leaves out, and the ways between the sets. */
	private JComponent permissionList(JComponent card, boolean wide, AgentInspector.Choice choice) {
		Listing l = new Listing();
		l.text().section("Without asking you").tip("What it does outright.");
		boolean any = false;
		List<AgentPermissions.Grant> asking = new ArrayList<>();
		if (a.permissions() == null) {
			l.text().prose(AgentPermissions.UNRESTRICTED_WORDS);
			any = true;
		} else for (AgentPermissions.Grant p : a.permissions()) {
			if (p.asksFirst() != null) {
				asking.add(p);
				continue;
			}
			any = true;
			l.text().point(AgentPermissions.UNRESTRICTED_WORDS.equals(p.words()) ? "circle-alert" : "check",
				AgentPermissions.UNRESTRICTED_WORDS.equals(p.words()) ? Tone.WARNING : Tone.SUCCESS, p.words(), null);
		}
		if (!any) l.text().note("Nothing.");
		boolean searchAsks = Boolean.FALSE.equals(a.searchesFreely()), searchesFreely = Boolean.TRUE.equals(a.searchesFreely());
		if (!asking.isEmpty() || searchAsks) {
			l.text().section("Asks you first").tip("What it does only once you have said yes in the Inbox.");
			for (AgentPermissions.Grant p : asking) asks(l.text(), p.words(), p.asksFirst());
			if (searchAsks) {
				asks(l.text(), AgentInspector.SEARCHES, "every search asks");
				if (can.searchFreely() != null) l.button(Buttons.action(AgentInspector.SEARCH_FREELY, () -> {
					if (Dialogs.confirmDanger(card, "Web searches", Dialogs.message("Let " + a.name() + " search without asking?",
						AgentInspector.searchWarning(a.name())), "Let it search")) can.searchFreely().accept(true);
				}), AgentInspector.SEARCH_FREELY);
			}
		}
		if (!a.always().isEmpty() || searchesFreely) {
			l.text().section("Always allowed").tip("What you chose to let it do without waiting for you.");
			if (searchesFreely) {
				l.text().prose(AgentInspector.SEARCHES);
				if (can.searchFreely() != null) l.button(Buttons.action(AgentInspector.ASK_AGAIN, () -> can.searchFreely().accept(false)),
					AgentInspector.ASK_AGAIN + ": " + AgentInspector.SEARCHES);
			}
			for (AllowedChange allowed : a.always()) {
				String what = Character.toUpperCase(allowed.words().charAt(0)) + allowed.words().substring(1);
				l.text().prose(what);
				if (can.askAgain() != null) l.button(Buttons.action(AgentInspector.ASK_AGAIN, () -> can.askAgain().accept(allowed)),
					AgentInspector.ASK_AGAIN + ": " + what);
			}
		}
		if (choice != null && !wide && AgentPermissions.assistantWords(a.permissions().stream().map(AgentPermissions.Grant::sentence).toList())) {
			l.text().section("Doesn't ask first").tip("What it does without waiting for you.");
			for (String s : AgentPermissions.DOES_NOT_ASK) l.text().prose(s);
			l.text().section("Needs an extra grant").tip("What the scoped set doesn't cover: you add the grant, or a god does it.");
			for (String s : AgentPermissions.NEEDS_MORE) l.text().prose(s);
		}
		for (PressButton b : AgentInspector.setActions(card, a, choice)) l.button(b, null);
		return l;
	}

	private static void asks(Readout d, String words, String when) {
		d.point("hourglass", Tone.WARNING, words, Character.toUpperCase(when.charAt(0)) + when.substring(1));
	}

	/** Brings what it may do into view with its list open. */
	boolean revealPermissions() {
		SettingCard card = cards.get(AgentSetting.PERMISSIONS);
		if (card == null) return false;
		permissionList.setOpen(true);
		java.awt.Container top = page.getTopLevelAncestor();
		if (top != null) top.validate();
		if (page.getParent() instanceof javax.swing.JViewport port) {
			int y = Math.min(card.getY(), Math.max(0, page.getHeight() - port.getExtentSize().height));
			port.setViewPosition(new java.awt.Point(0, Math.max(0, y - com.formdev.flatlaf.util.UIScale.scale(8))));
		}
		return true;
	}

	// ------------------------------------------------------------------
	// Its model
	// ------------------------------------------------------------------

	private void model() {
		tau.model.AgentModel uses = a.uses();
		// One that follows its maker names no model itself: what it runs on is the one to show.
		boolean read = uses != null && uses.op() != null;
		SettingCard card = new SettingCard(IconTile.Concept.MODEL, "Model", read ? uses.op() : a.model());
		card.says(read ? tau.model.Providers.shortLabel(uses.op()) : AgentInspector.modelName(a.model()));
		if (uses != null) {
			card.note(uses.sourceWords());
			JPanel key = new JPanel(new MigLayout("insets 0, fillx", "[]6[grow,fill]", "[top]"));
			key.setOpaque(false);
			key.add(Labels.icon(Lucide.icon("key-round", 14, tau.ui.components.Theme::muted)), "gaptop 1");
			SelectableText words = SelectableText.description(keyWords(uses.keyWords())).small().unfocusable();
			key.add(words, "growx, wmin 0, w 10::");
			card.adds(key);
			if (can.changeModel() != null && uses.changeable()) {
				card.action(CHANGE, "Change " + name + "'s model", can.changeModel());
			}
		}
		card(AgentSetting.MODEL, card);
	}

	/** Whose key it is on, as a line of its own: the model's words for it follow a label elsewhere. */
	private static String keyWords(String words) {
		return words.startsWith("None") ? "Key: " + words.substring(0, 1).toLowerCase(java.util.Locale.ROOT) + words.substring(1) : words;
	}

	// ------------------------------------------------------------------
	// What it always knows, and its tools and skills
	// ------------------------------------------------------------------

	/** The lists of its setup are changed here, but not an envoy's, which are its remote agent's terms. */
	private Consumer<AMap<AString, ACell>> change() {
		return (config == null || can.changeSetup() == null || envoy) ? null : next -> can.changeSetup().accept(config, next);
	}

	private void knows() {
		SettingCard card = new SettingCard(IconTile.Concept.KNOWS, "What " + name + " always knows",
			"Context pinned by configuration: read afresh each turn and watched for change, so the agent always has it without "
				+ "loading anything.");
		Readout d = flat();
		for (String s : contextWords()) d.point("check", Tone.MUTED, s, null);
		for (AgentInfo.Pin pin : a.pins()) d.point("check", Tone.MUTED, pinWords(pin), null);
		if (a.context().isEmpty() && a.pins().isEmpty()) card.says("Nothing pinned.");
		else {
			card.note("In every turn, without loading anything:");
			card.adds(d);
		}
		changed(card, AgentSetting.KNOWS);
		Consumer<AMap<AString, ACell>> change = change();
		if (change != null) card.action(CHANGE, "Change what " + name + " always knows", () -> SetupEditor.everyTurn(card, name, config, change));
		else if (envoy) card.note(ENVOY_SETUP);
		card(AgentSetting.KNOWS, card);
	}

	private static final String ENVOY_SETUP = "Part of what makes it an envoy, so it can't be changed here.";

	/** Each entry of its context, Tau's own in plain words and any other as it is kept. */
	private List<String> contextWords() {
		List<String> out = new ArrayList<>();
		AVector<ACell> kept = RT.ensureVector(RT.getIn(config, SetupDefaults.Part.CONTEXT.key));
		for (int i = 0; i < a.context().size(); i++) {
			String plain = (kept != null && kept.count() == a.context().size()) ? SetupDefaults.plainContext(kept.get(i)) : null;
			out.add((plain != null) ? plain : a.context().get(i));
		}
		return out;
	}

	private static String pinWords(AgentInfo.Pin pin) {
		String plain = SetupDefaults.plainLoad(pin.ref());
		if (plain != null) return plain;
		String called = (pin.label() != null) ? pin.label() : pin.ref();
		return "skill".equals(pin.kind()) ? "The skill " + called : called;
	}

	private void tools() {
		SettingCard card = new SettingCard(IconTile.Concept.TOOLS, "Tools and skills",
			"Tools it has without loading anything, and where it looks for skills.");
		int n = a.tools().size() + (a.defaultTools() ? 1 : 0);
		card.says(n == 0 ? "No tools are always ready." : n + (n == 1 ? " tool is" : " tools are") + " always ready. Any other comes with a skill.");
		List<String> places = a.skillsets().stream().map(SkillTree::directoryName).toList();
		card.says(places.isEmpty() ? "It has nowhere to find skills." : "Finds skills in: " + String.join(", ", places) + ".");

		Listing l = new Listing();
		l.text().section("Tools always ready").tip("Tools the agent has without loading anything.");
		if (a.defaultTools()) l.text().point("check", Tone.MUTED, "Look through your workspace, without changing it", null);
		for (String t : a.tools()) l.text().point("check", Tone.MUTED, toolWords(t), null);
		if (n == 0) l.text().note("None.");
		l.text().section("Where it finds skills").tip("The skillsets the agent searches for skills, in order; the first skill of a name wins.");
		for (String s : places) l.text().point("check", Tone.MUTED, s, null);
		if (places.isEmpty()) l.text().note("None: the agent cannot discover skills.");
		l.text().note("Everything else arrives by loading a skill that grants it.");
		Reveal list = new Reveal(LIST, l);
		fold("tools", list, name + "'s tools and skills");
		card.addsRow(list);

		changed(card, AgentSetting.TOOLS);
		Consumer<AMap<AString, ACell>> change = change();
		if (change != null) {
			card.action(CHANGE_TOOLS, "Change " + name + "'s tools", () -> SetupEditor.tools(card, name, config, change));
			card.action(CHANGE_SKILLS, "Change where " + name + " finds skills", () -> SetupEditor.libraries(card, name, config, change));
		} else if (envoy) card.note(ENVOY_SETUP);
		card(AgentSetting.TOOLS, card);
	}

	/** A tool in words: Tau's own by what it is for, any other by its own title, else as it is kept. */
	private String toolWords(String tool) {
		String plain = SetupDefaults.plainTool(tool);
		return (plain != null) ? plain : a.toolNames().getOrDefault(tool, tool);
	}

	/** The parts of its setup shown on {@code card} that were changed from Tau's, each with the way back. */
	private void changed(SettingCard card, AgentSetting setting) {
		List<SetupDefaults.Part> parts = AgentInspector.changedParts(a).stream().filter(p -> AgentSetting.of(p) == setting).toList();
		for (JComponent c : changed(card, parts)) card.adds(c);
	}

	private List<JComponent> changed(JComponent parent, List<SetupDefaults.Part> parts) {
		List<JComponent> out = new ArrayList<>();
		if (parts.isEmpty()) return out;
		for (SetupDefaults.Part part : parts) {
			SelectableText line = new SelectableText(AgentInspector.CHANGED + ": " + part.label).small().unfocusable();
			line.setToolTipText("Parts of its setup that no longer are as " + APP_NAME + " gave them. An update of " + APP_NAME + " leaves them alone.");
			out.add(line);
			if (can.restore() != null) out.add(Buttons.linkRow(List.of(named(Buttons.action(AgentInspector.USE_DEFAULT,
				() -> AgentInspector.confirmRestore(parent, a.name(), part, can.restore())), AgentInspector.USE_DEFAULT + " for " + part.label))));
		}
		out.add(SelectableText.description(APP_NAME + " keeps these as they are, and keeps the rest of the setup up to date.").small().unfocusable());
		return out;
	}

	// ------------------------------------------------------------------
	// A linked agent
	// ------------------------------------------------------------------

	private void link(AgentInspector.LinkActions actions) {
		LinkedAgent link = AgentInspector.linked(a);
		ACell record = AgentInspector.record(a);
		SettingCard address = new SettingCard(IconTile.Concept.ADDRESS, "Address", "Where its messages go, as its card said when it was linked.");
		address.says((link.endpoint() == null) ? AgentInspector.orDash(null) : link.endpoint());
		address.note("An agent that lives outside " + APP_NAME + ". Your Home sends it each message over A2A, so what you or your agents "
			+ "send it leaves this computer.");
		card(null, address);

		String key = LinkedAgent.keyName(record), kept = LinkedAgent.keyReference(record);
		SettingCard keyed = new SettingCard(IconTile.Concept.SECRETS, "Key", "Sent with each message.");
		keyed.says((key != null) ? "Kept in your Secrets as " + key : (kept != null) ? "Kept as " + kept : "None");
		keyed.note((kept != null || key != null) ? "Sent with each message."
			: "A link made without a key cannot be given one: link the agent again.");
		if (key != null && actions != null && actions.replaceKey() != null) {
			keyed.action(REPLACE, "Replace " + name + "'s key", () -> actions.replaceKey().accept(key));
		}
		card(AgentSetting.KEY, keyed);

		SettingCard who = new SettingCard(IconTile.Concept.CHATS, "Who may message it", "Checked by your Home on every message to it.");
		who.says(link.accepts().label);
		who.note(AgentInspector.acceptsMeaning(link.accepts(), kept != null));
		if (actions != null && actions.setAccepts() != null) {
			who.action(CHANGE, "Change who may message " + name, () -> askAccepts(who, link.accepts(), kept != null, actions.setAccepts()));
		}
		card(AgentSetting.ACCEPTS, who);
	}

	/** The choices of who may message a linked agent, each with what it means. */
	static JPanel acceptsForm(LinkedAgent.Accepts now, boolean keyed, Map<LinkedAgent.Accepts, JRadioButton> choices) {
		JPanel form = new JPanel(new MigLayout("insets 8, fillx, wrap 1, gapy 2", "[grow,fill]"));
		form.setOpaque(false);
		ButtonGroup one = new ButtonGroup();
		for (LinkedAgent.Accepts c : List.of(LinkedAgent.Accepts.OWNER, LinkedAgent.Accepts.AGENTS, LinkedAgent.Accepts.ANYONE)) {
			JRadioButton button = new JRadioButton(c.label, c == now);
			button.setOpaque(false);
			button.getAccessibleContext().setAccessibleDescription(AgentInspector.acceptsMeaning(c, keyed));
			one.add(button);
			choices.put(c, button);
			form.add(button, "growx 0, gaptop 6");
			form.add(SelectableText.description(AgentInspector.acceptsMeaning(c, keyed)).small().unfocusable(), "wmin 0, w 360::, gapleft 24");
		}
		return form;
	}

	private void askAccepts(JComponent parent, LinkedAgent.Accepts now, boolean keyed, Consumer<LinkedAgent.Accepts> save) {
		Map<LinkedAgent.Accepts, JRadioButton> choices = new EnumMap<>(LinkedAgent.Accepts.class);
		if (!Dialogs.form(parent, "Who may message " + name, acceptsForm(now, keyed, choices))) return;
		choices.forEach((choice, button) -> {
			if (!button.isSelected() || choice == now) return;
			// Opening it to anyone is said in full before it is done.
			if (choice == LinkedAgent.Accepts.ANYONE && !Dialogs.confirm(parent, "Who may message " + name,
				Dialogs.message("Let anyone message " + name + "?", AgentInspector.acceptsMeaning(choice, keyed)), "Let anyone")) return;
			save.accept(choice);
		});
	}

	// ------------------------------------------------------------------
	// Technical details
	// ------------------------------------------------------------------

	private void technical() {
		Listing l = new Listing();
		l.text().pair("Id", a.id()).tip("The name the venue knows the agent by. Its record lives under it in the owner's namespace.");
		l.text().pair("Agent ID", a.did()).tip("The agent's own identifier (its DID), distinct from its owner's: the address it acts as. It has no key of its own; it acts under its owner's identity, within its capabilities.");
		l.text().pair("Owner", a.ownerName() + "  ·  " + a.ownerDID()).tip("The user the agent belongs to and acts for.");
		l.text().pair("Model", AgentInspector.orDash(a.model())).tip("The model operation its replies run through.");
		l.text().pair("Operation", AgentInspector.orDash(a.operation())).tip("The agent operation " + APP_NAME + " invokes to chat with it.");
		l.text().pair("Tasks", Long.toString(a.tasks())).tip("Tasks on the agent's queue.");
		l.text().pair("Timeline", a.timelineLength() + " event" + (a.timelineLength() == 1 ? "" : "s"))
			.tip("Events the venue has recorded on the agent's timeline.");
		if (a.limit() != null) {
			TurnLimit limit = a.limit();
			l.text().section("Limit on one turn").tip("A stop for an agent going round in circles. Each step is another call to its "
				+ "model, so a higher limit can cost more.");
			l.text().pair("Tool steps", AgentInspector.limitLine(limit));
			l.text().note(AgentInspector.limitNote(limit));
			if (can.saveLimit() != null) l.button(Buttons.action(CHANGE_LIMIT, () -> AgentInspector.editLimit(l, a.name(), limit, can.saveLimit())),
				"Change " + name + "'s limit on one turn");
		}
		for (JComponent c : changed(l, AgentInspector.changedParts(a).stream().filter(p -> AgentSetting.of(p) == AgentSetting.LIMIT).toList())) l.put(c);
		limit = l.place();
		if (AgentInspector.linked(a) != null) {
			l.text().section("System prompt").tip("The instructions that open every turn: the agent's identity and role.");
			l.text().prose(AgentInspector.orDash(a.systemPrompt()));
		}

		// Exactly as kept: the cards name Tau's own entries in plain words.
		l.text().section("In every turn, exactly as kept").tip("A pinned load is shown with what it refers to, its kind, its label in the "
			+ "context, and the most of it that is placed there.");
		for (String c : a.context()) l.text().prose(c);
		for (AgentInfo.Pin pin : a.pins()) l.text().prose(AgentInspector.pinLine(pin)).tip("A pinned load: what it refers to, its kind, "
			+ "its label in the context, and the most of it that is placed there.");
		if (a.context().isEmpty() && a.pins().isEmpty()) l.text().note("Nothing pinned.");
		l.text().section("Always-on tools, by address").tip("Tools the agent has without loading anything.");
		if (a.defaultTools()) l.text().prose("Read-only workspace access (covia read/list/inspect)");
		for (String t : a.tools()) l.text().prose(t);
		if (!a.defaultTools() && a.tools().isEmpty()) l.text().note("None.");
		l.text().section("Skill libraries, by address").tip("The skillsets the agent searches for skills, in order; the first skill of a name wins.");
		for (String s : a.skillsets()) l.text().prose(s);
		if (a.skillsets().isEmpty()) l.text().note("None: the agent cannot discover skills.");

		l.text().section("Raw").tip("The venue's own summary of the agent, as JSON.");
		l.text().excerpt(a.rawJson(), true);

		l.setBorder(BorderFactory.createEmptyBorder(4, 26, 8, 0));
		Disclosure details = new Disclosure(Labels.heading(TECHNICAL), l).compact();
		details.header().setToolTipText("Its ids, owner, operation, tasks, timeline, limit on a turn, exact addresses, and the venue's raw summary.");
		folds.put("technical", new Fold(details::isExpanded, details::setExpanded));
		page.add(details, ROW + ", gaptop 8, gapbottom 16");
	}

	// ------------------------------------------------------------------
	// The page's own parts
	// ------------------------------------------------------------------

	private void fold(String key, Reveal reveal, String of) {
		reveal.getAccessibleContext().setAccessibleDescription("The list of " + of);
		folds.put(key, new Fold(reveal::isOpen, reveal::setOpen));
	}

	Map<String, Fold> folds() {
		return folds;
	}

	/** The card of {@code setting}, or null when the page has none. */
	SettingCard card(AgentSetting setting) {
		return cards.get(setting);
	}

	/** Says on {@code setting}'s own card what came of a change to it. */
	void said(AgentSetting setting, boolean ok, String text) {
		if (setting == AgentSetting.INSTRUCTIONS && editor != null) {
			if (!ok) {
				editor.failed(text);
				return;
			}
			close();
		}
		SettingCard card = cards.get(setting);
		if (card != null) card.said(ok, text);
		else if (setting == AgentSetting.LIMIT && limit != null) {
			limit.removeAll();
			limit.add(SettingCard.outcome(ok, text), "growx, wmin 0, w 10::");
			limit.revalidate();
			folds.get("technical").set().accept(true);
		}
	}

	private static PressButton named(PressButton b, String spoken) {
		b.getAccessibleContext().setAccessibleName(spoken);
		b.setName(spoken);
		return b;
	}

	/** A document with no margins of its own, for a card or a list. */
	private static Readout flat() {
		Readout d = new Readout();
		d.setBorder(BorderFactory.createEmptyBorder());
		return d;
	}

	/** Text with buttons among it: a {@link Readout} between each and the next, so whatever acts is a button. */
	@SuppressWarnings("serial")
	private static final class Listing extends JPanel {
		private Readout text;

		Listing() {
			super(new MigLayout("insets 0, fillx, wrap 1, gapy 0, hidemode 3", "[grow,fill]", ""));
			setOpaque(false);
		}

		Readout text() {
			if (text == null) {
				text = flat();
				add(text, "growx, wmin 0, w 10::");
			}
			return text;
		}

		void button(PressButton b, String spoken) {
			if (spoken != null) named(b, spoken);
			else b.setName(b.getText());
			put(Buttons.linkRow(List.of(b)));
		}

		void put(JComponent c) {
			text = null;
			add(c, "growx, wmin 0, gaptop 4, gapbottom 6");
		}

		/** An empty place, for something to be said there later. */
		JPanel place() {
			JPanel p = new JPanel(new MigLayout("insets 0, fillx", "[grow,fill]", ""));
			p.setOpaque(false);
			text = null;
			add(p, "growx, wmin 0");
			return p;
		}
	}
}
