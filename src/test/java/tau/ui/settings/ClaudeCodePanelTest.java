package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

import org.junit.jupiter.api.Test;

import tau.ClaudeCode;
import tau.ClaudeCodeProjects.Change;
import tau.ClaudeCodeProjects.Project;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;
import tau.ui.settings.ClaudeCodePanel.Typed;

/**
 * The projects on Settings → Connections → Claude Code, headless, with a host
 * standing in for the app: the form asks again until its answer is saved or
 * the owner cancels, removing asks first, and a saved change that is not in
 * use yet says so.
 */
@ReadsLook
@OnEventThread
class ClaudeCodePanelTest {

	private static final Change DONE = new Change(true, null);

	private final List<String> calls = new ArrayList<>();
	private final Deque<Change> outcomes = new ArrayDeque<>();
	private final List<String> problems = new ArrayList<>();
	private final Project tau = new Project("tau", "/old", true);

	private final ClaudeCodePanel panel = new ClaudeCodePanel(new ClaudeCodePanel.Host() {
		public boolean claudeCodeAvailable() { return true; }
		public ClaudeCode.Choices claudeCodeChoices() { return ClaudeCode.Choices.DEFAULTS; }
		public void saveClaudeCodeChoices(ClaudeCode.Choices choices) { calls.add("choices"); }
		public List<Project> claudeCodeProjects() { return List.of(tau); }
		public Change addClaudeCodeProject(String name, String directory) { return done("add " + name + " " + directory); }
		public Change setClaudeCodeDirectory(String name, String directory) { return done("set " + name + " " + directory); }
		public Change removeClaudeCodeProject(String name) { return done("remove " + name); }
	});

	private Change done(String call) {
		calls.add(call);
		return outcomes.remove();
	}

	/** The owner's answers to the form, one each time it asks; then they cancel. */
	private void answers(Typed... typed) {
		Deque<Typed> left = new ArrayDeque<>(Arrays.asList(typed));
		panel.projectForm = (parent, start, adding, problem) -> {
			problems.add(problem);
			return left.poll();
		};
	}

	@Test
	void theFormAsksAgainUntilItsAnswerIsSaved() {
		answers(new Typed("covia", "/wrong"), new Typed("covia", "/right"), new Typed("never", "/asked"));
		outcomes.addAll(List.of(new Change(false, "no folder"), DONE));
		panel.openForm(new Typed("", ""), true);
		assertEquals(List.of("add covia /wrong", "add covia /right"), calls);
		assertEquals(Arrays.asList(null, "no folder"), problems, "the refusal is shown with the form");
		assertNull(panel.projectNote());
	}

	@Test
	void aCancelledFormChangesNothing() {
		answers();
		panel.openForm(new Typed("tau", "/old"), false);
		assertEquals(List.of(), calls);
	}

	@Test
	void aSavedChangeNotInUseYetSaysSo() {
		answers(new Typed("tau", "/new"));
		outcomes.add(new Change(true, "restart"));
		panel.openForm(new Typed("tau", "/old"), false);
		assertEquals(List.of("set tau /new"), calls);
		assertEquals("restart", panel.projectNote());
	}

	@Test
	void removingAsksFirst() {
		panel.confirmRemove = (parent, project) -> false;
		panel.openRemove(tau);
		assertEquals(List.of(), calls);
		panel.confirmRemove = (parent, project) -> true;
		outcomes.add(DONE);
		panel.openRemove(tau);
		assertEquals(List.of("remove tau"), calls);
	}
}
