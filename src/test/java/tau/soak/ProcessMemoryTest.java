package tau.soak;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;

import org.junit.jupiter.api.Test;

/** Resident memory read the way each system offers it, and "unknown" rather than a wrong number. */
class ProcessMemoryTest {

	@Test
	void linuxReadsVmRssFromProcStatus() {
		String status = "Name:\tjava\nVmPeak:\t 9000000 kB\nVmRSS:\t  123456 kB\nThreads:\t57\n";
		assertEquals(123456L * 1024, ProcessMemory.fromProcStatus(status));
		assertEquals(ProcessMemory.UNKNOWN, ProcessMemory.fromProcStatus("Name:\tjava\n"));
	}

	@Test
	void macReadsKilobytesFromPs() {
		assertEquals(41072L * 1024, ProcessMemory.fromPs("  41072\n"));
		assertEquals(ProcessMemory.UNKNOWN, ProcessMemory.fromPs(""));
		assertEquals(ProcessMemory.UNKNOWN, ProcessMemory.fromPs("ps: illegal option"));
	}

	@Test
	void windowsReadsTasklistWhateverTheGroupingSeparator() {
		assertEquals(123456L * 1024, ProcessMemory.fromTasklist("\"java.exe\",\"4242\",\"Console\",\"1\",\"123,456 K\"\r\n"));
		assertEquals(123456L * 1024, ProcessMemory.fromTasklist("\"java.exe\",\"4242\",\"Console\",\"1\",\"123.456 K\""));
		assertEquals(123456L * 1024, ProcessMemory.fromTasklist("\"Tau.exe\",\"4242\",\"Console\",\"1\",\"123 456 K\""));
		assertEquals(ProcessMemory.UNKNOWN,
			ProcessMemory.fromTasklist("INFO: No tasks are running which match the specified criteria."));
	}

	@Test
	void thisProcessHasAResidentSizeWhereTheSystemSaysSo() {
		long rss = ProcessMemory.current();
		String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
		if (os.contains("mac") || os.contains("linux")) assertTrue(rss > 0, "rss " + rss);
		else assertTrue(rss > 0 || rss == ProcessMemory.UNKNOWN, "rss " + rss);
	}
}
