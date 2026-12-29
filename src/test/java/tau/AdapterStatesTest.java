package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import tau.connections.McpServer;
import tau.connections.McpServersAdapter;
import tau.peers.MapSettings;
import tau.treasury.TreasuryAdapter;
import convex.core.crypto.AKeyPair;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Blob;
import convex.core.data.Index;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import convex.core.store.MemoryStore;
import convex.lattice.LatticeHost;
import covia.adapter.AAdapter;
import covia.venue.AdapterState;
import covia.venue.CoviaApplication;
import covia.venue.DrivenClock;
import covia.venue.Engine;
import covia.venue.RequestContext;
import covia.venue.SecretStore;
import covia.venue.UnsupportedVersionException;
import covia.venue.migration.MigrationStep;

/**
 * What each of Tau's adapters stores, at every version of its state: an older
 * store is brought forward, and a stored shape cannot change by accident.
 *
 * <p>{@link #STATES} holds everything each adapter stores, written out in
 * literals rather than the adapters' own constants, so a renamed key does not
 * rename itself here too. This build has to read the newest, to write exactly
 * it, and to bring every older one into it. <b>When one of these fails because
 * a shape changed, do not edit the state it names.</b> Add a step to that
 * adapter's {@link AAdapter#stateSteps}, and the new state after the old one
 * (docs/APP_STATE.md, "Changing a stored shape").</p>
 *
 * <p>Each test has a venue of its own, in memory and never started, because it
 * replaces the whole state of every adapter.</p>
 */
class AdapterStatesTest {

	/** When everything here was written. */
	private static final long T = 1_700_000_000_000L;
	private static final AKeyPair KEY = AKeyPair.create(Blob.fromHex("11".repeat(32)));
	private static final String VENUE = Takeover.venueDIDFor("11".repeat(32));
	private static final AString ADA = Strings.create(VENUE + ":u:ada");

	/** {@link TauAdapter}'s state as version 0 wrote it. */
	private static final AMap<AString, ACell> BRIGHTSIDE_0 = Maps.of(
			"owner", Maps.of("name", "Ada", "slug", "ada", "did", ADA, "operator", "Root"),
			"model", "v/models/anthropic/claude-opus-5",
			"startup", Maps.of("versions", Maps.of("tau", "1.0.0", "covia", "0.12.0"), "setup", "f00d",
				"asked", Vectors.of("Odin couldn't be set up.")),
			"voice", Maps.of("readRepliesAloud", true, "sendAfterPauseSeconds", 4L),
			"tray", Maps.of("minimise", false),
			"toolToken", Maps.of("keep", true, "operator", false),
			"claudeCode", Maps.of("reviewed", true, "github", false, "internet", true, "budgetUsd", 2.5),
			"users", Maps.of(ADA, Maps.of(
				"peers-map", Maps.of("version", 3L,
					"rings", Vectors.of(Maps.of("name", "Yours", "relations", Vectors.of("venue", "agent"), "radius", 5.0)),
					"placements", Maps.of("did:key:orbiting", Maps.of("around", 2.0, "phase", 0.5),
						"did:key:free", Maps.of("x", 1.0, "z", -1.0)),
					"view", Maps.of("zoom", 1.25, "paused", true, "track", "did:key:free")),
				"envoys", Maps.of("grok-envoy", Maps.of("remote", "Grok", "purpose", "Reviews", "maker", ADA, "made", T)),
				"allowed-changes", Maps.of("helper", Maps.of(
					"e7a60fe9692488b7974eee2bf1fb108d0e6c14d688fe12418d544d5bf2a12b2a", Maps.of("change", "delete", "place", "w/notes", "since", T))))));

	/** {@link TauAdapter}'s state at version 1: the owner's choice of Claude Code's auto mode ({@link ClaudeCodeAutoStep}). */
	private static final ACell BRIGHTSIDE_1 = RT.assocIn(BRIGHTSIDE_0, CVMBool.TRUE, Strings.create("claudeCode"), Strings.create("auto"));

	/** Version 2: what each person lets their agents do ({@link PrivilegesStep}). */
	private static final ACell BRIGHTSIDE_2 = RT.assocIn(
		RT.assocIn(BRIGHTSIDE_1, Maps.of("tau/token/create", "owner", "tau/token/revoke", "owner-approves"),
			Strings.create("users"), ADA, Strings.create("privileges")),
		CVMBool.TRUE, Strings.create("users"), ADA, Strings.create("envoys-given"));

	/** Version 3 adds the silence timeout. Version 4 adds personal peer choices. */
	private static final ACell BRIGHTSIDE_3 = RT.assocIn(BRIGHTSIDE_2, CVMLong.create(600),
		Strings.create("agents"), Strings.create("modelSilenceSeconds"));
	private static final String PEER = convex.auth.ucan.UCAN.toDIDKey(convex.core.data.AccountKey.dummy("ad")).toString();

	/** Version 5: any old bookmarks awaiting the startup pass and the separate display settings. */
	private static final ACell BRIGHTSIDE_5 = RT.assocIn(
		RT.assocIn(BRIGHTSIDE_3, Maps.of(PEER, "Lab"), Strings.create("users"), ADA, Strings.create("peers-import")),
		Maps.of(PEER, Maps.of("hidden", true)), Strings.create("users"), ADA, Strings.create("peer-settings"));

	/** Everything each adapter stores, as each version of it wrote it: version 0 first, this build's last. */
	private static final Map<String, List<ACell>> STATES = Map.of(
		"brightside", List.of(BRIGHTSIDE_0, BRIGHTSIDE_1, BRIGHTSIDE_2, BRIGHTSIDE_3,
			RT.assocIn(BRIGHTSIDE_3, Maps.of(PEER, Maps.of("saved", true, "name", "Lab", "hidden", true)),
				Strings.create("users"), ADA, Strings.create("peers-directory")),
			BRIGHTSIDE_5,
			// 6: the agents that search from private chats without asking.
			RT.assocIn(BRIGHTSIDE_5, Maps.of("helper", true), Strings.create("users"), ADA, Strings.create("free-searches"))),
		"moltbook", List.of(Maps.of("users", Maps.of(ADA, Maps.of("record", Maps.of("name", "ada-tau", "registered", T,
			"claimUrl", "https://www.moltbook.com/claim/x", "verificationCode", "reef-X4B2"))))),
		"mcpservers", List.of(Maps.of("users", Maps.of(ADA, Maps.of(
			"servers", Maps.of("linear", Maps.of("name", "linear", "label", "Linear", "url", "https://mcp.linear.app/mcp",
				"secret", "linear-token", "serverName", "Linear MCP", "serverVersion", "2.1", "ok", true, "tested", T,
				"tools", Vectors.of(Maps.of("name", "create_issue", "title", "Create issue", "description", "Makes an issue",
					"readOnlyHint", false, "destructiveHint", false, "on", true, "chosen", true,
					"inputSchema", Maps.of("type", "object"))))),
			"tokens", Maps.of("linear-token", "SEALED"),
			"tokens-moved", true)))),
		"tauweb", List.of(Maps.of("users", Maps.of(ADA, Maps.of("chats", Maps.of("helper", Maps.of(
			"0xabcd", Maps.of("blocked", Vectors.of("read example.com")))))))),
		"treasury", List.of(Maps.of(
			"accounts", Maps.of(
				"main", Maps.of("id", "main", "rail", "test", "account", "#42", "currency", "test:coin", "limit", 100L),
				"ours", Maps.of("id", "ours", "rail", "convex", "account", "convex:main:42", "currency", "convex:main/slip44:864",
					"limit", 0L, "network", "convex:main", "address", "#42", "credential", "s/CONVEX_KEY", "custody", ADA,
					"peer", "https://peer.example")),
			"budgets", Maps.of("ads", Maps.of("id", "ads", "account", "main", "currency", "test:coin", "amount", 30L,
				"drawn", 20L, "status", "open", "purpose", "Adverts")),
			"ledger", Vectors.of(
				Maps.of("n", 0L, "budget", "ads", "account", "main", "recipient", "shop", "currency", "test:coin", "amount", 20L,
					"reason", "Posters", "by", VENUE, "at", T, "status", "paid", "result", Maps.of("paid", 20L)),
				Maps.of("n", 1L, "budget", "ads", "account", "main", "recipient", "refuses", "currency", "test:coin", "amount", 5L,
					"reason", "Flyers", "by", VENUE, "at", T, "status", "not-paid", "error", "refused")))),
		"room", List.of(Maps.of("rooms", Index.none().assoc(Strings.create("release"), Maps.of(
			"owner", ADA, "created", T, "next", 2L, "description", "Release work", "public", Vectors.of("read", "post"),
			"notify", Maps.of("agentId", "helper", "sessionId", "ab".repeat(16)),
			"posts", Index.none()
				.assoc(Blob.fromHex("0000000000000000"), Maps.of("n", 0L, "ts", T, "from", ADA, "text", "Ready?"))
				.assoc(Blob.fromHex("0000000000000001"), Maps.of("n", 1L, "ts", T, "from", ADA, "text", "Yes", "via", "grok")))))));

	/** Tau's adapters that store nothing. */
	private static final Set<String> STATELESS = Set.of("tauskills");

	private final List<CoviaApplication> opened = new ArrayList<>();

	@AfterEach
	void close() {
		for (CoviaApplication a : opened) a.close();
	}

	// ------------------------------------------------------------------
	// Every adapter, at every version
	// ------------------------------------------------------------------

	@Test
	void everyAdapterHasItsStateAtEveryVersion() {
		Set<String> ours = new HashSet<>();
		for (AAdapter adapter : EmbeddedVenue.adapters(new TauAdapter())) {
			if (!adapter.getClass().getName().startsWith("tau.")) continue; // a Covia module's are Covia's to test
			String name = adapter.getName();
			ours.add(name);
			if (STATELESS.contains(name)) {
				assertEquals(0, adapter.stateVersion(), name + " is not stateless");
				continue;
			}
			List<ACell> states = STATES.getOrDefault(name, List.of());
			List<MigrationStep> steps = adapter.stateSteps();
			assertEquals(steps.size() + 1, states.size(), name + " needs its state at each version, 0 to " + steps.size());
			for (int from = 0; from < steps.size(); from++) {
				assertNotEquals(states.get(from), states.get(from + 1), name + " version " + (from + 1) + " changes nothing");
				ACell state = states.get(from);
				for (MigrationStep step : steps.subList(from, steps.size())) state = step.apply(state);
				assertNull(missing(name, state, newest(name)), "version " + from + " brought forward");
			}
		}
		Set<String> named = new HashSet<>(STATES.keySet());
		named.addAll(STATELESS);
		assertEquals(named, ours, "each adapter's state is in STATES, or it is in STATELESS");
	}

	// ------------------------------------------------------------------
	// Reading: a store an older build left, and one this build did
	// ------------------------------------------------------------------

	@Test
	void anOldStoreIsBroughtForward() {
		Engine engine = venue();
		for (var e : STATES.entrySet()) engine.adapterState(e.getKey()).set(e.getValue().get(0));
		List<AAdapter> adapters = ours(new TauAdapter());
		EmbeddedVenue.migrate(engine, adapters);
		for (AAdapter adapter : adapters) {
			String name = adapter.getName();
			assertNull(missing(name, engine.adapterState(name).get(), newest(name)));
			assertEquals(adapter.stateVersion(), engine.getVenueState().adapterVersions().getOrDefault(name, 0L), name);
		}
	}

	@Test
	void thisBuildReadsTheNewestState() {
		Engine engine = venue();
		// As kept: sealed with the venue's own key, under this label.
		ACell token = SecretStore.seal(Strings.create("not-a-real-token"),
			SecretStore.sealingKeys(engine.getKeyPair(), "tau/mcp-servers/tokens/v1"));
		TauAdapter tau = new TauAdapter();
		List<AAdapter> adapters = ours(tau);
		for (AAdapter adapter : adapters) engine.registerAdapter(adapter);
		for (String name : STATES.keySet()) engine.adapterState(name).set(withToken(newest(name), token));

		Identity owner = Identity.fromCell(tau.owner());
		assertEquals(List.of("Ada", "ada", ADA.toString(), "Root"),
			List.of(owner.name(), owner.slug(), owner.did(), owner.operatorName()));
		assertEquals("v/models/anthropic/claude-opus-5", tau.model());
		assertEquals(Maps.of("tau", "1.0.0", "covia", "0.12.0"), tau.startupVersions());
		assertEquals(Strings.create("f00d"), tau.startupSetup());
		assertEquals(Vectors.of("Odin couldn't be set up."), tau.startupAsked());
		assertEquals(List.of(true, false, true, false, true, false, true), List.of(tau.flag(TauAdapter.READ_ALOUD),
			tau.flag(TauAdapter.MINIMISE_TO_TRAY), tau.flag(TauAdapter.KEEP_TOOL_TOKEN), tau.flag(TauAdapter.KEEP_OPERATOR_TOKEN),
			tau.flag(TauAdapter.CLAUDE_CODE_REVIEWED), tau.flag(TauAdapter.CLAUDE_CODE_GITHUB), tau.flag(TauAdapter.CLAUDE_CODE_INTERNET)));
		assertTrue(ClaudeCode.Choices.of(tau).auto(), "the owner's choice of auto mode");
		assertEquals(4, tau.sendAfterPauseSeconds());
		assertEquals(600, tau.modelSilenceSeconds());
		assertEquals(2.5, tau.claudeCodeBudgetUsd());
		assertTrue(tau.peerDirectory(ADA).read().saved().isEmpty(), "pending imports are never a second directory");
		assertEquals(Set.of(PEER), tau.peerDirectory(ADA).read().hidden());
		MapSettings map = MapSettings.fromCell(tau.mapSettings(ADA));
		assertEquals(List.of(new MapSettings.Ring("Yours", List.of("venue", "agent"), 5.0)), map.rings());
		assertEquals(Map.of("did:key:orbiting", new MapSettings.Orbit(2.0, 0.5), "did:key:free", new MapSettings.Free(1.0, -1.0)),
			map.placements());
		assertEquals(new MapSettings.View(1.25, true, "did:key:free"), map.view());
		assertEquals(Strings.create("Grok"), RT.getIn(tau.envoy(ADA, "grok-envoy"), "remote"));
		AllowedChange allowed = new AllowedChange("helper", true, "w/notes", T);
		assertEquals(List.of(allowed), tau.allowedChanges(ADA));
		assertTrue(tau.allows(ADA, allowed), "and found under the key it is kept by");
		assertTrue(tau.searchesFreely(ADA, "helper"));
		assertEquals(List.of(Privilege.Who.OWNER, Privilege.Who.OWNER_APPROVES, Privilege.ENVOYS.starting),
			List.of(tau.who(ADA, Privilege.CREATE_TOKENS), tau.who(ADA, Privilege.REVOKE_TOKENS), tau.who(ADA, Privilege.ENVOYS)));
		assertTrue(tau.envoysGiven(ADA));

		Moltbook.Account account = Moltbook.fromRecord(find(adapters, MoltbookAdapter.class).record(ADA), null);
		assertEquals(List.of("ada-tau", "https://www.moltbook.com/claim/x", "reef-X4B2"),
			List.of(account.name(), account.claimUrl(), account.verificationCode()));

		McpServersAdapter mcp = find(adapters, McpServersAdapter.class);
		assertEquals(server(), mcp.server(ADA, "linear"));
		assertEquals(List.of(server()), mcp.servers(ADA));
		assertEquals("not-a-real-token", mcp.token(ADA, "linear-token"));
		assertTrue(mcp.moved(ADA));

		assertEquals(List.of("read example.com"), find(adapters, WebGateway.class).state(CHAT).blocked());

		TreasuryAdapter treasury = find(adapters, TreasuryAdapter.class);
		treasury.addRail(new TreasuryTest.TestRail());
		RequestContext asVenue = engine.venueContext();
		ACell main = null, onConvex = null;
		for (ACell each : RT.ensureVector(RT.getIn(run(treasury, asVenue, "account-list", Maps.empty()), "accounts"))) {
			if (Strings.create("main").equals(RT.getIn(each, "id"))) main = each;
			else onConvex = each;
		}
		assertEquals(Strings.create("s/CONVEX_KEY"), RT.getIn(onConvex, "credential"));
		assertEquals(List.of(100L, 30L, 20L), List.of(number(main, "limit"), number(main, "committed"), number(main, "drawn")));
		ACell ads = RT.getIn(run(treasury, asVenue, "budget-list", Maps.of("account", "main")), "budgets", 0);
		assertEquals(10L, number(ads, "remaining"));
		assertEquals(2, RT.ensureVector(RT.getIn(run(treasury, asVenue, "ledger", Maps.of("budget", "ads")), "payments")).count());

		RoomAdapter rooms = find(adapters, RoomAdapter.class);
		ACell page = run(rooms, RequestContext.of(ADA), "read", Maps.of("room", "release"));
		assertEquals(Strings.create("Ready?"), RT.getIn(page, "posts", 0, "text"));
		assertEquals(Strings.create("grok"), RT.getIn(page, "posts", 1, "via"));
		assertEquals(2L, number(page, "end"));
	}

	// ------------------------------------------------------------------
	// Writing: the same state, made afresh through the adapters
	// ------------------------------------------------------------------

	@Test
	void thisBuildWritesTheNewestState() {
		Engine engine = venue();
		TauAdapter tau = new TauAdapter();
		List<AAdapter> adapters = ours(tau);
		for (AAdapter adapter : adapters) engine.registerAdapter(adapter);

		tau.saveOwner(Identity.of("Ada").withVenueDID(VENUE).withOperatorName("Root").toCell());
		tau.saveModel("v/models/anthropic/claude-opus-5");
		tau.saveStartupVersions(Maps.of("tau", "1.0.0", "covia", "0.12.0"));
		tau.saveStartupSetup("f00d");
		tau.saveStartupAsked(Eir.problems(new Startup.Report(null, Maps.empty(), List.of("Odin couldn't be set up."))));
		tau.saveFlag(TauAdapter.READ_ALOUD, true);
		tau.saveFlag(TauAdapter.MINIMISE_TO_TRAY, false);
		tau.saveFlag(TauAdapter.KEEP_TOOL_TOKEN, true);
		tau.saveFlag(TauAdapter.KEEP_OPERATOR_TOKEN, false);
		new ClaudeCode.Choices(true, false, true, 2.5, true).save(tau);
		tau.saveSendAfterPauseSeconds(4);
		tau.saveModelSilenceSeconds(600);
		// Pending imports are written only by the v4 to v5 step, never by the map.
		engine.adapterState("brightside").update(current -> new PeerSettingsStep().apply(
			RT.assocIn(current, Maps.of(PEER, Maps.of("saved", true, "name", "Lab")),
				Strings.create("users"), ADA, Strings.create("peers-directory"))));
		tau.peerDirectory(ADA).hide(PEER, true);
		// Rings of one's own are made only by reading them, which the test above checks.
		tau.saveMapSettings(ADA, MapSettings.fromCell(RT.getIn(newest("brightside"), "users", ADA, "peers-map")).toCell());
		tau.saveEnvoy(ADA, "grok-envoy", Envoys.record("Grok", Strings.create("Reviews"), ADA, T));
		tau.allow(ADA, new AllowedChange("helper", true, "w/notes", T));
		tau.saveFreeSearches(ADA, "helper", true);
		tau.saveWho(ADA, Privilege.CREATE_TOKENS, Privilege.Who.OWNER);
		tau.saveWho(ADA, Privilege.REVOKE_TOKENS, Privilege.Who.OWNER_APPROVES);
		tau.saveEnvoysGiven(ADA);
		written(engine, "brightside", newest("brightside"));

		AMap<AString, ACell> record = Moltbook.record("ada-tau", "https://www.moltbook.com/claim/x", "reef-X4B2");
		AString registered = Strings.create("registered");
		assertInstanceOf(CVMLong.class, record.get(registered));
		find(adapters, MoltbookAdapter.class).saveRecord(ADA, record.assoc(registered, CVMLong.create(T)));
		written(engine, "moltbook", newest("moltbook"));

		McpServersAdapter mcp = find(adapters, McpServersAdapter.class);
		mcp.save(ADA, server());
		mcp.putToken(ADA, "linear-token", "not-a-real-token");
		mcp.markMoved(ADA);
		AdapterState kept = engine.adapterState("mcpservers");
		written(engine, "mcpservers", withToken(newest("mcpservers"), kept.read(kept.userPath(ADA, "tokens/linear-token"))));

		find(adapters, WebGateway.class).block(CHAT, "read example.com");
		written(engine, "tauweb", newest("tauweb"));

		TreasuryAdapter treasury = find(adapters, TreasuryAdapter.class);
		treasury.addRail(new TreasuryTest.TestRail());
		RequestContext asVenue = engine.venueContext();
		run(treasury, asVenue, "account-add", Maps.of("id", "main", "rail", "test", "address", "#42"));
		run(treasury, asVenue, "account-add", Maps.of("id", "ours", "rail", "convex", "network", "convex:main", "address", "#42",
			"credential", "s/CONVEX_KEY", "custody", ADA, "peer", "https://peer.example"));
		run(treasury, asVenue, "limit-set", Maps.of("account", "main", "limit", 100L));
		run(treasury, asVenue, "budget-create", Maps.of("id", "ads", "account", "main", "amount", 30L, "purpose", "Adverts"));
		run(treasury, asVenue, "pay", Maps.of("budget", "ads", "recipient", "shop", "amount", 20L, "reason", "Posters"));
		assertThrows(Exception.class, () -> run(treasury, asVenue, "pay",
			Maps.of("budget", "ads", "recipient", "refuses", "amount", 5L, "reason", "Flyers")));
		written(engine, "treasury", newest("treasury"));

		RoomAdapter rooms = find(adapters, RoomAdapter.class);
		RequestContext asAda = RequestContext.of(ADA);
		run(rooms, asAda, "create", Maps.of("room", "release", "description", "Release work", "public", Vectors.of("read", "post"),
			"notify", Maps.of("agentId", "helper", "sessionId", "ab".repeat(16))));
		run(rooms, asAda, "post", Maps.of("room", "release", "text", "Ready?"));
		run(rooms, asAda, "post", Maps.of("room", "release", "text", "Yes"));
		// A post through a token names it, which takes Covia's token adapter: RoomsTest checks that field.
		engine.adapterState("room").update(s -> RT.assocIn(s, Strings.create("grok"), Strings.create("rooms"),
			Strings.create("release"), Strings.create("posts"), Blob.fromHex("0000000000000001"), Strings.create("via")));
		written(engine, "room", newest("room"));
	}

	private static void written(Engine engine, String name, ACell expected) {
		assertEquals(expected, engine.adapterState(name).get(),
			() -> name + " stores a new shape: give it a step, not an edited state (see this class)");
	}

	// ------------------------------------------------------------------
	// Migrating: all of them or none
	// ------------------------------------------------------------------

	@Test
	void aNewerStateStopsTheMigrationOfEveryAdapter() {
		Engine engine = venue();
		engine.adapterState("first").set(Maps.of("a", 1L));
		engine.adapterState("second").set(Maps.of("b", 1L));
		EmbeddedVenue.migrate(engine, List.of(new Versioned("second", 1)));
		ACell second = engine.adapterState("second").get();

		UnsupportedVersionException refused = assertThrows(UnsupportedVersionException.class,
			() -> EmbeddedVenue.migrate(engine, List.of(new Versioned("first", 1), new Versioned("second", 0))));
		assertEquals("second", refused.adapter());
		assertEquals(Maps.of("a", 1L), engine.adapterState("first").get(), "the one before it is as it was");
		assertEquals(second, engine.adapterState("second").get());
		assertEquals(Map.of("second", 1L), engine.getVenueState().adapterVersions());

		EmbeddedVenue.migrate(engine, List.of(new Versioned("first", 1), new Versioned("second", 1)));
		assertEquals(Maps.of("a", 1L, "step", 1L), engine.adapterState("first").get());
		assertEquals(second, engine.adapterState("second").get(), "a step runs once");
	}

	@Test
	void aStepThatFailsStopsTheMigrationOfEveryAdapter() {
		Engine engine = venue();
		engine.adapterState("first").set(Maps.of("a", 1L));
		engine.adapterState("second").set(Strings.create("not a shape it knows"));
		assertThrows(IllegalStateException.class,
			() -> EmbeddedVenue.migrate(engine, List.of(new Versioned("first", 1), new Versioned("second", 1))));
		assertEquals(Maps.of("a", 1L), engine.adapterState("first").get());
		assertEquals(Map.of(), engine.getVenueState().adapterVersions());
	}

	@Test
	void aNewcomerLeavesAnInstanceWhoseAdapterStateItCannotRead() throws Exception {
		Takeover.Instance running = new Takeover.Instance("Tau", "1.1.0", VENUE, "temp", 1, 5, Map.of("room", 2L, "other", 9L));
		running.requireReadableBy(5, Map.of("room", 2L, "treasury", 0L));
		assertThrows(Takeover.Refused.class, () -> running.requireReadableBy(5, Map.of("room", 1L)));
		assertTrue(EmbeddedVenue.stateVersions().keySet().containsAll(STATES.keySet()), "this build's side of the question");
	}

	/** An adapter whose state has {@code version} steps, each logging itself. */
	private static final class Versioned extends AAdapter {
		private final String name;
		private final int version;

		Versioned(String name, int version) {
			this.name = name;
			this.version = version;
		}

		@Override
		public List<MigrationStep> stateSteps() {
			List<MigrationStep> steps = new ArrayList<>();
			for (long v = 1; v <= version; v++) {
				CVMLong to = CVMLong.create(v);
				steps.add(state -> {
					AMap<AString, ACell> map = RT.ensureMap(state);
					if (map == null) throw new IllegalStateException(name + " doesn't know this shape");
					return map.assoc(Strings.create("step"), to);
				});
			}
			return steps;
		}

		@Override
		public String getName() {
			return name;
		}

		@Override
		public String getDescription() {
			return "A versioned adapter for a test";
		}

		@Override
		public CompletableFuture<ACell> invokeFuture(RequestContext ctx, AMap<AString, ACell> meta, ACell input) {
			return CompletableFuture.completedFuture(null);
		}
	}

	// ------------------------------------------------------------------
	// Plumbing
	// ------------------------------------------------------------------

	private static final WebGateway.Caller CHAT = new WebGateway.Caller(ADA.toString(), "helper", "0xabcd", false, false);

	/** A venue in memory with Ada on it, prepared and not started, whose time is {@link #T}. */
	private Engine venue() {
		try {
			var host = LatticeHost.create(new MemoryStore());
			CoviaApplication application = host.addApplication(new CoviaApplication(host, DrivenClock.at(Instant.ofEpochMilli(T))));
			opened.add(application);
			Engine engine = application.mount(KEY, Maps.empty()).prepare();
			engine.getVenueState().users().ensure(ADA);
			return engine;
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	/** Tau's own adapters, which {@link EmbeddedVenue#adapters} lists with Covia's modules. */
	private static List<AAdapter> ours(TauAdapter tau) {
		return EmbeddedVenue.adapters(tau).stream().filter(a -> STATES.containsKey(a.getName())).toList();
	}

	private static <T extends AAdapter> T find(List<AAdapter> adapters, Class<T> type) {
		return adapters.stream().filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
	}

	/**
	 * The first place {@code whole} does not hold what {@code part} does, or
	 * null when it holds all of it. It may hold more: what a version added, an
	 * older store brought forward does not have.
	 */
	private static String missing(String at, ACell part, ACell whole) {
		if (part instanceof AMap<?, ?> p && whole instanceof AMap<?, ?> w) {
			for (var e : p.entrySet()) {
				String below = at + "/" + e.getKey();
				ACell there = RT.getIn(w, e.getKey());
				String gone = (there == null) ? below : missing(below, e.getValue(), there);
				if (gone != null) return gone;
			}
			return null;
		}
		if (part instanceof AVector<?> p && whole instanceof AVector<?> w && p.count() == w.count()) {
			for (long i = 0; i < p.count(); i++) {
				String gone = missing(at + "/" + i, p.get(i), w.get(i));
				if (gone != null) return gone;
			}
			return null;
		}
		return part.equals(whole) ? null : at;
	}

	/** {@code state} with the token Ada keeps as {@code sealed}, which no literal can be, where it keeps one. */
	private static ACell withToken(ACell state, ACell sealed) {
		ACell[] at = { Strings.create("users"), ADA, Strings.create("tokens"), Strings.create("linear-token") };
		return (RT.getIn(state, at) == null) ? state : RT.assocIn(state, sealed, at);
	}

	private static ACell newest(String name) {
		List<ACell> states = STATES.get(name);
		return states.get(states.size() - 1);
	}

	private static ACell run(AAdapter adapter, RequestContext ctx, String op, ACell input) {
		ACell meta = Maps.of("operation", Maps.of("adapter", adapter.getName() + ":" + op));
		return adapter.invokeFuture(ctx, RT.ensureMap(meta), input).orTimeout(10, TimeUnit.SECONDS).join();
	}

	private static long number(ACell from, String key) {
		return RT.ensureLong(RT.getIn(from, key)).longValue();
	}

	private static McpServer server() {
		return new McpServer("linear", "Linear", "https://mcp.linear.app/mcp", "linear-token", "Linear MCP", "2.1",
			List.of(new McpServer.Tool("create_issue", "Create issue", "Makes an issue", false, false, true, true,
				Maps.of("type", "object"))), true, T);
	}
}
