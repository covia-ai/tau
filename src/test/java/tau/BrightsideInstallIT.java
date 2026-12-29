package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.grid.Venue;
import covia.venue.Config;
import covia.venue.RequestContext;
import tau.chat.ChatSession;
import tau.chat.SetupDefaults;
import tau.peers.MapSettings;
import tau.skills.FilesystemSkills;
import tau.vault.Vault;

/**
 * Whole data folders from two Brightside builds, one of the first and one of
 * the last ({@code src/test/resources/tau/brightside-install}, whose README
 * says what is in each and how it was made), brought over and opened as the
 * app does: the folder is moved, the vault opened with the old passphrase, and
 * the old {@code config.json} launched. Everything the owner had is there,
 * still works, and is still there after a restart.
 *
 * <p>{@link CoviaMigrationIT} covers an older store's chats in depth, and
 * {@link OlderInstallIT} the names from before the rename.</p>
 */
class BrightsideInstallIT {

	private static final String FIXTURE = "/tau/brightside-install/";
	private static final String PASSPHRASE = "a made-up passphrase";
	private static final String VENUE = Takeover.venueDIDFor("b5".repeat(32));
	private static final String ADA = VENUE + ":u:ada";
	private static final String PLANNER = "planner";
	private static final long TIMEOUT_SECONDS = 30;

	@Test
	void everythingInAnOldInstallComesOverAndStillWorks() throws Exception {
		try (StoreTestDirectory directory = new StoreTestDirectory()) {
			Path account = directory.path().toAbsolutePath();
			Path home = broughtOver("install.zip", account);
			Path store = home.resolve("venue.etch");
			assertTrue(Backups.upgradeDue(home, store, "1.0"));
			Path backup = Backups.snapshot(home, store, "before-1.0");

			List<String> chats;
			try (EmbeddedVenue venue = launch(home)) {
				assertNotNull(venue.startup().from(), "the store says which build it last started under");
				assertTrue(venue.startup().setupChanged(), "so Eir is asked to bring the owner's agents up to date");
				everythingIsThere(venue, home);
				assertEquals(expected(), chats(venue), "every chat reads as the old build showed it");

				theSetupItWasGivenIsBroughtUpToDate(venue);
				chatsCarryOn(venue, home);
				scheduledWorkRuns(venue);
				waitingQuestionCanBeAnswered(venue);
				everythingIsThere(venue, home);
				chats = chats(venue);
			}
			try (EmbeddedVenue venue = launch(home)) {
				assertFalse(venue.startup().setupChanged(), "a second start is no longer an upgrade");
				everythingIsThere(venue, home);
				assertEquals(chats, chats(venue), "and a restart reads the same");
				assertEquals(0, Inbox.pending(Inbox.parse(venue.inbox(ADA))), "the answer was kept");
			}
			try (EmbeddedVenue venue = launch(backup)) {
				assertEquals(expected(), chats(venue), "the backup holds the store as it was before the upgrade");
				assertEquals(1, Inbox.pending(Inbox.parse(venue.inbox(ADA))), "the question not yet answered");
				List<Schedule.Event> scheduled = Schedule.list(venue.clientAs(ADA));
				assertEquals(2, scheduled.size());
				assertNull(scheduled.get(0).lastStatus(), "nor the daily message sent");
				assertEquals("Ada L", Identity.fromCell(venue.tau().owner()).name());
			}
		}
	}

	/** From before the store held the owner's name and provider keys: both were in files beside it. */
	@Test
	void anInstallOfOneOfTheFirstBuildsComesOverToo() throws Exception {
		try (StoreTestDirectory directory = new StoreTestDirectory()) {
			Path home = broughtOver("first-install.zip", directory.path().toAbsolutePath());
			for (int start = 1; start <= 2; start++) {
				try (EmbeddedVenue venue = launch(home)) {
					Venue ada = venue.clientAs(ADA);
					if (start == 1) {
						Identity owner = Tau.adoptOwner(venue, home);
						assertEquals(ADA, owner.userDID(venue.did()), "its name leads to its chats");
						venue.tau().saveOwner(owner.withVenueDID(venue.did()).toCell());
						Tau.migrateProviderKeys(venue, Vault.open(home, PASSPHRASE.toCharArray()), ADA);
						assertFalse(Files.exists(home.resolve(Identity.FILE_NAME)));
						assertFalse(Files.exists(home.resolve(Vault.KEYS_FILE)));
					}
					assertEquals(ADA, Identity.fromCell(venue.tau().owner()).did());
					for (var key : Map.of("OPENAI_API_KEY", "made-up-provider-key", "MINE", "made-up-secret").entrySet()) {
						assertEquals(key.getValue(), venue.engine().resolveSecret("s/" + key.getKey(), RequestContext.of(Strings.create(ADA))));
					}
					String agent = OlderInstall.assistant(AppConfig.load(home.resolve("config.json")),
						id -> venue.agentRecord(ADA, id) != null).chat().agentId();
					assertEquals("brightside", agent, "the id those builds gave it");
					List<SessionHistory.Session> sessions = SessionHistory.sessionsOf(venue.agentRecord(ADA, agent));
					assertEquals(List.of("another topic", "the first question"), sessions.stream().map(SessionHistory.Session::title).toList());
					assertEquals(List.of("the first question", "the first question", "the second question", "the second question"),
						said(venue, agent, sessions.get(1).sessionId()));

					assertEquals(Strings.create("Prune the roses."), RT.getIn(venue.resolve(ADA, "w/notes/garden"), "text"));
					assertNotNull(venue.resolve(ADA, "w/skills/tea-making"));
					assertEquals(1, Inbox.pending(Inbox.parse(venue.inbox(ADA))));
					assertEquals(List.of("Say good morning"), Schedule.list(ada).stream().map(Schedule.Event::title).toList());

					ChatSession chat = new ChatSession(ada,
						new AppConfig.Chat(agent, AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo."), "Ada");
					chat.resume(sessions.get(0).sessionId());
					assertEquals(sessions.get(0).sessionId(), chat.send("after the upgrade").sessionId(), "a chat goes on in its place");
				}
			}
		}
	}

	/** A name or key file may go only once the store has what it held on disk: here, in a copy taken with no close. */
	@Test
	void aFirstStartCutShortLosesNeitherTheNameNorTheKeys() throws Exception {
		try (StoreTestDirectory directory = new StoreTestDirectory()) {
			Path home = broughtOver("first-install.zip", directory.path().toAbsolutePath());
			Path afterName, afterKeys;
			try (EmbeddedVenue venue = launch(home)) {
				Tau.adoptOwner(venue, home);
				assertFalse(Files.exists(home.resolve(Identity.FILE_NAME)));
				afterName = Backups.snapshot(home, home.resolve("venue.etch"), "after-name");
				Tau.migrateProviderKeys(venue, Vault.open(home, PASSPHRASE.toCharArray()), ADA);
				assertFalse(Files.exists(home.resolve(Vault.KEYS_FILE)));
				var held = new java.util.HashMap<>(venue.engine().getVenueState().adapterVersions());
				held.remove("test"); // Covia's own, in no release of Tau
				assertEquals(EmbeddedVenue.storedVersions(), held, "the format an upgrade is judged by");
				afterKeys = Backups.snapshot(home, home.resolve("venue.etch"), "after-keys");
			}
			for (Path cut : List.of(afterName, afterKeys)) {
				StoreRepair.repair(config(cut));
				try (EmbeddedVenue venue = EmbeddedVenue.launch(config(cut))) {
					assertEquals("Ada", Tau.adoptOwner(venue, cut).name());
					if (cut == afterKeys) assertEquals("made-up-provider-key",
						venue.engine().resolveSecret("s/OPENAI_API_KEY", RequestContext.of(Strings.create(ADA))));
				}
			}
		}
	}

	@Test
	void aNameFileThatCannotBeReadIsKept() throws Exception {
		try (StoreTestDirectory directory = new StoreTestDirectory()) {
			Path home = broughtOver("first-install.zip", directory.path().toAbsolutePath());
			Files.writeString(home.resolve(Identity.FILE_NAME), "{slug: 'ada'}");
			try (EmbeddedVenue venue = launch(home)) {
				assertNull(Tau.adoptOwner(venue, home));
			}
			assertTrue(Files.exists(home.resolve(Identity.FILE_NAME)));
		}
	}

	@Test
	void anOwnerOfAnotherVenueIsNotTakenOver() throws Exception {
		try (StoreTestDirectory directory = new StoreTestDirectory()) {
			Path home = broughtOver("first-install.zip", directory.path().toAbsolutePath());
			Path file = home.resolve(Identity.FILE_NAME);
			String left = "{\"name\":\"Ada\",\"slug\":\"ada\",\"did\":\"%s\"}";
			try (EmbeddedVenue venue = launch(home)) {
				Files.writeString(file, left.formatted("did:key:z6MkAnother:u:ada"));
				assertNull(Tau.adoptOwner(venue, home), "it could never be bound to this venue");
				assertNull(venue.tau().owner());
				assertTrue(Files.exists(file));

				Files.writeString(file, left.formatted(ADA));
				assertEquals(ADA, Tau.adoptOwner(venue, home).did());
			}
		}
	}

	private static Path broughtOver(String archive, Path account) throws IOException {
		unzip(archive, account);
		Path home = account.resolve(".tau");
		OlderFolder folder = new OlderFolder(account.resolve(".brightside"), home);
		assertTrue(folder.waiting());
		folder.move();
		return home;
	}

	private static void everythingIsThere(EmbeddedVenue venue, Path home) throws Exception {
		assertEquals(VENUE, venue.did(), "the same venue, so every address in it stands");
		assertEquals(List.of(), venue.startup().problems());
		Venue ada = venue.clientAs(ADA);
		TauAdapter tau = venue.tau();

		Identity owner = Identity.fromCell(tau.owner());
		assertEquals(List.of("Ada L", ADA, "Root"), List.of(owner.name(), owner.userDID(venue.did()), owner.operatorName()));

		// Settings, in the store and in the files beside it.
		assertEquals(AppConfig.ECHO_LLM_OPERATION, tau.model());
		assertEquals(true, tau.flag(TauAdapter.READ_ALOUD));
		assertEquals(true, tau.flag(TauAdapter.MINIMISE_TO_TRAY));
		assertEquals(4, tau.sendAfterPauseSeconds());
		assertEquals(Map.of("did:key:free", new MapSettings.Free(1, -1)),
			MapSettings.fromCell(tau.mapSettings(Strings.create(ADA))).placements());
		assertEquals("light", AppConfig.load(home.resolve("config.json")).theme());
		assertTrue(Prefs.load(home).getBool("tray.keepOpen", false));

		// The owner's own agent keeps its narrow rights, its pin, and that it was stopped on purpose.
		ACell planner = venue.agentRecord(ADA, PLANNER);
		assertEquals(Strings.create("SUSPENDED"), RT.getIn(planner, Fields.STATUS));
		assertTrue(Suspension.deliberate(planner));
		assertEquals(Vectors.of(Maps.of("with", ADA + "/w/notes", "can", "crud/read")), RT.getIn(planner, Fields.CONFIG, "caps"));
		String pin = OlderInstall.SKILLSET + "/planning";
		assertNotNull(RT.getIn(planner, Fields.CONFIG, Fields.LOADS, pin));
		assertEquals(RT.getIn(venue.resolve(ADA, TauSkillsAdapter.PLANNING), "content"),
			RT.getIn(venue.resolve(ADA, pin), "content"), "the pin reads this build's skill");

		// Notes, a skill of the owner's, files and the personal drive.
		assertEquals(Strings.create("Prune the roses in February."), RT.getIn(venue.resolve(ADA, "w/notes/garden"), "text"));
		assertNotNull(venue.resolve(ADA, "w/skills/tea-making"));
		assertEquals(List.of("tea-making"), FilesystemSkills.sync(ada, home.resolve("skills"),
			path -> venue.resolve(ADA, path)).unchanged(), "and its file is not imported again over it");
		assertEquals("milk", Files.readString(home.resolve("files/list.txt")).strip());
		ACell letter = run(ada, "v/ops/dlfs/read", Maps.of("drive", PersonalDrives.DEFAULT, "path", "letter.txt"));
		assertEquals(Strings.create("Dear Charles"), RT.getIn(letter, "content"));

		// Keys still open, for the owner's agents and the gods.
		for (String who : List.of(ADA, VENUE)) {
			assertEquals("made-up-provider-key", venue.engine().resolveSecret("s/OPENAI_API_KEY", RequestContext.of(Strings.create(who))), who);
		}
		assertEquals("made-up-moltbook-key", venue.engine().resolveSecret(MoltbookAdapter.SECRET_REF, RequestContext.of(Strings.create(ADA))));
		assertEquals(Strings.create("Molty"), RT.getIn(venue.moltbook().record(Strings.create(ADA)), "name"));

		ACell budget = RT.getIn(run(venue.operator(), "v/ops/treasury/budget-list", Maps.of("account", "main")), "budgets", 0);
		assertEquals(CVMLong.create(30), RT.getIn(budget, "remaining"));

		assertEquals(List.of("v/ops/agent/chat", "v/ops/brightside/info"),
			Schedule.list(ada).stream().map(Schedule.Event::operation).toList(), "soonest first");
	}

	/** The assistant is the one the old config.json names, and a chat from before goes on in the same place. */
	private static void chatsCarryOn(EmbeddedVenue venue, Path home) throws Exception {
		AppConfig config = OlderInstall.assistant(AppConfig.load(home.resolve("config.json")), id -> venue.agentRecord(ADA, id) != null);
		assertEquals(OlderInstall.AGENT_ID, config.chat().agentId());
		SessionHistory.Session before = SessionHistory.sessionsOf(venue.agentRecord(ADA, OlderInstall.AGENT_ID)).stream()
			.filter(s -> s.title().equals("Garden plans")).findFirst().orElseThrow();

		ChatSession chat = new ChatSession(venue.clientAs(ADA), config.chat(), "Ada L");
		chat.resume(before.sessionId());
		assertEquals(before.sessionId(), chat.send("and after the upgrade").sessionId());
		assertEquals(List.of("a chat worth naming", "a chat worth naming", "and after the upgrade", "and after the upgrade"),
			said(venue, OlderInstall.AGENT_ID, before.sessionId()));
		assertNull(venue.agentRecord(ADA, AppConfig.DEFAULT_AGENT_ID), "no second assistant beside it");
	}

	/** What was scheduled before runs, the app's operation under its old name included, and a repeat stays scheduled. */
	private static void scheduledWorkRuns(EmbeddedVenue venue) throws Exception {
		Venue ada = venue.clientAs(ADA);
		int sessions = SessionHistory.sessionsOf(venue.agentRecord(ADA, OlderInstall.AGENT_ID)).size();
		Schedule.Event daily = Schedule.list(ada).get(0);
		assertTrue(daily.recurring());
		Schedule.runNow(ada, daily.handle(), TIMEOUT_SECONDS * 1000);
		assertEquals("COMPLETE", Schedule.list(ada).get(0).lastStatus());
		assertEquals(sessions + 1, SessionHistory.sessionsOf(venue.agentRecord(ADA, OlderInstall.AGENT_ID)).size(), "the assistant was asked");
		assertNotNull(run(ada, "v/ops/brightside/info", Maps.empty()), "the other's operation still answers under its old name");
	}

	private static void waitingQuestionCanBeAnswered(EmbeddedVenue venue) throws Exception {
		List<Inbox.Request> waiting = Inbox.parse(venue.inbox(ADA));
		assertEquals(1, Inbox.pending(waiting));
		Inbox.Request question = waiting.stream().filter(r -> "Which day?".equals(r.title())).findFirst().orElseThrow();
		Inbox.answer(venue.clientAs(ADA), question.id(), new Inbox.Answer(Map.of("day", "Tuesday"), Map.of(), List.of(), null));
		assertEquals(0, Inbox.pending(Inbox.parse(venue.inbox(ADA))));
	}

	private static List<String> said(EmbeddedVenue venue, String agentId, String sessionId) {
		return SessionHistory.snapshotOf(venue.agentRecord(ADA, agentId), sessionId).items().stream()
			.filter(SessionHistory.Message.class::isInstance).map(m -> ((SessionHistory.Message) m).text()).toList();
	}

	private static List<String> chats(EmbeddedVenue venue) {
		List<String> out = new ArrayList<>();
		for (String id : List.of(OlderInstall.AGENT_ID, PLANNER)) out.addAll(V0Install.describe(id, venue.agentRecord(ADA, id)));
		return out;
	}

	private static List<String> expected() throws IOException {
		try (InputStream in = BrightsideInstallIT.class.getResourceAsStream(FIXTURE + "expected.txt")) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
		}
	}

	/** Nobody changed what that build gave the owner's agents, so none of it is taken for a change of theirs. */
	private static void theSetupItWasGivenIsBroughtUpToDate(EmbeddedVenue venue) throws Exception {
		for (String id : List.of(OlderInstall.AGENT_ID, PLANNER)) {
			assertEquals(List.of(), SetupDefaults.changed(RT.getIn(venue.agentRecord(ADA, id), Fields.CONFIG)), id);
			run(venue.clientAs(ADA), "v/ops/tau/upgrade-agent", Maps.of(Fields.AGENT_ID, id));
			assertEquals(SetupDefaults.of(SetupDefaults.Part.LIBRARIES),
				RT.getIn(venue.agentRecord(ADA, id), Fields.CONFIG, "skillsets"), id);
		}
	}

	private static ACell run(Venue client, String op, AMap<AString, ACell> input) throws Exception {
		return client.invoke(op, input).get(TIMEOUT_SECONDS, TimeUnit.SECONDS).future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
	}

	/** As Tau does, but for the test adapter, whose echo model the installs use, and the port, which is any free one. */
	private static EmbeddedVenue launch(Path home) throws IOException {
		return EmbeddedVenue.launch(config(home));
	}

	private static AMap<AString, ACell> config(Path home) throws IOException {
		String seed = Vault.open(home, PASSPHRASE.toCharArray()).seedHex();
		return Vault.secure(
			SharedVenue.withTestAdapter(AppConfig.load(home.resolve("config.json")).venueConfig()), seed)
			// The backup's config is a copy of the original's, and the store is the one beside it.
			.assoc(Config.STORE, Strings.create(home.resolve("venue.etch").toString()))
			.assoc(Fields.PORT, CVMLong.create(0));
	}

	private static void unzip(String archive, Path into) throws IOException {
		try (ZipInputStream zip = new ZipInputStream(BrightsideInstallIT.class.getResourceAsStream(FIXTURE + archive))) {
			for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
				Path file = into.resolve(entry.getName()).normalize();
				assertTrue(file.startsWith(into));
				Files.createDirectories(file.getParent());
				Files.copy(zip, file);
			}
		}
	}
}
