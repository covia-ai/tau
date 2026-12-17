package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import convex.core.data.ACell;
import convex.core.data.Maps;
import convex.etch.EtchRebuilder;

/**
 * Copy diagnostics carries nothing secret: every key-shaped string seeded into
 * a log is gone from the report, while the words around it stay. The log
 * viewer filters by level and text; the adapters come from the venue itself;
 * the posture reads the venue's configuration; store repair says what it found.
 */
class DiagnosticsTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@TempDir
	Path dir;

	/** Secrets of every shape the report must not carry. */
	static final List<String> SEEDED = List.of(
		"sk-ant-api03-SeededSeededSeededSeeded",
		"sk-proj-SeededSeededSeededSeededSeed",
		"AKIASEEDEDSEEDED1234",
		"ghp_SeededSeededSeededSeededSeededSeed",
		"xoxb-seeded-seeded-seeded",
		"cvtok_SeededSeededSeeded",
		"eyJhbGciOiJFZERTQSJ9.eyJzdWIiOiJzZWVkZWQifQ.c2VlZGVkc2lnbmF0dXJl",
		"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
		"hunter2-seeded-passphrase",
		"owner.seeded@example.com",
		"AIzaSeededSeededSeededSeededSeededSeed");

	@Test
	void noSeededSecretSurvivesTheReport() throws Exception {
		Path log = dir.resolve("tau.log");
		StringBuilder sb = new StringBuilder();
		sb.append("10:00:00.000 INFO  tau.Tau - started\n");
		sb.append("10:00:01.000 WARN  tau.Model - provider said 401 for key ").append(SEEDED.get(0)).append('\n');
		sb.append("10:00:02.000 INFO  tau.Tools - OpenAI ").append(SEEDED.get(1)).append(" and AWS ").append(SEEDED.get(2)).append('\n');
		sb.append("10:00:03.000 INFO  tau.Git - token ").append(SEEDED.get(3)).append(", slack ").append(SEEDED.get(4)).append('\n');
		sb.append("10:00:04.000 INFO  covia - Authorization: Bearer ").append(SEEDED.get(5)).append('\n');
		sb.append("10:00:05.000 INFO  covia - login ").append(SEEDED.get(6)).append('\n');
		sb.append("10:00:06.000 INFO  tau.Vault - seed ").append(SEEDED.get(7)).append('\n');
		sb.append("10:00:07.000 INFO  tau.Vault - passphrase=").append(SEEDED.get(8)).append('\n');
		sb.append("10:00:08.000 INFO  tau.Mail - to ").append(SEEDED.get(9)).append(" via ").append(SEEDED.get(10)).append('\n');
		sb.append("10:00:09.000 WARN  covia - Capability denied: requires secret/use on s/X. Your capabilities are: "
			+ "invoke on v/ops/, secret/extract on s/\n");
		sb.append("10:00:10.000 INFO  tau.Files - wrote ").append(System.getProperty("user.home")).append("/notes.md\n");
		Files.writeString(log, sb.toString());

		String report = Diagnostics.report("9.8.7", "6.5.4", "http://127.0.0.1:8085/", null, List.of("http: running"),
			Diagnostics.tail(log, Diagnostics.LOG_LINES));
		for (String secret : SEEDED) assertFalse(report.contains(secret), "leaked: " + secret);
		assertFalse(report.contains("Seeded"), "no fragment of a seeded key either");
		assertFalse(report.contains("secret/extract"), "no list of the caller's rights");
		assertFalse(report.contains(System.getProperty("user.home")), "the home folder is ~");
		assertTrue(report.contains("provider said 401"), "the words around a secret stay");
		assertTrue(report.contains("~/notes.md"));
		assertTrue(report.contains("9.8.7") && report.contains("6.5.4"), "both versions");
		assertTrue(report.contains("http: running"));
	}

	@Test
	void everyKeyShapeIsMaskedInTheReport() {
		String[] keys = {
			"-----BEGIN RSA PRIVATE KEY-----\nMIIEowIBAAKCAQEAseededBody\nseededBody0123\n-----END RSA PRIVATE KEY-----",
			"sk-ant-api03-SeededSeededSeededSeeded", "sk-or-v1-SeededSeededSeeded", "sk-proj-SeededSeededSeededSeededSeed",
			"sk_live_SeededSeededSeeded01", "rk_live_SeededSeededSeeded01", "xai-SeededSeededSeeded", "gsk_SeededSeededSeeded",
			"AIzaSeededSeededSeededSeededSeededSeed", "AKIASEEDEDSEEDED1234", "ASIASEEDEDSEEDED1234",
			"ghp_SeededSeededSeededSeededSeededSeed", "github_pat_SeededSeededSeededSeededSeeded01",
			"glpat-SeededSeededSeeded0123", "xoxb-seeded-seeded-seeded",
			// Masked only, never caught: short prefixes, looser lengths, long mixed runs.
			"pk_live_SeededSeeded", "glpat-Seeded01", "ghp_Seeded0123", "AKIASEEDED123456", "Zx9qL2mN7pR4tV8wY1bC3dF5gH6jK0sA" };
		for (String key : keys) {
			String redacted = Diagnostics.redact("10:00:00.000 INFO  tau.X - before " + key + " after");
			assertFalse(redacted.contains(key), redacted);
			assertFalse(redacted.toLowerCase(Locale.ROOT).contains("seeded"), "no fragment either: " + redacted);
			assertTrue(redacted.contains("before") && redacted.contains("after"), "the words around it stay: " + redacted);
		}
	}

	@Test
	void aBareVercelTokenIsMaskedByItsShapeOrByWhatIsStored() {
		// The prefixed kinds Vercel issues now: masked by their shape alone.
		for (String key : new String[] { "vcp_SeededSeededSeeded0123", "vci_SeededSeededSeeded0123",
			"vca_SeededSeededSeeded0123", "vcr_SeededSeededSeeded0123", "vck_SeededSeededSeeded0123" }) {
			String redacted = Diagnostics.redact("10:00:00.000 INFO  tau.X - before " + key + " after");
			assertFalse(redacted.toLowerCase(Locale.ROOT).contains("seeded"), redacted);
			assertTrue(redacted.contains("before") && redacted.contains("after"), redacted);
		}
		// The older kind is 24 letters and digits with nothing of its own, as ordinary ids are:
		// masked when it is a token the owner stored, and ordinary ids of that shape left alone.
		String legacy = "Ab1Cd2Ef3Gh4Ij5Kl6Mn7Op8";
		String id = "5f1d7c2e9a3b4c6d8e0f1a2b", word = "internationalisationsXYZ";
		String line = "10:00:00.000 INFO  tau.X - deployed with " + legacy + " for job " + id + " and " + word;
		String redacted = Diagnostics.redact(line, java.util.List.of(legacy, "short"));
		assertFalse(redacted.contains(legacy), redacted);
		assertTrue(redacted.contains(id) && redacted.contains(word), "ordinary ids and words stay: " + redacted);
		assertTrue(Diagnostics.redact(line).contains(id), "without stored values nothing else changes");
		assertTrue(Diagnostics.redact("a short value", java.util.List.of("short")).contains("short"),
			"a stored value too short to be a token masks nothing");
	}

	@Test
	void theStoredTokensMaskedAreTheOwnersConnectionsOnly() {
		EmbeddedVenue v = shared.venue();
		String did = Identity.of("diagnostics-stored").userDID(v.did());
		var vault = v.secrets(did, true);
		vault.store("VERCEL_TOKEN", "Zz9Yy8Xx7Ww6Vv5Uu4Tt3Ss2", v.secretKey());
		vault.store("MY_NOTE", "not-a-connection-value", v.secretKey());
		v.mcpServers().putToken(convex.core.data.Strings.create(did), "MCP_DIAG", "mcp-diag-token-123456");
		java.util.List<String> stored = Tau.storedTokens(v, did);
		assertTrue(stored.contains("Zz9Yy8Xx7Ww6Vv5Uu4Tt3Ss2") && stored.contains("mcp-diag-token-123456"), stored.toString());
		assertFalse(stored.contains("not-a-connection-value"), "only connection tokens");
	}

	@Test
	void theLogViewerFiltersByLevelAndText() {
		String tail = "10:00 INFO  a - hello\n10:01 WARN  b - careful\n10:02 ERROR c - broken model\n10:03 INFO  d - model ok\n";
		assertEquals(4, lines(Diagnostics.filter(tail, "All", "")));
		assertEquals(2, lines(Diagnostics.filter(tail, "WARN", "")), "warnings and errors");
		assertEquals(1, lines(Diagnostics.filter(tail, "ERROR", "")));
		assertEquals(2, lines(Diagnostics.filter(tail, "All", "MODEL")), "text, ignoring case");
		assertEquals(1, lines(Diagnostics.filter(tail, "WARN", "model")));
	}

	@Test
	void theAdaptersComeFromTheVenueAndThePostureFromItsConfiguration() throws Exception {
		var engine = shared.venue().engine();
		ACell out = engine.jobs().invokeInternal("v/ops/venue/adapters", Maps.empty(), engine.venueContext())
			.get(20, TimeUnit.SECONDS);
		List<String> lines = Diagnostics.adapterLines(out);
		assertTrue(lines.stream().anyMatch(l -> l.startsWith("http")), String.valueOf(lines));
		assertTrue(lines.stream().anyMatch(l -> l.startsWith("tau") || l.startsWith("brightside")), "Tau's own too");

		Diagnostics.Posture p = Diagnostics.posture(AppConfig.defaultVenue(dir), true, false, false);
		assertEquals("127.0.0.1", p.bind());
		assertFalse(p.publicAccess());
		assertTrue(p.keepTokenKeys());
		assertTrue(p.keepToolLogin());
		assertTrue(p.loopback(), "this computer only");
	}

	@Test
	void storeRepairSaysWhatItFound() {
		StoreRepair.Outcome none = new StoreRepair.Outcome(dir.resolve("venue.etch"), dir.resolve("venue.etch.unclean-1"),
			EtchRebuilder.Status.COMPLETE, 10, List.of());
		assertFalse(none.notice().contains("It found"));
		List<String> problems = List.of("bad cell at 0x10", "short index at 0x20", "a", "b", "c", "d", "e");
		StoreRepair.Outcome some = new StoreRepair.Outcome(dir.resolve("venue.etch"), dir.resolve("venue.etch.unclean-1"),
			EtchRebuilder.Status.PARTIAL, 10, problems);
		assertTrue(some.notice().contains("bad cell at 0x10") && some.notice().contains("and 2 more"), some.notice());
		assertTrue(some.summary().contains("short index at 0x20"), "the log names them too");
	}

	private static long lines(String s) {
		return s.lines().filter(l -> !l.isBlank()).count();
	}
}
