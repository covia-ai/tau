package tau.soak;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tau.soak.SoakLog.Entry;
import tau.soak.SoakLog.Sample;

/** The soak's files read back as written, and a row cut short by a crash is skipped, never fatal. */
class SoakLogTest {

	@TempDir
	Path home;

	@Test
	void aSampleReadsBackWithWhyTheVenueWasSilentAndTheCpuUsed() throws IOException {
		SoakLog log = SoakLog.open(home);
		Sample s = new Sample(Instant.parse("2026-12-17T09:00:00Z"), 7, 100, 200, 300, 40, 500, SoakLog.TIMEOUT, 12, 3456);
		log.sample(s);
		Sample back = log.samples().get(0);
		assertEquals(s, back);
		assertFalse(back.venue(), "a timeout is no answer");
		assertTrue(new Sample(s.utc(), 7, 1, 1, 1, 1, 1, SoakLog.UP, 1, 1).venue());
	}

	@Test
	void aRowCutShortIsSkipped() throws IOException {
		SoakLog log = SoakLog.open(home);
		log.sample(new Sample(Instant.parse("2026-12-17T09:00:00Z"), 7, 1, 1, 1, 1, 1, SoakLog.UP, 1, 1));
		Files.writeString(log.folder().resolve(SoakLog.SAMPLES), "2026-12-17T09:01:00Z\t7\t1\t", java.nio.file.StandardOpenOption.APPEND);
		log.event(new Entry(Instant.parse("2026-12-17T09:02:00Z"), 7, SoakLog.STOP, "with\ta tab\nand a line"));
		assertEquals(1, log.samples().size());
		assertEquals("with a tab and a line", log.events().get(0).detail());
	}
}
