package tau.ui.nav;

import java.awt.Component;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Predicate;

import javax.swing.JComponent;

/**
 * Where the owner is in the window, and the way back: the one thing that
 * moves between screens ({@code docs/NAVIGATION.md}). A link, a shortcut or a
 * command asks it to {@link #go}; a page that moved by itself, as when a tab
 * is chosen on it, says it has {@link #moved}. Back returns to where the owner
 * just was. Where the owner is, is always what the pages say is on view, so
 * going to something that is no longer there lands on what took its place. The
 * history is kept in memory only. Event thread.
 */
public final class Navigator {

	/** How many steps back are kept. */
	static final int LIMIT = 50;

	private final NavPage root;
	private final Deque<NavPoint> back = new ArrayDeque<>();
	private final Deque<NavPoint> forward = new ArrayDeque<>();
	private final List<Runnable> listeners = new ArrayList<>();
	private NavPoint current;
	private boolean moving;
	private Predicate<NavPoint> gate = point -> true;

	/** A navigator of {@code root}'s pages, starting from what is on view. */
	public Navigator(NavPage root) {
		this.root = root;
		this.current = here();
	}

	/** Makes this the navigator of everything inside {@code c}. */
	public void install(JComponent c) {
		c.putClientProperty(Navigator.class, this);
	}

	/** The navigator of the window {@code c} is in ({@link #install}), or null outside one. */
	public static Navigator of(Component c) {
		for (Component p = c; p != null; p = p.getParent()) {
			if (p instanceof JComponent j && j.getClientProperty(Navigator.class) instanceof Navigator n) return n;
		}
		return null;
	}

	/** Page {@code c} moved by itself, such as to another of its tabs: a step, if it is on view. */
	public static void moved(Component c) {
		Navigator n = of(c);
		if (n != null) n.moved();
	}

	/** Page {@code c} finished with what was open inside it and closed it: Back does not open that again. */
	public static void closed(Component c) {
		Navigator n = of(c);
		if (n != null) n.closed();
	}

	/**
	 * Page {@code c} shows something else, or the same under another name,
	 * without the owner going anywhere: its content has loaded, or was renamed.
	 * Where the owner is follows it, with no step added.
	 */
	public static void settled(Component c) {
		Navigator n = of(c);
		if (n != null) n.settled();
	}

	/** {@code gone} and everything inside it no longer exists: neither Back nor Forward leads there. */
	public static void forget(Component c, NavPoint gone) {
		Navigator n = of(c);
		if (n != null) n.forget(gone);
	}

	/** Asks {@code gate} before each move the owner makes; where it answers false they stay where they are. */
	public void gate(Predicate<NavPoint> gate) {
		this.gate = gate;
	}

	/**
	 * Goes to {@code point}. Going where the owner already is shows it afresh and adds no step.
	 *
	 * @return false when the owner chose to stay ({@link #mayGo}): whatever was to follow the move is off too
	 */
	public boolean go(NavPoint point) {
		if (moving) {
			open(point, true); // a page that sends its visitor on: one move
			return true;
		}
		if (!mayGo(point)) return false;
		if (!gate.test(point)) return true; // put off, not turned down
		quietly(() -> open(point, true));
		step();
		changed();
		return true;
	}

	/**
	 * Whether the owner may go from where they are to {@code point}: each page
	 * they would leave is asked ({@link NavPage#mayLeave}), and may ask them.
	 * {@link #go}, {@link #back} and {@link #forward} do this themselves. Ask
	 * it first where something else happens before the move.
	 */
	public boolean mayGo(NavPoint point) {
		if (moving) return true;
		NavPoint from = here(), to = settledAt(point), reached = null;
		NavPage page = root;
		for (String step : from.steps()) {
			reached = (reached == null) ? NavPoint.of(step) : reached.to(step);
			if (page == null) return true;
			if (!to.within(reached) && !page.mayLeave(step)) return false;
			page = page.inside(step);
		}
		return true;
	}

	/** {@code point} down to the step its last page opens on. */
	private NavPoint settledAt(NavPoint point) {
		NavPage page = root;
		for (String s : point.steps()) page = (page == null) ? null : page.inside(s);
		NavPoint to = point;
		while (page != null && page.front() != null) {
			String step = page.front();
			to = to.to(step);
			page = page.inside(step);
		}
		return to;
	}

	void moved() {
		if (!moving && step()) changed();
	}

	/** Makes what is on view the current point; false when it was already. */
	private boolean step() {
		NavPoint now = here();
		if (now.equals(current)) return false;
		push(back, current);
		forward.clear();
		current = now;
		return true;
	}

	void closed() {
		NavPoint gone = current;
		if (moving || here().equals(gone)) return;
		forget(gone);
		settled();
	}

	void settled() {
		if (moving) return; // the move under way says where it ended
		current = here();
		while (current.equals(back.peek())) back.pop();
		while (current.equals(forward.peek())) forward.pop();
		changed();
	}

	void forget(NavPoint gone) {
		back.removeIf(p -> p.within(gone));
		forward.removeIf(p -> p.within(gone));
		changed();
	}

	/** Returns to where the owner just was; false when there is nowhere to return to, or they chose to stay. */
	public boolean back() {
		return travel(back, forward);
	}

	/** Undoes a {@link #back}; false when there is none to undo, or they chose to stay. */
	public boolean forward() {
		return travel(forward, back);
	}

	private boolean travel(Deque<NavPoint> from, Deque<NavPoint> to) {
		while (!from.isEmpty()) {
			if (!mayGo(from.peek())) return false;
			NavPoint target = from.pop();
			quietly(() -> open(target, false));
			NavPoint now = here();
			if (now.equals(current)) continue; // what was there has gone, leaving the owner here: one further
			push(to, current);
			current = now;
			changed();
			return true;
		}
		changed();
		return false;
	}

	/** Shows {@code point} as the first place of a new history: for another user, or a fresh start. */
	public void start(NavPoint point) {
		quietly(() -> open(point, true));
		clear();
	}

	/** Empties the history, staying where the owner is. */
	public void clear() {
		back.clear();
		forward.clear();
		current = here();
		changed();
	}

	/** Shows where the owner is afresh, as when the layout changed. */
	public void show() {
		quietly(() -> open(current, true));
		settled(); // the layout may have redirected the page, as the bottom bar sends Record to Jobs
	}

	/** Runs {@code work}, which moves the pages about without taking the owner anywhere. */
	public void quietly(Runnable work) {
		boolean was = moving;
		moving = true;
		try {
			work.run();
		} finally {
			moving = was;
		}
	}

	/** Opens {@code point} level by level; unless {@code afresh}, a level already on view is left as it is. */
	private void open(NavPoint point, boolean afresh) {
		NavPage page = root;
		for (String step : point.steps()) {
			if (page == null) return;
			if (afresh || !step.equals(page.at())) page.open(step);
			page = page.inside(step);
		}
		if (page != null && (afresh || page.at() != null)) page.open(null);
	}

	/** What the pages say is on view. */
	private NavPoint here() {
		return asLeft(null);
	}

	/** {@code point} with whatever was last on view inside it, as a place in the sidebar reopens. */
	public NavPoint asLeft(NavPoint point) {
		List<String> steps = new ArrayList<>((point == null) ? List.of() : point.steps());
		NavPage page = root;
		for (String s : steps) page = (page == null) ? null : page.inside(s);
		while (page != null && page.at() != null) {
			String step = page.at();
			steps.add(step);
			page = page.inside(step);
		}
		return new NavPoint(steps);
	}

	private static void push(Deque<NavPoint> stack, NavPoint point) {
		if (point.equals(stack.peek())) return;
		stack.push(point);
		if (stack.size() > LIMIT) stack.removeLast();
	}

	public NavPoint current() {
		return current;
	}

	public boolean canGoBack() {
		return !back.isEmpty();
	}

	public boolean canGoForward() {
		return !forward.isEmpty();
	}

	/** The name of where Back leads, or null. */
	public String backName() {
		return back.isEmpty() ? null : trail(back.peek()).getLast().name();
	}

	/** The name of where Forward leads, or null. */
	public String forwardName() {
		return forward.isEmpty() ? null : trail(forward.peek()).getLast().name();
	}

	/** Where the owner is, from the place down to the page or item, each level by its name. */
	public List<Crumb> trail() {
		return trail(current);
	}

	/** {@code point}'s levels, each by its name on screen. */
	public List<Crumb> trail(NavPoint point) {
		List<Crumb> out = new ArrayList<>();
		NavPage page = root;
		NavPoint so = null;
		for (String step : point.steps()) {
			so = (so == null) ? NavPoint.of(step) : so.to(step);
			out.add(new Crumb((page == null) ? step : page.name(step), so));
			page = (page == null) ? null : page.inside(step);
		}
		return List.copyOf(out);
	}

	/** Where the owner is, and what it says of itself. */
	public Seen seen() {
		return seen(current);
	}

	/** Where the owner was before they came to the place on view, or null: the chat is on Home, so this is what they came from. */
	public Seen before() {
		for (NavPoint p : back) if (!p.place().equals(current.place())) return seen(p);
		return null;
	}

	private Seen seen(NavPoint point) {
		List<String> facts = new ArrayList<>();
		NavPage page = root;
		for (String step : point.steps()) {
			if (page == null) break;
			facts.addAll(page.facts(step));
			page = page.inside(step);
		}
		return new Seen(trail(point), List.copyOf(facts));
	}

	/** Every place there is, each with those inside it. */
	public List<Place> places() {
		return places(root, null);
	}

	private static List<Place> places(NavPage page, NavPoint at) {
		List<Place> out = new ArrayList<>();
		if (page != null) for (String step : page.steps()) {
			NavPoint p = (at == null) ? NavPoint.of(step) : at.to(step);
			out.add(new Place(p.address(), page.name(step), page.about(step), places(page.inside(step), p)));
		}
		return List.copyOf(out);
	}

	/** Runs {@code listener} after every move, until {@link #removeListener}. */
	public void addListener(Runnable listener) {
		listeners.add(listener);
	}

	public void removeListener(Runnable listener) {
		listeners.remove(listener);
	}

	private void changed() {
		for (Runnable r : List.copyOf(listeners)) r.run();
	}
}
