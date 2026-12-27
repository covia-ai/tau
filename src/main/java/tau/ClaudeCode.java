package tau;

import static tau.Tau.APP_NAME;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.MapEntry;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.adapter.claudecode.ClaudeCodeAdapter;
import covia.venue.Engine;

/**
 * Claude Code as one of the assistant's abilities: Covia's {@code claudecode}
 * adapter, running in Tau's venue, drives the {@code claude} CLI already
 * installed on this computer in the project directories the owner names in
 * Settings or in {@code config.json} ({@link ClaudeCodeProjects}).
 *
 * <p>Tau adds two things to the adapter's own rules, both applied by
 * {@link #own} once the venue is up and the owner's identity is bound to it:</p>
 * <ul>
 *   <li><b>A project belongs to the owner</b> unless it names another user.
 *       On a shared venue the adapter defaults a project to the venue
 *       identity, which only the operator's agents may use; here the venue is
 *       the owner's own and the assistant acts as their user.</li>
 *   <li><b>A standard project's permissions are Tau's to give</b>: in one,
 *       Claude Code works with the everyday developer tools allowed
 *       ({@link #DEVELOPER_TOOLS}): headless, nobody can answer a prompt, so
 *       building, testing, git and editing go through without one and
 *       anything else is refused ({@code dontAsk}), unless the owner chose
 *       Claude Code's {@code auto} mode, whose own checks then judge it. It loads no MCP servers:
 *       not the owner's own Claude Code ones, which would otherwise reach
 *       their signed-in accounts from an unattended task.</li>
 * </ul>
 *
 * <p>Tau's own source is a standard project from the start: {@value #PROJECT}
 * at {@code <home>/code/tau}, a directory Tau creates empty for the assistant
 * to clone {@value #REPOSITORY} into, which is how it improves Tau itself. The
 * owner may point it at a checkout of their own.</p>
 *
 * <p>Naming any other directory is the owner's decision alone. The {@code code}
 * directory is also a file root ({@link AppConfig}), so the assistant can read
 * a checkout directly.</p>
 */
public final class ClaudeCode {

	private static final Logger log = LoggerFactory.getLogger(ClaudeCode.class);

	/** The adapter's name, and its block under {@code venue.adapters}. */
	public static final String ADAPTER = ClaudeCodeAdapter.NAME;

	/** The default project: Tau's own source checkout. */
	public static final String PROJECT = "tau";
	/** Where the assistant clones Tau's source from. */
	public static final String REPOSITORY = "https://github.com/covia-ai/tau";
	/** The checkouts directory under the Tau home — also the {@code code} file root. */
	public static final String CODE_DIR = "code";

	/**
	 * What a coding agent may do without asking, as Claude Code allow rules:
	 * its own file, search and sub-agent tools, which Claude Code confines to
	 * the project, and the shell commands of building, testing, package
	 * management, version control and looking around a checkout, across the
	 * common languages.
	 *
	 * <p>Absent on purpose: commands that run arbitrary code or reach any file
	 * wherever it is. That is interpreters and REPLs ({@code python},
	 * {@code node}, {@code java}, {@code jshell} and the like), runners of
	 * downloaded packages ({@code npx}, {@code pipx}, {@code uv},
	 * {@code conda}), wrappers that run another command ({@code xargs},
	 * {@code timeout}, {@code command}), general file readers and writers
	 * ({@code cat}, {@code head}, {@code tail}, {@code cp}, {@code mv},
	 * {@code tee}, {@code sed}, {@code awk}, {@code find}, archive tools), and
	 * the ways to move data out or destroy ({@code curl}, {@code ssh},
	 * {@code rm}). In the default mode ({@link #options}) whatever is not on
	 * the list is refused. This is a narrowing, not a sandbox: a build tool
	 * runs the project's own build scripts, and git runs its hooks, so a
	 * checkout the agent may change can still run code as the owner.</p>
	 *
	 * <p>The rules address Claude Code's Bash tool. Its PowerShell tool (on
	 * Windows) accepts no per-command rules in the current CLI — only the whole
	 * tool — and allowing that would let any command round the checks, so
	 * PowerShell commands are left to them; Claude Code reaches for Bash
	 * first.</p>
	 */
	public static final List<String> DEVELOPER_TOOLS = List.of(
		"Read", "Glob", "Grep", "Edit", "Write", "MultiEdit", "NotebookEdit", "Task", "Agent", "TodoWrite", "WebSearch",
		// version control
		"Bash(git:*)", "Bash(gh:*)", "Bash(patch:*)",
		// build and test, by ecosystem
		"Bash(mvn:*)", "Bash(./mvnw:*)", "Bash(mvnw:*)", "Bash(gradle:*)", "Bash(./gradlew:*)", "Bash(gradlew:*)",
		"Bash(ant:*)", "Bash(javac:*)", "Bash(jar:*)", "Bash(kotlinc:*)",
		"Bash(sbt:*)", "Bash(lein:*)",
		"Bash(make:*)", "Bash(cmake:*)", "Bash(ninja:*)", "Bash(meson:*)", "Bash(bazel:*)",
		"Bash(gcc:*)", "Bash(g++:*)", "Bash(clang:*)", "Bash(clang++:*)", "Bash(zig:*)",
		"Bash(npm:*)", "Bash(pnpm:*)", "Bash(yarn:*)", "Bash(tsc:*)",
		"Bash(pip:*)", "Bash(pip3:*)", "Bash(poetry:*)", "Bash(pytest:*)",
		"Bash(cargo:*)", "Bash(rustc:*)", "Bash(rustup:*)", "Bash(go:*)", "Bash(dotnet:*)",
		"Bash(gem:*)", "Bash(bundle:*)", "Bash(composer:*)",
		"Bash(mix:*)", "Bash(ghc:*)", "Bash(cabal:*)", "Bash(stack:*)",
		// looking around, and ordinary file handling inside the checkout
		"Bash(ls:*)", "Bash(dir:*)", "Bash(pwd)", "Bash(cd:*)", "Bash(tree:*)", "Bash(which:*)", "Bash(where:*)",
		"Bash(type:*)", "Bash(stat:*)", "Bash(file:*)", "Bash(du:*)", "Bash(df:*)",
		"Bash(basename:*)", "Bash(dirname:*)", "Bash(realpath:*)", "Bash(readlink:*)",
		"Bash(wc:*)", "Bash(diff:*)", "Bash(grep:*)", "Bash(rg:*)",
		"Bash(sort:*)", "Bash(uniq:*)", "Bash(cut:*)", "Bash(tr:*)", "Bash(jq:*)",
		"Bash(echo:*)", "Bash(printf:*)", "Bash(date:*)", "Bash(test:*)", "Bash(true)", "Bash(false)",
		"Bash(sleep:*)", "Bash(ps:*)",
		"Bash(mkdir:*)", "Bash(touch:*)");

	private static final AString PROJECTS = Strings.create("projects");
	private static final AString PATH = Strings.create("path");
	private static final AString USER = Strings.create("user");
	private static final AString DESCRIPTION = Strings.create("description");
	private static final AString OPTIONS = Strings.create("options");

	/**
	 * What the owner allows a job Tau hands to Claude Code, chosen in
	 * Settings → Connections → Claude Code and kept in Tau's own state.
	 * Careful by default: no standard project is there until the owner has
	 * reviewed what Claude Code can use, the owner's GitHub sign-in is withheld,
	 * and each job has a spending limit. Internet use (web search, package
	 * installs) stays on because builds need it; the notice says so.
	 *
	 * <p>The switch covers every project. Until the owner has used it, though, a
	 * project {@linkplain ClaudeCodeProjects declared} with options of its own
	 * runs, since declaring it was their choice; turned off, none does.</p>
	 *
	 * @param reviewed  the owner has seen what Claude Code can use and turned jobs on
	 * @param github    jobs may use the owner's git and GitHub sign-ins (push, open pull requests)
	 * @param internet  jobs may search the web and install packages
	 * @param budgetUsd the most one job may use, as Claude Code estimates it, in US dollars; 0 for no cap
	 * @param auto      Claude Code's own {@code auto} checks judge what the allow list does not cover; off,
	 *                  anything not on it is refused ({@code dontAsk})
	 * @param decided   the owner has used the switch, on or off
	 */
	public record Choices(boolean reviewed, boolean github, boolean internet, double budgetUsd, boolean auto, boolean decided) {
		/** The default spending limit per job, in US dollars. */
		public static final double DEFAULT_BUDGET_USD = 5.0;
		/** Before the owner has chosen anything. */
		public static final Choices DEFAULTS = new Choices(false, false, true, DEFAULT_BUDGET_USD, false, false);

		/** The choices with Claude Code's {@code auto} mode off. */
		public Choices(boolean reviewed, boolean github, boolean internet, double budgetUsd) {
			this(reviewed, github, internet, budgetUsd, false, true);
		}

		/** The choices of an owner who has used the switch. */
		public Choices(boolean reviewed, boolean github, boolean internet, double budgetUsd, boolean auto) {
			this(reviewed, github, internet, budgetUsd, auto, true);
		}

		/** These choices with jobs turned on or off by the owner. */
		public Choices withJobs(boolean on) {
			return new Choices(on, github, internet, budgetUsd, auto, true);
		}

		/** These choices with the owner's GitHub sign-in allowed or withheld. */
		public Choices withGithub(boolean on) {
			return new Choices(reviewed, on, internet, budgetUsd, auto, decided);
		}

		/** These choices with internet use allowed or not. */
		public Choices withInternet(boolean on) {
			return new Choices(reviewed, github, on, budgetUsd, auto, decided);
		}

		/** These choices with a spending limit per job, 0 for none. */
		public Choices withBudgetUsd(double usd) {
			return new Choices(reviewed, github, internet, usd, auto, decided);
		}

		/** Whether projects declared with options of their own run. */
		public boolean declaredRun() {
			return reviewed || !decided;
		}

		/** Whether any job can run, given whether a project is declared with options of its own. */
		public boolean running(boolean declaresProjects) {
			return reviewed || (declaresProjects && declaredRun());
		}

		/** These choices with {@code auto} mode as given. */
		public Choices withAuto(boolean on) {
			return new Choices(reviewed, github, internet, budgetUsd, on, decided);
		}

		/** The owner's choices as Tau's state holds them, defaults for any never made. */
		public static Choices of(TauAdapter app) {
			if (app == null) return DEFAULTS;
			Boolean reviewed = app.flag(TauAdapter.CLAUDE_CODE_REVIEWED);
			Boolean github = app.flag(TauAdapter.CLAUDE_CODE_GITHUB);
			Boolean internet = app.flag(TauAdapter.CLAUDE_CODE_INTERNET);
			Boolean auto = app.flag(TauAdapter.CLAUDE_CODE_AUTO);
			Double budget = app.claudeCodeBudgetUsd();
			return new Choices(reviewed != null ? reviewed : DEFAULTS.reviewed(),
				github != null ? github : DEFAULTS.github(),
				internet != null ? internet : DEFAULTS.internet(),
				budget != null ? budget : DEFAULTS.budgetUsd(),
				auto != null ? auto : DEFAULTS.auto(),
				reviewed != null);
		}

		/** Keeps these choices in Tau's state. */
		public void save(TauAdapter app) {
			if (decided) app.saveFlag(TauAdapter.CLAUDE_CODE_REVIEWED, reviewed);
			app.saveFlag(TauAdapter.CLAUDE_CODE_GITHUB, github);
			app.saveFlag(TauAdapter.CLAUDE_CODE_INTERNET, internet);
			app.saveFlag(TauAdapter.CLAUDE_CODE_AUTO, auto);
			app.saveClaudeCodeBudgetUsd(budgetUsd);
		}
	}

	/** What the owner's GitHub sign-in being withheld blocks outright. */
	static final List<String> GITHUB_TOOLS = List.of("Bash(gh:*)", "Bash(git push:*)");

	/** What internet use being off blocks outright: searching, fetching, and installing from a registry. */
	static final List<String> INTERNET_TOOLS = List.of("WebSearch", "WebFetch", "Bash(curl:*)", "Bash(wget:*)",
		"Bash(npm install:*)", "Bash(npm i:*)", "Bash(pnpm add:*)", "Bash(pnpm install:*)", "Bash(yarn add:*)",
		"Bash(pip install:*)", "Bash(pip3 install:*)", "Bash(pipx install:*)", "Bash(uv add:*)", "Bash(uv pip install:*)",
		"Bash(cargo install:*)", "Bash(go install:*)", "Bash(gem install:*)", "Bash(bun add:*)");

	/** What {@link #own} says when the venue started without the adapter. */
	static final String NEEDS_RESTART = "Restart " + APP_NAME + " to use it.";

	private ClaudeCode() {
	}

	/** An empty directory for gh's configuration, so gh finds no signed-in account. */
	static Path noGitHubConfigDir() {
		Path dir = Path.of(System.getProperty("java.io.tmpdir"), "tau-no-github");
		try {
			Files.createDirectories(dir);
		} catch (IOException e) {
			log.warn("Could not create {}: {}", dir, e.getMessage());
		}
		return dir;
	}

	/** The directory Tau's own checkout lives in: {@code <home>/code/tau}. */
	public static Path checkoutDir(Path home) {
		return home.resolve(CODE_DIR).resolve(PROJECT).toAbsolutePath().normalize();
	}

	/**
	 * Gives the running adapter {@code projects}, each without an explicit
	 * {@code user} the owner's, under the owner's stored choices. The adapter's
	 * other settings stay as they are.
	 *
	 * @return null when the venue now uses them, else why not, for the owner
	 */
	static String own(EmbeddedVenue venue, String userDID, ClaudeCodeProjects projects) {
		return own(venue, userDID, projects, Choices.of(venue == null ? null : venue.tau()));
	}

	/** As {@link #own(EmbeddedVenue, String, ClaudeCodeProjects)}, under the given choices rather than the stored ones. */
	static String own(EmbeddedVenue venue, String userDID, ClaudeCodeProjects projects, Choices choices) {
		if (venue == null || userDID == null) return NEEDS_RESTART;
		Engine engine = venue.engine();
		// Not registered, disabled, or its settings were refused at launch.
		if (engine.getAdapter(ADAPTER) == null) return NEEDS_RESTART;
		AMap<AString, ACell> current = engine.adapterConfig(ADAPTER);
		AMap<AString, ACell> owned = owned(withProjects(current, projects, choices), userDID);
		if (owned.equals(current)) return null;
		try {
			engine.configureAdapter(ADAPTER, owned);
			AMap<AString, ACell> running = RT.castMap(owned.get(PROJECTS));
			log.info("Claude Code: {} project(s) for {}: {}", running.count(), userDID, running.keySet());
			return null;
		} catch (RuntimeException e) {
			log.warn("Could not give Claude Code the owner's projects: {}", e.getMessage());
			return "Claude Code refused its settings: " + e.getMessage();
		}
	}

	/** The adapter configuration with those of {@code projects} the owner's {@code choices} let run. */
	static AMap<AString, ACell> withProjects(AMap<AString, ACell> config, ClaudeCodeProjects projects, Choices choices) {
		AMap<AString, ACell> running = choices.declaredRun() ? projects.declared() : Maps.empty();
		if (!choices.reviewed()) return config.assoc(PROJECTS, running);
		for (var project : projects.standard().entrySet()) {
			String name = project.getKey();
			Path directory = project.getValue();
			if (directory.equals(projects.checkout())) createCheckout(directory);
			if (!Files.isDirectory(directory)) {
				// Left out alone: given a missing directory, the adapter would refuse every project.
				log.warn("Claude Code: project {} is left out, as there is no folder at {}", name, directory);
				continue;
			}
			running = running.assoc(Strings.create(name), Maps.of(
				PATH, Strings.create(directory.toString()),
				DESCRIPTION, Strings.create(description(name, choices)),
				OPTIONS, options(choices)));
		}
		return config.assoc(PROJECTS, running);
	}

	private static void createCheckout(Path directory) {
		try {
			Files.createDirectories(directory);
		} catch (IOException e) {
			log.warn("Could not create the Tau checkout directory {}: {}", directory, e.getMessage());
		}
	}

	/** What the assistant reads about standard project {@code name}. */
	private static String description(String name, Choices choices) {
		String permissions = "worked on without asking (developer tools allowed"
			+ (choices.auto() ? "; Claude Code's auto mode judges the rest" : "; anything else is refused") + ").";
		if (!name.equals(PROJECT)) return "A project of the owner's, " + permissions;
		return APP_NAME + "'s own source, " + permissions + " Empty until cloned from " + REPOSITORY + " (git clone "
			+ REPOSITORY + " .); then build with mvn package and run its tests with mvn test.";
	}

	/** A standard project's Claude Code options under the owner's {@code choices}. */
	static AMap<AString, ACell> options(Choices choices) {
		List<String> allowed = new java.util.ArrayList<>(DEVELOPER_TOOLS);
		List<String> denied = new java.util.ArrayList<>();
		// Headless: a git operation that needs a credential nobody can type
		// must fail at once with a clear error, not hang a turn on a prompt.
		AMap<AString, ACell> env = Maps.of(
			Strings.create("GIT_TERMINAL_PROMPT"), Strings.create("0"),
			Strings.create("GCM_INTERACTIVE"), Strings.create("never"));
		if (!choices.github()) {
			allowed.removeAll(GITHUB_TOOLS);
			denied.addAll(GITHUB_TOOLS);
			// More than the two commands: without the owner's stored sign-ins no
			// route round them works either. No credential helper for HTTPS, no
			// SSH agent or key files, and gh sees a configuration with no account.
			env = env.assoc(Strings.create("GIT_CONFIG_COUNT"), Strings.create("1"))
				.assoc(Strings.create("GIT_CONFIG_KEY_0"), Strings.create("credential.helper"))
				.assoc(Strings.create("GIT_CONFIG_VALUE_0"), Strings.create(""))
				.assoc(Strings.create("GIT_SSH_COMMAND"),
					Strings.create("ssh -o IdentityAgent=none -o IdentitiesOnly=yes -o IdentityFile=none -o BatchMode=yes"))
				.assoc(Strings.create("GH_CONFIG_DIR"), Strings.create(noGitHubConfigDir().toString()))
				.assoc(Strings.create("GH_TOKEN"), Strings.create(""))
				.assoc(Strings.create("GITHUB_TOKEN"), Strings.create(""));
		}
		if (!choices.internet()) {
			allowed.removeAll(INTERNET_TOOLS);
			denied.addAll(INTERNET_TOOLS);
		}
		AMap<AString, ACell> options = Maps.of(
			// Headless, nobody can answer a prompt: dontAsk refuses whatever the
			// list does not allow; auto, an owner's choice, lets Claude Code's
			// own checks judge it.
			Strings.create("permissionMode"), Strings.create(choices.auto() ? "auto" : "dontAsk"),
			Strings.create("allowedTools"), RT.cvm(allowed),
			// Only the MCP servers named here, which is none: without this a task
			// inherits every server the owner has signed in to in Claude Code
			// (mail, drive, chat) and runs their tools in auto mode, outside
			// Tau's switches and record.
			Strings.create("mcpConfig"), Maps.of(Strings.create("mcpServers"), Maps.empty()),
			Strings.create("strictMcpConfig"), CVMBool.TRUE,
			Strings.create("env"), env);
		if (!denied.isEmpty()) options = options.assoc(Strings.create("disallowedTools"), RT.cvm(denied));
		if (choices.budgetUsd() > 0) options = options.assoc(Strings.create("maxBudgetUsd"), convex.core.data.prim.CVMDouble.create(choices.budgetUsd()));
		return options;
	}

	/**
	 * The adapter configuration with {@code userDID} as the {@code user} of every
	 * project that does not name one. A project given as a bare path string
	 * becomes {@code {path, user}}; anything else is left exactly as written.
	 */
	static AMap<AString, ACell> owned(AMap<AString, ACell> config, String userDID) {
		if (config == null) config = Maps.empty();
		AMap<AString, ACell> projects = RT.castMap(config.get(PROJECTS));
		if (projects == null || projects.isEmpty()) return config;
		AString owner = Strings.create(userDID);
		AMap<AString, ACell> out = projects;
		long n = projects.count();
		for (long i = 0; i < n; i++) {
			MapEntry<AString, ACell> e = projects.entryAt(i);
			ACell v = e.getValue();
			if (v instanceof AString path) {
				out = out.assoc(e.getKey(), Maps.of(PATH, path, USER, owner));
			} else if (RT.castMap(v) instanceof AMap<?, ?> m && m.get(USER) == null) {
				out = out.assoc(e.getKey(), RT.castMap(v).assoc(USER, owner));
			}
		}
		return config.assoc(PROJECTS, out);
	}
}
