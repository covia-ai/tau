package tau.ui.inspect;

import static tau.Tau.APP_NAME;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.AMap;

import java.awt.BorderLayout;


import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

import com.formdev.flatlaf.FlatClientProperties;

import tau.AgentInfo;
import tau.chat.SetupDefaults;
import tau.model.AgentRights;
import tau.AllowedChange;
import tau.chat.AgentActivity;
import tau.model.TurnLimit;
import tau.ui.components.Borders;
import tau.ui.components.Buttons;
import tau.ui.components.Chip;
import tau.ui.components.Dialogs;
import tau.ui.components.Fields;
import tau.ui.components.HintLabel;
import tau.ui.components.Labels;
import tau.ui.components.PressButton;
import tau.ui.components.Scrolls;
import tau.ui.components.StatusLabel;
import tau.ui.components.Styles;
import tau.ui.components.TextArea;
import tau.ui.components.Tone;
import net.miginfocom.swing.MigLayout;

/**
 * A view of one agent (from {@link AgentInfo}): a fixed header with its name,
 * run state, kind and activity, above {@link AgentCards}, a card for each thing
 * the owner can change with the button that changes it, and a fold with
 * everything technical, the venue's raw {@code agent:info} summary last. What
 * it says is selectable and copyable. {@link SessionViews} shows it as the
 * Agent tab above the chat.
 */
public final class AgentInspector {

	private AgentInspector() {
	}

	/**
	 * The agent: who and how it is in a fixed header, its document scrolling
	 * below. {@code saveInstructions} takes edited instructions; null when they
	 * cannot be edited here. {@code call} is the tool call it is in now, null
	 * when none. {@code stop} ends what the agent is doing, offered while it runs.
	 */
	public static JComponent view(AgentInfo.Summary a, AgentActivity.Call call, Consumer<String> saveInstructions,
			Runnable stop) {
		return view(a, call, saveInstructions, stop, (Choice) null);
	}

	/**
	 * As {@link #view(AgentInfo.Summary, AgentActivity.Call, Consumer, Runnable)}; {@code setUnrestricted},
	 * for the main assistant, switches it to the scoped set (false) once the
	 * owner confirms, or asks them about Unrestricted (true); null when not offered.
	 */
	public static JComponent view(AgentInfo.Summary a, AgentActivity.Call call, Consumer<String> saveInstructions,
			Runnable stop, Consumer<Boolean> setUnrestricted) {
		return view(a, call, saveInstructions, stop,
			(setUnrestricted == null) ? null : new Choice(setUnrestricted, null));
	}

	/**
	 * The owner's choice of what an agent may do: {@code set} switches it (true:
	 * Unrestricted, once the owner has read what that means and said yes;
	 * false: the scoped assistant set, which only the main assistant has);
	 * {@code beside} says what it could do with what is connected while it is
	 * Unrestricted (null when there is nothing to say); {@code rights} takes
	 * what was chosen permission by permission, and whether it was Unrestricted
	 * then (null: not offered).
	 */
	public record Choice(Consumer<Boolean> set, String beside,
			java.util.function.BiConsumer<Boolean, java.util.Map<AgentRights.Right, AgentRights.Choice>> rights) {

		public Choice(Consumer<Boolean> set, String beside) {
			this(set, beside, null);
		}
	}

	/** The button that offers Unrestricted. */
	static final String MAKE_UNRESTRICTED = "Make it Unrestricted…";
	/** The button that goes back to the scoped set from Unrestricted. */
	static final String USE_SCOPED = "Use the scoped set…";
	/** Said of the parts of its setup the owner has changed. */
	static final String CHANGED = "Changed from " + APP_NAME + "'s setup";
	/** The button under one of them that gives it back Tau's default. */
	static final String USE_DEFAULT = "Use " + APP_NAME + "'s default";
	/** Said of instructions still as Tau wrote them, and of any others. */
	static final String DEFAULT_INSTRUCTIONS = APP_NAME + "'s default. An update of " + APP_NAME + " may improve them.",
		OWN_INSTRUCTIONS = "These stay as they are until you change them.";
	/** The button beside the instructions being edited that puts Tau's own text there. */
	static final String DEFAULT_TEXT = "Start from " + APP_NAME + "'s default";
	private static final String PLACE = "tau.agent.place";

	/** The button under a place the owner always allows, which makes the agent ask there again. */
	static final String ASK_AGAIN = "Ask me first again";
	/** The searches an agent asks about until its owner chooses otherwise, and the button that does. */
	static final String SEARCHES = "Search the web from a chat that has used your private data", SEARCH_FREELY = "Let it search without asking…";

	/**
	 * What the owner can change about a linked agent from its page
	 * (docs/REMOTE_AGENTS.md, "Linked agents"); each null when not offered.
	 *
	 * @param setAccepts who may message it
	 * @param replaceKey a new key, kept under the name given
	 */
	public record LinkActions(Consumer<tau.model.LinkedAgent.Accepts> setAccepts, Consumer<String> replaceKey) {
	}

	/** The page of a linked agent: where it lives, who may message it and its key, in place of permissions it does not hold here. */
	public static JComponent linkedView(AgentInfo.Summary a, AgentActivity.Call call, Runnable stop, LinkActions actions) {
		JPanel view = new JPanel(new BorderLayout());
		view.setOpaque(false);
		view.add(header(a, call, stop), BorderLayout.NORTH);
		Column body = new Column();
		return page(view, a, body, new AgentCards(body, a, AgentCards.Actions.NONE).buildLinked(actions));
	}

	/** {@code view} with {@code cards} scrolling under its header, and what a new reading keeps of it. */
	private static JComponent page(JPanel view, AgentInfo.Summary a, Column body, AgentCards cards) {
		JScrollPane scroll = Scrolls.vertical(body);
		view.add(scroll, BorderLayout.CENTER);
		view.putClientProperty(PLACE, new Place(a.id(), cards, scroll.getVerticalScrollBar()));
		return view;
	}

	/** The linked agent a summary describes, or null when it is an agent that lives here. */
	static tau.model.LinkedAgent linked(AgentInfo.Summary a) {
		ACell record = record(a);
		return (record == null) ? null : tau.model.LinkedAgent.of(record);
	}

	static ACell record(AgentInfo.Summary a) {
		try {
			return (a.rawJson() == null) ? null : convex.core.util.JSON.parse(a.rawJson());
		} catch (RuntimeException e) {
			// A summary that cannot be read names no link.
			return null;
		}
	}

	/** Whether a summary is of a linked agent, whose page is {@link #linkedView}. */
	public static boolean isLinked(AgentInfo.Summary a) {
		return a != null && linked(a) != null;
	}

	/** What a choice of who may message a linked agent means, as the Link an agent form says it. */
	static String acceptsMeaning(tau.model.LinkedAgent.Accepts accepts, boolean keyed) {
		return switch (accepts) {
			case OWNER -> "Your agents, schedules and messages from Telegram or Discord are refused.";
			case ANYONE -> "That is anyone your Home lets in, even without signing in if you have turned that on."
				+ (keyed ? " Each message is sent with your key." : "");
			case NAMED -> "Those were named through your Home's own settings for this agent.";
			default -> "Your own agents can hand it work, such as your assistant.";
		};
	}

	/** As above, with the permission choice in full; {@code choice} null when not offered. */
	public static JComponent view(AgentInfo.Summary a, AgentActivity.Call call, Consumer<String> saveInstructions,
			Runnable stop, Choice choice) {
		return view(a, call, saveInstructions, stop, choice, null, null, null, null, null, null);
	}

	/**
	 * As above; {@code askAgain} takes back one of the changes the agent is always allowed, and
	 * {@code saveLimit} takes a new limit on its tool steps, null for the default, and {@code changeModel}
	 * asks for another model for it, where the owner may change that, and {@code restore} gives a part of
	 * its setup back Tau's default, and {@code searchFreely} lets it search from private chats without
	 * asking, or has it ask again, and {@code changeSetup} takes its configuration and a change to it made in
	 * {@link SetupEditor} (each null: not offered).
	 */
	public static JComponent view(AgentInfo.Summary a, AgentActivity.Call call, Consumer<String> saveInstructions,
			Runnable stop, Choice choice, Consumer<AllowedChange> askAgain, Consumer<Long> saveLimit, Runnable changeModel,
			Consumer<SetupDefaults.Part> restore, Consumer<Boolean> searchFreely, BiConsumer<ACell, AMap<AString, ACell>> changeSetup) {
		JPanel view = new JPanel(new BorderLayout());
		view.setOpaque(false);
		view.add(header(a, call, stop), BorderLayout.NORTH);
		Column body = new Column();
		return page(view, a, body, new AgentCards(body, a, new AgentCards.Actions(saveInstructions, choice, askAgain, saveLimit,
			changeModel, restore, searchFreely, changeSetup)).build());
	}

	/** Whose view it is, and what the reader has done to it: opened its folds, scrolled. */
	private record Place(String agent, AgentCards cards, JScrollBar bar) {
	}

	/**
	 * Leaves {@code now}, a new reading of the agent {@code before} shows, as
	 * the reader had {@code before}: what they opened still open, the page
	 * where it was, and the keyboard on the button it was on, so what they just
	 * changed there is still in view. Nothing for
	 * another agent, or when {@code before} isn't an agent's view.
	 */
	static void keepPlace(java.awt.Component before, JComponent now) {
		if (!(before instanceof JComponent old && old.getClientProperty(PLACE) instanceof Place from
			&& now.getClientProperty(PLACE) instanceof Place to && from.agent().equals(to.agent()))) return;
		int at = from.bar().getValue();
		to.cards().folds().forEach((key, fold) -> {
			AgentCards.Fold was = from.cards().folds().get(key);
			if (was != null) fold.set().accept(was.open().getAsBoolean());
		});
		java.awt.Component focus = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
		String on = (focus != null && focus.getName() != null && SwingUtilities.isDescendingFrom(focus, old)) ? focus.getName() : null;
		// The page must be laid out to be long enough to scroll there: now, so it is never
		// painted at the top first, and again once whatever its showing queued has run.
		Runnable place = () -> {
			if (now.getParent() != null) now.getParent().validate();
			now.validate();
			to.bar().setValue(at);
		};
		place.run();
		SwingUtilities.invokeLater(place);
		java.awt.Component again = (on == null) ? null : named(now, on);
		if (again != null) SwingUtilities.invokeLater(again::requestFocusInWindow);
	}

	private static java.awt.Component named(java.awt.Container in, String name) {
		for (java.awt.Component c : in.getComponents()) {
			if (name.equals(c.getName())) return c;
			if (c instanceof java.awt.Container inner && named(inner, name) instanceof java.awt.Component found) return found;
		}
		return null;
	}

	/** Brings what an agent may do into view on its {@link #view}, its list open; false when {@code view} isn't one. */
	public static boolean revealPermissions(JComponent view) {
		return view.getClientProperty(PLACE) instanceof Place p && p.cards().revealPermissions();
	}

	/** Says on an agent's {@link #view}, beside the setting that was changed, what came of the change. */
	static void said(JComponent view, AgentSetting setting, boolean ok, String text) {
		if (view.getClientProperty(PLACE) instanceof Place p) p.cards().said(setting, ok, text);
	}

	/** The cards of an agent's {@link #view}, for tests. */
	static AgentCards cards(JComponent view) {
		return (view.getClientProperty(PLACE) instanceof Place p) ? p.cards() : null;
	}

	/**
	 * The agent at a glance: its name, its run state (in a tone, with its last
	 * error on hover), whether it is Tau's standard agent or one of the
	 * owner's own, how much it has been used, and while it runs the tool call
	 * it is in and since when, with a Stop that ends its turn, a tool call that
	 * will not return among them.
	 */
	static JComponent header(AgentInfo.Summary a, AgentActivity.Call call, Runnable stop) {
		JPanel h = new JPanel(new MigLayout("insets 18 24 14 24, fillx, gapy 2", "[]12[grow,fill]", ""));
		h.setOpaque(false);
		h.setBorder(Borders.hairline(false, false, true, false));
		// The agent's identity mark, a pattern from its Agent ID: agents never get a face.
		String identity = (a.did() != null && !a.did().isBlank()) ? a.did() : a.id();
		h.add(Labels.icon(tau.ui.components.IdentityMark.icon(identity, 38)), "spany 3, aligny top");
		JLabel named = Labels.section(shownName(a));
		named.setToolTipText(shownName(a));
		// A long name has the line to itself, rather than give way to what follows it.
		JPanel title = new tau.ui.components.TwoLines(new MigLayout("insets 0, gap 10 2", "", ""), width -> {
			java.awt.Container row = named.getParent();
			int all = 0;
			for (java.awt.Component c : row.getComponents()) all += c.getPreferredSize().width + com.formdev.flatlaf.util.UIScale.scale(10);
			return all - com.formdev.flatlaf.util.UIScale.scale(10) > width;
		}, (layout, two) -> layout.setComponentConstraints(named, two ? "wmin 0, spanx, wrap" : "wmin 0"));
		title.add(named, "wmin 0");
		StatusLabel state = state(a);
		state.setToolTipText(a.error());
		title.add(state);
		boolean link = linked(a) != null;
		Chip kind = new Chip(link ? "Linked" : a.standard() ? "Standard" : "Custom");
		kind.setToolTipText(link ? "An agent that lives outside Tau, which your Home reaches over A2A." : a.standard()
			? APP_NAME + "'s standard agent: Tau keeps its instructions and standard tools up to date, except what you change."
			: "Created from the agents pane; it keeps the model and instructions it was given.");
		title.add(kind);
		if (stop != null && "RUNNING".equals(a.status())) {
			JButton button = Buttons.danger("Stop");
			button.setToolTipText("End what " + a.name() + " is doing now, even a tool call that will not return."
				+ " It stays ready for the next message.");
			button.addActionListener(e -> {
				button.setEnabled(false);
				stop.run();
			});
			title.add(button);
		}
		h.add(title, "wmin 0, wrap");
		// The short fingerprint of its Agent ID (mono; the copy button gives the full ID) and where it lives.
		JPanel who = new JPanel(new MigLayout("insets 0, gap 8", "", ""));
		who.setOpaque(false);
		if (a.did() != null && !a.did().isBlank()) {
			who.add(Styles.classes(Labels.small(tau.ui.components.IdentityMark.fingerprint(a.did())),
				Styles.SMALL, Styles.MONOSPACED, Styles.MUTED));
			who.add(tau.ui.components.Buttons.copy("Agent ID", a::did));
		}
		h.add(who, "wmin 0, wrap");
		if (call != null && "RUNNING".equals(a.status())) {
			h.add(Styles.classes(Labels.small(doing(call)), Styles.SMALL), "growx, wmin 0, wrap");
		}
		// These wrap, so the header reads in full in the docked inspector too.
		h.add(tau.ui.components.SelectableText.description(livesOn(a) + " · " + activity(a)).small(),
			"growx, wmin 0, w 10::, wrap");
		return h;
	}
	/** A model as the chat names it, from the operation {@link AgentInfo} gives, with the model it is told to use if any. */
	static String modelName(String model) {
		if (model == null) return orDash(null);
		String[] parts = model.split(AgentInfo.MODEL_GAP, 2);
		return tau.model.Providers.shortLabel(parts.length < 2 ? model : tau.model.Providers.fromRoute(parts[0], parts[1]));
	}


	private static StatusLabel state(AgentInfo.Summary a) {
		String words = AgentInfo.state(a.status());
		if (a.error() != null) return new StatusLabel(words, "circle-alert", Tone.ERROR);
		// The same mark the Agents table gives the state.
		tau.ui.agents.AgentsScreen.StateMark mark = tau.ui.agents.AgentsScreen.StateMark.of(a.status());
		return (mark != null) ? new StatusLabel(words, mark.icon(), mark.tone()) : new StatusLabel(words, "info", Tone.MUTED);
	}

	/** The parts of a Tau-made agent's setup that were changed since Tau gave them; none for any other agent. */
	static List<SetupDefaults.Part> changedParts(AgentInfo.Summary a) {
		ACell config = convex.core.lang.RT.getIn(record(a), covia.api.Fields.CONFIG);
		boolean ours = tau.chat.AgentSetup.contextInput(convex.core.lang.RT.ensureMap(
			convex.core.lang.RT.getIn(config, covia.api.Fields.LOADS)))[0] != null;
		return ours ? SetupDefaults.changed(config) : List.of();
	}

	/** Gives {@code part} back Tau's default once the owner has seen what that is. */
	static void confirmRestore(JComponent parent, String name, SetupDefaults.Part part,
			Consumer<SetupDefaults.Part> restore) {
		StringBuilder will = new StringBuilder("It replaces what " + name + " has now with:\n");
		for (String line : SetupDefaults.words(part)) will.append("\n  • ").append(line);
		if (Dialogs.confirm(parent, part.label, Dialogs.message("Use " + APP_NAME + "'s default?", will.toString()), "Use default")) {
			restore.accept(part);
		}
	}

	/** What the agent page says about a private agent, or null for one not made private. */
	static String privacyLine(tau.model.PrivateAgent.State state) {
		if (state == null) return null;
		return switch (state) {
			case PRIVATE -> tau.model.PrivateAgent.CHIP + ": a model here, no internet, tool servers, Claude Code, keys "
				+ "or other agents.";
			case NO_LONGER_PRIVATE -> "No longer private: its permissions were widened or its model no longer runs on "
				+ "this computer, so what it handles may leave it.";
			case NOT_PRIVATE -> null;
		};
	}

	/** Whether {@code a}'s permissions read as everything its owner can do. */
	public static boolean unrestricted(AgentInfo.Summary a) {
		return a.permissions() == null
			|| a.permissions().equals(List.of(new tau.model.AgentPermissions.Grant(tau.model.AgentPermissions.UNRESTRICTED_WORDS, null)));
	}

	/**
	 * What asks the owner for {@code a}'s permissions, one by one; null when
	 * there is nothing to choose from.
	 */
	static Runnable choosing(JComponent parent, AgentInfo.Summary a, Choice choice) {
		boolean wide = unrestricted(a), made = isPrivate(a);
		ACell held = convex.core.lang.RT.getIn(record(a), covia.api.Fields.CONFIG, covia.api.Fields.CAPS);
		ACell from = !wide ? held : AgentRights.start(a.standard(), made);
		return (from == null) ? null : () -> RightsEditor.ask(parent, shownName(a), from, wide, made, a.standard(), maker(a),
			chosen -> choice.rights().accept(wide, chosen));
	}

	/** Whether it was made to stay on this computer, whatever has been changed since. */
	private static boolean isPrivate(AgentInfo.Summary a) {
		return a.privacy() != null && a.privacy() != tau.model.PrivateAgent.State.NOT_PRIVATE;
	}

	/**
	 * The buttons under the list of what it may do: for one that is
	 * Unrestricted, going back to the scoped set, if it is the main assistant,
	 * else making it Unrestricted, unless it was made to stay on this computer
	 * or by another agent. Empty when no choice is offered.
	 */
	static List<PressButton> setActions(JComponent parent, AgentInfo.Summary a, Choice choice) {
		if (choice == null) return List.of();
		Consumer<Boolean> set = choice.set();
		boolean wide = unrestricted(a);
		if (wide && a.standard()) {
			return List.of(Buttons.action(USE_SCOPED, () -> {
				if (Dialogs.confirm(parent, "Permissions", Dialogs.message("Use the scoped set for " + a.name() + "?",
					scopedChanges(a.name())), "Use the scoped set")) {
					set.accept(false);
				}
			}));
		}
		// Asked about by the app, which knows what is connected at that moment.
		if (!wide && !isPrivate(a) && maker(a) == null) return List.of(Buttons.danger(MAKE_UNRESTRICTED, () -> set.accept(true)));
		return List.of();
	}

	/** The agent that made {@code a}, by name, or null when its owner did. */
	static String maker(AgentInfo.Summary a) {
		return (a.uses() == null) ? null : a.uses().maker();
	}

	/** Whose permissions limit an agent another one made: the venue holds it to its maker's as well as its own. */
	static String madeBy(String name, String maker) {
		return maker + " made " + name + ", so " + name + " can never do more than " + maker + " may, whatever its own permissions say.";
	}

	/** What the permissions chip and row say on hover. */
	static String permissionsTip(boolean wide, List<AllowedChange> always) {
		return wide ? "It can do everything you can, and its deletes and overwrites don't ask you first."
			: "It can do what its permissions list, and asks you first where they say so"
				+ (always.isEmpty() ? "." : ", except where you chose Always allow.");
	}

	/**
	 * A column that is always as wide as its viewport, so the documents in it
	 * wrap their text rather than widening the page.
	 */
	@SuppressWarnings("serial")
	private static final class Column extends JPanel implements javax.swing.Scrollable {
		Column() {
			super(new MigLayout("insets 0, fillx, wrap 1, gapy 0", "[grow,fill]", ""));
			setOpaque(false);
			margins(MARGIN);
		}

		/** The page's side margins, in line with the header's; less where the page is a narrow column beside a chat. */
		private static final int MARGIN = 24, LEAST = 12, NARROW = 480;
		private int margin;

		private void margins(int to) {
			if (margin == to) return;
			margin = to;
			((MigLayout) getLayout()).setLayoutConstraints("insets 0 " + to + " 0 " + to + ", fillx, wrap 1, gapy 0");
			revalidate();
		}

		@Override
		public void setBounds(int x, int y, int width, int height) {
			if (width > 0) margins(width < com.formdev.flatlaf.util.UIScale.scale(NARROW) ? LEAST : MARGIN);
			super.setBounds(x, y, width, height);
		}

		@Override
		public java.awt.Dimension getPreferredScrollableViewportSize() {
			return getPreferredSize();
		}

		@Override
		public int getScrollableUnitIncrement(java.awt.Rectangle visible, int orientation, int direction) {
			return com.formdev.flatlaf.util.UIScale.scale(16);
		}

		@Override
		public int getScrollableBlockIncrement(java.awt.Rectangle visible, int orientation, int direction) {
			return Math.max(visible.height - com.formdev.flatlaf.util.UIScale.scale(32), 16);
		}

		@Override
		public boolean getScrollableTracksViewportWidth() {
			return true;
		}

		@Override
		public boolean getScrollableTracksViewportHeight() {
			return false;
		}
	}


	/** What letting an agent search from private chats without asking means, for the confirmation. */
	static String searchWarning(String name) {
		return "In a chat that has used your private data, " + name + " will send its search words to your search "
			+ "provider without showing you first. What it has read could end up in them. That goes for scheduled runs and for "
			+ "work other agents hand it too.\n\nOpening a new site still asks. You can change this back here.";
	}

	/** What making the assistant Unrestricted gives up, for the confirmation. */
	public static String unrestrictedWarning(String name) {
		return name + " will be able to do everything you can, and its deletes and overwrites won't ask you first, "
			+ "scheduled runs included.";
	}

	/** What switching an Unrestricted assistant to the scoped set changes, for the confirmation. */
	public static String scopedChanges(String name) {
		StringBuilder sb = new StringBuilder(name).append(" keeps everything its skills and tools use. What changes:\n\n");
		sb.append("Overwrites and deletes ask you first in the Inbox, scheduled runs included, and so does "
			+ "giving another agent permissions or replacing a stored key.\n\n");
		sb.append("It needs an extra grant to:\n");
		for (String s : tau.model.AgentPermissions.NEEDS_MORE) sb.append("  • ").append(s).append('\n');
		sb.append("\nYou can make it Unrestricted again from this page.");
		return sb.toString();
	}

	/** Tau's own instructions for {@code a}, under the name the app shows for it. */
	static String defaultInstructions(AgentInfo.Summary a) {
		return a.standard() ? tau.model.Persona.main(shownName(a)) : tau.model.Persona.agent(shownName(a));
	}

	/** Whether {@code a}'s instructions are other than a default of Tau's, so no update changes them. */
	static boolean ownInstructions(AgentInfo.Summary a) {
		return a.systemPrompt() != null && !a.systemPrompt().isBlank()
			&& !tau.model.Persona.isDefault(a.systemPrompt(), shownName(a), a.id(), a.standard() ? APP_NAME : null,
				SetupDefaults.nameGiven(convex.core.lang.RT.getIn(record(a), covia.api.Fields.CONFIG)));
	}

	/** The name everyday screens use: the standard agent without a configured name is the app itself. */
	static String shownName(AgentInfo.Summary a) {
		return (a.standard() && (a.name() == null || a.name().equals(a.id()))) ? APP_NAME : a.name();
	}

	/** Asks for new instructions, starting from the current ones, and saves them unless cancelled, blank or unchanged. */
	static void editInstructions(JComponent parent, AgentInfo.Summary a, Consumer<String> save) {
		TextArea area = new TextArea(16, 60);
		area.setLineWrap(true);
		area.setWrapStyleWord(true);
		area.setText((a.systemPrompt() == null) ? "" : a.systemPrompt());
		area.setCaretPosition(0);
		JPanel form = new JPanel(new MigLayout("insets 8, fill, wrap 1", "[grow,fill]", "[grow,fill][][]"));
		form.setOpaque(false);
		form.add(Scrolls.vertical(area), "wmin 0, hmin 200");
		form.add(Labels.small("They open every turn, scheduled runs included, from the next one."));
		form.add(Buttons.action(DEFAULT_TEXT, () -> {
			area.setText(defaultInstructions(a));
			area.setCaretPosition(0);
		}), "growx 0");
		if (!Dialogs.form(parent, shownName(a) + "'s instructions", form)) return;
		String text = area.getText().trim();
		if (!text.isEmpty() && !text.equals(a.systemPrompt())) save.accept(text);
	}

	/** The limit in force, and the default it departs from or follows. */
	static String limitLine(TurnLimit limit) {
		return (limit.own() == null) ? TurnLimit.words(limit.standard()) + "  ·  the default"
			: TurnLimit.words(limit.own()) + "  ·  the default is " + TurnLimit.words(limit.standard());
	}

	/** What a step is, and what the limit does. */
	static String limitNote(TurnLimit limit) {
		return "One step is one reply in which it uses tools, however many it uses at once. "
			+ (limit.perSubgoal() ? "Each goal and subgoal has this many steps to itself, and one that needs more stops unfinished."
				: "A turn that uses them all stops unfinished.");
	}

	/** Asks for a new limit, an empty field the default, until it is one Covia would follow; saves it unless cancelled or unchanged. */
	static void editLimit(JComponent parent, String name, TurnLimit limit, Consumer<Long> save) {
		JTextField field = limitField(limit);
		JLabel problem = Labels.small(" ", Styles.ERROR);
		JPanel form = new JPanel(new MigLayout("insets 8, fillx, wrap 1, gapy 6", "[grow,fill]"));
		form.setOpaque(false);
		HintLabel label = new HintLabel(limit.perSubgoal() ? "Tool steps for each goal" : "Tool steps in one turn",
			limitNote(limit));
		form.add(label.labels(field));
		form.add(field, "wmin 280");
		form.add(Labels.small("Leave it empty for the default, " + TurnLimit.words(limit.standard()) + "."));
		form.add(problem);
		while (Dialogs.form(parent, name + "'s limit on one turn", form)) {
			try {
				Long asked = TurnLimit.parse(field.getText());
				if (!Objects.equals(asked, limit.own())) save.accept(asked);
				return;
			} catch (IllegalArgumentException e) {
				problem.setText(e.getMessage());
				Fields.flag(field);
			}
		}
	}

	/** The agent's own limit to edit, or empty with the default showing faintly in it. */
	static JTextField limitField(TurnLimit limit) {
		JTextField field = new JTextField((limit.own() == null) ? "" : limit.own().toString(), 12);
		field.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, TurnLimit.words(limit.standard()));
		return field;
	}

	static String pinLine(AgentInfo.Pin pin) {
		StringBuilder sb = new StringBuilder(pin.ref()).append("   ·  ").append(pin.kind());
		if (pin.label() != null) sb.append("  ·  ").append(pin.label());
		if (pin.budget() > 0) sb.append(String.format("  ·  %,d bytes", pin.budget()));
		return sb.toString();
	}

	/** Where the agent lives: this computer, or for a linked agent the host the venue reaches it at. */
	static String livesOn(AgentInfo.Summary a) {
		tau.model.LinkedAgent linked = linked(a);
		return (linked == null) ? "Lives on this computer" : "Linked over A2A · lives on " + linked.livesOn();
	}

	private static String activity(AgentInfo.Summary a) {
		if (a.conversations() == 0) return "No conversations yet";
		String when = new SimpleDateFormat("d MMM yyyy, HH:mm").format(new Date(a.lastActive()));
		return a.conversations() + (a.conversations() == 1 ? " conversation" : " conversations") + "  ·  last active "
			+ when;
	}

	/** The call in progress and when it began: a time, not a running count, so the line is never stale. */
	static String doing(AgentActivity.Call call) {
		long started = call.startedAt();
		String format = (System.currentTimeMillis() - started < 86_400_000L) ? "HH:mm:ss" : "d MMM yyyy, HH:mm";
		return "Now: " + call.label() + " · since " + new SimpleDateFormat(format).format(new Date(started));
	}

	static String orDash(String s) {
		return (s == null || s.isBlank()) ? "—" : s;
	}
}
