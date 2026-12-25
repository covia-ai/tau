package tau;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.api.Fields;
import covia.venue.Engine;
import covia.venue.RequestContext;

/**
 * The places in the skill catalogue where an earlier build listed a skill and
 * this one does not. The venue never prunes its catalogue, so on a store an
 * earlier build ran on each would stay listed beside the skill's new place,
 * with the text that build shipped. A launch removes the ones still there
 * ({@code docs/SKILLS.md}, "Skills that move").
 *
 * <p>The list is explicit, never "whatever this launch did not publish": a
 * parent's directory may hold a skill someone else put there. Only a listing
 * under a parent is retired. The skill's own address under
 * {@link TauSkillsAdapter#SKILLSET}, which is what an agent's setup pins, stays.</p>
 */
final class RetiredSkills {

	private static final Logger log = LoggerFactory.getLogger(RetiredSkills.class);

	private static final String INTERACTIONS = SkillLibrary.BRANCH + "interactions/";

	/** Each retired listing, as an agent would read it. Add to it when a child leaves a parent; never take one away. */
	static final List<String> PATHS = List.of(
		// Moved to the collaboration entry point, or to remembering.
		INTERACTIONS + "agents", INTERACTIONS + "tasks", INTERACTIONS + "delegation", INTERACTIONS + "assistants",
		INTERACTIONS + "rooms", INTERACTIONS + "remote-agents", INTERACTIONS + "a2a", INTERACTIONS + "collaborators",
		INTERACTIONS + "memory");

	private static final String VIEW = "v/";
	/** What {@code v/} is a read-only view of, where the venue itself may write. */
	private static final String STORED = "w/global/";
	private static final long WAIT_SECONDS = 10;

	private RetiredSkills() {}

	/** Where the venue keeps what an agent reads at {@code path}. */
	static String stored(String path) {
		if (!path.startsWith(VIEW)) throw new IllegalArgumentException("Not a catalogue path: " + path);
		return STORED + path.substring(VIEW.length());
	}

	/**
	 * Removes every retired listing this store still holds, as the venue, and
	 * waits for it. One that is already gone is skipped, so this runs at every
	 * launch; one that cannot be removed is logged and left, since a second
	 * listing is no reason to stop a launch.
	 */
	static void remove(Engine engine) {
		RequestContext venue = RequestContext.of(engine.getDIDString());
		for (String path : PATHS) {
			try {
				if (engine.resolvePath(Strings.create(path), venue) == null) continue;
				engine.jobs().invokeInternal("v/ops/covia/delete", Maps.of(Fields.PATH, Strings.create(stored(path))), venue)
					.get(WAIT_SECONDS, TimeUnit.SECONDS);
				log.info("Removed the retired skill listing {}", path);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			} catch (Exception e) {
				log.warn("Couldn't remove the retired skill listing {}: {}", path, e.toString());
			}
		}
	}
}
