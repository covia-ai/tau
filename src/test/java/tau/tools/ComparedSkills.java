package tau.tools;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

import convex.core.data.ACell;
import convex.core.data.AVector;
import convex.core.lang.RT;
import tau.EmbeddedVenue;
import tau.SharedVenue;

/**
 * Tells when Covia has changed a skill that one of Tau's was written against.
 *
 * <p>Tau gives its assistants a skill of its own in place of some of Covia's,
 * and in a few more says where it differs from Covia's. Each was written with
 * Covia's text beside it, and nothing else says when that text moves on: a
 * tool it gains, a fact it corrects. So Covia's text is kept, as it stood when
 * Tau's skill was last compared with it, under
 * {@code src/test/resources/tau/compared-skills}, and this check reads the
 * same skills from a scratch venue and lists each that is no longer as kept,
 * with the words that changed.</p>
 *
 * <p>It is a {@code main} and not a test, because Tau's tests build on Covia's
 * develop branch: a change of wording there must not fail every pull request
 * here. The Platforms workflow runs it on a release under test, and it is run
 * by hand at any time, from the repository's root on the test classpath:
 * {@code ComparedSkills [--record] [folder of kept copies]}. It exits with 0
 * when every skill is as kept, and with 1 when one is not or the check could
 * not run. It compares with the Covia this checkout builds on, so a run by
 * hand needs Covia's develop installed afresh, as the Platforms workflow has.
 * {@code --record} keeps Covia's text as it is now, which is the last step of
 * comparing, never a way past it. {@code docs/SKILL_DISCOVERY.md} has what to
 * do with a change.</p>
 */
public final class ComparedSkills {

	/** Where the kept copies are, from the repository's root. */
	static final Path KEPT = Path.of("src/test/resources/tau/compared-skills");
	private static final String SKILLS = "v/skills/";
	/** How many words are shown on each side of a change. */
	private static final int AROUND = 6;

	/**
	 * Each skill of Covia's that is watched, by its address on a venue, and
	 * the skill of Tau's that was written against it. For the first eight an
	 * assistant gets Tau's skill of the same name and never Covia's. Tau's
	 * {@code claude-code} says where a job in Tau differs from Covia's
	 * {@code claudecode}, and Tau's {@code hitl} covers telling the owner,
	 * which is Covia's {@code notifications}. Tau's {@code recovery-phrase}
	 * and {@code etch} say only what Tau chose, and lean on the next three,
	 * their children, for how the algorithms work. The last eleven are the
	 * children of Tau's {@code convex}, which says in Covia's place how a
	 * transaction is sent, and has a line on what each of them holds.
	 */
	public static final Map<String, String> WATCHED = watched(
		"v/skills/agents/hitl", "hitl",
		"v/skills/building/skill-authoring", "skill-authoring",
		"v/skills/convex/convex", "convex",
		"v/skills/data/files", "files",
		"v/skills/data/lattice", "lattice",
		"v/skills/grid/a2a", "a2a",
		"v/skills/ops-tools/mcp-tokens", "mcp-tokens",
		"v/skills/root/skills", "skills",
		"v/skills/adapters/claudecode", "claude-code",
		"v/skills/agents/notifications", "hitl",
		"v/skills/crypto-details/bip39-details", "recovery-phrase",
		"v/skills/crypto-details/slip10", "recovery-phrase",
		"v/skills/venue/storage-encryption", "etch",
		"v/skills/convex/convex-accounts", "convex",
		"v/skills/convex/convex-lisp", "convex",
		"v/skills/convex/convex-contracts", "convex",
		"v/skills/convex/convex-trust", "convex",
		"v/skills/convex/cns", "convex",
		"v/skills/convex/convex-costs", "convex",
		"v/skills/convex/cpos-consensus", "convex",
		"v/skills/convex/cad3-data", "convex",
		"v/skills/convex/protonet", "convex",
		"v/skills/convex/convex-lattice", "convex",
		"v/skills/convex/convex-ecosystem", "convex");

	/** One watched skill that is not as kept: what is wrong, and each place its text changed, if it is its text. */
	record Finding(String address, String problem, List<String> places) {
	}

	private ComparedSkills() {
	}

	public static void main(String[] args) {
		// Covia's text is not all ASCII, and a console or a log may not be in the platform's charset.
		PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
		List<String> given = new ArrayList<>(Arrays.asList(args));
		boolean record = given.remove("--record");
		Path kept = given.isEmpty() ? KEPT : Path.of(given.get(0));
		int code = 1;
		try {
			if (!Files.isDirectory(kept)) {
				// A run from another folder would report every skill as never kept, and keeping would start a second set there.
				throw new IllegalStateException("the kept copies are not at " + kept.toAbsolutePath()
					+ ". Run from the repository's root; the only option is --record");
			}
			List<String> written = List.of();
			List<Finding> findings;
			Path home = Files.createTempDirectory("tau-compared-");
			try (EmbeddedVenue venue = EmbeddedVenue.launch(SharedVenue.config(home))) {
				Function<String, ACell> covias = address -> venue.resolve(venue.did(), address);
				if (record) written = record(kept, covias);
				findings = check(kept, covias);
			} finally {
				delete(home);
			}
			// Once the venue has closed, so that a close that fails is not reported as a pass.
			if (record) {
				out.println(written.isEmpty() ? "Nothing to keep: every skill is as it was."
					: "Kept as Covia has them now: " + String.join(", ", written));
			}
			out.println(report(findings));
			if (findings.isEmpty()) code = 0;
		} catch (Throwable t) {
			t.printStackTrace();
			out.println("Covia's skills could not be compared: " + t);
		}
		System.exit(code);
	}

	/** Every watched skill that is not as its kept copy has it, where {@code covias} gives the skill now at an address. */
	static List<Finding> check(Path kept, Function<String, ACell> covias) throws IOException {
		List<Finding> out = new ArrayList<>();
		for (String address : WATCHED.keySet()) {
			ACell skill = covias.apply(address);
			Path file = file(kept, address);
			if (skill == null) {
				out.add(new Finding(address, "is not on this venue. Covia has renamed or removed it, or the adapter that brings "
					+ "it is not here. Find where its guidance went before changing the list of watched skills", List.of()));
			} else if (!Files.exists(file)) {
				out.add(new Finding(address, "has no kept copy at " + file, List.of()));
			} else {
				String before = read(file);
				String now = text(address, skill);
				if (!same(before, now)) out.add(new Finding(address, "has changed", changes(before, now)));
			}
		}
		return out;
	}

	/** Keeps every watched skill as it is now, and returns the addresses whose kept copy that changed. */
	static List<String> record(Path kept, Function<String, ACell> covias) throws IOException {
		List<String> written = new ArrayList<>();
		for (String address : WATCHED.keySet()) {
			ACell skill = covias.apply(address);
			if (skill == null) continue; // The check that follows reports it.
			Path file = file(kept, address);
			String now = text(address, skill);
			if (Files.exists(file) && read(file).equals(now)) continue;
			Files.createDirectories(file.getParent());
			Files.writeString(file, now);
			written.add(address);
		}
		return written;
	}

	static Path file(Path kept, String address) {
		return kept.resolve(address.substring(SKILLS.length()) + ".txt");
	}

	private static String read(Path file) throws IOException {
		return Files.readString(file).replace("\r\n", "\n");
	}

	/**
	 * What an assistant gets from a skill, as text to keep and compare: when
	 * to load it, the tools and the skills it brings, and its body.
	 */
	static String text(String address, ACell skill) {
		StringBuilder s = new StringBuilder("Covia's skill at ").append(address).append("\n\n");
		s.append("description: ").append(string(RT.getIn(skill, "description"))).append("\n");
		list(s, "tools", RT.getIn(skill, "skill", "tools"));
		list(s, "skills", RT.getIn(skill, "skill", "skills"));
		list(s, "skillsets", RT.getIn(skill, "skill", "skillsets"));
		return s.append("\n").append(string(RT.getIn(skill, "content", "inline")).strip()).append("\n").toString();
	}

	private static void list(StringBuilder s, String name, ACell value) {
		AVector<ACell> items = RT.ensureVector(value);
		if (items == null || items.isEmpty()) return;
		s.append(name).append(":\n");
		for (ACell item : items) s.append("- ").append(string(item)).append("\n");
	}

	private static String string(ACell cell) {
		return cell == null ? "" : RT.ensureString(cell) == null ? cell.toString() : RT.ensureString(cell).toString();
	}

	/** Whether two texts say the same, word for word: how the lines are wrapped is not a change. */
	static boolean same(String before, String now) {
		return Arrays.equals(words(before), words(now));
	}

	private static String[] words(String text) {
		return text.isBlank() ? new String[0] : text.strip().split("\\s+");
	}

	/**
	 * What differs, as one line for each place: the words only the kept copy
	 * has as {@code [-these-]}, those only Covia has now as {@code {+these+}},
	 * and a few words on either side to find the place by. Covia writes a
	 * paragraph as one line, so a line that changed would not show what did.
	 */
	static List<String> changes(String before, String now) {
		String[] a = words(before);
		String[] b = words(now);
		// The most words the two share in order, from each pair of positions onward.
		int[][] shared = new int[a.length + 1][b.length + 1];
		for (int i = a.length - 1; i >= 0; i--) {
			for (int j = b.length - 1; j >= 0; j--) {
				shared[i][j] = a[i].equals(b[j]) ? shared[i + 1][j + 1] + 1 : Math.max(shared[i + 1][j], shared[i][j + 1]);
			}
		}
		List<String> out = new ArrayList<>();
		int i = 0;
		int j = 0;
		while (i < a.length || j < b.length) {
			if (i < a.length && j < b.length && a[i].equals(b[j])) {
				i++;
				j++;
				continue;
			}
			int fromA = i;
			int fromB = j;
			while ((i < a.length || j < b.length) && !(i < a.length && j < b.length && a[i].equals(b[j]))) {
				if (j == b.length || (i < a.length && shared[i + 1][j] >= shared[i][j + 1])) i++;
				else j++;
			}
			StringBuilder place = new StringBuilder(fromB > AROUND ? "… " : "");
			for (int k = Math.max(0, fromB - AROUND); k < fromB; k++) place.append(b[k]).append(' ');
			if (i > fromA) place.append("[-").append(String.join(" ", Arrays.copyOfRange(a, fromA, i))).append("-]");
			if (j > fromB) place.append("{+").append(String.join(" ", Arrays.copyOfRange(b, fromB, j))).append("+}");
			for (int k = j; k < Math.min(b.length, j + AROUND); k++) place.append(' ').append(b[k]);
			out.add(place.append(j + AROUND < b.length ? " …" : "").toString());
		}
		return out;
	}

	static String report(List<Finding> findings) {
		if (findings.isEmpty()) {
			return "Covia's skills that Tau's were written against: all " + WATCHED.size() + " are as they were when last compared.";
		}
		StringBuilder s = new StringBuilder("Covia's skills that Tau's were written against: ").append(findings.size()).append(" of ")
			.append(WATCHED.size()).append(findings.size() == 1 ? " is" : " are").append(" not as when last compared.\n");
		for (Finding f : findings) {
			s.append("\n").append(f.address()).append(" ").append(f.problem()).append(". Tau's ").append(WATCHED.get(f.address()))
				.append(" was written against it.\n");
			for (String place : f.places()) s.append("  ").append(place).append("\n");
		}
		return s.append("\nRead each change against Tau's skill and change Tau's where it should follow. Then keep Covia's text as it "
			+ "is now:\n  mvn test-compile exec:java -Dexec.classpathScope=test -Dmain.class=tau.tools.ComparedSkills "
			+ "-Dexec.args=--record\nand commit the kept copies with the change. docs/SKILL_DISCOVERY.md has the detail, under "
			+ "\"When Covia changes a skill\".").toString();
	}

	private static Map<String, String> watched(String... pairs) {
		Map<String, String> out = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) out.put(pairs[i], pairs[i + 1]);
		return Collections.unmodifiableMap(out);
	}

	private static void delete(Path home) {
		try (Stream<Path> files = Files.walk(home)) {
			files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
		} catch (IOException e) {
			System.out.println("Couldn't clear " + home + ": " + e);
		}
	}
}
