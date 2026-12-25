package brightside;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import brightside.chat.ChatSession;
import brightside.peers.MapSettings;
import brightside.skills.FilesystemSkills;
import brightside.vault.Vault;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.grid.Venue;

/**
 * Makes the whole data folder that {@code tau.BrightsideInstallIT} upgrades.
 * Every value in it is made up. The README beside this file says which build
 * to run it in, and how: it is kept here as a record, and compiles only there.
 */
class BrightsideInstall {

	/** Any 32 bytes are an Ed25519 seed; this one stands in for the owner's. */
	private static final String SEED = "b5".repeat(32);
	private static final String PASSPHRASE = "a made-up passphrase";
	private static final String ECHO = AppConfig.ECHO_LLM_OPERATION;
	/** Far enough off that no run falls due while the fixture is in use. */
	private static final long CENTURY = 36_500L * 24 * 3_600_000, DAY = 24L * 3_600_000;

	/** {@code -Dbrightside.install.out=<dir>}: where to make it. */
	@Test
	void generate() throws Exception {
		String out = System.getProperty("brightside.install.out");
		assumeTrue(out != null, "makes the install only when asked");
		Path home = Files.createDirectories(Path.of(out).resolve(".brightside"));

		Vault vault = Vault.open(home, PASSPHRASE.toCharArray());
		vault.storeSeed(SEED);
		// As that build wrote it, but for the model and the port a test can have.
		Files.writeString(home.resolve("config.json"), AppConfig.DEFAULT_TEMPLATE
			.replace("\"theme\": \"dark\"", "\"theme\": \"light\"")
			.replace("\"llmOperation\": \"" + AppConfig.DEFAULT_LLM_OPERATION, "\"llmOperation\": \"" + ECHO)
			.replace("\"port\": 8085", "\"port\": 0"));
		Prefs prefs = Prefs.load(home);
		prefs.setBool("tray.keepOpen", true);
		Files.createDirectories(home.resolve("skills/tea-making"));
		Files.writeString(home.resolve("skills/tea-making/SKILL.md"),
			"---\nname: tea-making\ndescription: How Ada takes tea.\n---\nWarm the pot first.\n");
		Files.createDirectories(home.resolve("files"));
		Files.writeString(home.resolve("files/list.txt"), "milk\n");

		List<String> chats;
		try (EmbeddedVenue venue = launch(home)) {
			write(venue, home);
			chats = chats(venue);
		}
		// That build reads its own install back, as it was written.
		try (EmbeddedVenue venue = launch(home)) {
			if (!chats.equals(chats(venue))) throw new AssertionError("read differently after a restart");
			if (!venue.startup().problems().isEmpty()) throw new AssertionError(venue.startup().problems().toString());
		}
		Files.write(Path.of(out).resolve("expected.txt"), chats, StandardCharsets.UTF_8);
	}

	private static void write(EmbeddedVenue venue, Path home) throws Exception {
		// The owner took one name, then another: the DID keeps the first.
		Identity owner = Identity.of("Ada").withName("Ada L").withVenueDID(venue.did()).withOperatorName("Root");
		String did = owner.userDID(venue.did());
		AString ada = Strings.create(did);
		Venue client = venue.clientAs(did);

		BrightsideAdapter app = venue.brightside();
		app.saveOwner(owner.toCell());
		app.saveModel(ECHO);
		app.saveFlag(BrightsideAdapter.READ_ALOUD, true);
		app.saveFlag(BrightsideAdapter.MINIMISE_TO_TRAY, true);
		app.saveSendAfterPauseSeconds(4);
		app.saveMapSettings(ada, MapSettings.DEFAULT.withPlacement("did:key:free", new MapSettings.Free(1, -1)).toCell());
		Gods.ensureAll(venue, ECHO);

		// Chats with the assistant, one of them named, and what it remembers.
		AppConfig.Chat assistant = AppConfig.load(home.resolve("config.json")).chat();
		ChatSession chat = new ChatSession(client, assistant, "Ada L");
		chat.send("what is the first thing");
		chat.send("and the second");
		chat.reset();
		String named = chat.send("a chat worth naming").sessionId();
		run(client, "v/ops/agent/rename-session", Maps.of("agentId", assistant.agentId(), "sessionId", named, "title", "Garden plans"));
		run(client, "v/ops/covia/write", Maps.of("path", "w/notes/garden", "value", Maps.of("text", "Prune the roses in February.")));

		// An agent of the owner's own, made to specialise: a shipped skill pinned, its rights narrowed, and stopped.
		AppConfig.Chat helper = new AppConfig.Chat("planner", AppConfig.DEFAULT_OPERATION, ECHO, "Plan things.");
		new ChatSession(client, helper, "Ada L").pinning("v/skills/brightside/planning").named("Planner").send("plan the week");
		AVector<ACell> caps = Vectors.of(Maps.of("with", did + "/w/notes", "can", "crud/read"));
		run(client, "v/ops/agent/update", Maps.of("agentId", "planner", "config", Maps.of("caps", caps)));
		run(client, "v/ops/agent/suspend", Maps.of("agentId", "planner"));

		FilesystemSkills.sync(client, home.resolve("skills"));

		venue.secrets(did, true).store("OPENAI_API_KEY", "made-up-provider-key", venue.secretKey());
		venue.secrets(venue.did(), true).store("OPENAI_API_KEY", "made-up-provider-key", venue.secretKey());
		Moltbook.storeKey(client, "made-up-moltbook-key");
		venue.moltbook().saveRecord(ada, Moltbook.record("Molty", "https://www.moltbook.com/claim/x", "reef-X4B2"));

		// Work set for later: a daily message to the assistant, and one of the app's own operations by its old name.
		Schedule.schedule(client, "v/ops/agent/chat",
			Maps.of("agentId", assistant.agentId(), "message", "Say good morning"), CENTURY, DAY, true);
		Schedule.schedule(client, "v/ops/brightside/info", Maps.empty(), 2 * CENTURY, 0, true);

		// A question still waiting in the Inbox.
		client.invoke("v/ops/hitl/request", Maps.of("title", "Which day?", "asks",
			Vectors.of(Maps.of("id", "day", "type", "text", "prompt", "Which day suits you?")))).get(30, TimeUnit.SECONDS);

		new PersonalDrives(venue, did).initialise();
		run(client, "v/ops/dlfs/write", Maps.of("drive", PersonalDrives.DEFAULT, "path", "letter.txt", "content", "Dear Charles"));

		// Money set aside, on a rail that is never called.
		Venue operator = venue.operator();
		run(operator, "v/ops/treasury/account-add", Maps.of("id", "main", "rail", "convex", "network", "convex:local",
			"peer", "localhost:0", "address", "#42", "credential", "s/MADE_UP_KEY", "custody", Njord.treasury(venue.did())));
		run(operator, "v/ops/treasury/limit-set", Maps.of("account", "main", "limit", 100L));
		run(operator, "v/ops/treasury/budget-create", Maps.of("id", "ads", "account", "main", "amount", 30L));
	}

	private static List<String> chats(EmbeddedVenue venue) {
		String did = Identity.of("Ada").userDID(venue.did());
		List<String> out = new ArrayList<>();
		for (String id : List.of(AppConfig.DEFAULT_AGENT_ID, "planner")) out.addAll(V0Install.describe(id, venue.agentRecord(did, id)));
		return out;
	}

	private static ACell run(Venue client, String op, ACell input) throws Exception {
		return client.invoke(op, input).get(30, TimeUnit.SECONDS).future().get(30, TimeUnit.SECONDS);
	}

	private static EmbeddedVenue launch(Path home) throws Exception {
		String seed = Vault.open(home, PASSPHRASE.toCharArray()).seedHex();
		return EmbeddedVenue.launch(Vault.secure(AppConfig.load(home.resolve("config.json")).venueConfig(), seed));
	}
}
