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
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.adapter.claudecode.ClaudeCodeAdapter;
import covia.venue.Engine;

/**
 * Claude Code as one of the assistant's abilities: Covia's {@code claudecode}
 * adapter, running in Tau's venue, drives the {@code claude} CLI already
 * installed on this computer in the project directories the owner declares
 * under {@code venue.adapters.claudecode.projects} in {@code config.json}.
 *
 * <p>Tau adds two things to the adapter's own rules, both applied by
 * {@link #own} once the venue is up and the owner's identity is bound to it:</p>
 * <ul>
 *   <li><b>A project belongs to the owner</b> unless it names another user.
 *       On a shared venue the adapter defaults a project to the venue
 *       identity, which only the operator's agents may use; here the venue is
 *       the owner's own and the assistant acts as their user.</li>
 *   <li><b>Tau's own source is a project by default</b>: {@value #PROJECT}
 *       at {@code <home>/code/tau}, a directory Tau creates empty
 *       for the assistant to clone {@value #REPOSITORY} into, where Claude Code
 *       works with the everyday developer tools allowed
 *       ({@link #DEVELOPER_TOOLS}): headless, nobody can answer a prompt, so
 *       building, testing, git and editing go through without one and
 *       anything else is refused ({@code dontAsk}), unless the owner chose
 *       Claude Code's {@code auto} mode, whose own checks then judge it. It loads no MCP servers:
 *       not the owner's own Claude Code ones, which would otherwise reach
 *       their signed-in accounts from an unattended task. That is how the assistant
 *       improves Tau itself. The owner keeps the name by
 *       declaring a {@value #PROJECT} project of their own (a developer's
 *       checkout, say), which replaces the default.</li>
 * </ul>
 *
 * <p>Naming any other directory is still the owner's decision: made in the
 * file with options of its own, or in Settings ({@link ClaudeCodeFolders}),
 * where a chosen folder gets the default project's options and a folder
 * chosen for {@value #PROJECT} moves the default. The {@code code} directory
 * is also a file root ({@link AppConfig}), so the assistant can read a
 * checkout directly.</p>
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
	 * its own editing and sub-agent tools, web search, and the shell commands of
	 * building, testing, package management, version control and looking around
	 * a checkout, across the common languages.
	 *
	 * <p>Its own reading and searching tools ({@code Read}, {@code Glob},
	 * {@code Grep}) are not named: reading a job's folders needs no rule, and one
	 * would open every other folder too. Editing does need a rule, so
	 * {@link #WRITES_IN_FOLDERS} keeps it there.</p>
	 *
	 * <p>Absent on purpose: commands that run arbitrary code, and general file
	 * commands. That is interpreters and REPLs ({@code python},
	 * {@code node}, {@code java}, {@code jshell} and the like), runners of
	 * downloaded packages ({@code npx}, {@code pipx}, {@code uv},
	 * {@code conda}), wrappers that run another command ({@code xargs},
	 * {@code timeout}, {@code command}), general file readers and writers
	 * ({@code cat}, {@code head}, {@code tail}, {@code cp}, {@code mv},
	 * {@code tee}, {@code sed}, {@code awk}, {@code find}, archive tools), and
	 * the ways to move data out or destroy ({@code curl}, {@code ssh},
	 * {@code rm}). In the default mode ({@link #options}) whatever is not on
	 * the list is refused, apart from Claude Code's own read-only commands in
	 * the project. This is a narrowing, not a sandbox: a build tool runs the
	 * project's own build scripts, and git runs its hooks, so a checkout the
	 * agent may change can still run code as the owner.</p>
	 *
	 * <p>The rules address Claude Code's Bash tool. Its PowerShell tool (on
	 * Windows) accepts no per-command rules in the current CLI — only the whole
	 * tool — and allowing that would let any command round the checks, so
	 * PowerShell commands are left to them; Claude Code reaches for Bash
	 * first.</p>
	 */
	public static final List<String> DEVELOPER_TOOLS = List.of(
		"Edit", "Write", "MultiEdit", "NotebookEdit", "Task", "Agent", "TodoWrite", "WebSearch",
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
	private static final AString ADD_DIRS = Strings.create("addDirs");

	/**
	 * Claude Code's own setting that keeps its editing tools in a job's
	 * folders, with links followed. Shell commands are left to the allow list:
	 * the matching setting for reads judges them as well, builds included.
	 */
	private static final AMap<AString, ACell> WRITES_IN_FOLDERS = Maps.of("permissions", Maps.of(
		"blockWritesOutsideWorkingDirectories", CVMBool.TRUE));

	/**
	 * What a job Tau hands to Claude Code starts with, chosen in
	 * Settings → Connections → Claude Code and kept in Tau's own state.
	 * Careful by default: Tau's own project is not there until the owner has
	 * reviewed what Claude Code can use, the owner's GitHub sign-in is withheld,
	 * and each job has a spending limit. Internet use (web search, package
	 * installs) stays on because builds need it; the notice says so. These are
	 * the project's options in Covia's terms: a call may pass its own for one
	 * job, except the environment and MCP servers, which withhold the owner's
	 * sign-ins.
	 *
	 * <p>The switch covers every project. Until the owner has used it, though, a
	 * project they declared in {@code config.json} runs, since declaring it was
	 * their choice; turned off, none does.</p>
	 *
	 * @param reviewed  the owner has seen what Claude Code can use and turned jobs on
	 * @param github    jobs may use the owner's git and GitHub sign-ins (push, open pull requests)
	 * @param internet  jobs may search the web and install packages
	 * @param budgetUsd a job's usual spending limit, as Claude Code estimates it, in US dollars; 0 for none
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

		/** Whether projects the owner declared in {@code config.json} run. */
		public boolean declaredRun() {
			return reviewed || !decided;
		}

		/** Whether any job can run, given whether {@code config.json} declares projects. */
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

	/**
	 * The adapter configuration Tau started with, before it added its own
	 * project, per venue: re-applying the owner's choices starts from it, so a
	 * project the owner declared stays exactly as written.
	 */
	private static final java.util.Map<Engine, AMap<AString, ACell>> STARTED_WITH =
		java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

	/** Numbers the calls that apply the owner's choices, in the order they were made. */
	static final java.util.concurrent.atomic.AtomicLong TURNS = new java.util.concurrent.atomic.AtomicLong();

	/** The latest turn applied on each venue; guarded by this class. */
	private static final java.util.Map<Engine, Long> APPLIED = new java.util.WeakHashMap<>();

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
	 * Adds the default {@value #PROJECT} project when none of that name is
	 * declared, and makes every project without an explicit {@code user} the
	 * owner's, by re-configuring the running adapter. A no-op when the adapter
	 * is not on the venue (not registered, disabled, or its configuration was
	 * rejected at launch) or when nothing changes. Best-effort: a rejected
	 * configuration is logged, never thrown. {@code home} is the Tau
	 * data directory the checkout lives under; null skips the default project.
	 */
	public static void own(EmbeddedVenue venue, String userDID, Path home) {
		if (venue == null) return;
		// Taken before the choices are read, so anything kept later has a later turn.
		long turn = TURNS.incrementAndGet();
		own(venue, userDID, home, Choices.of(venue.tau()), turn, ClaudeCodeFolders::usable);
	}

	/** As {@link #own(EmbeddedVenue, String, Path)}, under the given choices rather than the stored ones. */
	static void own(EmbeddedVenue venue, String userDID, Path home, Choices choices) {
		own(venue, userDID, home, choices, TURNS.incrementAndGet(), ClaudeCodeFolders::usable);
	}

	/**
	 * As {@link #own(EmbeddedVenue, String, Path, Choices)} without the folders
	 * chosen in Settings, so it never waits for a drive: changed choices or a
	 * removed folder hold at once. A call of {@code own} off the event thread
	 * then brings back the folders that jobs can use.
	 */
	static void ownWithoutFolders(EmbeddedVenue venue, String userDID, Path home, Choices choices) {
		own(venue, userDID, home, choices, TURNS.incrementAndGet(), folders -> java.util.Map.of());
	}

	/**
	 * Checks the chosen folders with {@code check}, which can wait for a drive
	 * that has gone, then applies the choices. Nothing waits for that
	 * check: a change with a later {@code turn} goes ahead, and this one is then
	 * dropped, as the later one read newer choices and folders.
	 */
	static void own(EmbeddedVenue venue, String userDID, Path home, Choices choices, long turn,
			java.util.function.Function<ClaudeCodeFolders, java.util.Map<String, Path>> check) {
		if (venue == null || userDID == null) return;
		Engine engine = venue.engine();
		if (engine.getAdapter(ADAPTER) == null) return;
		synchronized (ClaudeCode.class) {
			AMap<AString, ACell> current = engine.adapterConfig(ADAPTER);
			STARTED_WITH.computeIfAbsent(engine, e -> (current == null) ? Maps.empty() : current);
		}
		ClaudeCodeFolders folders = (home == null) ? null : ClaudeCodeFolders.of(home, engine);
		// Only read the disk for jobs that can run: turning them off never waits for a drive.
		java.util.Map<String, Path> chosen = (folders == null || !choices.reviewed()) ? java.util.Map.of() : check.apply(folders);
		synchronized (ClaudeCode.class) {
			if (APPLIED.getOrDefault(engine, 0L) > turn) return;
			APPLIED.put(engine, turn);
			apply(engine, userDID, home, choices, folders, chosen);
		}
	}

	private static void apply(Engine engine, String userDID, Path home, Choices choices, ClaudeCodeFolders folders,
			java.util.Map<String, Path> chosen) {
		AMap<AString, ACell> current = engine.adapterConfig(ADAPTER);
		AMap<AString, ACell> base = STARTED_WITH.get(engine);
		AMap<AString, ACell> wanted = withChosenProjects(declared(base, choices), chosen, choices);
		// A folder the owner chose for Tau's own source that jobs can't use now leaves
		// that project out: work must never move to the default checkout unasked.
		if (folders == null || !folders.chose(PROJECT)) wanted = withDefaultProject(wanted, home, choices);
		AMap<AString, ACell> owned = owned(withEachOthersFolders(wanted, declaredNames(engine)), userDID);
		if (owned.equals(current)) return;
		try {
			engine.configureAdapter(ADAPTER, owned);
			AMap<AString, ACell> projects = RT.castMap(owned.get(PROJECTS));
			long n = (projects == null) ? 0 : projects.count();
			ACell own = (projects == null) ? null : RT.getIn(projects, PROJECT, PATH);
			log.info("Claude Code: {} project(s) for {}{}", n, userDID,
				own == null ? "" : "; " + APP_NAME + "'s own source at " + own);
		} catch (RuntimeException e) {
			log.warn("Could not make the Claude Code projects the owner's: {}", e.getMessage());
		}
	}

	/** Whether the owner declared any project of their own in {@code config.json}. */
	public static boolean declaresProjects(Engine engine) {
		AMap<AString, ACell> base = STARTED_WITH.get(engine);
		AMap<AString, ACell> projects = (base == null) ? null : RT.castMap(base.get(PROJECTS));
		return projects != null && !projects.isEmpty();
	}

	/** The names of the projects the owner declared in {@code config.json}, which Settings leaves as written. */
	public static java.util.Set<String> declaredNames(Engine engine) {
		AMap<AString, ACell> base = STARTED_WITH.get(engine);
		AMap<AString, ACell> projects = (base == null) ? null : RT.castMap(base.get(PROJECTS));
		java.util.Set<String> names = new java.util.TreeSet<>();
		if (projects == null) return names;
		for (var entry : projects.entrySet()) names.add(entry.getKey().toString());
		return names;
	}

	/** The folder {@code config.json} gives the project {@code name}, or null when it declares none or its path cannot be read. */
	public static Path declaredFolder(Engine engine, String name) {
		AMap<AString, ACell> base = STARTED_WITH.get(engine);
		ACell project = (base == null) ? null : RT.getIn(base, PROJECTS, Strings.create(name));
		ACell path = (project instanceof AString) ? project : RT.getIn(project, PATH);
		if (!(path instanceof AString)) return null;
		try {
			return Path.of(path.toString());
		} catch (java.nio.file.InvalidPathException e) {
			return null;
		}
	}

	/**
	 * The adapter configuration with a project for each folder the owner chose
	 * in Settings ({@link ClaudeCodeFolders}), under the same options as the
	 * default project, so none has wider permissions than {@code choices}. Like
	 * the default project, none is there until the owner has turned jobs on. A
	 * project {@code config.json} declares under the same name stays exactly as
	 * written.
	 */
	static AMap<AString, ACell> withChosenProjects(AMap<AString, ACell> config, java.util.Map<String, Path> folders, Choices choices) {
		if (choices == null || !choices.reviewed() || folders.isEmpty()) return config;
		if (config == null) config = Maps.empty();
		AMap<AString, ACell> projects = RT.castMap(config.get(PROJECTS));
		if (projects == null) projects = Maps.empty();
		// A sorted copy: the result must not depend on the order the caller's map iterates in.
		for (var entry : new java.util.TreeMap<>(folders).entrySet()) {
			AString name = Strings.create(entry.getKey());
			if (projects.get(name) != null) continue;
			projects = projects.assoc(name, project(entry.getKey(), entry.getValue(), choices));
		}
		return config.assoc(PROJECTS, projects);
	}

	/**
	 * The adapter configuration with the folder of each project Tau made open
	 * to the jobs of the others, so a job on one can use a neighbouring checkout
	 * the owner chose too. The projects {@code declared} in the configuration
	 * neither gain a folder nor lend theirs.
	 */
	static AMap<AString, ACell> withEachOthersFolders(AMap<AString, ACell> config, java.util.Set<String> declared) {
		AMap<AString, ACell> projects = (config == null) ? null : RT.castMap(config.get(PROJECTS));
		if (projects == null) return config;
		var folders = new java.util.TreeMap<String, ACell>();
		for (var entry : projects.entrySet()) {
			String name = entry.getKey().toString();
			if (!declared.contains(name)) folders.put(name, RT.getIn(entry.getValue(), PATH));
		}
		if (folders.size() < 2) return config;
		for (String name : folders.keySet()) {
			var others = new java.util.TreeMap<>(folders);
			others.remove(name);
			AString key = Strings.create(name);
			AMap<AString, ACell> project = RT.castMap(projects.get(key));
			AMap<AString, ACell> options = RT.castMap(project.get(OPTIONS));
			projects = projects.assoc(key, project.assoc(OPTIONS, options.assoc(ADD_DIRS, Vectors.create(others.values()))));
		}
		return config.assoc(PROJECTS, projects);
	}

	/** A project of Tau's making at {@code dir}: its description, and the options the owner's {@code choices} give. */
	private static AMap<AString, ACell> project(String name, Path dir, Choices choices) {
		String limits = "worked on without asking (developer tools allowed"
			+ (choices.auto() ? "; Claude Code's auto mode judges the rest" : "; anything else is refused") + ").";
		String description = PROJECT.equals(name)
			? APP_NAME + "'s own source, " + limits + " Empty until cloned from " + REPOSITORY + " (git clone " + REPOSITORY
				+ " .); then build with mvn package and run its tests with mvn test."
			: "A folder the owner chose in Settings, " + limits;
		return Maps.of(
			PATH, Strings.create(dir.toString()),
			DESCRIPTION, Strings.create(description),
			OPTIONS, options(choices));
	}

	/** The adapter configuration with the projects it declares, or with none once the owner has turned jobs off. */
	static AMap<AString, ACell> declared(AMap<AString, ACell> config, Choices choices) {
		if (config == null || choices.declaredRun() || !config.containsKey(PROJECTS)) return config;
		return config.assoc(PROJECTS, Maps.empty());
	}

	/**
	 * The adapter configuration with the default {@value #PROJECT} project added
	 * when none of that name is declared: {@link #checkoutDir}, created empty if
	 * need be, with the developer tools allowed there and anything else refused,
	 * or judged by Claude Code's {@code auto} mode when the owner chose it.
	 * Unchanged when {@code home} is null or the directory cannot be created.
	 */
	static AMap<AString, ACell> withDefaultProject(AMap<AString, ACell> config, Path home, Choices choices) {
		if (home == null || choices == null || !choices.reviewed()) return config;
		if (config == null) config = Maps.empty();
		AMap<AString, ACell> projects = RT.castMap(config.get(PROJECTS));
		if (projects == null) projects = Maps.empty();
		if (projects.get(Strings.create(PROJECT)) != null) return config;
		Path dir = checkoutDir(home);
		try {
			Files.createDirectories(dir);
		} catch (IOException e) {
			log.warn("Could not create the Tau checkout directory {}: {}", dir, e.getMessage());
			return config;
		}
		return config.assoc(PROJECTS, projects.assoc(Strings.create(PROJECT), project(PROJECT, dir, choices)));
	}

	/** The default project's Claude Code options under the owner's {@code choices}. */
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
		if (!choices.auto()) options = options.assoc(Strings.create("settings"), WRITES_IN_FOLDERS);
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
