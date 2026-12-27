package tau;

import java.util.List;

import org.antlr.v4.runtime.BailErrorStrategy;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.json.reader.antlr.JSON5Lexer;
import convex.core.json.reader.antlr.JSON5Parser;
import convex.core.json.reader.antlr.JSON5Parser.KeyContext;
import convex.core.json.reader.antlr.JSON5Parser.ObjContext;
import convex.core.json.reader.antlr.JSON5Parser.PairContext;
import convex.core.lang.RT;
import convex.core.util.JSON;

/**
 * Changes one value in JSON5 text and leaves the rest as written, so a file the
 * owner edits by hand keeps its comments and layout. Every edit is read back:
 * unless the new text holds the old data with that one change, it is refused
 * with an {@link IllegalArgumentException} saying why.
 */
final class Json5Edit {

	private Json5Edit() {
	}

	/** {@code text} with {@code value} at {@code path}, adding any object missing on the way to it. */
	static String set(String text, List<String> path, ACell value) {
		AMap<AString, ACell> expected = with(read(text), path, value);
		String edited = text;
		for (int depth = 1; depth < path.size(); depth++) {
			List<String> parent = path.subList(0, depth);
			if (find(edited, parent) == null) edited = insert(edited, parent, "{}");
		}
		PairContext pair = find(edited, path);
		String json = JSON.toString(value);
		edited = (pair == null) ? insert(edited, path, json)
			: edited.substring(0, start(edited, pair.value())) + json + edited.substring(end(edited, pair.value()));
		return checked(edited, expected);
	}

	/** {@code text} without the entry at {@code path}; as it was when there is none. */
	static String remove(String text, List<String> path) {
		PairContext pair = find(text, path);
		if (pair == null) return text;
		ObjContext object = (ObjContext) pair.getParent();
		int index = object.children.indexOf(pair);
		ParseTree before = object.getChild(index - 1);
		ParseTree after = object.getChild(index + 1);
		String edited;
		if (isComma(after)) {
			edited = cut(text, start(text, pair), end(text, after));
		} else {
			edited = cut(text, start(text, pair), end(text, pair));
			// The last entry's own separator is the comma before it, which strict JSON won't take trailing.
			if (isComma(before)) edited = edited.substring(0, start(text, before)) + edited.substring(end(text, before));
		}
		return checked(edited, without(read(text), path));
	}

	/** The object {@code text} holds; refused when it isn't JSON5 or holds something else. */
	static AMap<AString, ACell> read(String text) {
		AMap<AString, ACell> data = RT.ensureMap(JSON.parseJSON5(text));
		if (data == null) throw new IllegalArgumentException("The file must hold a JSON object.");
		return data;
	}

	private static String checked(String edited, AMap<AString, ACell> expected) {
		if (expected.equals(read(edited))) return edited;
		throw new IllegalArgumentException("The file is laid out in a way that can't be changed safely. Edit it by hand.");
	}

	private static AMap<AString, ACell> with(AMap<AString, ACell> data, List<String> path, ACell value) {
		AString key = Strings.create(path.getFirst());
		if (path.size() == 1) return data.assoc(key, value);
		AMap<AString, ACell> inner = data.containsKey(key) ? RT.ensureMap(data.get(key)) : Maps.empty();
		if (inner == null) throw notAnObject(path.getFirst());
		return data.assoc(key, with(inner, path.subList(1, path.size()), value));
	}

	/** {@code data} without an entry known to be there. */
	private static AMap<AString, ACell> without(AMap<AString, ACell> data, List<String> path) {
		AString key = Strings.create(path.getFirst());
		if (path.size() == 1) return data.dissoc(key);
		return data.assoc(key, without(RT.ensureMap(data.get(key)), path.subList(1, path.size())));
	}

	// ------------------------------------------------------------------
	// Finding a place in the text
	// ------------------------------------------------------------------

	/** The entry at {@code path}, or null when it or an object on the way to it is missing. */
	private static PairContext find(String text, List<String> path) {
		ObjContext object = root(text);
		PairContext pair = null;
		for (String key : path) {
			if (pair != null) object = object(pair);
			pair = entry(object, key);
			if (pair == null) return null;
		}
		return pair;
	}

	private static ObjContext root(String text) {
		read(text); // says what is wrong with text that isn't JSON5, which the parser below would not
		JSON5Parser parser = new JSON5Parser(new CommonTokenStream(new JSON5Lexer(CharStreams.fromString(text))));
		parser.setErrorHandler(new BailErrorStrategy());
		return parser.json().value().obj();
	}

	private static ObjContext object(PairContext pair) {
		ObjContext object = pair.value().obj();
		if (object == null) throw notAnObject(name(pair.key()));
		return object;
	}

	private static IllegalArgumentException notAnObject(String key) {
		return new IllegalArgumentException("“" + key + "” in the file isn't an object.");
	}

	/** The entry a reader takes for {@code key}: the last, should the file repeat it. */
	private static PairContext entry(ObjContext object, String key) {
		return object.pair().reversed().stream().filter(p -> name(p.key()).equals(key)).findFirst().orElse(null);
	}

	private static String name(KeyContext key) {
		String text = key.getText();
		String content = (key.string() == null) ? text : text.substring(1, text.length() - 1);
		return JSON.unescape5(content).toString();
	}

	private static boolean isComma(ParseTree node) {
		return node instanceof TerminalNode && node.getText().equals(",");
	}

	/** Where {@code node} starts in {@code text}; the parser counts code points, a string counts chars. */
	private static int start(String text, ParseTree node) {
		int point = (node instanceof TerminalNode t) ? t.getSymbol().getStartIndex()
			: ((ParserRuleContext) node).getStart().getStartIndex();
		return text.offsetByCodePoints(0, point);
	}

	/** Where {@code node} ends in {@code text}, after its last character. */
	private static int end(String text, ParseTree node) {
		int point = (node instanceof TerminalNode t) ? t.getSymbol().getStopIndex()
			: ((ParserRuleContext) node).getStop().getStopIndex();
		return text.offsetByCodePoints(0, point + 1);
	}

	// ------------------------------------------------------------------
	// Changing the text
	// ------------------------------------------------------------------

	/** Adds the entry at {@code path}, whose object is there already, after the object's other entries. */
	private static String insert(String text, List<String> path, String json) {
		ObjContext object = (path.size() == 1) ? root(text) : object(find(text, path.subList(0, path.size() - 1)));
		String entry = JSON.toString(Strings.create(path.getLast())) + ": " + json;
		String newline = text.contains("\r\n") ? "\r\n" : "\n";
		int brace = end(text, object) - 1;
		String indent = indentAt(text, brace);
		boolean braceOnItsOwnLine = text.substring(lineStart(text, brace), brace).isBlank();
		List<PairContext> entries = object.pair();
		if (entries.isEmpty()) {
			String line = indent + "\t" + entry + newline;
			return braceOnItsOwnLine ? spliced(text, lineStart(text, brace), line)
				: spliced(text, brace, newline + line + indent);
		}
		ParseTree last = object.getChild(object.getChildCount() - 2);
		int after = end(text, last);
		String comma = isComma(last) ? "" : ",";
		if (!braceOnItsOwnLine) return spliced(text, after, comma + " " + entry);
		// On the line above the brace, so that comments after the last entry stay with it.
		String lastIndent = indentAt(text, start(text, entries.getLast()));
		return spliced(spliced(text, lineStart(text, brace), lastIndent + entry + newline), after, comma);
	}

	private static String spliced(String text, int at, String added) {
		return text.substring(0, at) + added + text.substring(at);
	}

	/** {@code text} without the characters from {@code start} to {@code end}, or their whole lines when nothing else is on them. */
	private static String cut(String text, int start, int end) {
		int from = lineStart(text, start);
		int newline = text.indexOf('\n', end);
		int to = (newline < 0) ? text.length() : newline + 1;
		boolean alone = text.substring(from, start).isBlank() && text.substring(end, to).isBlank();
		return alone ? text.substring(0, from) + text.substring(to) : text.substring(0, start) + text.substring(end);
	}

	private static int lineStart(String text, int at) {
		return text.lastIndexOf('\n', at - 1) + 1;
	}

	/** The white space that starts the line holding {@code at}. */
	private static String indentAt(String text, int at) {
		int from = lineStart(text, at);
		int to = from;
		while (to < at && Character.isWhitespace(text.charAt(to))) to++;
		return text.substring(from, to);
	}
}
