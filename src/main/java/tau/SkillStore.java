package tau;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

import convex.core.data.ACell;
import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.venue.RequestContext;

/**
 * Reading and changing a skill where the venue keeps it, as the owner.
 *
 * <p>A skill is one value in the lattice, so a change to it is one write of
 * that value through the venue's own {@code v/ops/covia/write}, made as the
 * owner: the venue's permission checks decide whether it is allowed, and
 * nothing here goes round them. The Skills screen keeps no copy; it follows
 * the value and is read again when it changes.</p>
 */
public final class SkillStore {
	private SkillStore() {
	}

	/** The value kept at {@code path} as {@code owner} sees it, or null when nothing is there. */
	public static ACell read(EmbeddedVenue venue, String owner, String path) {
		try {
			return (venue == null || owner == null) ? null : kept(venue, owner, path);
		} catch (Exception e) {
			return null;
		}
	}

	/** As {@link #read}, but a read that fails is thrown, not taken for nothing being there. */
	static ACell kept(EmbeddedVenue venue, String owner, String path) {
		return venue.engine().resolvePath(Strings.create(path), RequestContext.of(Strings.create(owner)));
	}

	/**
	 * Puts {@code value} at {@code path} in one write, if what is kept there
	 * is still {@code base} (null: nothing).
	 *
	 * <p>The venue has no write that checks what it replaces, so the check
	 * and the write are two steps: a change another writer makes between the
	 * two is overwritten. The check still catches what matters on a desktop,
	 * an assistant changing the skill while its owner was typing.</p>
	 *
	 * @throws IllegalStateException with words to show, when the value moved on or the venue is not up
	 * @throws Exception the venue's refusal or failure, as it gave it
	 */
	public static void write(EmbeddedVenue venue, String owner, String path, ACell base, ACell value) throws Exception {
		ready(venue, owner);
		if (!Objects.equals(kept(venue, owner, path), base)) {
			throw new IllegalStateException((base == null) ? "You already have a skill there. Open it to change it."
				: "This skill has changed since you opened it, so nothing was saved. If you were editing, copy your text, cancel, and edit it again.");
		}
		venue.clientAs(owner).run("v/ops/covia/write", Maps.of("path", path, "value", value)).get(30, TimeUnit.SECONDS);
	}

	/** Deletes what is at {@code path}, if it is still {@code base}: as {@link #write}, with the same gap between check and change. */
	public static void delete(EmbeddedVenue venue, String owner, String path, ACell base) throws Exception {
		ready(venue, owner);
		if (!Objects.equals(kept(venue, owner, path), base)) {
			throw new IllegalStateException("This skill changed while you were being asked, so it wasn't deleted. Look at it again first.");
		}
		venue.clientAs(owner).run("v/ops/covia/delete", Maps.of("path", path)).get(30, TimeUnit.SECONDS);
	}

	private static void ready(EmbeddedVenue venue, String owner) {
		if (venue == null || owner == null) throw new IllegalStateException(Tau.APP_NAME + " is still starting.");
	}
}
