package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.grid.Job;
import covia.grid.Principals;
import covia.grid.Venue;
import covia.venue.RequestContext;
import tau.chat.ChatSession;
import tau.model.AgentPermissions;
import tau.model.AgentRights;
import tau.model.AgentRights.Choice;

/**
 * Claude Code is part of the embedded venue: the adapter and its skill are
 * on it, and a project declared in config.json becomes the owner's once the
 * identity is bound, and no one else's. The command is a stand-in, which one
 * test runs; the improvement loop runs real turns every day. This is the only
 * class that sets the shared venue's Claude Code settings, since setting them
 * replaces every project.
 */
class ClaudeCodeTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@TempDir
	static Path home;

	/** Outside the data folder, where a folder the owner chooses may be. */
	@TempDir
	static Path elsewhere;

	/** The stand-in stays running here between turns, so not a folder the class deletes: Windows won't while it runs. */
	private static final Path project = Path.of("target").toAbsolutePath();

	private static EmbeddedVenue venue;
	private static String userDID;
	private static Venue user;

	@BeforeAll
	static void boot() {
		venue = shared.venue();
		userDID = Identity.of("code-owner").userDID(venue.did());
		user = venue.clientAs(userDID);
	}

	/**
	 * Each test starts from what config.json's adapters.claudecode block would
	 * have declared at launch: the stand-in command and one project.
	 */
	@BeforeEach
	void declare() throws Exception {
		venue.engine().configureAdapter(ClaudeCode.ADAPTER, Maps.of(
			"command", RT.cvm(FakeClaudeCli.command()),
			"projects", Maps.of("scratch", project.toString())));
	}

	@Test
	void theAdapterAndItsSkillAreOnTheVenue() {
		RequestContext ctx = RequestContext.of(Strings.create(venue.did()));
		for (String op : new String[] { "v/ops/claudecode/run", "v/ops/claudecode/session", "v/ops/claudecode/sessions",
			"v/ops/claudecode/stop", "v/ops/claudecode/projects" }) {
			assertNotNull(venue.engine().resolvePath(Strings.create(op), ctx), "op present: " + op);
		}
		assertNotNull(venue.engine().resolvePath(Strings.create("v/skills/adapters/claudecode"), ctx),
			"the module's skill is installed for the assistant to discover");
	}

	@Test
	void ownedDefaultsTheUserOfEveryProjectThatNamesNone() {
		AMap<AString, ACell> projects = Maps.of(
			"plain", "/some/where",
			"open", Maps.of("path", "/else/where", "description", "no user"),
			"theirs", Maps.of("path", "/their/place", "user", "did:test:someone"));
		AMap<AString, ACell> cfg = Maps.of("command", "claude", "projects", projects);
		AMap<AString, ACell> owned = ClaudeCode.owned(cfg, "did:test:owner");
		assertEquals(Strings.create("did:test:owner"), RT.getIn(owned, "projects", "plain", "user"));
		assertEquals(Strings.create("/some/where"), RT.getIn(owned, "projects", "plain", "path"));
		assertEquals(Strings.create("did:test:owner"), RT.getIn(owned, "projects", "open", "user"));
		assertEquals(Strings.create("no user"), RT.getIn(owned, "projects", "open", "description"));
		assertEquals(Strings.create("did:test:someone"), RT.getIn(owned, "projects", "theirs", "user"));
		assertEquals(Strings.create("claude"), RT.getIn(owned, "command"), "other settings pass through untouched");
		assertEquals(Maps.empty(), ClaudeCode.owned(Maps.empty(), "did:test:owner"), "nothing declared, nothing added");
		assertEquals(owned, ClaudeCode.owned(owned, "did:test:owner"), "idempotent");
	}

	/** The owner has reviewed what Claude Code can use; otherwise the defaults. */
	private static final ClaudeCode.Choices REVIEWED = new ClaudeCode.Choices(true, false, true,
		ClaudeCode.Choices.DEFAULT_BUDGET_USD);

	@Test
	void noProjectOfTausOwnUntilTheOwnerHasReviewed() {
		AMap<AString, ACell> cfg = Maps.of("command", "claude");
		assertEquals(cfg, ClaudeCode.withDefaultProject(cfg, home, ClaudeCode.Choices.DEFAULTS));
		assertEquals(cfg, ClaudeCode.withDefaultProject(cfg, home, null));
	}

	/**
	 * Commands that run any code or read and write any file, wherever it is:
	 * interpreters, runners of downloaded packages, wrappers that run another
	 * command, and general file readers and writers. None is allowed outright.
	 */
	static final java.util.Set<String> NEVER_OUTRIGHT = java.util.Set.of(
		"python", "python3", "node", "deno", "bun", "perl", "ruby", "php", "java", "jshell", "kotlin", "scala",
		"clojure", "clj", "elixir", "swift", "npx", "pipx", "uv", "conda",
		"xargs", "timeout", "command", "env", "sh", "bash", "zsh", "eval", "exec",
		"cat", "head", "tail", "less", "cp", "mv", "tee", "sed", "awk", "find", "tar", "zip", "unzip", "gzip", "gunzip",
		"rm", "curl", "wget", "ssh", "scp");

	@Test
	void nothingThatRunsAnyCodeOrReachesAnyFileIsAllowedOutright() {
		for (String rule : ClaudeCode.DEVELOPER_TOOLS) {
			if (!rule.startsWith("Bash(")) continue;
			String command = rule.substring(5, rule.length() - 1).split("[: ]", 2)[0];
			assertFalse(NEVER_OUTRIGHT.contains(command), "allowed outright: " + rule);
		}
	}

	@Test
	void theDefaultProjectRefusesWhatItsListDoesNotAllow() {
		assertEquals(Strings.create("dontAsk"), ClaudeCode.options(REVIEWED).get(Strings.create("permissionMode")),
			"headless, anything off the list is refused rather than judged");
		ClaudeCode.Choices judged = REVIEWED.withAuto(true);
		assertEquals(Strings.create("auto"), ClaudeCode.options(judged).get(Strings.create("permissionMode")),
			"the owner's choice: Claude Code's own checks judge the rest");
		assertEquals(ClaudeCode.Choices.DEFAULTS.auto(), false, "off until the owner turns it on");
	}

	@Test
	void fileToolsKeepToTheFolderUntilClaudeCodeJudges() {
		for (String tool : new String[] { "Read", "Grep" }) {
			assertFalse(ClaudeCode.DEVELOPER_TOOLS.contains(tool), "a rule would open every other folder: " + tool);
		}
		AMap<AString, ACell> o = ClaudeCode.options(REVIEWED);
		assertEquals(CVMBool.TRUE, RT.getIn(o, "settings", "permissions", "blockWritesOutsideWorkingDirectories"));
		assertNull(ClaudeCode.options(REVIEWED.withAuto(true)).get(Strings.create("settings")),
			"the owner left it to Claude Code's own checks");
		assertFalse(covia.adapter.claudecode.RunOptions.CALL_KEYS.contains(Strings.create("settings")), "not a call's to change");
	}

	@Test
	void theOwnersDefaultClaudeCodeSettingsStandAndStayOutOfTheProjects() {
		for (Object settings : new Object[] { "/my/claude.json", Maps.of("sandbox", Maps.of("enabled", true)) }) {
			AMap<AString, ACell> cfg = Maps.of("defaults", Maps.of("settings", settings));
			cfg = ClaudeCode.withChosenProjects(cfg, Map.of("covia", Path.of("/work/covia")), REVIEWED);
			cfg = ClaudeCode.withDefaultProject(cfg, home, REVIEWED);
			for (String name : new String[] { "covia", ClaudeCode.PROJECT }) {
				assertNotNull(RT.getIn(cfg, "projects", name, "options"));
				assertNull(RT.getIn(cfg, "projects", name, "options", "settings"),
					"a project's would replace the owner's, and agents can read it: " + name);
			}
		}
	}

	@Test
	void theOwnersChoicesShapeTheOptions() {
		// Defaults once reviewed: GitHub sign-in withheld, internet on, a cap.
		AMap<AString, ACell> o = ClaudeCode.options(REVIEWED);
		String allowed = String.valueOf(o.get(Strings.create("allowedTools")));
		String denied = String.valueOf(o.get(Strings.create("disallowedTools")));
		assertFalse(allowed.contains("Bash(gh:*)"), "gh is not allowed outright");
		assertTrue(denied.contains("Bash(gh:*)") && denied.contains("Bash(git push:*)"), "and is blocked");
		assertTrue(allowed.contains("WebSearch"), "internet on by default");
		assertEquals(Strings.create(""), RT.getIn(o, "env", "GIT_CONFIG_VALUE_0"), "no credential helper");
		assertEquals(Strings.create("credential.helper"), RT.getIn(o, "env", "GIT_CONFIG_KEY_0"));
		assertTrue(String.valueOf(RT.getIn(o, "env", "GIT_SSH_COMMAND")).contains("IdentityAgent=none"), "no SSH agent");
		assertNotNull(RT.getIn(o, "env", "GH_CONFIG_DIR"), "gh sees no account");
		assertEquals(ClaudeCode.Choices.DEFAULT_BUDGET_USD, RT.castDouble(o.get(Strings.create("maxBudgetUsd"))).doubleValue());

		// GitHub sign-in allowed: gh back on the list, nothing withheld.
		o = ClaudeCode.options(new ClaudeCode.Choices(true, true, true, 0));
		assertTrue(String.valueOf(o.get(Strings.create("allowedTools"))).contains("Bash(gh:*)"));
		assertNull(o.get(Strings.create("disallowedTools")));
		assertNull(RT.getIn(o, "env", "GIT_SSH_COMMAND"));
		assertNull(o.get(Strings.create("maxBudgetUsd")), "0 means no cap");

		// Internet off: search and installs blocked.
		o = ClaudeCode.options(new ClaudeCode.Choices(true, true, false, 1));
		denied = String.valueOf(o.get(Strings.create("disallowedTools")));
		assertTrue(denied.contains("WebSearch") && denied.contains("Bash(npm install:*)"));
		assertFalse(String.valueOf(o.get(Strings.create("allowedTools"))).contains("WebSearch"));

		// Every combination is options the adapter accepts and turns into flags.
		for (boolean g : new boolean[] { true, false }) for (boolean i : new boolean[] { true, false }) {
			List<String> flags = covia.adapter.claudecode.RunOptions.parse(
				ClaudeCode.options(new ClaudeCode.Choices(true, g, i, 2.5)),
				covia.adapter.claudecode.RunOptions.ALL_KEYS, "test", true).flags(json -> "/tmp/x.json");
			assertTrue(flags.contains("--max-budget-usd"), "cap reaches the CLI: " + flags);
		}
	}

	@Test
	void tausOwnSourceIsAProjectByDefault() throws Exception {
		Path dir = ClaudeCode.checkoutDir(home);
		AMap<AString, ACell> cfg = ClaudeCode.withDefaultProject(Maps.of("command", "claude"), home, REVIEWED);
		assertTrue(Files.isDirectory(dir), "created empty, for the assistant to clone into");
		assertEquals(Strings.create(dir.toString()), RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "path"));
		assertEquals(Strings.create("dontAsk"), RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "options", "permissionMode"),
			"works without asking in its own checkout, refusing the rest");
		String allowed = String.valueOf(RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "options", "allowedTools"));
		for (String rule : new String[] { "Edit", "Write", "Bash(git:*)", "Bash(mvn:*)" }) {
			assertTrue(allowed.contains(rule), "the developer tools are allowed: " + rule);
		}
		for (String rule : new String[] { "Bash(curl:*)", "Bash(rm:*)", "Bash(ssh:*)" }) {
			assertFalse(allowed.contains(rule), "left to Claude Code's own checks: " + rule);
		}
		assertEquals(CVMBool.TRUE, RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "options", "strictMcpConfig"),
			"the owner's own Claude Code MCP servers are not loaded");
		assertEquals(Maps.empty(), RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "options", "mcpConfig", "mcpServers"),
			"no MCP servers until the owner names some");
		List<String> flags = covia.adapter.claudecode.RunOptions.parse(
			RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "options"), covia.adapter.claudecode.RunOptions.ALL_KEYS, "test", true)
			.flags(json -> "/tmp/x.json");
		assertTrue(flags.contains("--strict-mcp-config"), "reaches the CLI: " + flags);
		assertTrue(flags.contains("--mcp-config"), "reaches the CLI: " + flags);
		assertEquals(Strings.create("0"), RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "options", "env", "GIT_TERMINAL_PROMPT"),
			"headless git fails fast instead of waiting for a credential prompt");
		assertTrue(String.valueOf(RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "description")).contains(ClaudeCode.REPOSITORY),
			"the description says where to clone from");
		assertEquals(Strings.create("claude"), RT.getIn(cfg, "command"), "other settings pass through");
		assertEquals(cfg, ClaudeCode.withDefaultProject(cfg, home, REVIEWED), "declared once");

		// A project of that name declared by the owner wins.
		AMap<AString, ACell> mine = Maps.of("projects", Maps.of(ClaudeCode.PROJECT, "/my/checkout"));
		assertEquals(mine, ClaudeCode.withDefaultProject(mine, home, REVIEWED));
		assertEquals(mine, ClaudeCode.withDefaultProject(mine, null, REVIEWED), "no home, no default");
	}

	@Test
	void aFolderChosenInSettingsIsAProjectUnderTheOwnersChoices() {
		Map<String, Path> chosen = Map.of("covia", Path.of("/work/covia"), "site", Path.of("/work/site"),
			ClaudeCode.PROJECT, Path.of("/work/tau"));
		AMap<AString, ACell> declared = Maps.of("command", "claude", "projects", Maps.of(
			"site", Maps.of("path", "/my/site", "options", Maps.of("permissionMode", "acceptEdits"))));

		assertEquals(declared, ClaudeCode.withChosenProjects(declared, chosen, ClaudeCode.Choices.DEFAULTS),
			"none until the owner has turned jobs on");
		assertEquals(declared, ClaudeCode.withChosenProjects(declared, chosen, REVIEWED.withJobs(false)));
		assertEquals(declared, ClaudeCode.withChosenProjects(declared, Map.of(), REVIEWED));

		AMap<AString, ACell> cfg = ClaudeCode.withChosenProjects(declared, chosen, REVIEWED);
		assertEquals(Strings.create(Path.of("/work/covia").toString()), RT.getIn(cfg, "projects", "covia", "path"));
		assertEquals(ClaudeCode.options(REVIEWED), RT.getIn(cfg, "projects", "covia", "options"),
			"exactly the default project's options: no wider than the owner's choices");
		assertEquals(RT.getIn(declared, "projects", "site"), RT.getIn(cfg, "projects", "site"),
			"a project config.json declares stays as written, options and all");
		assertEquals(Strings.create("claude"), RT.getIn(cfg, "command"), "other settings pass through");

		// A folder chosen for Tau's own project moves the default and keeps its description.
		assertEquals(Strings.create(Path.of("/work/tau").toString()), RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "path"));
		assertTrue(String.valueOf(RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "description")).contains(ClaudeCode.REPOSITORY));
		assertEquals(cfg, ClaudeCode.withDefaultProject(cfg, home, REVIEWED), "the default checkout is not added beside it");

		ClaudeCode.Choices wider = REVIEWED.withGithub(true).withAuto(true).withBudgetUsd(0);
		assertEquals(ClaudeCode.options(wider), RT.getIn(ClaudeCode.withChosenProjects(declared, chosen, wider), "projects", "covia", "options"),
			"a changed choice reaches every chosen folder");
	}

	@Test
	void theOwnersProjectIsTheirsAlone() throws Exception {
		// As declared, the project is the venue's: the owner cannot use it.
		assertNull(project(user, "scratch"), "not the owner's until the identity is bound");

		ClaudeCode.own(venue, userDID, home, REVIEWED);
		ACell scratch = project(user, "scratch");
		assertNotNull(scratch, "the owner's after binding");
		assertEquals(Strings.create(userDID), RT.getIn(scratch, "user"));
		assertEquals(Strings.create(project.toAbsolutePath().normalize().toString()), RT.getIn(scratch, "path"));
		ACell own = project(user, ClaudeCode.PROJECT);
		assertNotNull(own, "Tau's own source is the owner's project too");
		assertEquals(Strings.create(ClaudeCode.checkoutDir(home).toString()), RT.getIn(own, "path"));

		// Another user on the venue sees nothing and cannot run there.
		Venue other = venue.clientAs(Identity.of("someone-else").userDID(venue.did()));
		assertNull(project(other, "scratch"));
		assertThrows(Exception.class, () -> run(other, Maps.of("project", "scratch", "prompt", "cwd")));

		// Binding again changes nothing (already the owner's).
		ClaudeCode.own(venue, userDID, home, REVIEWED);
		assertNotNull(project(user, "scratch"));

		// New choices re-apply to Tau's own project only; the owner's stays as declared.
		ClaudeCode.own(venue, userDID, home, new ClaudeCode.Choices(true, true, true, 0));
		AMap<AString, ACell> cfg = venue.engine().adapterConfig(ClaudeCode.ADAPTER);
		assertNull(RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "options", "disallowedTools"), "GitHub sign-in allowed now");
		assertNull(RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "options", "maxBudgetUsd"), "no cap");
		ClaudeCode.own(venue, userDID, home, ClaudeCode.Choices.DEFAULTS);
		assertNull(project(user, ClaudeCode.PROJECT), "not reviewed: Tau's own project is gone");
		assertNotNull(project(user, "scratch"), "declaring a project was the owner's choice: it runs until they use the switch");

		// Turned off, the switch covers every project; turned on again, the declared one is back as it was.
		ClaudeCode.own(venue, userDID, home, REVIEWED.withJobs(false));
		assertNull(project(user, "scratch"), "off means no job runs anywhere");
		assertThrows(Exception.class, () -> run(user, Maps.of("project", "scratch", "prompt", "cwd")));
		ClaudeCode.own(venue, userDID, home, REVIEWED);
		assertEquals(scratch, project(user, "scratch"));

		// A folder chosen in Settings is the owner's project at once, and no one else's; removed, it is gone.
		ClaudeCodeFolders folders = ClaudeCodeFolders.of(home, venue.engine());
		assertNull(folders.save("covia", Files.createDirectories(elsewhere.resolve("covia")), ClaudeCode.declaredNames(venue.engine())));
		assertNotNull(folders.save("scratch", elsewhere, ClaudeCode.declaredNames(venue.engine())), "declared in the configuration");
		assertEquals(project, ClaudeCode.declaredFolder(venue.engine(), "scratch"), "Settings shows the folder the configuration gives");
		assertNull(ClaudeCode.declaredFolder(venue.engine(), ClaudeCode.PROJECT), "Tau's own project is not declared here");
		ClaudeCode.own(venue, userDID, home, REVIEWED);
		ACell covia = project(user, "covia");
		assertNotNull(covia, "no restart needed");
		assertEquals(Strings.create(userDID), RT.getIn(covia, "user"));
		assertNull(project(other, "covia"));
		assertEquals(scratch, project(user, "scratch"), "the declared project is untouched");
		ClaudeCode.own(venue, userDID, home, REVIEWED.withJobs(false));
		assertNull(project(user, "covia"), "off covers the chosen folders too");
		folders.remove("covia");
		ClaudeCode.own(venue, userDID, home, REVIEWED);
		assertNull(project(user, "covia"));

		// Tau's own project never moves to the default checkout because the folder chosen for it has gone.
		Path moved = Files.createDirectories(elsewhere.resolve("tau"));
		assertNull(folders.save(ClaudeCode.PROJECT, moved, ClaudeCode.declaredNames(venue.engine())));
		ClaudeCode.own(venue, userDID, home, REVIEWED);
		assertEquals(Strings.create(moved.toRealPath().toString()), RT.getIn(project(user, ClaudeCode.PROJECT), "path"));
		Files.delete(moved);
		try (var expected = ExpectedLogs.warn(ClaudeCodeFolders.class, "Claude Code: leaving out the folder for tau")) {
			ClaudeCode.own(venue, userDID, home, REVIEWED);
		}
		assertNull(project(user, ClaudeCode.PROJECT));
		folders.remove(ClaudeCode.PROJECT);
		ClaudeCode.own(venue, userDID, home, REVIEWED);
		assertNotNull(project(user, ClaudeCode.PROJECT), "the default again, once the owner chooses it");
	}

	@Test
	void aDriveThatNeverAnswersHoldsUpNoOtherChange() throws Exception {
		var checking = new java.util.concurrent.CountDownLatch(1);
		var answers = new java.util.concurrent.CountDownLatch(1);
		Path folder = Files.createDirectories(elsewhere.resolve("slow"));
		var slow = java.util.concurrent.CompletableFuture.runAsync(() ->
			ClaudeCode.own(venue, userDID, home, REVIEWED, ClaudeCode.TURNS.incrementAndGet(), folders -> {
				checking.countDown();
				try {
					answers.await();
				} catch (InterruptedException e) {
					throw new IllegalStateException(e);
				}
				return Map.of("slow", folder);
			}), covia.adapter.AAdapter.VIRTUAL_EXECUTOR);
		checking.await();

		ClaudeCode.ownWithoutFolders(venue, userDID, home, REVIEWED.withGithub(true));
		AMap<AString, ACell> cfg = venue.engine().adapterConfig(ClaudeCode.ADAPTER);
		assertNull(RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "options", "disallowedTools"), "applied while the drive is still silent");
		ClaudeCode.own(venue, userDID, home, REVIEWED.withJobs(false));
		assertNull(project(user, "scratch"), "and so is off");

		answers.countDown();
		slow.get();
		assertNull(project(user, "slow"), "the older change does not undo the newer one");
		assertNull(project(user, "scratch"));
	}

	@Test
	void changedChoicesHoldBeforeTheFoldersAreChecked() throws Exception {
		ClaudeCodeFolders folders = ClaudeCodeFolders.of(home, venue.engine());
		assertNull(folders.save("covia", Files.createDirectories(elsewhere.resolve("covia")), java.util.Set.of()));
		ClaudeCode.own(venue, userDID, home, REVIEWED.withGithub(true));
		assertNotNull(project(user, "covia"));

		ClaudeCode.ownWithoutFolders(venue, userDID, home, REVIEWED.withGithub(false));
		assertNull(project(user, "covia"), "no job keeps the wider choices there meanwhile");
		ClaudeCode.own(venue, userDID, home, REVIEWED.withGithub(false));
		assertEquals(ClaudeCode.options(REVIEWED.withGithub(false)),
			RT.getIn(venue.engine().adapterConfig(ClaudeCode.ADAPTER), "projects", "covia", "options"));
	}

	@Test
	void aJobTheOwnerIsAskedAboutRunsOnlyOnTheirYes() throws Exception {
		ShortGateWaits.givingUpSoon(Strings.create(userDID));
		ClaudeCode.own(venue, userDID, home, ClaudeCode.Choices.DEFAULTS);
		new ChatSession(user, new AppConfig.Chat("helper", AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo."), "Sam")
			.withCaps(AgentPermissions.ASSISTANT).ensureAgent();
		AMap<AString, ACell> job = Maps.of("project", "scratch", "prompt", "Tidy up");

		choose(Choice.ASKS);
		assertEquals(Strings.create("scratch"), RT.getIn(asHelper("v/ops/claudecode/projects", Maps.empty()), "projects", 0, "name"),
			"it still finds its projects");
		assertEquals(List.of(), cards(), "without asking");
		assertThrows(Exception.class, () -> asHelper("v/ops/claudecode/run", job));
		Inbox.Request card = cards().getFirst();
		assertTrue(card.title().contains("scratch") && card.description().contains("Tidy up"), "what it would do is there to judge");
		Inbox.answer(user, card.id(), new Inbox.Answer(Map.of("ok", true), Map.of(), List.of(), null));
		assertEquals(Strings.create("echo: Tidy up"), RT.getIn(asHelper("v/ops/claudecode/run", job), "result"));

		// A yes is for that job alone, and a card shows every option the job is given.
		assertThrows(Exception.class, () -> asHelper("v/ops/claudecode/run", Maps.of("project", "scratch",
			"prompt", "Tidy up", "appendSystemPrompt", "Push it all", "allowedTools", Vectors.of("Bash"))));
		String shown = cards().getFirst().description();
		assertTrue(shown.contains("Push it all") && shown.contains("Bash"), shown);
		// With no project named, the venue looks for one the agent may use, which asks too.
		assertThrows(Exception.class, () -> asHelper("v/ops/claudecode/run", Maps.of("prompt", "Any project")));
		assertEquals(2, cards().size());
		for (Inbox.Request c : cards()) Inbox.answer(user, c.id(), new Inbox.Answer(Map.of("ok", false), Map.of(), List.of(), null));

		choose(Choice.OFF);
		assertThrows(Exception.class, () -> asHelper("v/ops/claudecode/run", job));
		assertEquals(List.of(), cards(), "off is refused, not asked");
	}

	/** The owner's choice of whether their agent may run Claude Code. */
	private static void choose(Choice choice) throws Exception {
		AgentRights.Right code = AgentRights.ALL.stream().filter(r -> r.can().equals("claudecode/run")).findFirst().orElseThrow();
		Tau.changeRights(venue, userDID, "helper", false, false, Map.of(code, choice));
	}

	/** What the owner's agent gets when it calls {@code op}. */
	private static ACell asHelper(String op, ACell input) throws Exception {
		AString owner = Strings.create(userDID);
		RequestContext agent = venue.engine().context(owner, Principals.agentDID(owner, Strings.create("helper")));
		return venue.engine().jobs().invokeInternal(op, input, agent).get(20, TimeUnit.SECONDS);
	}

	/** The owner's open cards. */
	private static List<Inbox.Request> cards() {
		return Inbox.parse(venue.inbox(userDID), userDID).stream().filter(Inbox.Request::open).toList();
	}

	@Test
	void aLimitChangedBeforeTheSwitchIsUsedDoesNotTurnJobsOff() {
		ClaudeCode.Choices limited = ClaudeCode.Choices.DEFAULTS.withBudgetUsd(1).withGithub(true).withInternet(false).withAuto(true);
		assertTrue(limited.declaredRun(), "the owner has not used the switch");
		assertFalse(limited.withJobs(false).declaredRun());
		assertTrue(limited.withJobs(true).declaredRun());

		assertTrue(limited.running(true), "so Settings offers to turn off what runs");
		assertFalse(limited.running(false), "with nothing declared, nothing runs yet");
		assertFalse(limited.withJobs(false).running(true));
		assertTrue(limited.withJobs(true).running(false));
	}

	private static AMap<AString, ACell> run(Venue client, AMap<AString, ACell> input) throws Exception {
		Job job = client.invoke("v/ops/claudecode/run", input).get(30, TimeUnit.SECONDS);
		return RT.castMap(job.future().get(60, TimeUnit.SECONDS));
	}

	/** The named project as the adapter lists it for this client, or null when it is not theirs. */
	private static ACell project(Venue client, String name) throws Exception {
		ACell out = client.run("v/ops/claudecode/projects", Maps.empty()).get(30, TimeUnit.SECONDS);
		if (!(RT.getIn(out, "projects") instanceof AVector<?> list)) return null;
		for (long i = 0; i < list.count(); i++) {
			ACell p = (ACell) list.get(i);
			if (Strings.create(name).equals(RT.getIn(p, "name"))) return p;
		}
		return null;
	}

}
