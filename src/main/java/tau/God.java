package tau;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tau.chat.AgentSetup;
import tau.model.Providers;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.grid.Job;
import covia.grid.Principals;
import covia.grid.Venue;
import covia.venue.Config;
import covia.venue.Engine;

/**
 * A god: one of the venue's own agents, specialised in one job on the owner's
 * behalf. A god is owned by the venue principal, not by any user — address
 * {@code <venueDID>/g/<id>}, DID {@code <venueDID>:g:<id>} — and answers to the
 * owner alone, asking them through the Inbox.
 *
 * <p>A god is a selection of skills plus standing Covia caps. What it may do is
 * its {@code caps}: {@link #BROAD_CAPS}, which every god holds, and its own
 * {@link #powers}, Covia's administrative abilities over the venue's
 * resources. Covia checks them at every point of action, so a tool the god
 * holds or loads does nothing its caps do not cover. Its tools are a few it
 * always needs plus those of the {@link #skills} it loads; its system prompt
 * carries the judgement.
 *
 * <p>Each god also has two Tau bridges, both handled once for every god
 * in {@link TauAdapter}: one by which the owner's assistants reach it
 * ({@link #ask}), preserving the acting principal and request route, and
 * one through which it acts where standing caps cannot yet say what it may
 * do ({@link #run}), callable by that god alone. The run bridge lends the
 * venue's authority for one of the god's {@link #venueOperations}: a change
 * its {@link #overseer} must hear of, or one that needs a check Covia does not
 * make; for one of its {@link #sudoOperations} inside a user's namespace on
 * their behalf, which no standing cap reaches; or one of its
 * {@link #grantedOperations} as itself, under a grant for what that call
 * touches and nothing more. A god with an overseer answers to it after the
 * fact: each change it makes through its run bridge carries a reason and is
 * reported to the overseer as soon as it is done. A god may also keep a
 * principal of its own ({@link #keeps}), a user of the venue that only its run
 * bridge may act as — Njord's treasury, whose secret store holds keys no
 * assistant can use. The gods are listed in {@link Gods}; see
 * {@code docs/GODS.md}.
 *
 * <p>What remains of the run bridge is to give way to Covia as Covia learns to
 * say it (tau#40).
 *
 * @param id              the agent id, also the god's name
 * @param ask             the sub-operation of {@code brightside:} by which assistants reach it
 * @param run             the sub-operation of {@code brightside:} through which it acts
 * @param overseer        the id of the god its changes are reported to, or null
 * @param keeps           the slug of the user it keeps for itself ({@code <venueDID>:u:<slug>}), or null
 * @param systemPrompt    who it is and the policy it applies
 * @param remembers       what its pinned memory holds, for the pin's label
 * @param tools           the tools it always holds, besides its run bridge and memory
 * @param skills          the skills its job calls for, offered by name with {@link #SHARED_SKILLS}, each bringing its tools
 * @param powers          its caps beyond {@link #BROAD_CAPS}: what it may do as the venue, checked by Covia
 * @param venueOperations what its run bridge lends the venue's authority for
 * @param sudoOperations  what it may run inside a user's namespace, on their behalf
 * @param grantedOperations what it may run as itself, granted per call by the operation's adapter ({@link CallGrants})
 */
public record God(String id, String ask, String run, String overseer, String keeps, String systemPrompt,
		String remembers, List<String> tools, List<String> skills, AVector<ACell> powers,
		Set<String> venueOperations, Set<String> sudoOperations, Set<String> grantedOperations) {

	private static final Logger log = LoggerFactory.getLogger(God.class);

	private static final String OPS = "v/ops/tau/";
	private static final String MEMORY_OP = "v/ops/memory";
	/** The read-only render a context entry may run; {@link #MEMORY_OP} is the tool that edits. */
	static final String MEMORY_RECALL_OP = "v/ops/memory-recall";
	private static final String MEMORY_PATH = "n/memory";
	private static final long ADMIN_TIMEOUT_SECONDS = 30;

	private static final AString K_CAPS = Strings.intern("caps");

	/**
	 * What {@link TauAdapter#REQUEST_PROVENANCE} means to a god: the venue owns
	 * it, so Covia calls the venue its owner, and the person who owns this Tau
	 * a user.
	 */
	static final String OWNER_ON_THE_LINE = """
		You belong to this Tau rather than to a person, so there "your owner" is Tau itself, or the person \
		who owns it acting as its operator. Otherwise that person is the user the line names, user \
		did:…:u:<name>, and their assistants are agent did:…:u:<name>/g/<id>: Tau brings you requests from \
		no other user. Read a line that names that user as you would one that names your owner: directly it \
		is the owner speaking, via token or signed in it may be a tool.
		""";

	/**
	 * The caps every god holds: call any operation (each still checks what it
	 * touches), read whatever the venue holds — an empty {@code with} matches
	 * every resource, so its data, assets, jobs, agents and secret names, and
	 * every file root — keep its own notes (its memory) and ask the owner
	 * through the venue's Inbox. Nothing here writes the venue's state or the
	 * treasury, or reaches into a user's namespace.
	 */
	static final AVector<ACell> BROAD_CAPS = Vectors.of(
		cap("v/ops/", "invoke"),
		cap("", "crud/read"),
		cap("", "asset/read"),
		cap("j/", "job/read"),
		cap("n/", "crud/write"),
		cap("h/", "hitl/request"));

	/**
	 * The skills every god is offered by name, whatever its job: Tau's
	 * {@code convex}. A skill offered by name is found before one of the same
	 * name in the venue's library, so {@code convex} is the same skill for a
	 * god as for the owner's assistants: the one in which a transaction is
	 * asked of Njord.
	 */
	static final List<String> SHARED_SKILLS = List.of(TauSkillsAdapter.CONVEX);

	/** A cap: {@code can} over {@code with}, a resource in the venue's namespace ({@code users}, {@code s/}). */
	static AMap<AString, ACell> cap(String with, String can) {
		return Maps.of("with", with, "can", can);
	}

	/** A god that keeps no user of its own and is granted no operations per call. */
	public God(String id, String ask, String run, String overseer, String systemPrompt, String remembers,
			List<String> tools, List<String> skills, AVector<ACell> powers, Set<String> venueOperations,
			Set<String> sudoOperations) {
		this(id, ask, run, overseer, null, systemPrompt, remembers, tools, skills, powers, venueOperations,
			sudoOperations, Set.of());
	}

	/** Its {@code config.caps}: {@link #BROAD_CAPS} and its {@link #powers}. */
	AVector<ACell> caps() {
		return BROAD_CAPS.concat(powers);
	}

	/**
	 * What it may hand on to someone else in a user's namespace without asking
	 * them ({@link Privileges}): reading the workspace, where its run bridge
	 * reads it. Every other thing it does there is lent to it call by call, and
	 * most are asked about or reported, so it has none of them to give.
	 */
	AVector<ACell> givesUnasked() {
		return sudoOperations.contains("v/ops/covia/read") ? Vectors.of(cap("w/", "crud/read")) : Vectors.empty();
	}

	/** The god's DID on {@code venueDID}: a sub-principal of the venue. */
	public String did(String venueDID) {
		return Principals.agentDID(Strings.create(venueDID), Strings.create(id)).toString();
	}

	/** The god's canonical agent address on {@code venueDID}, as agent operations take it. */
	public String address(String venueDID) {
		return venueDID + "/g/" + id;
	}

	/** The DID of the user this god keeps for itself on {@code venueDID}, or null. */
	public String kept(String venueDID) {
		return (keeps != null) ? venueDID + ":u:" + keeps : null;
	}

	/** The operation by which assistants reach this god. */
	public String askOp() {
		return OPS + ask;
	}

	/** The operation through which this god acts. */
	public String runOp() {
		return OPS + run;
	}

	/**
	 * Creates the god, or brings its configuration up to date, as the venue
	 * operator. {@code llmOperation} is the model it replies with — Tau
	 * uses the chat's. The record is read in-process, so a god already
	 * configured costs no job. Best-effort on an existing god: an update the
	 * venue refuses is logged and tried again at the next ensure. A god suspended by a
	 * failed turn is resumed; one stopped on purpose is left stopped. The user
	 * it keeps, if any, is registered first.
	 */
	public void ensure(EmbeddedVenue venue, String llmOperation) throws Exception {
		ensure(venue.engine(), llmOperation);
	}

	/** As {@link #ensure(EmbeddedVenue, String)}, on {@code engine} — as the launch hook does ({@link Startup}). */
	void ensure(Engine engine, String llmOperation) throws Exception {
		String venueDID = engine.getDIDString().toString();
		Venue operator = EmbeddedVenue.clientAs(engine, venueDID);
		String kept = kept(venueDID);
		if (kept != null && engine.getVenueState().users().user(Strings.create(kept)) == null) {
			run(operator, "v/ops/user/create", Maps.of(Fields.DID, kept));
			log.info("Registered {}'s own user {}", id, kept);
		}
		AMap<AString, ACell> config = config(engine, llmOperation);
		ACell record = EmbeddedVenue.agentRecord(engine, venueDID, id);
		if (record == null) {
			try {
				run(operator, "v/ops/agent/create", Maps.of(Fields.AGENT_ID, id, Fields.CONFIG, config));
				log.info("Created {} at {}", id, address(venueDID));
				return;
			} catch (Exception e) {
				// Another ensure may have created it meanwhile; carry on as for an
				// existing god, or fail if it is still not there.
				record = EmbeddedVenue.agentRecord(engine, venueDID, id);
				if (record == null) throw e;
			}
		}
		if (!configured(record, config)) {
			try {
				run(operator, "v/ops/agent/update", Maps.of(Fields.AGENT_ID, id, Fields.CONFIG, config));
				log.info("Brought {}'s configuration up to date", id);
			} catch (Exception e) {
				log.warn("Could not apply configuration to {} (stands until next time): {}", id, e.getMessage());
				return;
			}
		}
		if (Suspension.byFault(record)) {
			run(operator, "v/ops/agent/resume", Maps.of(Fields.AGENT_ID, id));
			log.info("Resumed {}, suspended by a failed turn", id);
		}
	}

	/** The god's agent configuration on {@code engine}'s venue: with the wait for a silent model its owner chose, if any. */
	AMap<AString, ACell> config(Engine engine, String llmOperation) {
		TauAdapter tau = engine.findAdapter(TauAdapter.class);
		return AgentSetup.waiting(config(llmOperation), (tau != null) ? tau.modelSilenceSeconds() : null);
	}

	/** The god's agent configuration. Package-visible for tests. */
	AMap<AString, ACell> config(String llmOperation) {
		List<String> all = new java.util.ArrayList<>();
		all.add(runOp());
		all.addAll(tools);
		all.add(MEMORY_OP);
		Providers.Route route = Providers.route(llmOperation);
		return tau.plan.IncludedModels.apply(Maps.of(
			Fields.OPERATION, AppConfig.DEFAULT_OPERATION,
			"llmOperation", route.operation(),
			"model", route.model(),
			"systemPrompt", systemPrompt + "\n" + TauAdapter.REQUEST_PROVENANCE + OWNER_ON_THE_LINE,
			// Read-only venue-namespace reads (covia read/list) on top of the tools.
			"defaultTools", true,
			"tools", Vectors.of(all.stream().map(Strings::create).toArray(ACell[]::new)),
			// Durable decisions live in its memory, pinned into every turn through
			// the read-only recall op (a context entry may run nothing else).
			"context", Vectors.of(Maps.of(
				"op", MEMORY_RECALL_OP,
				"trusted", CVMBool.FALSE,
				"input", Maps.of("path", MEMORY_PATH),
				"label", "Your memory of " + remembers + ", empty until you record something — edit with path "
					+ MEMORY_PATH)),
			// The venue's own library: venue, auth, adapters, agents.
			"skillsets", Vectors.of(Strings.create("v/skills/root")),
			// The skills its job calls for, then those every god shares, offered by
			// name so each is one load away and is found before a namesake in the
			// library; what they bring is bounded by its caps.
			"skills", Vectors.of(Stream.concat(skills.stream(), SHARED_SKILLS.stream()).distinct()
				.map(Strings::create).toArray(ACell[]::new)),
			// Multi-party by nature: record who sent each turn.
			"recordCaller", true,
			// Asks, alerts and reports reach a god as tasks.
			"acceptTasks", true,
			K_CAPS, caps()), llmOperation);
	}

	/** Whether the record already holds every value {@code config} sets. Package-visible for tests. */
	static boolean configured(ACell record, AMap<AString, ACell> config) {
		ACell current = RT.getIn(record, Fields.CONFIG);
		for (Map.Entry<AString, ACell> e : config.entrySet()) {
			ACell held = RT.getIn(current, e.getKey());
			// Covia stores caps: "unrestricted" as no caps entry.
			if (held == null && K_CAPS.equals(e.getKey())) held = Config.UNRESTRICTED;
			if (!java.util.Objects.equals(e.getValue(), held)) return false;
		}
		return true;
	}

	private static ACell run(Venue client, String op, AMap<AString, ACell> input) throws Exception {
		Job job = client.invoke(op, input).get(ADMIN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
		return job.future().get(ADMIN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
	}
}
