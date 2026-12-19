package tau;

import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.model.AgentPermissions;

/**
 * Changes what one of the owner's agents may do, as its owner: the one way
 * Tau writes an agent's caps after a connection is made or ended, or when the
 * owner answers <em>Always allow</em> or takes that back. Covia reads caps as
 * they stand at every check, so a change holds for work already running.
 */
final class AgentCaps {

	private static final Logger log = LoggerFactory.getLogger(AgentCaps.class);
	private static final String OP_UPDATE = "v/ops/agent/update";
	private static final long TIMEOUT_SECONDS = 30;

	private AgentCaps() {
	}

	/**
	 * Applies {@code change} to agent {@code agentId}'s caps, as read from its
	 * record, and writes them back as its owner {@code did}. True when written,
	 * unchanged, or when the agent has no record yet; false when it is
	 * Unrestricted or the write failed. One change at a time, so two answers
	 * given together both hold.
	 */
	static synchronized boolean change(Engine engine, String did, String agentId, UnaryOperator<ACell> change) {
		ACell record = EmbeddedVenue.agentRecord(engine, did, agentId);
		if (record == null) return true;
		ACell caps = RT.getIn(record, "config", "caps");
		if (caps == null || AgentPermissions.unrestricted(caps)) return false;
		ACell next = change.apply(caps);
		if (next.equals(caps)) return true;
		try {
			engine.jobs().invokeOperation(OP_UPDATE, Maps.of("agentId", agentId, "config", Maps.of("caps", next)),
				RequestContext.of(Strings.create(did))).future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
			return true;
		} catch (Exception e) {
			log.warn("Could not change what agent {} may do: {}", agentId, e.toString());
			return false;
		}
	}
}
