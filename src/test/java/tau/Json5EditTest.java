package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.Strings;
import convex.core.lang.RT;

/** An edit changes the one value it names, and nothing else the owner wrote. */
class Json5EditTest {

	private static final ACell VALUE = Strings.create("C:\\code \"here\"");
	private static final List<String> NEW = List.of("a", "b", "new");
	private static final Pattern COMMENT = Pattern.compile("//[^\r\n]*|/\\*.*?\\*/");

	/** The same place to add to, in the layouts a person or a program writes. */
	private static final List<String> LAYOUTS = List.of(
		"{}",
		"{ /* empty */ }",
		"{\n\t// nothing yet\n}",
		"{a: {b: {}}}",
		"{\"a\": {\"b\": {\"old\": 1}}, \"z\": [1, 2]}",
		"{\n\ta: {\n\t\t'b': {\n\t\t\told: 1 // the last one\n\t\t\t// and } a note\n\t\t}\n\t},\n\tz: 2,\n}\n",
		"{\n  \"a\": {\n    \"b\": {\n      \"old\": 1, // trailing comma\n    },\n  },\n}",
		"{\r\n\ta: {\r\n\t\tb: {old: 1,}\r\n\t}\r\n}\r\n",
		"\uFEFF{ // 😀 counts as one character to the parser and two to a string\n a: {b: {old: '😀'}} }");

	@Test
	void addedThenRemovedLeavesTheOldDataAndEveryComment() {
		LAYOUTS.forEach(Json5EditTest::addAndRemove);
	}

	private static void addAndRemove(String text) {
		String added = Json5Edit.set(text, NEW, VALUE);
		assertEquals(VALUE, RT.getIn(Json5Edit.read(added), "a", "b", "new"));
		assertEquals(RT.getIn(Json5Edit.read(text), "a", "b", "old"), RT.getIn(Json5Edit.read(added), "a", "b", "old"));
		assertEquals(added, Json5Edit.set(added, NEW, VALUE), "set again changes nothing");

		String removed = Json5Edit.remove(added, NEW);
		assertEquals(removed, Json5Edit.remove(removed, NEW), "and so does removing it again");
		COMMENT.matcher(text).results().forEach(comment -> assertTrue(removed.contains(comment.group()), "kept: " + comment.group()));
		if (RT.getIn(Json5Edit.read(text), "a", "b") != null) assertEquals(Json5Edit.read(text), Json5Edit.read(removed));
	}

	@Test
	void aReplacedValueLeavesTheTextAroundItAlone() {
		assertEquals("{ a: {b: null /* why */}, // note\n c: 3 }",
			Json5Edit.set("{ a: {b: {x: [1]} /* why */}, // note\n c: 3 }", List.of("a", "b"), null));
	}

	@Test
	void anEntryGoesWithItsLineAndItsComma() {
		assertEquals("{\n\tb: 2\n}", Json5Edit.remove("{\n\ta: 1,\n\tb: 2\n}", List.of("a")));
		assertEquals("{\n\ta: 1\n}", Json5Edit.remove("{\n\ta: 1,\n\tb: 2\n}", List.of("b")));
	}

	@Test
	void whatCannotBeChangedSafelyIsRefused() {
		assertThrows(RuntimeException.class, () -> Json5Edit.set("{ a: ", NEW, VALUE), "not JSON5");
		assertThrows(IllegalArgumentException.class, () -> Json5Edit.set("[1]", NEW, VALUE));
		assertThrows(IllegalArgumentException.class, () -> Json5Edit.set("{a: 1}", NEW, VALUE), "nothing is overwritten to make room");
		assertThrows(IllegalArgumentException.class, () -> Json5Edit.set("{a: null}", NEW, VALUE));
		assertThrows(IllegalArgumentException.class, () -> Json5Edit.remove("{a: 1, a: 2}", List.of("a")),
			"an entry given twice would come back as the other one");
	}
}
