package tau;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.venue.RequestContext;
import tau.chat.ChatSession;

/**
 * Tells the owner's agents the name they go by now. What Tau tells an agent
 * about its owner ({@code v/ops/tau/context}) gives the saved name, but a chat
 * reads it once and keeps it until the agent's configuration changes. So the
 * new name is written to the configuration of each agent set up with another,
 * and every chat of theirs reads it afresh.
 */
final class OwnerName {

	private static final Logger log = LoggerFactory.getLogger(OwnerName.class);

	private static final String OP_UPDATE = "v/ops/agent/update";
	private static final long TIMEOUT_SECONDS = 20;
	/** How long an agent that refuses is tried for, and the waits between tries. */
	private static final long GIVE_UP_MILLIS = 15 * 60_000, FIRST_WAIT_MILLIS = 1_000, LONGEST_WAIT_MILLIS = 30_000;

	private OwnerName() {
	}

	/**
	 * Tells every agent of {@code owner}, on a thread of its own. An agent
	 * writing a reply has the new name from its next one. One whose change is
	 * refused is tried again for a while, and else at the next start. Stops once {@code wanted} is false.
	 */
	static void tell(EmbeddedVenue venue, String owner, String name, BooleanSupplier wanted) {
		Thread.ofVirtual().name("tau-owner-name").start(() -> {
			long until = System.currentTimeMillis() + GIVE_UP_MILLIS;
			try {
				for (long wait = FIRST_WAIT_MILLIS; wanted.getAsBoolean(); wait = Math.min(2 * wait, LONGEST_WAIT_MILLIS)) {
					List<String> left = tellOnce(venue, owner, name);
					if (left.isEmpty()) return;
					if (System.currentTimeMillis() > until) {
						log.info("Agents still to be told the owner's name, at the next start: {}", left);
						return;
					}
					Thread.sleep(wait);
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			} catch (RuntimeException e) {
				log.warn("Couldn't tell every agent the owner's name: {}", e.toString());
			}
		});
	}

	/** Tells each agent set up with another name, and returns those that couldn't be told now. */
	static List<String> tellOnce(EmbeddedVenue venue, String owner, String name) throws InterruptedException {
		List<String> left = new ArrayList<>();
		for (String agent : venue.agents(owner)) {
			ACell told = RT.getIn(venue.agentRecord(owner, agent), Fields.CONFIG, Fields.LOADS, ChatSession.CONTEXT_LOAD_KEY, "input", "userName");
			if (told == null || told.toString().equals(name)) continue;
			ACell load = Maps.of(ChatSession.CONTEXT_LOAD_KEY, Maps.of("input", Maps.of("userName", Strings.create(name))));
			try {
				venue.engine().jobs().invokeInternal(OP_UPDATE, // no job kept: the owner didn't start this
					Maps.of(Fields.AGENT_ID, agent, Fields.CONFIG, Maps.of(Fields.LOADS, load)), RequestContext.of(Strings.create(owner)))
					.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				throw e;
			} catch (Exception e) {
				left.add(agent);
			}
		}
		return left;
	}
}
