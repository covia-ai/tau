package tau.ui.chat;

import java.awt.Component;
import java.awt.Dimension;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JTextArea;

import tau.SessionHistory;
import tau.ui.components.Clipboard;
import tau.ui.components.Disclosure;
import tau.ui.components.Labels;
import tau.ui.components.Panels;
import tau.ui.components.Reveal;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.components.Theme;

/**
 * One quiet summary line under a reply, "Used 3 tools · Show steps", that
 * opens to show the turn's intermediate work inline: the assistant's "let me
 * try…" narration and, for each tool call, a further expandable row
 * revealing the call's arguments and its result, or its route when it asked
 * another agent. Closed by default, and each message's line opens on its own,
 * so the final reply is what the eye lands on, with the detail one (or two)
 * clicks away. The line is a {@link Reveal}; each step is a
 * {@link Disclosure}; narration and results are {@link SelectableText} so
 * they can be selected and copied; each step's status is a badge with its
 * icon and word.
 *
 * <p>The same line shows the turn in flight: it reads "Using a tool…" while a
 * step runs, and {@link #update} grows the steps from the live turn, a running
 * tool step marked … until its result arrives. It then stays as the turn's
 * record once the reply lands. Closed, its routes are not on screen, so none
 * of them animates.
 */
@SuppressWarnings("serial")
final class ExpandableActivity extends JPanel {

	private static final int WRAP = 440;
	private static final int CHEVRON = 12;
	private static final int DETAIL_LIMIT = 1000;

	/**
	 * Which agent a tool step asked, and how that agent stands now, so the
	 * step can draw its route: null asks for plain rows.
	 */
	interface Asks {
		/** The agent {@code step} asked by name, or null. */
		tau.ui.orbit.Orbit.Node asked(SessionHistory.Step step);

		/** How {@code agent} stands as the window knows it (waiting on you), or null. */
		default tau.ui.orbit.OrbitPainter.State state(tau.ui.orbit.Orbit.Node agent) {
			return null;
		}

		/** What the owner answered {@code step}, a wait for them in the Inbox, or null while they haven't. */
		default String answered(SessionHistory.Step step) {
			return null;
		}

		/** The name of the agent this chat talks with, who asked the other agents, as the chat gives it now; or null. */
		default String asker() {
			return null;
		}

		/** The card for something the agent offered the owner to press, or null to show none. */
		default Component card(tau.Offer offer) {
			return null;
		}
	}

	/** The most cards one turn shows; the latest are kept. */
	static final int MAX_CARDS = 3;

	private final Asks asks;
	private final Runnable onToggle;
	private final Consumer<JTextArea> selectionSink;
	private final JPanel body = Panels.column();
	private final Reveal line;
	/** What the turn offered the owner to press, always in view under the steps line. */
	private final JPanel cards = Panels.column();
	private List<tau.Offer> offers = List.of();
	/** The steps as shown, in body order, so an update touches only what changed. */
	private final List<SessionHistory.Step> shown = new ArrayList<>();
	/** The turn as last given, so the steps from Home can be shown or folded again. */
	private SessionHistory.Activity latest;
	/** Whether the owner opened this turn's steps from Home with its link. */
	private boolean homeOpen;
	/** The link offering the steps from Home, last in the body; null when none. */
	private Component homeLink;

	/**
	 * @param a             the grouped narration and tool steps for one turn
	 * @param onToggle      run after expand/collapse so the host column can re-lay out
	 * @param selectionSink notified with a text area when it holds a selection, so
	 *                      the panel's copy shortcut can pick it up
	 */
	ExpandableActivity(SessionHistory.Activity a, Runnable onToggle, Consumer<JTextArea> selectionSink) {
		this(a, onToggle, selectionSink, null);
	}

	/** @param asks which agent each tool step asked, for its route; null for plain rows */
	ExpandableActivity(SessionHistory.Activity a, Runnable onToggle, Consumer<JTextArea> selectionSink, Asks asks) {
		this.asks = asks;
		this.onToggle = onToggle;
		this.selectionSink = selectionSink;
		setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
		setOpaque(false);
		setAlignmentX(LEFT_ALIGNMENT);

		body.setBorder(BorderFactory.createEmptyBorder(2, 12, 6, 4));
		line = new Reveal("steps", body).onChange(open -> relayout());
		line.setAlignmentX(LEFT_ALIGNMENT);
		add(line);
		add(line.body());
		cards.setAlignmentX(LEFT_ALIGNMENT);
		add(cards);
		HomeSteps.track(this);
		update(a);
	}

	/**
	 * Brings the chip up to date with a later view of the same turn, as the
	 * live turn grows: steps already shown stay as they are (a tool step the
	 * owner has opened stays open), a running tool step is replaced by its
	 * finished self, and new steps are appended.
	 */
	void update(SessionHistory.Activity a) {
		latest = a;
		List<SessionHistory.Step> all = a.steps();
		int home = (int) all.stream().filter(SessionHistory::fromHome).count();
		int work = all.size() - home;
		// The steps from Home are folded away unless the owner asked for them.
		boolean withHome = HomeSteps.shown() || homeOpen;
		List<SessionHistory.Step> steps = withHome ? all
			: all.stream().filter(st -> !SessionHistory.fromHome(st)).toList();
		if (homeLink != null) {
			body.remove(homeLink);
			homeLink = null;
		}
		for (int i = 0; i < steps.size(); i++) {
			SessionHistory.Step s = steps.get(i);
			if (i >= shown.size()) {
				body.add(row(s));
				shown.add(s);
				continue;
			}
			if (s.equals(shown.get(i))) continue;
			Component was = body.getComponent(i);
			Component now = row(s);
			if (was instanceof ToolStep open && now instanceof ToolStep fresh && open.isExpanded()) {
				fresh.setExpanded(true);
			}
			body.remove(i);
			body.add(now, i);
			shown.set(i, s);
		}
		while (shown.size() > steps.size()) {
			body.remove(shown.size() - 1);
			shown.remove(shown.size() - 1);
		}
		if (home > 0 && !HomeSteps.shown()) {
			homeLink = homeLink(home);
			body.add(homeLink);
		}
		int toolCount = (int) shown.stream().filter(st -> st.tool() && !SessionHistory.fromHome(st)).count();
		boolean going = shown.stream().anyMatch(st -> running(st) || st.error() && stillRunning(st.detail()));
		line.lead(summary(toolCount, going, (work == 0) ? home : 0));
		// A turn whose only steps are from Home shows no steps line unless they are asked for.
		setVisible(work > 0 || HomeSteps.shown());
		List<tau.Offer> now = all.stream().map(tau.Offer::of).filter(java.util.Objects::nonNull).distinct().toList();
		if (!now.equals(offers)) {
			offers = now;
			showCards();
		}
		relayout();
	}

	private void showCards() {
		cards.removeAll();
		if (asks == null) return;
		for (tau.Offer o : offers.subList(Math.max(0, offers.size() - MAX_CARDS), offers.size())) {
			Component card = asks.card(o);
			if (card == null) continue;
			cards.add(javax.swing.Box.createVerticalStrut(6));
			cards.add(card);
		}
	}

	/** Redraws after the View menu shows or folds away the steps from Home. */
	void homeStepsChanged() {
		if (latest != null) update(latest);
	}

	/** "2 steps from Home · Show" under the turn's own steps; Hide once open. */
	private Component homeLink(int count) {
		JPanel row = Panels.row();
		row.setAlignmentX(LEFT_ALIGNMENT);
		row.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
		row.add(Styles.classes(Labels.small(homeCount(count) + " · "), Styles.SMALL, Styles.MUTED));
		row.add(tau.ui.components.Buttons.quiet(homeOpen ? "Hide" : "Show", () -> {
			homeOpen = !homeOpen;
			update(latest);
		}));
		return row;
	}

	/** "1 step from Home", "2 steps from Home". */
	static String homeCount(int count) {
		return count + (count == 1 ? " step" : " steps") + " from Home";
	}

	private Component row(SessionHistory.Step s) {
		if (!s.tool()) return selectable(s.detail(), true);
		tau.ui.orbit.Orbit.Node asked = (asks != null) ? asks.asked(s) : null;
		if (asked == null) return new ToolStep(s);
		return new ToolStep(s, new RouteHeader(s, asked, asks.state(asked), asks::asker));
	}

	/** Redraws the routes' names, as when your agents' display names change. */
	void renamed() {
		showCards(); // each names the agent that offered it
		for (Component c : body.getComponents()) {
			if (c instanceof ToolStep t && t.route != null) {
				t.route.rename();
				t.header().getAccessibleContext().setAccessibleName(t.route.sentence());
			}
		}
	}

	/**
	 * A step's route header: Tau's core, a curve and the agent's planet, then
	 * "Asked Scout" (with the token for one that came through a token), the
	 * outcome on a second line, and the state's pill at the right. Its
	 * accessible name is the sentence: "Asked Scout, waiting on you".
	 */
	static RouteHeader routeHeader(SessionHistory.Step s, tau.ui.orbit.Orbit.Node agent, tau.ui.orbit.OrbitPainter.State now) {
		return new RouteHeader(s, agent, now, () -> null);
	}

	/**
	 * The pill's words for a step that asked {@code agent}. A finished step
	 * names its own state, "Answered Tau" with {@code asker} the agent that
	 * asked, so it never reads as the agent's state now (Scout may have
	 * answered and then asked the owner something). Never "Answered" for a
	 * failure.
	 */
	static String pillWords(SessionHistory.Step s, tau.ui.orbit.OrbitPainter.State now, String asker) {
		if (running(s) || s.error() && stillRunning(s.detail())) {
			return (now == tau.ui.orbit.OrbitPainter.State.WAITING) ? "waiting on you" : "working";
		}
		if (s.error()) {
			tau.ui.Problems.Problem p = (s.detail() == null) ? null : tau.ui.Problems.classify(s.detail());
			if (p != null && p.kind() == tau.ui.Problems.Kind.REFUSED) {
				return (p.ability() == null) ? "refused" : "refused: " + p.ability();
			}
			return "failed";
		}
		return (asker == null || asker.isBlank()) ? "Answered" : "Answered " + asker.strip();
	}

	/** The outcome line under "Asked Scout": the result's first line, the refusal, or that it is still going. */
	static String outcome(SessionHistory.Step s, tau.ui.orbit.OrbitPainter.State now) {
		if (running(s) || s.error() && stillRunning(s.detail())) {
			return (now == tau.ui.orbit.OrbitPainter.State.WAITING) ? "Waiting for your answer" : "Working on it";
		}
		if (s.error() && s.detail() != null) {
			tau.ui.Problems.Problem p = tau.ui.Problems.classify(s.detail());
			if (p.kind() == tau.ui.Problems.Kind.REFUSED) return p.what();
		}
		String text = said(s.detail());
		text = tau.KeyShapes.mask(text.replaceAll("\\s+", " ").strip().replaceFirst("^[-*•]\\s+", ""));
		return (text.length() > 90) ? text.substring(0, 89).strip() + "…" : text;
	}

	/** The words of a result: an agent's reply as its JSON carries it ("response", "output", "text"…), else the text itself. */
	static String said(String result) {
		if (result == null) return "";
		String t = result.strip();
		if (t.startsWith("{")) {
			try {
				String found = words(convex.core.lang.RT.ensureMap(convex.core.util.JSON.parse(t)), 0);
				if (found != null) return found;
			} catch (RuntimeException e) {
				// not JSON after all: the text as it is
			}
		}
		return t;
	}

	private static final String[] SAID = { "response", "output", "result", "answer", "text", "message", "content" };

	private static String words(convex.core.data.AMap<?, ?> m, int depth) {
		if (m == null || depth > 2) return null;
		for (String k : SAID) {
			convex.core.data.ACell v = m.get(convex.core.data.Strings.create(k));
			if (v instanceof convex.core.data.AString str && !str.toString().isBlank()) return str.toString();
			if (v instanceof convex.core.data.AMap<?, ?> inner) {
				String w = words(inner, depth + 1);
				if (w != null) return w;
			}
		}
		return null;
	}

	/** The header of a step that asked an agent. */
	@SuppressWarnings("serial")
	static final class RouteHeader extends JPanel {
		final tau.ui.orbit.Orbit.Node agent;
		final tau.ui.orbit.StepRoute mark;
		final JLabel who = new JLabel();
		final JLabel what;
		tau.ui.orbit.StepRoute.Pill pill;
		private final SessionHistory.Step step;
		private final tau.ui.orbit.OrbitPainter.State now;
		/** The name of the agent that asked, as the chat gives it now. */
		private final java.util.function.Supplier<String> asker;
		private final JPanel right = new JPanel(new java.awt.GridBagLayout());

		RouteHeader(SessionHistory.Step s, tau.ui.orbit.Orbit.Node agent, tau.ui.orbit.OrbitPainter.State now,
				java.util.function.Supplier<String> asker) {
			super(new java.awt.BorderLayout(8, 0));
			setOpaque(false);
			this.agent = agent;
			this.step = s;
			this.now = now;
			this.asker = asker;
			boolean going = running(s) || s.error() && stillRunning(s.detail());
			String words = pillWords(s, now, asker.get());
			tau.ui.orbit.OrbitPainter.State drawn = !going ? (words.startsWith("refused")
				? tau.ui.orbit.OrbitPainter.State.REFUSED : tau.ui.orbit.OrbitPainter.State.IDLE)
				: (now == tau.ui.orbit.OrbitPainter.State.WAITING ? now : tau.ui.orbit.OrbitPainter.State.WORKING);
			mark = new tau.ui.orbit.StepRoute(tau.ui.orbit.Orbit.planet(agent, drawn,
				words.startsWith("refused: ") ? words.substring(9) : null), going);
			add(mark, java.awt.BorderLayout.WEST);
			JPanel text = Panels.column();
			Styles.classes(who, Styles.SMALL, Styles.STRONG);
			text.add(who);
			what = Styles.classes(Labels.small(outcome(s, now)), Styles.SMALL, Styles.MUTED);
			text.add(what);
			add(text, java.awt.BorderLayout.CENTER);
			pill = new tau.ui.orbit.StepRoute.Pill(words, "waiting on you".equals(words));
			right.setOpaque(false);
			right.add(pill);
			add(right, java.awt.BorderLayout.EAST);
			rename();
		}

		/** The agents' display names as the sidebar gives them now: the one asked, and in the pill the one that asked. */
		void rename() {
			String name = tau.ui.orbit.Orbit.nameOf(agent.colourKey(), agent.name());
			who.setText("Asked " + name + (agent.token() != null ? " · token " + agent.token() : ""));
			String words = pillWords(step, now, asker.get());
			if (!words.equals(pill.text())) {
				right.remove(pill);
				pill = new tau.ui.orbit.StepRoute.Pill(words, pill.amber());
				right.add(pill);
				right.revalidate();
				right.repaint();
			}
			getAccessibleContext().setAccessibleName(sentence());
		}

		/** The row read out: "Asked Scout, waiting on you", "Asked Scout, answered Tau". */
		String sentence() {
			String state = pill.text();
			return who.getText() + ", " + (state.isEmpty() ? state : Character.toLowerCase(state.charAt(0)) + state.substring(1));
		}
	}

	/** The words before "Show steps": "Using a tool… · " while one runs, then "Used 3 tools · ". */
	static String summary(int toolCount, boolean going, int homeOnly) {
		if (!going && toolCount == 0 && homeOnly > 0) return homeCount(homeOnly) + " · ";
		return summary(toolCount, going);
	}

	static String summary(int toolCount, boolean going) {
		if (going) return "Using a tool… · ";
		if (toolCount == 1) return "Used 1 tool · ";
		if (toolCount > 1) return "Used " + toolCount + " tools · ";
		return "";
	}

	/** The summary line, for tests. */
	Reveal line() {
		return line;
	}

	/** The opened steps' rows, for tests. */
	JPanel body() {
		return body;
	}

	/** Re-lay out this chip and let the host column reflow around it. */
	private void relayout() {
		revalidate();
		if (onToggle != null) onToggle.run();
	}

	/** A selectable run of muted text that reports its selection to the panel. */
	private SelectableText selectable(String text, boolean italic) {
		SelectableText t = new SelectableText(text).unfocusable().muted().small().wrapAt(WRAP);
		if (italic) t.italic();
		if (selectionSink != null) {
			t.addCaretListener(e -> {
				if (e.getDot() != e.getMark()) selectionSink.accept(t);
			});
		}
		return t;
	}

	/** A tool step whose result has not arrived: only the live turn has these. */
	private static boolean running(SessionHistory.Step s) {
		return s.tool() && s.detail() == null;
	}

	/**
	 * The header of a tool step, one line of the turn's timeline: the tool's
	 * name in mono, then its status as a badge (icon, word and colour, never
	 * colour alone): Running until its result arrives, then Done or Failed, or
 * Finished later for a call whose outcome came with a later reply, or
 * Stopped for one the owner stopped.
	 */
	private static JPanel stepHeader(SessionHistory.Step s, java.util.function.Function<SessionHistory.Step, String> answers) {
		JPanel row = Panels.row();
		boolean home = SessionHistory.fromHome(s);
		// A step from Home reads in words (its venue name stays on the tooltip and Copy tool name).
		JLabel name = home ? Styles.classes(Labels.text(homeLabel(s.title())), Styles.SMALL, Styles.MUTED)
			: Styles.classes(Labels.text(s.title()), Styles.SMALL, Styles.MONOSPACED);
		if (home) name.setToolTipText(s.title());
		name.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 8));
		row.add(name);
		// A step from Home is the venue's own, not the agent's work: tagged so, not Done.
		row.add(home ? new tau.ui.components.StatusBadge("Home", "house", tau.ui.components.Tone.MUTED) : statusBadge(s, answers));
		return row;
	}

	/** A step from Home in words: what the venue handed the assistant, not the name it records it under. */
	static String homeLabel(String venueName) {
		if (covia.adapter.agent.ContextAssembler.PINNED_CONTEXT_TOOL.equals(venueName)) return "Pinned memory";
		if (covia.adapter.agent.ContextAssembler.LOADED_CONTEXT_TOOL.equals(venueName)) return "Loaded context";
		if (covia.adapter.agent.ContextAssembler.GET_JOB_RESULTS_TOOL.equals(venueName)) return "Results of earlier jobs";
		if (covia.adapter.agent.ContextAssembler.TOOL_CALL_OUTCOME_TOOL.equals(venueName)) return "Outcome of an earlier call";
		return venueName;
	}

	/** A step that waits for the owner's answer in the Inbox. */
	static final String WAITING_FOR_YOU = "Waiting for you";
	/** A step the owner stopped. */
	static final String STOPPED = "Stopped";
	static final String STOPPED_TIP = "You stopped this step. The assistant went on without its result.";

	/** A step's status as a badge. */
	static tau.ui.components.StatusBadge statusBadge(SessionHistory.Step s) {
		return statusBadge(s, null);
	}

	/** As above; {@code answers}: what the owner answered a waiting step, or null while they haven't. */
	static tau.ui.components.StatusBadge statusBadge(SessionHistory.Step s,
			java.util.function.Function<SessionHistory.Step, String> answers) {
		if (running(s)) return tau.ui.components.StatusBadge.running();
		// A call still running past its time limit carries on as a job, its outcome to come.
		if (s.error() && stillRunning(s.detail())) return tau.ui.components.StatusBadge.running();
		// Its outcome shows as Done or Failed under the reply it led to, so not twice.
		if (s.settledLater()) return new tau.ui.components.StatusBadge("Finished later", "clock", tau.ui.components.Tone.MUTED);
		// The owner's own choice, so muted, never Failed.
		if (tau.chat.LiveTurn.stopped(s)) {
			tau.ui.components.StatusBadge b = new tau.ui.components.StatusBadge(STOPPED, "square", tau.ui.components.Tone.MUTED);
			b.setToolTipText(STOPPED_TIP);
			return b;
		}
		if (tau.chat.ClaimCheck.waitingForOwner(s)) {
			String answer = (answers == null) ? null : answers.apply(s);
			if (tau.WebGateway.ANSWER_APPROVED.equals(answer) || tau.WebGateway.ANSWER_ALLOWED.equals(answer)) {
				return new tau.ui.components.StatusBadge(answer, "circle-check", tau.ui.components.Tone.SUCCESS);
			}
			if (answer != null) return new tau.ui.components.StatusBadge(answer, "circle-x", tau.ui.components.Tone.ERROR);
			return new tau.ui.components.StatusBadge(WAITING_FOR_YOU, "hourglass", tau.ui.components.Tone.WARNING);
		}
		return s.error() ? new tau.ui.components.StatusBadge("Failed", "circle-alert", tau.ui.components.Tone.ERROR)
			: new tau.ui.components.StatusBadge("Done", "circle-check", tau.ui.components.Tone.SUCCESS);
	}

	/**
	 * Covia's result for a tool call still running at its time limit, as its
	 * own wording reads with the call, the limit and the job filled in.
	 * Covia says so only in that result's words, so they are matched from its
	 * published templates rather than copied.
	 */
	private static final List<java.util.regex.Pattern> STILL_RUNNING = List.of(
		template(covia.adapter.agent.AbstractLLMAdapter.TOOL_STILL_RUNNING),
		template(covia.adapter.agent.AbstractLLMAdapter.TOOL_STILL_RUNNING_UNTRACKED));

	static boolean stillRunning(String result) {
		if (result == null) return false;
		for (java.util.regex.Pattern p : STILL_RUNNING) {
			if (p.matcher(result).matches()) return true;
		}
		return false;
	}

	/** A pattern matching {@code format} filled in: any text for each {@code %s}, digits for each {@code %d}. */
	private static java.util.regex.Pattern template(String format) {
		StringBuilder regex = new StringBuilder();
		java.util.regex.Matcher m = java.util.regex.Pattern.compile("%[sd]").matcher(format);
		int at = 0;
		while (m.find()) {
			regex.append(java.util.regex.Pattern.quote(format.substring(at, m.start())));
			regex.append(m.group().equals("%d") ? "\\d+" : ".+?");
			at = m.end();
		}
		regex.append(java.util.regex.Pattern.quote(format.substring(at)));
		return java.util.regex.Pattern.compile(regex.toString(), java.util.regex.Pattern.DOTALL);
	}

	/** The body of a tool step: its input arguments and its result, each under a caption. */
	private JPanel stepDetail(SessionHistory.Step s) {
		JPanel detail = Panels.column();
		detail.setBorder(BorderFactory.createEmptyBorder(0, 18, 4, 2));
		if (has(s.call())) {
			detail.add(caption("Input"));
			detail.add(selectable(truncate(s.call()), false));
		}
		if (has(s.detail())) {
			detail.add(caption("Result"));
			detail.add(selectable(truncate(s.detail()), false));
		}
		return detail;
	}

	private static JLabel caption(String text) {
		JLabel l = Labels.caption(text);
		l.setBorder(BorderFactory.createEmptyBorder(4, 0, 1, 0));
		return l;
	}

	private static boolean has(String s) {
		return s != null && !s.isBlank();
	}

	private static String truncate(String s) {
		return (s.length() <= DETAIL_LIMIT) ? s : s.substring(0, DETAIL_LIMIT) + "…";
	}

	/** No wider than the row it sits in, so an opened route's outcome gives way and its pill stays in view. */
	@Override
	public Dimension getPreferredSize() {
		Dimension p = super.getPreferredSize();
		java.awt.Container row = getParent();
		if (row != null && row.getWidth() > 0) {
			java.awt.Insets in = row.getInsets();
			p.width = Math.min(p.width, Math.max(0, row.getWidth() - in.left - in.right));
		}
		return p;
	}

	@Override
	public Dimension getMaximumSize() {
		Dimension p = getPreferredSize();
		return new Dimension(Math.min(p.width, 680), p.height);
	}

	/** One tool call as its own expandable row; a right-click offers copy actions. */
	private final class ToolStep extends Disclosure {

		private final SessionHistory.Step step;
		/** Its route header, for a step that asked an agent; else null. */
		final RouteHeader route;

		ToolStep(SessionHistory.Step s) {
			this(s, null);
		}

		ToolStep(SessionHistory.Step s, RouteHeader route) {
			super(route != null ? route : stepHeader(s, ExpandableActivity.this.asks == null ? null
				: ExpandableActivity.this.asks::answered), stepDetail(s), CHEVRON);
			this.step = s;
			this.route = route;
			if (route != null) header().getAccessibleContext().setAccessibleName(route.sentence());
			compact();
			onToggle(ExpandableActivity.this::relayout);
			onPopup(this::menu);
			header().setMargin(new Insets(1, 4, 1, 4));
			setBorder(BorderFactory.createEmptyBorder(1, 0, 2, 0));
		}

		/** Right-click menu: copy this tool call's input, result, or both. */
		private JPopupMenu menu() {
			JPopupMenu m = new JPopupMenu();
			boolean hasInput = has(step.call());
			boolean hasResult = has(step.detail());
			if (hasInput) m.add(item("Copy input", step.call()));
			if (hasResult) m.add(item("Copy result", step.detail()));
			if (hasInput && hasResult) m.add(item("Copy input & result", combined()));
			if (m.getComponentCount() == 0) m.add(item("Copy tool name", step.title()));
			return m;
		}

		private static JMenuItem item(String label, String text) {
			JMenuItem i = new JMenuItem(label);
			i.addActionListener(e -> Clipboard.copy(text));
			return i;
		}

		private String combined() {
			StringBuilder sb = new StringBuilder(step.title()).append('\n');
			if (has(step.call())) sb.append("\nInput:\n").append(step.call());
			if (has(step.detail())) sb.append("\nResult:\n").append(step.detail());
			return sb.toString();
		}
	}
}
