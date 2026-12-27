package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.grid.Job;
import covia.grid.Venue;
import covia.venue.RequestContext;

/**
 * Claude Code is part of the embedded venue: the adapter and its skill are
 * on it, and a project declared in config.json becomes the owner's once the
 * identity is bound, and no one else's. No test runs a turn: that starts a
 * process, and the improvement loop runs real turns every day. The command
 * is a stand-in all the same, so a refusal that failed would show as a run.
 */
class ClaudeCodeTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@TempDir
	static Path home;

	private static Path project;
	private static EmbeddedVenue venue;
	private static String userDID;
	private static Venue user;

	@BeforeAll
	static void boot() throws Exception {
		project = Files.createDirectories(home.resolve("project"));
		venue = shared.venue();
		// What config.json's adapters.claudecode block would have declared at
		// launch — the stand-in command, this test's project — applied live.
		venue.engine().configureAdapter(ClaudeCode.ADAPTER, fakeConfig(Maps.of("scratch", project.toString())));
		userDID = Identity.of("code-owner").userDID(venue.did());
		user = venue.clientAs(userDID);
	}

	/** The adapter block with the stand-in as the command and the given projects. */
	private static AMap<AString, ACell> fakeConfig(AMap<AString, ACell> projects) throws Exception {
		return Maps.of(
			"command", RT.cvm(FakeClaudeCli.command()),
			"projects", projects);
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

	/** The projects a config.json of {@code json5} in {@code home} names. */
	private static ClaudeCodeProjects named(String json5) {
		return AppConfig.parse(json5, home).claudeCodeProjects();
	}

	/** The projects of a config.json that declares {@code scratch} in the adapter's own form. */
	private static ClaudeCodeProjects scratch() {
		return named("{venue: {adapters: {claudecode: {projects: {scratch: " + JSON.toString(project.toString()) + "}}}}}");
	}

	@Test
	void noStandardProjectUntilTheOwnerHasReviewed() {
		AMap<AString, ACell> cfg = Maps.of("command", "claude");
		assertEquals(Maps.empty(), ClaudeCode.withProjects(cfg, named("{}"), ClaudeCode.Choices.DEFAULTS).get(Strings.create("projects")));
	}

	@Test
	void everyStandardProjectHasThePermissionsOfTausOwn() throws Exception {
		Path covia = Files.createDirectories(home.resolve("covia"));
		ClaudeCodeProjects projects = named("{claudeCode: {projects: {covia: " + JSON.toString(covia.toString())
			+ ", gone: " + JSON.toString(home.resolve("gone").toString()) + "}}}");
		for (ClaudeCode.Choices choices : new ClaudeCode.Choices[] { REVIEWED, REVIEWED.withGithub(true).withAuto(true) }) {
			AMap<AString, ACell> cfg;
			try (var quiet = ExpectedLogs.warn(ClaudeCode.class, "Claude Code: project")) {
				cfg = ClaudeCode.withProjects(Maps.empty(), projects, choices);
			}
			assertEquals(Strings.create(covia.toString()), RT.getIn(cfg, "projects", "covia", "path"));
			assertEquals(ClaudeCode.options(choices), RT.getIn(cfg, "projects", "covia", "options"));
			assertEquals(RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "options"), RT.getIn(cfg, "projects", "covia", "options"));
			assertNull(RT.getIn(cfg, "projects", "gone"), "a missing directory costs that project alone");
		}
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
			java.util.List<String> flags = covia.adapter.claudecode.RunOptions.parse(
				ClaudeCode.options(new ClaudeCode.Choices(true, g, i, 2.5)),
				covia.adapter.claudecode.RunOptions.ALL_KEYS, "test", true).flags(json -> "/tmp/x.json");
			assertTrue(flags.contains("--max-budget-usd"), "cap reaches the CLI: " + flags);
		}
	}

	@Test
	void tausOwnSourceIsAProjectByDefault() throws Exception {
		Path dir = ClaudeCode.checkoutDir(home);
		AMap<AString, ACell> cfg = ClaudeCode.withProjects(Maps.of("command", "claude"), named("{}"), REVIEWED);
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
		java.util.List<String> flags = covia.adapter.claudecode.RunOptions.parse(
			RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "options"), covia.adapter.claudecode.RunOptions.ALL_KEYS, "test", true)
			.flags(json -> "/tmp/x.json");
		assertTrue(flags.contains("--strict-mcp-config"), "reaches the CLI: " + flags);
		assertTrue(flags.contains("--mcp-config"), "reaches the CLI: " + flags);
		assertEquals(Strings.create("0"), RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "options", "env", "GIT_TERMINAL_PROMPT"),
			"headless git fails fast instead of waiting for a credential prompt");
		assertTrue(String.valueOf(RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "description")).contains(ClaudeCode.REPOSITORY),
			"the description says where to clone from");
		assertEquals(Strings.create("claude"), RT.getIn(cfg, "command"), "other settings pass through");

		// A project of that name declared by the owner wins, with the options they gave it.
		ClaudeCodeProjects mine = named("{venue: {adapters: {claudecode: {projects: {tau: '/my/checkout'}}}}}");
		assertEquals(Maps.of("projects", Maps.of(ClaudeCode.PROJECT, "/my/checkout")),
			ClaudeCode.withProjects(Maps.empty(), mine, REVIEWED));
	}

	@Test
	void theOwnersProjectIsTheirsAlone() throws Exception {
		// As declared, the project is the venue's: the owner cannot use it.
		assertNull(project(user, "scratch"), "not the owner's until the identity is bound");

		assertNull(ClaudeCode.own(venue, userDID, scratch(), REVIEWED), "in use at once");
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
		ClaudeCode.own(venue, userDID, scratch(), REVIEWED);
		assertNotNull(project(user, "scratch"));

		// New choices re-apply to the standard projects only; a declared one stays as written.
		ClaudeCode.own(venue, userDID, scratch(), new ClaudeCode.Choices(true, true, true, 0));
		AMap<AString, ACell> cfg = venue.engine().adapterConfig(ClaudeCode.ADAPTER);
		assertNull(RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "options", "disallowedTools"), "GitHub sign-in allowed now");
		assertNull(RT.getIn(cfg, "projects", ClaudeCode.PROJECT, "options", "maxBudgetUsd"), "no cap");
		assertNotNull(RT.getIn(cfg, "command"), "the adapter's other settings stay");
		ClaudeCode.own(venue, userDID, scratch(), ClaudeCode.Choices.DEFAULTS);
		assertNull(project(user, ClaudeCode.PROJECT), "not reviewed: Tau's own project is gone");
		assertNotNull(project(user, "scratch"), "declaring a project was the owner's choice: it runs until they use the switch");

		// Turned off, the switch covers every project; turned on again, the declared one is back as it was.
		ClaudeCode.own(venue, userDID, scratch(), REVIEWED.withJobs(false));
		assertNull(project(user, "scratch"), "off means no job runs anywhere");
		assertThrows(Exception.class, () -> run(user, Maps.of("project", "scratch", "prompt", "cwd")));
		ClaudeCode.own(venue, userDID, scratch(), REVIEWED);
		assertEquals(scratch, project(user, "scratch"));

		// Projects the owner changes on screen reach the running venue without a restart.
		Path moved = Files.createDirectories(home.resolve("moved"));
		assertNull(ClaudeCode.own(venue, userDID, named("{claudeCode: {projects: {covia: "
			+ JSON.toString(moved.toString()) + "}}}"), REVIEWED));
		assertEquals(Strings.create(moved.toString()), RT.getIn(project(user, "covia"), "path"));
		assertNull(project(user, "scratch"), "one no longer named is gone");

		// Settings the adapter refuses are reported, and what ran before still does.
		ClaudeCodeProjects broken = named("{venue: {adapters: {claudecode: {projects: {lost: '/no/such/folder'}}}}}");
		try (var quiet = ExpectedLogs.warn(ClaudeCode.class, "Could not give Claude Code")) {
			assertNotNull(ClaudeCode.own(venue, userDID, broken, REVIEWED));
		}
		assertNotNull(project(user, "covia"));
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
