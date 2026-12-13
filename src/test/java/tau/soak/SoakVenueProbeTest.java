package tau.soak;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import tau.SharedVenue;

/** The soak's venue check gets an answer from a running venue, with no key: it is the open status route. */
class SoakVenueProbeTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@TempDir
	Path home;

	@Test
	void aRunningVenueAnswers() throws IOException {
		AtomicLong clock = new AtomicLong(System.currentTimeMillis());
		try (SoakRecorder r = SoakRecorder.open(home, shared.venue().port(), clock::get, task -> { })) {
			r.sample();
			assertTrue(SoakLog.open(home).samples().get(0).venue(), "the venue answered its status route");
		}
	}
}
