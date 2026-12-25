package covia.brightside;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMLong;
import covia.api.Fields;
import covia.brightside.chat.ChatSession;
import covia.brightside.vault.Vault;
import covia.grid.Venue;

/**
 * Makes the data folder of one of the first Brightside builds, from when the
 * owner's name and provider keys were in files beside the store. Every value
 * in it is made up. The README beside this file says which build to run it in:
 * it is kept here as a record, and compiles only there.
 */
class FirstInstall {

	private static final long DAY = 24L * 3_600_000;

	@Test
	void generate() throws Exception {
		String out = System.getProperty("brightside.install.out");
		assumeTrue(out != null, "makes the install only when asked");
		Path home = Files.createDirectories(Path.of(out).resolve(".brightside"));
		Vault vault = Vault.open(home, "a made-up passphrase".toCharArray());
		vault.storeSeed("b5".repeat(32));
		vault.storeApiKey("OPENAI_API_KEY", "made-up-provider-key");
		String agent = AppConfig.load(home.resolve("config.json")).chat().agentId();
		AMap<AString, ACell> config = vault.secure(AppConfig.defaultVenue(home), vault.seedHex())
			.assoc(Fields.PORT, CVMLong.create(0));
		try (EmbeddedVenue venue = EmbeddedVenue.launch(config)) {
			Identity ada = Identity.of("Ada");
			ada.save(home);
			Venue client = venue.clientAs(ada.userDID(venue.did()));

			ChatSession chat = new ChatSession(client,
				new AppConfig.Chat(agent, "v/ops/llmagent/chat", "v/test/ops/llm", "Echo.", 60L), "Ada");
			chat.send("the first question");
			chat.send("the second question");
			chat.reset();
			chat.send("another topic");

			run(client, "v/ops/covia/write", Maps.of("path", "w/notes/garden", "value", Maps.of("text", "Prune the roses.")));
			run(client, "v/ops/covia/write", Maps.of("path", "w/skills/tea-making", "value",
				Maps.of("name", "tea-making", "description", "How Ada takes tea.", "content", Maps.of("inline", "Warm the pot."))));
			run(client, "v/ops/secret/set", Maps.of("name", "MINE", "value", "made-up-secret"));
			// Far enough off not to fall due while the fixture is in use. This Covia had no repeats.
			run(client, "v/ops/scheduler/schedule", Maps.of("operation", "v/ops/agent/chat",
				"input", Maps.of("agentId", agent, "message", "Say good morning"), "after", 36_500 * DAY));
			client.invoke("v/ops/hitl/request", Maps.of("title", "Which day?", "asks",
				Vectors.of(Maps.of("id", "day", "type", "text", "prompt", "Which day suits you?")))).get(30, TimeUnit.SECONDS);
		}
	}

	private static void run(Venue client, String op, ACell input) throws Exception {
		client.invoke(op, input).get(30, TimeUnit.SECONDS).future().get(30, TimeUnit.SECONDS);
	}
}
