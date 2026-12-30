package tau;

import java.util.function.Function;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;

/**
 * A skill of the owner's that stands in place of one they were given: a copy
 * they change, or the note that they switched it off. Both are ordinary skills
 * in {@code w/skills}, which agents search first, so nothing else has to know
 * of them. Each records what it stands in place of, so its page can say when
 * the original has changed since, and put it back (docs/SKILLS.md). A note that
 * stands where a skill of the owner's own was keeps that skill whole, so
 * switching it on again gives them back what they wrote.
 */
public final class SkillCopies {

	/** Where a skill records what it stands in place of. Covia ignores it. */
	private static final AString FROM = Strings.intern("standsFor");
	private static final AString PATH = Strings.intern("path"), HASH = Strings.intern("hash"), OFF = Strings.intern("off"),
		KEPT = Strings.intern("kept");

	/**
	 * What a skill of the owner's stands in place of.
	 *
	 * @param path    where the original is; the skill's own path when one the owner wrote is switched off
	 * @param off     whether the owner switched the original off, rather than changed it
	 * @param changed whether the original is another than the one they copied; false when it has gone
	 * @param was     what is switched off, as it is when on; null when it is not off, or has gone
	 */
	public record Origin(String path, boolean off, boolean changed, Was was) {
		public Origin(String path, boolean off, boolean changed) {
			this(path, off, changed, null);
		}

		Origin with(Was was) {
			return new Origin(path, off, changed, was);
		}
	}

	/** What a skill that is switched off says of itself: its description, the tools it grants, what it leads to, and whether the note keeps the owner's own text. */
	public record Was(String description, java.util.List<String> tools, java.util.List<String> children, boolean kept) {
	}

	private SkillCopies() {
	}

	/** {@code original}, kept at {@code path}, as a copy the owner can change. Also makes {@code copy} one of the original as it is now. */
	public static ACell of(String path, ACell original, ACell copy) {
		return map(copy).assoc(FROM, Maps.of(PATH, Strings.create(path), HASH, hash(original)));
	}

	/** What stands in place of the skill {@code name} at {@code path} once its owner switches it off. */
	public static ACell off(String name, String path) {
		return Maps.of("name", name, "description", "Switched off by the owner. Don't load it.",
			"content", Maps.of("contentType", "text/markdown", "inline", "The owner has switched this skill off. Do without it, and don't "
				+ "look for its text elsewhere. If what they ask needs it, say that it is switched off: they can switch it on again on the Skills screen."),
			FROM, Maps.of(PATH, Strings.create(path), OFF, CVMBool.TRUE));
	}

	/**
	 * What stands in place of {@code mine}, a skill of the owner's at
	 * {@code path}, once they switch it off: the same note, with their skill
	 * kept in it whole. A copy goes on naming the skill it was copied from.
	 */
	public static ACell off(String name, String path, ACell mine) {
		AString from = RT.ensureString(RT.getIn(mine, FROM, PATH));
		AMap<AString, ACell> note = map(off(name, (from == null) ? path : from.toString()));
		return note.assoc(FROM, map(note.get(FROM)).assoc(KEPT, mine));
	}

	/** Whether {@code value} is a note that a skill is switched off. */
	public static boolean isOff(ACell value) {
		return CVMBool.TRUE.equals(RT.getIn(value, FROM, OFF));
	}

	/** The owner's own skill that the note {@code value} keeps, or null when it keeps none. */
	public static ACell kept(ACell value) {
		return isOff(value) ? RT.getIn(value, FROM, KEPT) : null;
	}

	/** Whether the note {@code value} on the skill {@code name} is as Tau wrote it, so taking it away loses nothing. */
	public static boolean untouched(String name, ACell value) {
		AString path = RT.ensureString(RT.getIn(value, FROM, PATH));
		if (path == null || !isOff(value)) return false;
		ACell mine = kept(value);
		return value.equals((mine == null) ? off(name, path.toString()) : off(name, path.toString(), mine));
	}

	/** The names of the skills somebody has added to the note {@code value}, not counting what it keeps. */
	public static java.util.List<String> added(ACell value) {
		return inside(map(value).dissoc(FROM));
	}

	/** What the note {@code value} switched off, as it is when on: the owner's own that it keeps, or the skill it names; null when that has gone. */
	static ACell before(ACell value, Function<String, ACell> read) {
		ACell mine = kept(value);
		if (mine != null) return mine;
		AString path = RT.ensureString(RT.getIn(value, FROM, PATH));
		ACell now = (path == null) ? null : read.apply(path.toString());
		return isOff(now) ? null : now;
	}

	/** The names of the skills kept anywhere inside {@code value}, which are deleted with it: an agent may keep a skill's children there. */
	public static java.util.List<String> inside(ACell value) {
		java.util.List<String> out = new java.util.ArrayList<>();
		// One switched off holds what its owner's skill held.
		if (kept(value) != null) out.addAll(inside(kept(value)));
		if (value instanceof AMap<?, ?> m) {
			for (long i = 0; i < m.count(); i++) {
				String name = String.valueOf(m.entryAt(i).getKey());
				if (!(m.entryAt(i).getValue() instanceof AMap<?, ?> child) || PARTS.contains(name)) continue;
				if (RT.getIn(child, "content") != null || RT.getIn(child, "description") != null) out.add(name);
				out.addAll(inside(child));
			}
		}
		return out;
	}

	/** What a skill's own value holds as maps, which are no skills of their own. */
	private static final java.util.Set<String> PARTS = java.util.Set.of("content", "skill", FROM.toString());

	/** What the skill {@code value} stands in place of, by its own record, or null; {@code read} gives what is at a path now. */
	static Origin origin(ACell value, Function<String, ACell> read) {
		AString path = RT.ensureString(RT.getIn(value, FROM, PATH));
		if (path == null) return null;
		if (isOff(value)) return new Origin(path.toString(), true, false);
		ACell now = read.apply(path.toString());
		return new Origin(path.toString(), false, now != null && !hash(now).equals(RT.getIn(value, FROM, HASH)));
	}

	private static AString hash(ACell value) {
		return Strings.create(value.getHash().toHexString());
	}

	private static AMap<AString, ACell> map(ACell value) {
		AMap<AString, ACell> map = RT.ensureMap(value);
		if (map == null) throw new IllegalArgumentException("not a skill's value");
		return map;
	}
}
