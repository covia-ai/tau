package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import convex.core.data.ACell;
import convex.core.data.AVector;
import convex.core.lang.RT;
import convex.core.util.JSON;

/**
 * The shape every shipped skill keeps (docs/SKILLS.md, "The shape of a
 * skill"): a body small enough to stay in a conversation, a description that
 * says when to load it, and no tool named in the body that another shipped
 * skill brings and this one does not. Read from the resources alone, so it needs no venue;
 * {@link TauSkillsTest} checks that each skill wires up.
 */
class SkillShapeTest {

	/** The most a loaded body may add to a conversation, in UTF-8 bytes. The aim is 2,000. */
	static final int BODY_LIMIT = 5000;
	/** The most an index line may hold, in characters. */
	static final int DESCRIPTION_LIMIT = 450;
	/** Tools every assistant holds without loading a skill, so any body may name them. */
	private static final Set<String> ALWAYS_ON = Set.of("covia_read", "covia_list", "covia_inspect");
	/**
	 * Skills pinned to an agent whose setup, not the skill, brings its tools: an
	 * envoy's instructions name the tools {@link Envoys} gives every envoy.
	 */
	private static final Set<String> TOOLS_FROM_SETUP = Set.of("envoy");
	private static final Pattern LOAD = Pattern.compile("\\b[Ll]oad\\b");
	private static final Pattern CALLABLE = Pattern.compile("\\b[a-z0-9]+(?:_[a-z0-9]+)+\\b");

	@TestFactory
	List<DynamicTest> everyShippedSkillKeepsTheShape() throws IOException {
		Set<String> names = new TreeSet<>();
		for (String path : TauSkillsAdapter.SHIPPED) names.add(SkillLibrary.name(path));
		Set<String> entries = new HashSet<>();
		for (String path : TauSkillsAdapter.ENTRIES) entries.add(SkillLibrary.name(path));
		Set<String> known = new HashSet<>(ALWAYS_ON);
		for (String name : names) known.addAll(tools(read(name)));

		List<DynamicTest> tests = new ArrayList<>();
		for (String name : names) {
			ACell skill = read(name);
			tests.add(DynamicTest.dynamicTest(name + ": named as its file", () ->
				assertEquals(name, text(skill, "name"))));
			tests.add(DynamicTest.dynamicTest(name + ": body within the limit", () -> {
				int size = text(skill, "content", "inline").getBytes(StandardCharsets.UTF_8).length;
				assertTrue(size <= BODY_LIMIT, name + " is " + size + " bytes: move detail into a child");
			}));
			tests.add(DynamicTest.dynamicTest(name + ": description says when to load it", () -> {
				String description = text(skill, "description");
				assertTrue(description.length() <= DESCRIPTION_LIMIT, name + ": " + description.length() + " characters");
				// An entry point is always in view and is written as the tasks it serves.
				if (!entries.contains(name)) {
					assertTrue(LOAD.matcher(description).find(),
						name + ": say when to load it, in the owner's words");
				}
			}));
			if (!TOOLS_FROM_SETUP.contains(name)) {
				tests.add(DynamicTest.dynamicTest(name + ": names only tools it brings", () -> {
					Set<String> own = tools(skill);
					Set<String> strays = new TreeSet<>();
					Matcher m = CALLABLE.matcher(text(skill, "content", "inline"));
					while (m.find()) {
						String word = m.group();
						if (known.contains(word) && !own.contains(word) && !ALWAYS_ON.contains(word)) strays.add(word);
					}
					assertTrue(strays.isEmpty(), name + " names tools another skill brings: " + strays);
				}));
			}
		}
		return tests;
	}

	/** The names a model calls the skill's tools by: {@code v/ops/tau/make-envoy} is {@code tau_make_envoy}. */
	private static Set<String> tools(ACell skill) {
		Set<String> result = new HashSet<>();
		AVector<ACell> declared = RT.ensureVector(RT.getIn(skill, "skill", "tools"));
		if (declared == null) return result;
		for (ACell each : declared) {
			String path = RT.ensureString(each).toString();
			if (path.startsWith("v/ops/")) result.add(path.substring("v/ops/".length()).replace('/', '_').replace('-', '_'));
		}
		return result;
	}

	private static String text(ACell skill, Object... keys) {
		ACell value = RT.getIn(skill, keys);
		assertNotNull(value, "missing " + List.of(keys));
		return RT.ensureString(value).toString();
	}

	/** A shipped skill as its file declares it, before {@link SkillLibrary} turns its children into a directory. */
	static ACell read(String name) throws IOException {
		try (InputStream in = TauSkillsAdapter.class.getResourceAsStream("/tau/skills/" + name + ".json")) {
			assertNotNull(in, name + ".json");
			return JSON.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		}
	}
}
