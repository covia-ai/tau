package tau.ui.inspect;

import static tau.Tau.APP_NAME;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;

import java.awt.BorderLayout;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;

import tau.AgentInfo;
import tau.chat.AgentActivity;
import tau.ui.components.Badge;
import tau.ui.components.Borders;
import tau.ui.components.Buttons;
import tau.ui.components.Chip;
import tau.ui.components.Dialogs;
import tau.ui.components.Labels;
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
 * the instructions of one of the owner's own agents can be edited in place.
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
		return view(a, call, saveInstructions, stop, null);
	}

	/**
	 * As {@link #view(AgentInfo.Summary, AgentActivity.Call, Consumer, Runnable)}; {@code setUnrestricted},
	 * for the main assistant, switches it between the scoped set (false) and
	 * Unrestricted (true) once the owner confirms; null when not offered.
	 */
	public static JComponent view(AgentInfo.Summary a, AgentActivity.Call call, Consumer<String> saveInstructions,
			Runnable stop, Consumer<Boolean> setUnrestricted) {
		JPanel view = new JPanel(new BorderLayout());
		view.setOpaque(false);
		view.add(header(a, call, stop), BorderLayout.NORTH);
		view.add(Scrolls.vertical(document(a, saveInstructions, setUnrestricted)), BorderLayout.CENTER);
		return view;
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
		JPanel title = new JPanel(new MigLayout("insets 0, gap 10", "", ""));
		title.setOpaque(false);
		// The name everyday screens use: the standard agent without a configured name is the app itself.
		String shown = (a.standard() && (a.name() == null || a.name().equals(a.id()))) ? APP_NAME : a.name();
		title.add(Labels.section(shown), "wmin 0");
		StatusLabel state = state(a);
		state.setToolTipText(a.error());
		title.add(state);
		Chip kind = new Chip(a.standard() ? "Standard" : "Custom");
		kind.setToolTipText(a.standard()
			? APP_NAME + "'s standard agent: its model and instructions follow Settings and config.json."
			: "Created from the agents pane; it keeps the model and instructions it was given.");
		title.add(kind);
		if (stop != null && "RUNNING".equals(a.status())) {
			JButton button = Buttons.small("Stop");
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
		h.add(tau.ui.components.SelectableText.description("Lives on this computer · " + activity(a)).small(),
			"growx, wmin 0, w 10::");
		return h;
	}

	private static StatusLabel state(AgentInfo.Summary a) {
		String words = AgentInfo.state(a.status());
		if (a.error() != null) return new StatusLabel(words, "circle-alert", Tone.ERROR);
		return switch (a.status() == null ? "" : a.status()) {
			case "RUNNING" -> new StatusLabel(words, "loader-circle", Tone.ACCENT);
			case "SLEEPING" -> new StatusLabel(words, "moon", Tone.MUTED);
			case "SUSPENDED" -> new StatusLabel(words, "circle-pause", Tone.WARNING);
			case "TERMINATED" -> new StatusLabel(words, "circle-x", Tone.MUTED);
			default -> new StatusLabel(words, "info", Tone.MUTED);
		};
	}

	static Readout document(AgentInfo.Summary a, Consumer<String> saveInstructions) {
		return document(a, saveInstructions, null);
	}

	static Readout document(AgentInfo.Summary a, Consumer<String> saveInstructions, Consumer<Boolean> setUnrestricted) {
		Readout d = new Readout();
		if (a.error() != null) {
			d.pair("Last error", a.error(), Styles.ERROR).tip("What stopped the agent, as the venue reports it.");
		}
		d.pair("Id", a.id()).tip("The name the venue knows the agent by. Its record lives under it in the owner's namespace.");
		d.pair("Agent ID", a.did()).tip("The agent's own identifier (its DID), distinct from its owner's: the address it acts as. It has no key of its own; it acts under its owner's identity, within its capabilities.");
		d.pair("Owner", a.ownerName() + "  ·  " + a.ownerDID()).tip("The user the agent belongs to and acts for.");
		d.pair("Model", orDash(a.model())).tip("The model operation its replies run through.");
		d.pair("Operation", orDash(a.operation())).tip("The agent operation " + APP_NAME + " invokes to chat with it.");
		d.pair("Tasks", Long.toString(a.tasks())).tip("Tasks on the agent's queue.");
		d.pair("Timeline", a.timelineLength() + " event" + (a.timelineLength() == 1 ? "" : "s"))
			.tip("Events the venue has recorded on the agent's timeline.");

		d.section("What it may do").tip("Its permissions, as the venue checks them on every call. Overwrites and "
			+ "deletes that ask you first wait for your approval in the Inbox.");
		String privacy = privacyLine(a.privacy());
		if (privacy != null) {
			d.pair("Privacy", privacy, a.privacy() == tau.model.PrivateAgent.State.PRIVATE ? Styles.SUCCESS : Styles.WARNING)
				.tip("Made from the private template: it stays on this computer while its permissions are the template's "
					+ "(or fewer) and its model is an Ollama model here.");
		}
		if (a.permissions() != null) {
			for (String p : a.permissions()) {
				if (tau.model.AgentPermissions.UNRESTRICTED_WORDS.equals(p)) d.pair("Permissions", p, Styles.WARNING);
				else d.prose(p);
			}
		}
		permissionChoice(d, a, setUnrestricted);

		d.section("System prompt").tip("The instructions that open every turn: the agent's identity and role.");
		d.prose(orDash(a.systemPrompt()));
		if (saveInstructions != null) {
			d.link("Edit instructions", () -> editInstructions(d, a, saveInstructions));
		} else if (a.standard()) {
			d.note("Set in Settings and config.json.");
		}
		d.section("In every turn").tip("Context pinned by configuration: read afresh each turn and watched for change, "
			+ "so the agent always has it without loading anything.");
		for (String c : a.context()) d.prose(c);
		for (AgentInfo.Pin pin : a.pins()) d.prose(pinLine(pin)).tip("A pinned load: what it refers to, its kind, "
			+ "its label in the context, and the most of it that is placed there.");
		if (a.context().isEmpty() && a.pins().isEmpty()) d.note("Nothing pinned.");

		d.section("Always-on tools").tip("Tools the agent has without loading anything.");
		if (a.defaultTools()) d.prose("Read-only workspace access (covia read/list/inspect)");
		for (String t : a.tools()) d.prose(t);
		if (!a.defaultTools() && a.tools().isEmpty()) d.note("None.");
		d.section("Skill libraries").tip("The skillsets the agent searches for skills, in order; the first skill "
			+ "of a name wins.");
		list(d, a.skillsets(), "None: the agent cannot discover skills.");
		if (!a.unavailable().isEmpty()) {
			d.section("Unavailable", Styles.ERROR).tip("Configured entries that did not resolve.");
			list(d, a.unavailable(), "");
		}
		d.note("Everything else arrives by loading a skill that grants it.");

		d.section("Raw").tip("The venue's own summary of the agent, as JSON.");
		d.excerpt(a.rawJson(), true);
		return d;
	}

	/** Asks for new instructions, starting from the current ones, and saves them unless cancelled, blank or unchanged. */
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
	static boolean unrestricted(AgentInfo.Summary a) {
		return a.permissions() == null || a.permissions().equals(List.of(tau.model.AgentPermissions.UNRESTRICTED_WORDS));
	}

	/**
	 * The main assistant's choice between the scoped set and Unrestricted:
	 * Unrestricted is offered the scoped set in one click, listing what
	 * changes; the scoped set lists what it does not cover and offers
	 * Unrestricted, labelled with what that gives up.
	 */
	private static void permissionChoice(Readout d, AgentInfo.Summary a, Consumer<Boolean> setUnrestricted) {
		if (setUnrestricted == null) return;
		if (unrestricted(a)) {
			d.note("Its deletes and overwrites don't ask you first, scheduled runs included.");
			d.link("Use the scoped set…", () -> {
				if (Dialogs.confirm(d, "Use the scoped set for " + a.name() + "?", scopedChanges(a.name()))) {
					setUnrestricted.accept(false);
				}
			});
			return;
		}
		boolean assistantSet = tau.model.AgentPermissions.words(tau.model.AgentPermissions.ASSISTANT).equals(a.permissions());
		if (assistantSet) {
			d.section("Doesn't ask first").tip("What it does without waiting for you.");
			for (String s : tau.model.AgentPermissions.DOES_NOT_ASK) d.prose(s);
			d.section("Needs an extra grant").tip("What the scoped set doesn't cover: you add the grant, or a god does it.");
			for (String s : tau.model.AgentPermissions.NEEDS_MORE) d.prose(s);
		}
		d.link("Make it Unrestricted…", () -> {
			if (Dialogs.confirmDanger(d, "Make " + a.name() + " Unrestricted?", unrestrictedWarning(a.name()))) {
				setUnrestricted.accept(true);
			}
		});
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

	private static void editInstructions(JComponent parent, AgentInfo.Summary a, Consumer<String> save) {
		TextArea area = new TextArea(16, 60);
		area.setLineWrap(true);
		area.setWrapStyleWord(true);
		area.setText((a.systemPrompt() == null) ? "" : a.systemPrompt());
		area.setCaretPosition(0);
		JPanel form = new JPanel(new MigLayout("insets 8, fill, wrap 1", "[grow,fill]", "[grow,fill][]"));
		form.setOpaque(false);
		form.add(Scrolls.vertical(area), "wmin 0, hmin 200");
		form.add(Labels.small("They open every turn, scheduled runs included, from the next one."));
		if (!Dialogs.form(parent, a.name() + "'s instructions", form)) return;
		String text = area.getText().trim();
		if (!text.isEmpty() && !text.equals(a.systemPrompt())) save.accept(text);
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
