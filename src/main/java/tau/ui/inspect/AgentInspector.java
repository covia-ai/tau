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
import tau.ui.components.Badge;
import tau.ui.components.Borders;
import tau.ui.components.Buttons;
import tau.ui.components.Chip;
import tau.ui.components.Dialogs;
import tau.ui.components.Disclosure;
import tau.ui.components.Fields;
import tau.ui.components.HintLabel;
import tau.ui.components.Labels;
import tau.ui.components.PressButton;
import tau.ui.components.Readout;
import tau.ui.components.Scrolls;
import tau.ui.components.StatusLabel;
import tau.ui.components.Styles;
import tau.ui.components.TextArea;
import tau.ui.components.Tone;
import net.miginfocom.swing.MigLayout;

/**
 * A view of one agent (from {@link AgentInfo}): a fixed header with
 * its name, run state, kind and activity, above one {@link Readout} document:
 * identity, model and queue; the system
 * prompt and what is pinned into every turn; the always-on tools, skill
 * libraries and anything unavailable; and, folded at the end, the venue's raw
 * {@code agent:info} summary. Everything shown is selectable and copyable;
 * the instructions of one of the owner's own agents, and how many tool steps
 * any agent may take in a turn, can be changed in place.
 * {@link SessionViews} shows it as the Agent tab above the chat.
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

	/** The button that sets what it may do, permission by permission. */
	static final String CHOOSE_RIGHTS = "Choose what it may do…";

	/** The button that offers Unrestricted. */
	static final String MAKE_UNRESTRICTED = "Make it Unrestricted…";
	/** The button beside the permissions chip that goes to what it may do. */
	static final String CHANGE_PERMISSIONS = "Change permissions";
	/** The button that goes back to the scoped set from Unrestricted. */
	static final String USE_SCOPED = "Use the scoped set…";
	/** The button beside the model that asks for another, for this agent alone. */
	static final String CHANGE_MODEL = "Change model";
	/** The link that asks for a new limit on the agent's tool steps. */
	static final String CHANGE_LIMIT = "Change limit";
	/** The links that change the lists it is set up with. */
	static final String CHANGE_EVERY_TURN = "Change what it always has…", CHANGE_TOOLS = "Change tools…", CHANGE_LIBRARIES = "Change libraries…";
	/** The section that names the parts of its setup the owner has changed. */
	static final String CHANGED = "Changed from " + APP_NAME + "'s setup";
	/** The link under one of them that gives it back Tau's default. */
	static final String USE_DEFAULT = "Use " + APP_NAME + "'s default";
	/** Said of instructions still as Tau wrote them, and of any others. */
	static final String DEFAULT_INSTRUCTIONS = APP_NAME + "'s default. An update of " + APP_NAME + " may improve them.",
		OWN_INSTRUCTIONS = "These stay as they are until you change them.";
	/** The button beside the instructions being edited that puts Tau's own text there. */
	static final String DEFAULT_TEXT = "Start from " + APP_NAME + "'s default";
	/** The fold that holds everything technical. */
	static final String DETAILS = "Details";

	/** The anchor of the permissions, for {@link #revealPermissions}. */
	static final String PERMISSIONS = "permissions";
	private static final String DOCUMENT = "tau.agent.document";
	private static final String PLACE = "tau.agent.place";

	/** The link under a place the owner always allows, which makes the agent ask there again. */
	static final String ASK_AGAIN = "Ask me first again";
	/** The searches an agent asks about until its owner chooses otherwise, and the link that does. */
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

	/** The section of a linked agent's page that says what the link is. */
	static final String LINK = "Link";
	static final String REPLACE_KEY = "Replace key…";

	/** The page of a linked agent: where it lives, who may message it and its key, in place of permissions it does not hold here. */
	public static JComponent linkedView(AgentInfo.Summary a, AgentActivity.Call call, Runnable stop, LinkActions actions) {
		JPanel view = new JPanel(new BorderLayout());
		view.setOpaque(false);
		Readout doc = linkDocument(a, actions);
		view.add(header(a, call, stop, null, null, null), BorderLayout.NORTH);
		view.putClientProperty(DOCUMENT, doc);
		Column body = new Column();
		body.add(doc, "growx, wmin 0, w 10::");
		Disclosure details = new Disclosure(Labels.heading(DETAILS), detailsDocument(a, null, null)).compact();
		body.add(details, "growx, wmin 0, gapleft 14, gapright 14, gaptop 6, gapbottom 14");
		JScrollPane scroll = Scrolls.vertical(body);
		view.add(scroll, BorderLayout.CENTER);
		view.putClientProperty(PLACE, new Place(a.id(), details, scroll.getVerticalScrollBar()));
		return view;
	}

	/** The linked agent a summary describes, or null when it is an agent that lives here. */
	static tau.model.LinkedAgent linked(AgentInfo.Summary a) {
		ACell record = record(a);
		return (record == null) ? null : tau.model.LinkedAgent.of(record);
	}

	private static ACell record(AgentInfo.Summary a) {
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

	static Readout linkDocument(AgentInfo.Summary a, LinkActions actions) {
		tau.model.LinkedAgent link = linked(a);
		Readout d = new Readout();
		if (a.error() != null) {
			d.pair("Last error", a.error(), Styles.ERROR).tip("What stopped the agent, as the venue reports it.");
		}
		d.section(LINK).tip("An agent that lives outside Tau. Your Home sends it each message over A2A, so what you "
			+ "or your agents send it leaves this computer.");
		d.pair("Address", (link.endpoint() == null) ? orDash(null) : link.endpoint())
			.tip("Where its messages go, as its card said when it was linked.");
		String key = tau.model.LinkedAgent.keyName(record(a));
		String kept = tau.model.LinkedAgent.keyReference(record(a));
		d.pair("Key", (key != null) ? "Kept in your Secrets as " + key : (kept != null) ? "Kept as " + kept : "None")
			.tip("Sent with each message. A link made without a key cannot be given one: link the agent again.");
		if (key != null && actions != null && actions.replaceKey() != null) {
			d.link(REPLACE_KEY, () -> actions.replaceKey().accept(key));
		}
		d.section("Who may message it").tip("Checked by your Home on every message to it.");
		d.prose(link.accepts().label + ". " + acceptsMeaning(link.accepts(), kept != null));
		if (actions != null && actions.setAccepts() != null) {
			for (tau.model.LinkedAgent.Accepts choice : List.of(tau.model.LinkedAgent.Accepts.OWNER,
					tau.model.LinkedAgent.Accepts.AGENTS, tau.model.LinkedAgent.Accepts.ANYONE)) {
				if (choice == link.accepts()) continue;
				d.link("Change to: " + choice.label, () -> {
					// Opening it to anyone is said in full before it is done.
					if (choice == tau.model.LinkedAgent.Accepts.ANYONE && !Dialogs.confirm(d, "Who may message " + a.name(),
						Dialogs.message("Let anyone message " + a.name() + "?", acceptsMeaning(choice, kept != null)), "Let anyone")) return;
					actions.setAccepts().accept(choice);
				});
			}
		}
		return d;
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
		// An envoy's permissions are its remote agent's terms, set where it was made.
		if (AgentInfo.envoy(convex.core.lang.RT.getIn(record(a), covia.api.Fields.CONFIG))) choice = null;
		JPanel view = new JPanel(new BorderLayout());
		view.setOpaque(false);
		Readout doc = document(a, choice, askAgain, searchFreely);
		view.add(header(a, call, stop, choice, () -> doc.scrollTo(PERMISSIONS), changeModel), BorderLayout.NORTH);
		view.putClientProperty(DOCUMENT, doc);
		Column body = new Column();
		body.add(summary(a), "growx, wmin 0, gapleft 24, gapright 24, gaptop 14, gapbottom 2");
		body.add(doc, "growx, wmin 0, w 10::");
		List<PressButton> actions = choiceActions(view, a, choice);
		if (!actions.isEmpty()) body.add(Buttons.linkRow(actions), "gapleft 24, gaptop 2, gapbottom 6");
		Disclosure details = new Disclosure(Labels.heading(DETAILS),
			detailsDocument(a, saveInstructions, saveLimit, restore, changeSetup)).compact();
		details.header().setToolTipText("Its identity, model and queue, limit on a turn, instructions, what is pinned into every turn, "
			+ "always-on tools, skill libraries, and the venue's raw summary.");
		body.add(details, "growx, wmin 0, gapleft 14, gapright 14, gaptop 6, gapbottom 14");
		JScrollPane scroll = Scrolls.vertical(body);
		view.add(scroll, BorderLayout.CENTER);
		view.putClientProperty(PLACE, new Place(a.id(), details, scroll.getVerticalScrollBar()));
		return view;
	}

	/** Whose view it is, and what the reader has done to it: opened its fold, scrolled. */
	private record Place(String agent, Disclosure details, JScrollBar bar) {
	}

	/**
	 * Leaves {@code now}, a new reading of the agent {@code before} shows, as
	 * the reader had {@code before}: its Details open and the page where it
	 * was, so what they just changed there is still in view. Nothing for
	 * another agent, or when {@code before} isn't an agent's view.
	 */
	static void keepPlace(java.awt.Component before, JComponent now) {
		if (!(before instanceof JComponent old && old.getClientProperty(PLACE) instanceof Place from
			&& now.getClientProperty(PLACE) instanceof Place to && from.agent().equals(to.agent()))) return;
		int at = from.bar().getValue();
		to.details().setExpanded(from.details().isExpanded());
		// The page must be laid out to be long enough to scroll there: now, so it is never
		// painted at the top first, and again once whatever its showing queued has run.
		Runnable place = () -> {
			if (now.getParent() != null) now.getParent().validate();
			now.validate();
			to.bar().setValue(at);
		};
		place.run();
		SwingUtilities.invokeLater(place);
	}

	/**
	 * What the agent amounts to, before its permissions are read line by
	 * line: how far they reach, how much it may do outright, and how much
	 * waits for the owner.
	 */
	static JComponent summary(AgentInfo.Summary a) {
		boolean wide = unrestricted(a);
		int outright = 0;
		int asks = 0;
		if (a.permissions() != null) {
			for (tau.model.AgentPermissions.Grant p : a.permissions()) {
				if (tau.model.AgentPermissions.UNRESTRICTED_WORDS.equals(p.words())) continue;
				if (p.asksFirst() == null) outright++;
				else asks++;
			}
		}
		return tau.ui.components.StatTile.row(
			new tau.ui.components.StatTile(wide ? "circle-alert" : "circle-check", wide ? Tone.WARNING : Tone.SUCCESS,
				"Permissions", wide ? "Unrestricted" : "Scoped", wide ? "Anything you may do" : "Only what is listed below"),
			new tau.ui.components.StatTile("check", Tone.MUTED, "May do outright", wide ? "Everything" : count(outright),
				"without asking you"),
			new tau.ui.components.StatTile("hourglass", Tone.MUTED, "Asks you first", count(asks),
				(asks == 0) ? "it never waits for you" : "it waits in your Inbox"));
	}

	private static String count(int n) {
		return (n == 0) ? "Nothing" : Integer.toString(n);
	}

	/** Scrolls an agent {@link #view} to its permissions; false when {@code view} isn't one. */
	public static boolean revealPermissions(JComponent view) {
		return view.getClientProperty(DOCUMENT) instanceof Readout d && d.scrollTo(PERMISSIONS);
	}

	/**
	 * The agent at a glance: its name, its run state (in a tone, with its last
	 * error on hover), whether it is Tau's standard agent or one of the
	 * owner's own, how much it has been used, and while it runs the tool call
	 * it is in and since when, with a Stop that ends its turn, a tool call that
	 * will not return among them.
	 */
	static JComponent header(AgentInfo.Summary a, AgentActivity.Call call, Runnable stop) {
		return header(a, call, stop, null, null, null);
	}

	/**
	 * As above, with what it may do in a word and its model under the name:
	 * the permissions chip, a button that goes to them ({@code reveal}), and
	 * the model it replies through, where that comes from, whose key it is on,
	 * and a button that changes it for this agent ({@code changeModel}).
	 */
	static JComponent header(AgentInfo.Summary a, AgentActivity.Call call, Runnable stop, Choice choice, Runnable reveal,
			Runnable changeModel) {
		JPanel h = new JPanel(new MigLayout("insets 18 24 14 24, fillx, gapy 2", "[]12[grow,fill]", ""));
		h.setOpaque(false);
		h.setBorder(Borders.hairline(false, false, true, false));
		// The agent's identity mark, a pattern from its Agent ID: agents never get a face.
		String identity = (a.did() != null && !a.did().isBlank()) ? a.did() : a.id();
		h.add(Labels.icon(tau.ui.components.IdentityMark.icon(identity, 38)), "spany 3, aligny top");
		JPanel title = new JPanel(new MigLayout("insets 0, gap 10", "", ""));
		title.setOpaque(false);
		title.add(Labels.section(shownName(a)), "wmin 0");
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
		if (reveal != null) {
			boolean wide = unrestricted(a);
			JPanel facts = new JPanel(new MigLayout("insets 0, fillx, gapx 8, gapy 4", "[][grow]", ""));
			facts.setOpaque(false);
			facts.add(Labels.muted("Permissions"));
			Chip permissions = new Chip(wide ? "Unrestricted" : "Scoped", wide ? "circle-alert" : "circle-check",
				wide ? Tone.WARNING : Tone.SUCCESS);
			permissions.setToolTipText(permissionsTip(wide, a.always()));
			facts.add(permissions, "split 2");
			facts.add(Buttons.action(choice != null ? CHANGE_PERMISSIONS : "See what it may do", reveal), "wrap");
			facts.add(Labels.muted("Model"));
			tau.model.AgentModel uses = a.uses();
			// One that follows its maker names no model itself: what it runs on is the one to show.
			boolean read = uses != null && uses.op() != null;
			var model = Labels.text(read ? tau.model.Providers.shortLabel(uses.op()) : modelName(a.model()));
			model.setToolTipText(read ? uses.op() : a.model());
			boolean change = changeModel != null && uses != null && uses.changeable();
			facts.add(model, change ? "split 2" : "wrap");
			if (change) facts.add(Buttons.action(CHANGE_MODEL, changeModel), "wrap");
			if (uses != null) {
				facts.add(tau.ui.components.SelectableText.description(uses.sourceWords()).small(), "skip, growx, wmin 0, w 10::, wrap");
				facts.add(Labels.muted("Key"), "aligny top");
				facts.add(tau.ui.components.SelectableText.description(uses.keyWords()).small(), "growx, wmin 0, w 10::");
			}
			h.add(facts, "skip, growx, wmin 0, gaptop 8");
		}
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

	static Readout document(AgentInfo.Summary a, Consumer<String> saveInstructions) {
		return document(a, saveInstructions, (Choice) null);
	}

	static Readout document(AgentInfo.Summary a, Consumer<String> saveInstructions, Consumer<Boolean> setUnrestricted) {
		return document(a, saveInstructions, (setUnrestricted == null) ? null : new Choice(setUnrestricted, null));
	}

	static Readout document(AgentInfo.Summary a, Consumer<String> saveInstructions, Choice choice) {
		return document(a, choice, null, null);
	}

	static Readout document(AgentInfo.Summary a, Choice choice, Consumer<AllowedChange> askAgain, Consumer<Boolean> searchFreely) {
		Readout d = new Readout();
		if (a.error() != null) {
			d.pair("Last error", a.error(), Styles.ERROR).tip("What stopped the agent, as the venue reports it.");
		}
		d.anchor(PERMISSIONS).section("What it may do").tip("Its permissions, as the venue checks them on every call. Overwrites and "
			+ "deletes that ask you first wait for your approval in the Inbox.");
		boolean wide = unrestricted(a);
		d.pair("Permissions", wide ? "Unrestricted" : "Scoped", wide ? Styles.WARNING : Styles.SUCCESS).tip(permissionsTip(wide, a.always()));
		String privacy = privacyLine(a.privacy());
		if (privacy != null) {
			d.pair("Privacy", privacy, a.privacy() == tau.model.PrivateAgent.State.PRIVATE ? Styles.SUCCESS : Styles.WARNING)
				.tip("Made from the private template: it stays on this computer while its permissions are the template's "
					+ "(or fewer) and its model is an Ollama model here.");
		}
		// What it does outright first, then what waits for the owner under a heading of its own.
		List<tau.model.AgentPermissions.Grant> asking = new java.util.ArrayList<>();
		if (a.permissions() != null) {
			for (tau.model.AgentPermissions.Grant p : a.permissions()) {
				if (tau.model.AgentPermissions.UNRESTRICTED_WORDS.equals(p.words())) d.pair("Permissions", p.words(), Styles.WARNING);
				else if (p.asksFirst() != null) asking.add(p);
				else permission(d, p);
			}
		}
		if (maker(a) != null) d.note(madeBy(shownName(a), maker(a)));
		// The choice between the sets belongs with what it may do, so it comes before the next heading.
		permissionChoice(d, a, choice);
		boolean searchAsks = Boolean.FALSE.equals(a.searchesFreely()), searchesFreely = Boolean.TRUE.equals(a.searchesFreely());
		if (!asking.isEmpty() || searchAsks) {
			d.section("Asks you first").tip("What it does only once you have said yes in the Inbox.");
			for (tau.model.AgentPermissions.Grant p : asking) permission(d, p);
			if (searchAsks) {
				permission(d, new tau.model.AgentPermissions.Grant(SEARCHES, "every search asks"));
				if (searchFreely != null) d.link(SEARCH_FREELY, () -> {
					if (Dialogs.confirmDanger(d, "Web searches", Dialogs.message("Let " + a.name() + " search without asking?",
						searchWarning(a.name())), "Let it search")) searchFreely.accept(true);
				});
			}
		}
		if (!a.always().isEmpty() || searchesFreely) {
			d.section("Always allowed").tip("What you chose to let it do without waiting for you.");
			if (searchesFreely) {
				d.prose(SEARCHES);
				if (searchFreely != null) d.link(ASK_AGAIN, () -> searchFreely.accept(false));
			}
			for (AllowedChange allowed : a.always()) {
				String what = allowed.words();
				d.prose(Character.toUpperCase(what.charAt(0)) + what.substring(1));
				if (askAgain != null) d.link(ASK_AGAIN, () -> askAgain.accept(allowed));
			}
		}
		if (!a.unavailable().isEmpty()) {
			// Something is wrong, so it stays in view rather than under Details.
			d.section("Unavailable", Styles.ERROR).tip("Configured entries that did not resolve.");
			list(d, a.unavailable(), "");
		}
		return d;
	}

	/**
	 * One grant as a line of the list: a green check for what it may do
	 * outright, and an amber hourglass, the mark of what waits on the owner,
	 * where it asks first, with when it asks following the words, muted.
	 */
	private static void permission(Readout d, tau.model.AgentPermissions.Grant grant) {
		String asks = grant.asksFirst();
		if (asks == null) d.point("check", tau.ui.components.Tone.SUCCESS, grant.words(), null);
		else d.point("hourglass", tau.ui.components.Tone.WARNING, grant.words(),
			Character.toUpperCase(asks.charAt(0)) + asks.substring(1));
	}

	static Readout detailsDocument(AgentInfo.Summary a, Consumer<String> saveInstructions, Consumer<Long> saveLimit) {
		return detailsDocument(a, saveInstructions, saveLimit, null);
	}

	static Readout detailsDocument(AgentInfo.Summary a, Consumer<String> saveInstructions, Consumer<Long> saveLimit,
			Consumer<SetupDefaults.Part> restore) {
		return detailsDocument(a, saveInstructions, saveLimit, restore, null);
	}

	/** Everything technical about the agent, for the Details fold: nothing that was on the page is dropped. */
	static Readout detailsDocument(AgentInfo.Summary a, Consumer<String> saveInstructions, Consumer<Long> saveLimit,
			Consumer<SetupDefaults.Part> restore, BiConsumer<ACell, AMap<AString, ACell>> changeSetup) {
		ACell config = convex.core.lang.RT.getIn(record(a), covia.api.Fields.CONFIG);
		Consumer<AMap<AString, ACell>> change = (config == null || changeSetup == null || AgentInfo.envoy(config)) ? null
			: next -> changeSetup.accept(config, next);
		Readout d = new Readout();
		d.pair("Id", a.id()).tip("The name the venue knows the agent by. Its record lives under it in the owner's namespace.");
		d.pair("Agent ID", a.did()).tip("The agent's own identifier (its DID), distinct from its owner's: the address it acts as. It has no key of its own; it acts under its owner's identity, within its capabilities.");
		d.pair("Owner", a.ownerName() + "  ·  " + a.ownerDID()).tip("The user the agent belongs to and acts for.");
		d.pair("Model", orDash(a.model())).tip("The model operation its replies run through.");
		d.pair("Operation", orDash(a.operation())).tip("The agent operation " + APP_NAME + " invokes to chat with it.");
		d.pair("Tasks", Long.toString(a.tasks())).tip("Tasks on the agent's queue.");
		d.pair("Timeline", a.timelineLength() + " event" + (a.timelineLength() == 1 ? "" : "s"))
			.tip("Events the venue has recorded on the agent's timeline.");

		if (a.limit() != null) {
			TurnLimit limit = a.limit();
			d.section("Limit on one turn").tip("A stop for an agent going round in circles. Each step is another call to its "
				+ "model, so a higher limit can cost more.");
			d.pair("Tool steps", limitLine(limit));
			d.note(limitNote(limit));
			if (saveLimit != null) d.link(CHANGE_LIMIT, () -> editLimit(d, a.name(), limit, saveLimit));
		}
		d.section("System prompt").tip("The instructions that open every turn: the agent's identity and role.");
		d.prose(orDash(a.systemPrompt()));
		if (saveInstructions != null) {
			d.link("Edit instructions", () -> editInstructions(d, a, saveInstructions));
			if (a.systemPrompt() != null && !a.systemPrompt().isBlank()) d.note(ownInstructions(a) ? OWN_INSTRUCTIONS : DEFAULT_INSTRUCTIONS);
		}
		List<SetupDefaults.Part> changed = changedParts(a);
		if (!changed.isEmpty()) {
			d.section(CHANGED).tip("Parts of its setup that no longer are as " + APP_NAME + " gave them. An update of "
				+ APP_NAME + " leaves them alone.");
			for (SetupDefaults.Part part : changed) {
				d.prose(part.label);
				if (restore != null) d.link(USE_DEFAULT, () -> confirmRestore(d, a.name(), part, restore));
			}
			d.note(APP_NAME + " keeps these as they are, and keeps the rest of the setup up to date.");
		}
		d.section("In every turn").tip("Context pinned by configuration: read afresh each turn and watched for change, "
			+ "so the agent always has it without loading anything.");
		for (String c : a.context()) d.prose(c);
		for (AgentInfo.Pin pin : a.pins()) d.prose(pinLine(pin)).tip("A pinned load: what it refers to, its kind, "
			+ "its label in the context, and the most of it that is placed there.");
		if (a.context().isEmpty() && a.pins().isEmpty()) d.note("Nothing pinned.");
		if (change != null) d.link(CHANGE_EVERY_TURN, () -> SetupEditor.everyTurn(d, shownName(a), config, change));

		d.section("Always-on tools").tip("Tools the agent has without loading anything.");
		if (a.defaultTools()) d.prose("Read-only workspace access (covia read/list/inspect)");
		for (String t : a.tools()) d.prose(t);
		if (!a.defaultTools() && a.tools().isEmpty()) d.note("None.");
		if (change != null) d.link(CHANGE_TOOLS, () -> SetupEditor.tools(d, shownName(a), config, change));
		d.section("Skill libraries").tip("The skillsets the agent searches for skills, in order; the first skill "
			+ "of a name wins.");
		list(d, a.skillsets(), "None: the agent cannot discover skills.");
		if (change != null) d.link(CHANGE_LIBRARIES, () -> SetupEditor.libraries(d, shownName(a), config, change));
		d.note("Everything else arrives by loading a skill that grants it.");

		d.section("Raw").tip("The venue's own summary of the agent, as JSON.");
		d.excerpt(a.rawJson(), true);
		return d;
	}

	/** The parts of a Tau-made agent's setup that were changed since Tau gave them; none for any other agent. */
	static List<SetupDefaults.Part> changedParts(AgentInfo.Summary a) {
		ACell config = convex.core.lang.RT.getIn(record(a), covia.api.Fields.CONFIG);
		boolean ours = tau.chat.AgentSetup.contextInput(convex.core.lang.RT.ensureMap(
			convex.core.lang.RT.getIn(config, covia.api.Fields.LOADS)))[0] != null;
		return ours ? SetupDefaults.changed(config) : List.of();
	}

	/** Gives {@code part} back Tau's default once the owner has seen what that is. */
	private static void confirmRestore(JComponent parent, String name, SetupDefaults.Part part,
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
	 * The main assistant's choice between the scoped set and Unrestricted:
	 * Unrestricted is offered the scoped set in one click, listing what
	 * changes; the scoped set lists what it does not cover and offers
	 * Unrestricted, labelled with what that gives up.
	 */
	private static void permissionChoice(Readout d, AgentInfo.Summary a, Choice choice) {
		if (choice == null) return;
		if (unrestricted(a)) {
			d.note("Its deletes and overwrites don't ask you first, scheduled runs included.");
			if (choice.beside() != null) d.section("Your connections").prose(choice.beside());
			return;
		}
		boolean assistantSet = tau.model.AgentPermissions.assistantWords(
			a.permissions().stream().map(tau.model.AgentPermissions.Grant::sentence).toList());
		if (assistantSet) {
			d.section("Doesn't ask first").tip("What it does without waiting for you.");
			for (String s : tau.model.AgentPermissions.DOES_NOT_ASK) d.prose(s);
			d.section("Needs an extra grant").tip("What the scoped set doesn't cover: you add the grant, or a god does it.");
			for (String s : tau.model.AgentPermissions.NEEDS_MORE) d.prose(s);
		}
	}

	/**
	 * The buttons under what it may do: choosing each permission, then for one
	 * that is Unrestricted going back to the scoped set, if it is the main
	 * assistant, else making it Unrestricted, unless it was made to stay on
	 * this computer or by another agent. Empty when no choice is offered.
	 */
	static List<PressButton> choiceActions(JComponent parent, AgentInfo.Summary a, Choice choice) {
		if (choice == null) return List.of();
		Consumer<Boolean> set = choice.set();
		List<PressButton> out = new java.util.ArrayList<>();
		boolean wide = unrestricted(a), made = a.privacy() != null && a.privacy() != tau.model.PrivateAgent.State.NOT_PRIVATE;
		if (choice.rights() != null) {
			ACell held = convex.core.lang.RT.getIn(record(a), covia.api.Fields.CONFIG, covia.api.Fields.CAPS);
			ACell from = !wide ? held : AgentRights.start(a.standard(), made);
			if (from != null) out.add(Buttons.action(CHOOSE_RIGHTS, () -> RightsEditor.ask(parent, shownName(a), from, wide, made, a.standard(), maker(a),
				chosen -> choice.rights().accept(wide, chosen))));
		}
		if (wide && a.standard()) {
			out.add(Buttons.action(USE_SCOPED, () -> {
				if (Dialogs.confirm(parent, "Permissions", Dialogs.message("Use the scoped set for " + a.name() + "?",
					scopedChanges(a.name())), "Use the scoped set")) {
					set.accept(false);
				}
			}));
		}
		// Asked about by the app, which knows what is connected at that moment.
		if (!wide && !made && maker(a) == null) out.add(Buttons.danger(MAKE_UNRESTRICTED, () -> set.accept(true)));
		return List.copyOf(out);
	}

	/** The agent that made {@code a}, by name, or null when its owner did. */
	private static String maker(AgentInfo.Summary a) {
		return (a.uses() == null) ? null : a.uses().maker();
	}

	/** Whose permissions limit an agent another one made: the venue holds it to its maker's as well as its own. */
	static String madeBy(String name, String maker) {
		return maker + " made " + name + ", so " + name + " can never do more than " + maker + " may, whatever its own permissions say.";
	}

	/** What the permissions chip and row say on hover. */
	private static String permissionsTip(boolean wide, List<AllowedChange> always) {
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
	private static String shownName(AgentInfo.Summary a) {
		return (a.standard() && (a.name() == null || a.name().equals(a.id()))) ? APP_NAME : a.name();
	}

	/** Asks for new instructions, starting from the current ones, and saves them unless cancelled, blank or unchanged. */
	private static void editInstructions(JComponent parent, AgentInfo.Summary a, Consumer<String> save) {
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
	private static String limitNote(TurnLimit limit) {
		return "One step is one reply in which it uses tools, however many it uses at once. "
			+ (limit.perSubgoal() ? "Each goal and subgoal has this many steps to itself, and one that needs more stops unfinished."
				: "A turn that uses them all stops unfinished.");
	}

	/** Asks for a new limit, an empty field the default, until it is one Covia would follow; saves it unless cancelled or unchanged. */
	private static void editLimit(JComponent parent, String name, TurnLimit limit, Consumer<Long> save) {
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

	private static void list(Readout d, List<String> items, String whenEmpty) {
		if (items.isEmpty() && !whenEmpty.isEmpty()) d.note(whenEmpty);
		for (String s : items) d.prose(s);
	}

	private static String pinLine(AgentInfo.Pin pin) {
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

	private static String orDash(String s) {
		return (s == null || s.isBlank()) ? "—" : s;
	}
}
