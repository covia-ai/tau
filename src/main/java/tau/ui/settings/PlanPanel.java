package tau.ui.settings;

import java.awt.BorderLayout;
import java.awt.event.HierarchyEvent;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Consumer;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;

import com.formdev.flatlaf.FlatClientProperties;

import tau.plan.PlanClient;
import tau.plan.PlanRefusal;
import tau.plan.PlanState;
import tau.plan.PlanStatus;
import tau.ui.components.Buttons;
import tau.ui.components.Disclosure;
import tau.ui.components.IdentityMark;
import tau.ui.components.Labels;
import tau.ui.components.SelectableText;
import tau.ui.components.StatusBadge;
import tau.ui.components.Styles;
import tau.ui.components.Tone;
import net.miginfocom.swing.MigLayout;

/**
 * Settings → Plan: the paid plan on this computer. Free, waiting for a
 * browser checkout, paid (usage, today's limit, background work, billing),
 * and the plan's other states. Built only while the plan is on
 * ({@code plan.enabled}); drawn from {@link PlanState}, which the service
 * keeps honest. Sign-up and payment happen in the browser: no card detail is
 * ever asked for or kept here. Settings register: terse, each explanation at
 * its control.
 */
@SuppressWarnings("serial")
public final class PlanPanel extends JPanel {

	static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK);

	private final PlanState state;
	private final String agentId;
	private final Consumer<String> browser;
	private final ZoneId zone;
	private final JPanel form = new JPanel(new MigLayout("insets 24 28 20 28, fillx, wrap 1", "[grow,fill]", ""));
	private volatile String problem;
	private volatile boolean busy;

	/**
	 * @param state   this Home's plan
	 * @param agentId the user's Agent ID, whose mark and fingerprint also show on the sign-up page
	 * @param browser opens a page in the browser
	 */
	public PlanPanel(PlanState state, String agentId, Consumer<String> browser) {
		this(state, agentId, browser, ZoneId.systemDefault());
	}

	PlanPanel(PlanState state, String agentId, Consumer<String> browser, ZoneId zone) {
		super(new BorderLayout());
		this.state = state;
		this.agentId = agentId;
		this.browser = browser;
		this.zone = zone;
		form.setOpaque(false);
		JPanel wrap = new JPanel(new BorderLayout());
		wrap.setOpaque(false);
		wrap.add(form, BorderLayout.NORTH);
		add(tau.ui.components.Scrolls.vertical(wrap), BorderLayout.CENTER);
		state.addListener(() -> SwingUtilities.invokeLater(this::render));
		// While the page is on screen the plan is read again every few seconds, so a change made in
		// the browser (a cancel, a card fixed) shows here by itself, as a finished sign-up does.
		addHierarchyListener(e -> {
			if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) return;
			if (isShowing()) state.watch();
			else state.unwatch();
		});
		render();
	}

	/** Fetches the status (only when a plan is linked) and redraws. */
	public void refresh() {
		background(state::refresh);
	}

	/** Draws the page for the state as it stands. */
	void render() {
		form.removeAll();
		form.add(Styles.classes(Labels.text("Plan"), Styles.SECTION));
		PlanStatus s = state.status();
		switch (state.phase()) {
			case FREE -> free(s);
			case WAITING -> waiting();
			case LINKED -> {
				if (s == null) offlineOnly();
				else linked(s);
			}
		}
		if (problem != null) form.add(note(problem), "wmin 0, w 10::, gaptop 8");
		form.revalidate();
		form.repaint();
	}

	private String name() {
		return state.settings().name();
	}

	private void free(PlanStatus ended) {
		if (ended != null && ended.state() == PlanStatus.State.ENDED) {
			// The day it ended, never the period's end: a plan cancelled at once ended before that.
			Instant on = ended.endedOn(Instant.now());
			form.add(row("Ended", Tone.MUTED), "growx 0");
			form.add(note((on == null ? "Your plan has ended" : "Your plan ended on " + date(on))
				+ ". Your chats, memory, and skills are all still here."), "wmin 0, w 10::");
		} else {
			form.add(row("Free", Tone.MUTED), "growx 0");
			form.add(note("Own keys, or models included with " + name() + "."), "wmin 0, w 10::");
		}
		if (state.notice() != null) form.add(note(state.notice()), "wmin 0, w 10::, gaptop 4");
		JPanel actions = actions();
		JButton get = Buttons.primary("Get " + name());
		get.addActionListener(e -> startLink());
		JButton have = Buttons.secondary("I already have a plan");
		have.addActionListener(e -> background(state::restore));
		actions.add(get);
		actions.add(have);
		form.add(actions, "gaptop 12");
		form.add(note("Opens your browser to sign up and pay. Card details never reach Tau."), "wmin 0, w 10::");
		form.add(note("Free needs no account. " + name() + " uses an email address for billing."), "wmin 0, w 10::");
		form.add(Buttons.web("See what's included", () -> browser.accept(state.settings().appLink("plan"))),
			"growx 0, gaptop 4");
	}

	private void waiting() {
		PlanClient.Started w = state.waiting();
		JPanel id = new JPanel(new MigLayout("insets 0", "[]12[]", ""));
		id.setOpaque(false);
		id.add(new JLabel(IdentityMark.icon(agentId, 40)), "spany 2");
		JLabel code = Styles.classes(Labels.text(w == null ? "" : w.code()), Styles.LARGE, Styles.MONOSPACED);
		code.getAccessibleContext().setAccessibleName("Link code " + (w == null ? "" : w.code()));
		id.add(code, "wrap");
		id.add(Styles.classes(Labels.text(w == null ? "" : w.fingerprint()), Styles.MONOSPACED, Styles.MUTED));
		form.add(id, "growx 0");
		form.add(note("Check the page in your browser shows this same code."), "wmin 0, w 10::");
		form.add(Styles.classes(Labels.text("Waiting for payment to finish…"), Styles.STRONG), "gaptop 8");
		if (state.offline()) {
			form.add(note("Tau couldn't reach the plan service just now. It keeps checking while you wait."), "wmin 0, w 10::");
		}
		JPanel actions = actions();
		JButton again = Buttons.secondary("Open the page again");
		again.addActionListener(e -> {
			if (state.waiting() != null) browser.accept(state.waiting().checkoutUrl());
		});
		JButton cancel = Buttons.plain("Cancel");
		cancel.addActionListener(e -> state.cancelLink(null));
		actions.add(again);
		actions.add(cancel);
		form.add(actions, "gaptop 8");
	}

	private void offlineOnly() {
		form.add(row(name(), Tone.MUTED), "growx 0");
		form.add(note(state.signInRefused() ? SIGN_IN_REFUSED
			: "Can't check your plan right now. Included models keep working if your plan is active."), "wmin 0, w 10::");
	}

	private void linked(PlanStatus s) {
		String title = s.planName() == null ? name() : s.planName();
		switch (s.state()) {
			case ENDED -> {
				free(s);
				return;
			}
			case PAUSED -> {
				form.add(row(title, Tone.WARNING), "growx 0");
				form.add(note(paused(s.pausedReason())), "wmin 0, w 10::");
			}
			case PAST_DUE -> {
				form.add(row(title, Tone.WARNING), "growx 0");
				// Past its grace the service refuses as paused: never a date gone by, or "until ." with none.
				form.add(note(graceOver(s, Instant.now()) ? paused(PAYMENT_FAILED)
					: "Your last payment didn't go through. Included models keep working until " + date(s.graceUntil()) + "."),
					"wmin 0, w 10::");
			}
			case ACTIVE -> {
				form.add(row(title, Tone.SIGNED), "growx 0");
				if (s.periodEnd() != null) form.add(note((s.cancelAtPeriodEnd() ? "Ends " : "Renews ")
					+ date(s.periodEnd())), "wmin 0, w 10::");
			}
		}
		if (s.serviceStopped()) form.add(note(STOPPED), "wmin 0, w 10::, gaptop 4");
		if (state.signInRefused()) form.add(note(SIGN_IN_REFUSED), "wmin 0, w 10::, gaptop 4");
		else if (state.offline()) form.add(note("Can't check your plan right now. Included models keep working if your plan "
			+ "is active."), "wmin 0, w 10::, gaptop 4");

		// Usage: words beside the bar, never colour alone.
		form.add(Styles.classes(Labels.text("Usage"), Styles.SECTION), "gaptop 16");
		JProgressBar month = new JProgressBar(0, 100);
		month.setValue(s.monthPercent());
		month.putClientProperty(FlatClientProperties.PROGRESS_BAR_LARGE_HEIGHT, true);
		if (s.monthPercent() >= 80) Styles.add(month, Styles.WARNING);
		month.getAccessibleContext().setAccessibleName(s.monthPercent() + "% of this month's included usage");
		form.add(month, "growx");
		form.add(Labels.text(s.monthPercent() + "% of this month's included usage"
			+ (s.resetsAt() == null ? "" : " · Resets " + date(s.resetsAt()))), "wmin 0");
		if (s.monthPercent() >= 100) form.add(note("This month's included usage is used up."), "wmin 0, w 10::");
		else if (s.monthPercent() >= 80) form.add(note("Most of this month's usage is used."), "wmin 0, w 10::");
		form.add(Labels.text("Today: " + s.dayPercent() + "% of your daily limit"), "wmin 0, gaptop 6");
		String checking = checking(s);
		if (checking != null) form.add(note(checking), "wmin 0, w 10::");

		form.add(Styles.classes(Labels.text("Daily limit"), Styles.STRONG), "gaptop 12");
		JPanel steps = new JPanel(new MigLayout("insets 0, gap 6", "", ""));
		steps.setOpaque(false);
		javax.swing.ButtonGroup group = new javax.swing.ButtonGroup();
		for (int pct : new int[] { 25, 50, 75, 100 }) {
			JToggleButton b = tau.ui.shell.Keys.onEnter(new JToggleButton(pct + "%"));
			b.setSelected(s.dailyLimitPercent() == pct);
			b.getAccessibleContext().setAccessibleName("Daily limit " + pct + "% of the default");
			b.addActionListener(e -> background(() -> state.setDailyLimit(pct)));
			group.add(b);
			steps.add(b, "wmin pref");
		}
		form.add(steps, "growx 0");
		form.add(note("Stops a runaway task from using the month in a day."), "wmin 0, w 10::");

		// The service's background switch (PlanState.setBackgroundAllowed) has no control here yet:
		// nothing marks a request as scheduled or background, so the switch would change nothing.

		JPanel actions = actions();
		JButton billing = s.state() == PlanStatus.State.PAST_DUE ? Buttons.primary("Update card")
			: Buttons.secondary("Manage billing");
		billing.addActionListener(e -> openBilling());
		JButton unlink = Buttons.danger("Unlink this computer");
		unlink.addActionListener(e -> {
			int ok = JOptionPane.showConfirmDialog(this,
				"Included models stop working on this computer. Your plan and billing are not changed.",
				"Unlink this computer", JOptionPane.OK_CANCEL_OPTION);
			if (ok == JOptionPane.OK_OPTION) background(state::unlink);
		});
		actions.add(billing);
		actions.add(unlink);
		form.add(actions, "gaptop 16");
		form.add(note("What you send to an included model goes through Covia to that model's provider. Covia keeps "
			+ "the time, the model, and the usage for billing, and never your messages."), "wmin 0, w 10::, gaptop 8");
		form.add(Buttons.web("Where messages go", () -> browser.accept(state.settings().appLink("plan-data"))),
			"growx 0");
		form.add(details(s), "growx, gaptop 12");
	}

	/** The folded developer details: how long a sign-in token lasts, the endpoint, last sync. */
	private JComponent details(PlanStatus s) {
		JPanel body = new JPanel(new MigLayout("insets 4 0 0 0, fillx, wrap 2", "[][grow,fill]", ""));
		body.setOpaque(false);
		body.add(Labels.small("Sign-in lasts"));
		body.add(tokenHours(), "growx 0");
		body.add(note("Tau signs in to included models with a token it writes itself, and writes the next one before it "
			+ "runs out. If a copy were taken, it would work until it ends: a shorter time makes that sooner."),
			"span 2, growx, wmin 0, w 10::");
		body.add(Labels.small("Endpoint"));
		body.add(SelectableText.technical(state.settings().modelBase()).small(), "wmin 0");
		body.add(Labels.small("Last sync"));
		body.add(Labels.small(s.fetchedAt() == null ? "never" : tau.ui.components.Times.relative(s.fetchedAt().toEpochMilli(), System.currentTimeMillis())));
		return new Disclosure(Labels.text("Details"), body).compact();
	}

	/** How long each token for included models lasts: a few steps, and whatever else is already set. */
	private JComboBox<Integer> tokenHours() {
		int now = state.tokenHours();
		java.util.TreeSet<Integer> steps = new java.util.TreeSet<>(java.util.List.of(1, 4, 8, 12, PlanState.MAX_HOURS));
		steps.add(now);
		JComboBox<Integer> box = new JComboBox<>(steps.toArray(Integer[]::new));
		box.setRenderer(new javax.swing.DefaultListCellRenderer() {
			@Override
			public java.awt.Component getListCellRendererComponent(javax.swing.JList<?> list, Object value, int index,
					boolean selected, boolean focused) {
				return super.getListCellRendererComponent(list, value + (Integer.valueOf(1).equals(value) ? " hour" : " hours"),
					index, selected, focused);
			}
		});
		box.setSelectedItem(now);
		box.setName("plan-token-hours");
		box.getAccessibleContext().setAccessibleName("How long a sign-in token lasts");
		box.addActionListener(e -> background(() -> state.setTokenHours((Integer) box.getSelectedItem())));
		return box;
	}

	/** The service's reason for a payment that didn't go through, as its status words it. */
	static final String PAYMENT_FAILED = "the last payment didn't go through";
	static final String STOPPED = "Included models are paused for everyone while Covia fixes a problem. "
		+ "Use one of your own keys, or try again later.";
	public static final String BILLING_FAILED = "Tau couldn't open billing just now. Try again in a moment, or open your account "
		+ "from the receipt email.";
	static final String SIGN_IN_REFUSED = "The plan service doesn't accept this computer's sign-in, even after Tau renewed it. "
		+ "Included models are off here until it does. Your plan is not affected.";

	/** The paused line: the service's own words for the reason, or a next step when it gave none. */
	private static String paused(String reason) {
		// The status words its reason ("see billing" when it has none).
		if (reason == null || reason.isBlank() || reason.equals("see billing")) {
			return "Included models are paused. Check billing, or use one of your own keys.";
		}
		return "Included models are paused: " + reason + ".";
	}

	/** What is held for calls whose cost isn't known yet, which counts beside the usage shown; null when it is under 1%. */
	static String checking(PlanStatus s) {
		String month = s.monthChecking() > 0 ? s.monthChecking() + "% of this month's usage" : null;
		String day = s.dayChecking() > 0 ? s.dayChecking() + "% of today's limit" : null;
		if (month == null && day == null) return null;
		return "Also set aside: " + (month == null ? day : day == null ? month : month + " and " + day)
			+ ", for calls whose cost isn't known yet. What they didn't cost comes back once it is.";
	}

	/** Whether a past-due plan is beyond its grace, or has no date to keep working until. */
	static boolean graceOver(PlanStatus s, Instant now) {
		return s.graceUntil() == null || !s.graceUntil().isAfter(now);
	}

	String problem() {
		return problem;
	}

	Thread startLink() {
		return background(() -> {
			try {
				PlanClient.Started s = state.startLink();
				if (s == null) return; // this Tau already had a plan: restored, no checkout
				browser.accept(s.checkoutUrl());
				state.pollLink();
			} catch (PlanClient.Failure f) {
				// Linking is closed (before launch): the site explains the plan. Out of reach, the page says so.
				if ("plan_not_open".equals(f.code)) {
					browser.accept(state.settings().appLink("upgrade"));
					return;
				}
				throw f;
			}
		});
	}

	Thread openBilling() {
		return background(() -> {
			try {
				browser.accept(state.billingUrl());
			} catch (PlanClient.Failure f) {
				// The site's account page sends the owner back here for billing: say it, never loop.
				problem = BILLING_FAILED;
			}
		});
	}

	private interface Call {
		void run() throws Exception;
	}

	/** Runs a call off the event thread; a failure becomes a line on the page. */
	private Thread background(Call call) {
		if (busy) return new Thread(() -> { });
		busy = true;
		problem = null;
		Thread t = new Thread(() -> {
			try {
				call.run();
			} catch (PlanClient.Failure f) {
				problem = words(f);
			} catch (Exception e) {
				problem = "That didn't work. Nothing was changed.";
			} finally {
				busy = false;
				SwingUtilities.invokeLater(this::render);
			}
		}, "plan-settings");
		t.setDaemon(true);
		t.start();
		return t;
	}

	/** What kind of failure a call met, by its status and code. */
	enum Trouble {
		UNREACHABLE, BUSY, FAULT, SIGN_IN, NOT_FOUND, REFUSED
	}

	static Trouble trouble(PlanClient.Failure f) {
		if (f.unreachable()) return Trouble.UNREACHABLE;
		if (f.tokenRefused()) return Trouble.SIGN_IN;
		if (PlanRefusal.NOT_FOUND.equals(f.code)) return Trouble.NOT_FOUND;
		if (f.status == 429) return Trouble.BUSY;
		if (f.status >= 500) return Trouble.FAULT;
		return Trouble.REFUSED;
	}

	static String words(Trouble t) {
		return switch (t) {
			case UNREACHABLE -> "Tau couldn't reach the plan service. Nothing was changed. Check your connection, then try "
				+ "again in a moment.";
			case BUSY -> "The plan service is busy. Nothing was changed. Try again in a moment.";
			case FAULT -> "The plan service hit a problem. Try again in a moment.";
			case SIGN_IN -> "The plan service didn't accept this computer's sign-in, even after Tau renewed it. Nothing was "
				+ "changed. Try again later.";
			case NOT_FOUND -> "No plan found for this identity.";
			case REFUSED -> "The plan service refused that. Nothing was changed.";
		};
	}

	static String words(PlanClient.Failure f) {
		return words(trouble(f));
	}

	private String date(Instant t) {
		return t == null ? "" : DATE.format(t.atZone(zone));
	}

	private static StatusBadge row(String text, Tone tone) {
		return new StatusBadge(text, "wallet", tone);
	}

	private static SelectableText note(String text) {
		return SelectableText.description(text).small();
	}

	private static JPanel actions() {
		JPanel p = new JPanel(new MigLayout("insets 0, gap 8", "", ""));
		p.setOpaque(false);
		return p;
	}

	/** The page's words in order, for tests. */
	String text() {
		StringBuilder b = new StringBuilder();
		collect(form, b);
		return b.toString();
	}

	private static void collect(java.awt.Container c, StringBuilder b) {
		for (java.awt.Component k : c.getComponents()) {
			if (k instanceof JLabel l && l.getText() != null) b.append(l.getText()).append('\n');
			else if (k instanceof javax.swing.AbstractButton a && a.getText() != null) b.append(a.getText()).append('\n');
			else if (k instanceof javax.swing.text.JTextComponent t) b.append(t.getText()).append('\n');
			if (k instanceof java.awt.Container cc) collect(cc, b);
		}
	}
}
