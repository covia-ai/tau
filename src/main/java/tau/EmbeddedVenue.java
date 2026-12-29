package tau;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tau.treasury.TreasuryAdapter;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AccountKey;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.store.AStore;
import convex.etch.EtchConfig;
import convex.etch.EtchStore;
import covia.adapter.AAdapter;
import covia.grid.Venue;
import covia.venue.Config;
import covia.venue.Engine;
import covia.venue.JdkCheck;
import covia.venue.LocalVenue;
import covia.venue.RequestContext;
import covia.venue.SecretStore;
import covia.venue.User;
import covia.venue.VenueState;
import covia.venue.server.VenueServer;

/**
 * The Covia venue running inside the Tau process.
 *
 * <p>Wraps a {@link VenueServer} — the full venue: engine, adapters, HTTP/MCP
 * surface on the configured port. {@link #clientAs} mints an in-process
 * {@link LocalVenue} client bound to a chosen principal, so a conversation
 * runs entirely inside the JVM under the identity the user picked.
 */
public final class EmbeddedVenue implements AutoCloseable {

	private static final Logger log = LoggerFactory.getLogger(EmbeddedVenue.class);

	// Before any launch. Tau's installers bring a fixed Java of their own, and any other is its owner's affair.
	static {
		JdkCheck.skip();
	}

	private final VenueServer server;
	private final Startup.Report startup;
	private CompletableFuture<ACell> repair;
	/** The tool call each agent is in now, followed from the venue's event tap. */
	private final tau.chat.AgentActivity activity = new tau.chat.AgentActivity();
	/** The turn each conversation is in now, followed from the same tap. */
	private final tau.chat.TurnsInFlight turns = new tau.chat.TurnsInFlight();
	private final AutoCloseable activityTap;

	/** When this venue began to open, before any of its jobs could run. */
	private final long opened;

	private EmbeddedVenue(VenueServer server, Startup.Report startup, long opened) {
		this.server = server;
		this.startup = startup;
		this.opened = opened;
		this.activityTap = engine().agentEvents().subscribe(event -> {
			activity.apply(event);
			turns.apply(event);
		});
	}

	/** The venue just launched: asks Eir about what its startup pass found, if anything. */
	private static EmbeddedVenue started(VenueServer server, Startup.Report startup, List<OwnAsks.Open> leftovers, long opened) {
		EmbeddedVenue venue = new EmbeddedVenue(server, startup, opened);
		OwnAsks.closeLeftovers(venue.engine(), leftovers);
		venue.repair = venue.askEir();
		return venue;
	}

	/** When this venue began to open, in milliseconds: every job created since is this launch's. */
	public long opened() {
		return opened;
	}

	/** What Tau's startup pass found and did in this launch ({@link Startup}). */
	public Startup.Report startup() {
		return startup;
	}

	/**
	 * Eir's repair of what this launch's startup pass found — problems it could
	 * not repair, or an upgrade to check the owner's account against — or null
	 * when there was nothing for her. It completes with her outcome.
	 */
	public CompletableFuture<ACell> startupRepair() {
		return repair;
	}

	/**
	 * Asks Eir, as the venue operator, about this launch's startup report, once
	 * the venue is serving and she can work. Null when the report holds nothing
	 * for her or she does not exist, as before any model is chosen.
	 */
	private CompletableFuture<ACell> askEir() {
		if (startup == null) return null;
		String venueDID = did();
		if (agentRecord(venueDID, Eir.AGENT_ID) == null) return null;
		TauAdapter tau = tau();
		Identity owner = Identity.fromCell(tau.owner());
		String request = Eir.afterStart(startup, tau.startupAsked(), (owner != null) ? owner.userDID(venueDID) : null);
		tau.saveStartupAsked(startup.problems().isEmpty() ? null : Eir.problems(startup));
		if (request == null) return null;
		log.info("Asking Eir to look at this start: {}", request);
		return Eir.ask(operator(), request, null).exceptionally(e -> {
			log.warn("Could not ask Eir to look at this start: {}", e.toString());
			return null;
		});
	}

	/**
	 * Launches the venue described by {@code config} — a single Covia venue
	 * config map, as produced by {@link AppConfig#venueConfig()} — and returns
	 * once it is serving.
	 */
	public static EmbeddedVenue launch(AMap<AString, ACell> config) {
		return launch(config, null);
	}

	/**
	 * As {@link #launch(AMap)}, but wires the {@code app} this venue runs in into
	 * Tau's lifecycle operations: {@code v/ops/tau/shutdown}, so an
	 * operator (or a newly launched instance taking over) can stop this process
	 * cleanly over the venue's own HTTP surface; {@code v/ops/tau/restart},
	 * which restarts the venue inside the process; and {@code v/ops/tau/relaunch},
	 * which starts an instance to take over. Pass null off the desktop (e.g. tests).
	 *
	 * <p>Tau's adapters are registered in Covia's pre-start hook: after
	 * the built-in adapters are installed and configured secrets provisioned,
	 * before durable jobs are recovered and adapter workers activated. So a job
	 * a crash left on one of Tau's own operations is recovered by the
	 * adapter that owns it, and the Discord bots re-arm when every other worker
	 * starts. Tau's {@link Startup} pass follows in the same hook, so it
	 * finds the store migrated by Covia and runs before any recovered work. A
	 * failure in the hook closes the half-assembled server before the
	 * exception reaches us, so nothing is left holding the port or the store.
	 */
	public static EmbeddedVenue launch(AMap<AString, ACell> config, TauAdapter.App app) {
		requireReadable(new Config(config));
		AtomicReference<Startup.Report> startup = new AtomicReference<>();
		AtomicReference<List<OwnAsks.Open>> leftovers = new AtomicReference<>(List.of());
		long opened = System.currentTimeMillis();
		VenueServer server = VenueServer.launch(config, List.of(), engine -> install(engine, app, startup, leftovers));
		return started(server, startup.get(), leftovers.get(), opened);
	}

	/**
	 * As {@link #launch(AMap, TauAdapter.App)}, on a store the caller has
	 * already opened rather than the one {@code config} names — as
	 * {@link StoreSpace} opens it to compact it first. The venue owns the store
	 * from here, and closes it on failure as on {@link #close}.
	 */
	public static EmbeddedVenue launch(AMap<AString, ACell> config, AStore store, TauAdapter.App app) {
		try {
			requireReadable(store);
		} catch (RuntimeException e) {
			store.close();
			throw e;
		}
		AtomicReference<Startup.Report> startup = new AtomicReference<>();
		AtomicReference<List<OwnAsks.Open>> leftovers = new AtomicReference<>(List.of());
		long opened = System.currentTimeMillis();
		VenueServer server = VenueServer.launch(config, store, List.of(), engine -> install(engine, app, startup, leftovers));
		return started(server, startup.get(), leftovers.get(), opened);
	}

	/** Tau's part of the launch, in Covia's pre-start hook (see {@link #launch(AMap, TauAdapter.App)}). */
	private static CompletableFuture<Void> install(Engine engine, TauAdapter.App app,
			AtomicReference<Startup.Report> startup, AtomicReference<List<OwnAsks.Open>> leftovers) {
		TauAdapter tau = new TauAdapter(app);
		List<AAdapter> adapters = adapters(tau);
		migrate(engine, adapters);
		for (AAdapter adapter : adapters) engine.registerAdapter(adapter);
		// Listings an earlier build left where this one publishes none (docs/SKILLS.md).
		RetiredSkills.remove(engine);
		// Registration and the startup pass are synchronous: nothing
		// asynchronous for the venue to await.
		startup.set(Startup.run(engine, tau));
		// Tau's own Inbox asks the last run left open, read before any job or agent is restored, so
		// none raised by this launch is among them; closed once the venue serves (docs/INBOX.md).
		try {
			leftovers.set(OwnAsks.leftovers(engine));
		} catch (RuntimeException e) {
			log.warn("Couldn't read the Inbox requests the last run left open: {}", e.toString());
		}
		return CompletableFuture.completedFuture(null);
	}

	/**
	 * Every adapter Tau adds to the venue, in registration order: its own, and
	 * the Covia modules it runs on its own classpath rather than as loaded jars,
	 * so they move with Covia. The one list of them: a launch registers it,
	 * {@link #migrate} brings its state forward, and {@link #stateVersions} says
	 * what this build reads. One that refuses its settings in {@code config.json}
	 * sits the launch out, which Covia logs, and the venue starts without it.
	 */
	static List<AAdapter> adapters(TauAdapter tau) {
		return List.of(
			tau,
			// Moltbook as typed operations; idle until the owner connects an account.
			new MoltbookAdapter(),
			// Remote MCP servers the owner added, and their switched-on tools (docs/CONNECTIONS.md).
			new tau.connections.McpServersAdapter(),
			// Web pages and searches for the owner's agents, fetched by Tau under its rules (docs/SKILLS.md).
			new WebGateway(),
			// The treasury Njord spends through: limits and budgets over accounts on rails.
			new TreasuryAdapter(),
			// Collaboration rooms shared across the venue (docs/ROOMS.md).
			new RoomAdapter(),
			// Bots, idle until one is created; the owner's is created from Settings (see Discord).
			new covia.adapter.discord.DiscordAdapter(),
			new covia.adapter.telegram.TelegramAdapter(),
			// The owner declares its project directories in config.json (see ClaudeCode).
			new covia.adapter.claudecode.ClaudeCodeAdapter(),
			// Voice typing in the chat (see tau.voice), on this computer unless config.json points elsewhere.
			new covia.adapter.speech.SpeechAdapter(),
			// Last: it assembles the assistant's skillsets from the adapters that installed.
			new TauSkillsAdapter());
	}

	/**
	 * Brings the state of {@code adapters} to the shapes this build reads, by
	 * their {@link AAdapter#stateSteps() steps}, in one transaction before any of
	 * them registers: state from a newer build, or a step that fails, stops the
	 * launch with none of their state changed (docs/APP_STATE.md).
	 */
	static void migrate(Engine engine, List<AAdapter> adapters) {
		VenueState venue = engine.getVenueState();
		Map<String, Long> before = venue.adapterVersions();
		venue.migrate(SecretStore.keys(engine.getKeyPair()), adapters.stream().map(AAdapter::stateMigration).toList());
		Map<String, Long> after = venue.adapterVersions();
		if (!after.equals(before)) log.info("Adapter state versions: {}, were {}", after, before);
	}

	/**
	 * Refuses a store holding state of one of Tau's adapters from a newer build,
	 * before the venue opens it: Covia checks its own versions as it opens, but
	 * Tau's adapters join only after it has migrated and written. Reads only. A
	 * store that does not open here is left for the launch to report.
	 */
	private static void requireReadable(Config config) {
		if (!config.isPersistentFileStore()) return;
		File file = new File(config.getStore()).getAbsoluteFile();
		if (!file.isFile()) return;
		EtchStore store;
		try {
			EtchConfig etch = config.getEtchConfig();
			store = (etch != null) ? EtchStore.create(file, etch) : EtchStore.create(file);
		} catch (IOException | RuntimeException e) {
			return;
		}
		try (store) {
			requireReadable(store);
		}
	}

	/** As {@link #requireReadable(Config)}, on a store already open. */
	private static void requireReadable(AStore store) {
		Map<String, Long> reads = stateVersions();
		try {
			for (AccountKey venue : VenueState.peekVenueKeys(store)) {
				var versions = VenueState.peekVersions(store, venue);
				if (versions.isEmpty()) continue;
				String newer = newerThan(reads, versions.get().adapters());
				if (newer != null) throw new NewerStore(newer);
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** An adapter whose state {@code held} has at a newer version than {@code reads}, or null; one {@code reads} doesn't name is passed over. */
	static String newerThan(Map<String, Long> reads, Map<String, Long> held) {
		for (Map.Entry<String, Long> e : held.entrySet()) {
			Long read = reads.get(e.getKey());
			if (read != null && e.getValue() > read) return e.getKey();
		}
		return null;
	}

	/** The store holds an adapter's state from a newer build ({@link #isNewerStore}). */
	private static final class NewerStore extends IllegalStateException {
		private static final long serialVersionUID = 1L;

		NewerStore(String adapter) {
			super("The state of adapter '" + adapter + "' is from a newer build");
		}
	}

	/** Covia's own adapters that keep versioned state; it lists none of them itself (see {@link #storeFormat}). */
	private static List<AAdapter> versionedBuiltIns() {
		return List.of(new covia.adapter.CryptoAdapter(), new covia.adapter.notify.NotificationAdapter());
	}

	/** What says which format this build leaves a store in: the venue's version, then that of each adapter keeping state. */
	static String storeFormat() {
		return "venue=" + VenueState.CURRENT_VERSION + " " + storedVersions();
	}

	/** The state version of each adapter that has changed shape, by name: what a venue of this build records. */
	static Map<String, Long> storedVersions() {
		Map<String, Long> adapters = new TreeMap<>(stateVersions());
		for (AAdapter adapter : versionedBuiltIns()) adapters.put(adapter.getName(), adapter.stateVersion());
		adapters.values().removeIf(version -> version == 0);
		return adapters;
	}

	/** The state version this build reads for each adapter Tau adds to the venue, by name. */
	static Map<String, Long> stateVersions() {
		Map<String, Long> versions = new TreeMap<>();
		for (AAdapter adapter : adapters(new TauAdapter())) versions.put(adapter.getName(), adapter.stateVersion());
		return versions;
	}

	public Engine engine() {
		return server.getEngine();
	}

	/** A newer schema is refused before writing; VenueServer may wrap that refusal. */
	static boolean isNewerStore(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof covia.venue.UnsupportedVersionException || cause instanceof NewerStore) return true;
			if (cause.getCause() == cause) break;
		}
		return false;
	}

	/**
	 * {@code userDID}'s agent record, one immutable value read through the
	 * user's agent component, with no job: what change detection compares and
	 * projections read, so each sees one version of the agent. Null if the
	 * user or the agent does not exist; reading creates neither.
	 */
	public ACell agentRecord(String userDID, String agentId) {
		return agentRecord(engine(), userDID, agentId);
	}

	/**
	 * As {@link #agentRecord(String, String)}, its config as the agent runs
	 * on it: one that names no model, made by another agent, runs on its
	 * maker's, which the record itself doesn't say.
	 */
	public ACell runningRecord(String userDID, String agentId) {
		AMap<AString, ACell> record = convex.core.lang.RT.ensureMap(agentRecord(userDID, agentId));
		covia.adapter.AgentAdapter agents = engine().findAdapter(covia.adapter.AgentAdapter.class);
		AMap<AString, ACell> config = (record == null || agents == null) ? null : agents.configIn(record, null);
		return (config == null) ? record : record.assoc(covia.venue.Agent.KEY_CONFIG, config);
	}

	/** As {@link #agentRecord(String, String)}, on {@code engine} — usable in the launch hook. */
	static ACell agentRecord(Engine engine, String userDID, String agentId) {
		try {
			User user = engine.getVenueState().users().user(Strings.create(userDID));
			return (user == null) ? null : user.agent(agentId).getRecord();
		} catch (RuntimeException e) {
			return null;
		}
	}

	/**
	 * The user's agent ids, via the agent adapter's public job-free listing
	 * (#180) — terminated agents excluded upstream, so no venue-state schema
	 * knowledge lives here. Empty before the user exists.
	 */
	public java.util.List<String> agents(String userDID) {
		return agents(engine(), userDID);
	}

	/** As {@link #agents(String)}, on {@code engine}: for Tau's own adapters. */
	static java.util.List<String> agents(Engine engine, String userDID) {
		try {
			covia.adapter.AgentAdapter adapter = (covia.adapter.AgentAdapter) engine.getAdapter("agent");
			if (adapter == null) return java.util.List.of();
			ACell out = adapter.listAgents(RequestContext.of(Strings.create(userDID)), false, false);
			java.util.List<String> ids = new java.util.ArrayList<>();
			if (convex.core.lang.RT.getIn(out, "agents") instanceof convex.core.data.AVector<?> vec) {
				for (long i = 0; i < vec.count(); i++) ids.add(String.valueOf(vec.get(i)));
			}
			return ids;
		} catch (Exception e) {
			return java.util.List.of();
		}
	}

	/**
	 * The user's agents' run states as Covia observes them ({@code RUNNING},
	 * {@code SLEEPING}, {@code SUSPENDED}, …), by agent id: the agent
	 * adapter's job-free listing, which counts a running loop rather than
	 * the state last stored.
	 */
	public java.util.Map<String, String> agentStatuses(String userDID) {
		java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
		if (!(engine().getAdapter("agent") instanceof covia.adapter.AgentAdapter adapter)) return out;
		ACell listed = adapter.listAgents(RequestContext.of(Strings.create(userDID)), false, true);
		if (convex.core.lang.RT.getIn(listed, "agents") instanceof convex.core.data.AVector<?> vec) {
			for (long i = 0; i < vec.count(); i++) {
				ACell entry = (ACell) vec.get(i);
				AString id = convex.core.lang.RT.ensureString(convex.core.lang.RT.getIn(entry, covia.api.Fields.AGENT_ID));
				AString status = convex.core.lang.RT.ensureString(convex.core.lang.RT.getIn(entry, covia.api.Fields.STATUS));
				if (id != null && status != null) out.put(id.toString(), status.toString());
			}
		}
		return out;
	}

	/**
	 * The user's agents for the Peers map: each one's id, display name and run
	 * state, read from its record in-process, so drawing them leaves no job
	 * records. {@code standardId} is the owner's standard assistant, named as
	 * {@link tau.model.AgentRef#displayName} says, or null for none.
	 */
	public java.util.List<tau.peers.HomePeers.Agent> agentsForMap(String userDID, String standardId) {
		java.util.List<tau.peers.HomePeers.Agent> out = new java.util.ArrayList<>();
		for (String aid : agents(userDID)) {
			ACell record = agentRecord(userDID, aid);
			AString state = convex.core.lang.RT.ensureString(convex.core.lang.RT.getIn(record, "status"));
			out.add(new tau.peers.HomePeers.Agent(aid, tau.model.AgentRef.displayName(record, aid, standardId),
				(state == null) ? null : state.toString()));
		}
		return out;
	}

	/** The tool call {@code agentId} of {@code ownerDID} is in now, or null when it is in none. */
	public tau.chat.AgentActivity.Call toolCall(String ownerDID, String agentId) {
		return activity.current(Strings.create(ownerDID), Strings.create(agentId));
	}

	/** The turn session {@code sessionId} of {@code agentId} is in now, or null when none is known. */
	public tau.chat.LiveTurn turnInFlight(String ownerDID, String agentId, String sessionId) {
		return turns.join(Strings.create(ownerDID), Strings.create(agentId), convex.core.data.Blob.parse(sessionId));
	}

	/** The sessions {@code agentId} of {@code ownerDID} is in a turn for now. */
	public List<convex.core.data.Blob> sessionsInTurn(String ownerDID, String agentId) {
		return turns.sessions(Strings.create(ownerDID), Strings.create(agentId));
	}

	/**
	 * Subscribes to the venue's live agent event tap (#394) for one agent —
	 * the same ordered run-loop/cycle/tool events the SSE stream carries,
	 * delivered in-process. The callback runs on the emitting thread: hand
	 * off, never block. Close the returned subscription when done.
	 */
	public AutoCloseable subscribeAgent(String ownerDID, String agentId,
			java.util.function.Consumer<covia.venue.AgentEvents.Event> onEvent) {
		return engine().agentEvents().subscribe(Strings.create(ownerDID), Strings.create(agentId), onEvent::accept);
	}

	/**
	 * The user's encrypted secret store ({@code s/}), straight from the
	 * in-process venue state. With {@code ensure} the user record is created
	 * first; otherwise null before the user exists. Values decrypt only with
	 * {@link #secretKey()} — the venue identity's key, exactly as
	 * {@code secret:set} encrypts them.
	 */
	public covia.venue.SecretStore secrets(String userDID, boolean ensure) {
		try {
			var users = engine().getVenueState().users();
			User user = ensure ? users.ensure(Strings.create(userDID)) : users.user(Strings.create(userDID));
			return (user == null) ? null : user.secrets();
		} catch (Exception e) {
			return null;
		}
	}

	/**
	 * {@code userDID}'s Peers map settings, kept by Tau's own adapter;
	 * an empty in-memory store if that adapter isn't registered.
	 */
	public tau.peers.MapSettingsStore mapSettings(String userDID) {
		if (!(engine().getAdapter(TauAdapter.NAME) instanceof TauAdapter adapter)) {
			return tau.peers.MapSettingsStore.memory();
		}
		AString did = Strings.create(userDID);
		return new tau.peers.MapSettingsStore() {
			@Override
			public tau.peers.MapSettings load() {
				try {
					return tau.peers.MapSettings.fromCell(adapter.mapSettings(did));
				} catch (RuntimeException e) {
					log.warn("Could not read the Peers map settings: {}", e.toString());
					return tau.peers.MapSettings.DEFAULT;
				}
			}

			@Override
			public void save(tau.peers.MapSettings settings) {
				adapter.saveMapSettings(did, settings.toCell());
			}
		};
	}

	/** Tau's own adapter, which keeps the app's state in the venue; null if it isn't registered. */
	public TauAdapter tau() {
		return (engine().getAdapter(TauAdapter.NAME) instanceof TauAdapter adapter) ? adapter : null;
	}

	/** Tau's Moltbook adapter, which keeps the owner's Moltbook record; null if it isn't registered. */
	public MoltbookAdapter moltbook() {
		return (engine().getAdapter("moltbook") instanceof MoltbookAdapter adapter) ? adapter : null;
	}

	/** The record of the owner's MCP servers and the one way agents call them; null if it isn't registered. */
	public tau.connections.McpServersAdapter mcpServers() {
		return (engine().getAdapter(tau.connections.McpServersAdapter.NAME) instanceof tau.connections.McpServersAdapter a) ? a : null;
	}

	/** The treasury; null if it isn't registered. */
	public TreasuryAdapter treasury() {
		return (engine().getAdapter("treasury") instanceof TreasuryAdapter adapter) ? adapter : null;
	}

	/**
	 * Makes what is committed survive a crash: Covia's durability barrier,
	 * for just before Tau tells the person something is saved. Without
	 * it the venue's own flush comes within ten seconds.
	 */
	public void durable() {
		engine().flush();
	}

	/** The keys for {@link #secrets}: derived from the venue key pair, as the secret adapter derives them. */
	public covia.venue.SecretStore.Keys secretKey() {
		return covia.venue.SecretStore.keys(engine().getKeyPair());
	}

	/** {@code userDID}'s agents, each one's record by id, for a view to watch ({@link tau.ui.agents.AgentRoster}). */
	public covia.venue.Agents agentsOf(String userDID) {
		// at() binds the account's place whether or not its record exists yet
		return engine().getVenueState().users().at(convex.core.data.Strings.create(userDID)).agents();
	}

	/** {@code userDID}'s job index, read straight from the in-process lattice ({@link JobList}). */
	public covia.venue.Jobs jobs(String userDID) {
		// at() binds the account's place whether or not its record exists yet
		return engine().getVenueState().users().at(convex.core.data.Strings.create(userDID)).jobs();
	}

	/** {@code userDID}'s workspace ({@code w}), read straight from the in-process lattice ({@link SkillFeedback}). */
	public covia.lattice.Workspace workspace(String userDID) {
		return engine().getVenueState().users().at(convex.core.data.Strings.create(userDID)).workspace();
	}

	/** The domain source for the person's Inbox view, including requests to the venue operator. */
	public Inbox.Source inboxes(String userDID) {
		return new Inbox.Source(engine().getVenueState().users(), userDID, did());
	}

	/** The notices of the same view: the person's and the venue operator's. */
	public Notifications.Source notices(String userDID) {
		return new Notifications.Source(engine(), userDID, did());
	}

	/** The user's HITL inbox ({@code h/}): request id → record, straight from the in-process lattice. Null before the user exists. */
	public AMap<AString, ACell> inbox(String userDID) {
		try {
			User user = engine().getVenueState().users().user(Strings.create(userDID));
			return (user == null) ? null : convex.core.lang.RT.castMap(user.inbox().getAll());
		} catch (Exception e) {
			return null;
		}
	}

	/**
	 * Resolves any lattice {@code path} as {@code userDID} straight from the
	 * in-process engine — no job. Null if absent or on any resolution error.
	 */
	public ACell resolve(String userDID, String path) {
		try {
			RequestContext ctx = RequestContext.of(Strings.create(userDID));
			return engine().resolvePath(Strings.create(path), ctx);
		} catch (Exception e) {
			return null;
		}
	}

	/**
	 * A trusted in-process client acting as {@code userDID}. A local user of
	 * this venue ({@code <venueDID>:u:<name>}, which has no key and signs in
	 * from elsewhere only with a token the venue signs) is registered on first
	 * use, so the owner and the users the app makes just work. Any other DID
	 * acts only once registered: the venue never creates users on first
	 * sign-in ({@link AppConfig#defaultVenue}), so a key that signs its own
	 * login is no user here, and naming it here does not make it one.
	 */
	public Venue clientAs(String userDID) {
		return clientAs(engine(), userDID);
	}

	/** As {@link #clientAs(String)}, on {@code engine} — usable in the launch hook. */
	static Venue clientAs(Engine engine, String userDID) {
		registerLocalUser(engine, userDID);
		LocalVenue local = LocalVenue.create(engine);
		local.setUser(userDID);
		return local;
	}

	/**
	 * Registers {@code did} when it is a local user of this venue not yet
	 * registered: {@code <venueDID>:u:<name>} with no further sub-principal.
	 * A deleted user stays deleted. Anything else is left to the venue's
	 * admission, which refuses an unregistered DID.
	 */
	static void registerLocalUser(Engine engine, String did) {
		AString venueDID = engine.getDIDString();
		if (did == null || venueDID == null) return;
		String prefix = venueDID + Identity.USER_SEP;
		if (!did.startsWith(prefix)) return;
		String name = did.substring(prefix.length());
		if (name.isEmpty() || name.indexOf(':') >= 0) return;
		AString d = Strings.create(did);
		covia.venue.Users users = engine.getVenueState().users();
		if (users.user(d) != null || users.isDeleted(d)) return;
		users.create(d);
	}

	/**
	 * A trusted in-process client acting as the venue itself — the operator.
	 * Covia's administrative gates admit exactly this principal; Tau uses
	 * it for the things the app does on the owner's behalf as operator, such as
	 * keeping the {@link Gods} configured and answering their Inbox requests.
	 */
	public Venue operator() {
		return clientAs(did());
	}

	/** The owner's desktop command. Always the running build, with the operation's single-successor guard. */
	public CompletableFuture<ACell> relaunchApp() {
		// The launcher consults the event thread for lock and window state.
		return CompletableFuture.completedFuture(this).thenComposeAsync(v ->
			v.operator().run("v/ops/tau/relaunch", Maps.empty()), AAdapter.VIRTUAL_EXECUTOR);
	}

	public int port() {
		return server.port();
	}

	/** Loopback URL of the venue's web interface. */
	public String url() {
		return "http://127.0.0.1:" + port() + "/";
	}

	public String did() {
		AString did = engine().getDIDString();
		return (did == null) ? null : did.toString();
	}

	public String name() {
		AString name = engine().getName();
		return (name == null || name.toString().isBlank()) ? "Covia Venue" : name.toString();
	}

	/**
	 * Flushes venue state, stops the server and closes the store. Idempotent: a
	 * caller that finds a close under way waits for it to finish, as
	 * {@link VenueServer#close()} does. Exit closes the venue on its own thread
	 * and the JVM's shutdown hook closes it again, and Convex's Etch hook closes
	 * the store file after that, so the hook must not return before the save.
	 */
	@Override
	public void close() {
		try {
			activityTap.close();
		} catch (Exception e) {
			log.debug("Closing the agent activity tap: {}", e.toString());
		}
		server.close();
	}
}
