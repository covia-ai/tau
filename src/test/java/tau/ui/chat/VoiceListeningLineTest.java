package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * While recording, the line says so when the recording goes to a speech
 * provider elsewhere, and only then. Headless.
 */
class VoiceListeningLineTest {

	@Test
	void aRecordingSentElsewhereIsMarkedAsSuch() {
		String local = VoiceInput.listeningText(65, true);
		String sent = VoiceInput.listeningText(65, false);
		assertNotEquals(local, sent);
		assertTrue(sent.startsWith(local), "the time reads the same either way");
	}
}
