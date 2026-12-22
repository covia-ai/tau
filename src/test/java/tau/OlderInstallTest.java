package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import convex.core.data.ACell;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Vectors;

/**
 * What an install from before the rename holds under its old names is found and
 * used. {@code OlderInstallIT} opens a real one.
 */
class OlderInstallTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@TempDir
	Path home;

	@Test
	void anInstallWhoseFileNamesNoAssistantKeepsTheOneItHas() {
		AppConfig silent = AppConfig.parse("{chat:{operation:'v/ops/llmagent/chat'}, theme:'light'}", home);
		AppConfig kept = OlderInstall.assistant(silent, Set.of("Brightside")::contains);
		assertEquals("Brightside", kept.chat().agentId());
		assertEquals("light", kept.theme(), "the rest of the file stands");
		assertEquals(silent.chat().systemPrompt(), kept.chat().systemPrompt(), "it still goes by the app's name");

		assertSame(silent, OlderInstall.assistant(silent, Set.of()::contains), "a new install gets today's default");
		assertSame(silent, OlderInstall.assistant(silent, Set.of("Brightside", "Tau")::contains),
			"one already chatting with today's default stays with it");
		AppConfig named = AppConfig.parse("{chat:{agentId:'Robin'}}", home);
		assertSame(named, OlderInstall.assistant(named, Set.of("Brightside")::contains), "the file's own choice wins");
	}

	@Test
	void theDiscordBotAnOlderInstallMadeIsTheOwners() {
		ACell old = Maps.of("name", "brightside", "state", "RUNNING", "allow", Vectors.of("ada"), "received", 3L);
		ACell now = Maps.of("name", "tau", "state", "STOPPED");
		ACell other = Maps.of("name", "helper", "state", "RUNNING");

		AVector<ACell> older = Vectors.of(other, old);
		assertEquals(List.of("brightside"), Discord.names(older));
		assertTrue(Discord.shown(older).running());
		assertEquals(List.of("ada"), Discord.shown(older).allows());

		AVector<ACell> both = Vectors.of(old, other, now);
		assertEquals(List.of("tau", "brightside"), Discord.names(both), "both go when the owner removes or replaces the bot");
		assertEquals("STOPPED", Discord.shown(both).state(), "this build's is the one shown");
		assertNull(Discord.shown(Vectors.of(other)));
	}

	@Test
	void aNewStoreHasNoSkillsUnderTheOldName() {
		EmbeddedVenue venue = shared.venue();
		assertNull(venue.resolve(venue.did(), OlderInstall.SKILLSET));
	}
}
