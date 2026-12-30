package tau;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import tau.chat.ChatSession;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import covia.adapter.MCPAdapter;
import covia.adapter.token.AccessToken;
import covia.adapter.token.AccessTokens;
import covia.adapter.token.TokenAdapter;
import covia.adapter.token.TokenAdapter.Issued;
import covia.api.Fields;
import covia.exception.NotFoundException;
import covia.grid.Principals;
import covia.venue.Engine;
import covia.venue.RequestContext;

/** The owner's named tokens, worked on in-process against a real venue that keeps keys. */
class TokensTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@Test
	void aTokenIsTheOwnersAndItsKeyIsKeptRotatedAndRevoked() {
		AString owner = owner("tokens-lifecycle");
		Tokens tokens = new Tokens(engine(), owner);
		Issued issued = tokens.create("claude-code", TokenPreset.READ_ONLY.scope("Tau"));
		AccessToken token = issued.token();
		assertEquals(owner, token.issuer(), "a token the owner makes is issued as the owner");
		java.util.Set<AString> expectedPoints = (TokenAdapter.accessPoint(engine(), Tokens.A2A_ACCESS_POINT) != null)
			? java.util.Set.of(MCPAdapter.ACCESS_POINT, Tokens.A2A_ACCESS_POINT)
			: java.util.Set.of(MCPAdapter.ACCESS_POINT);
		assertEquals(expectedPoints, token.accessPoints(), "accepted at MCP (and A2A when supported)");
		assertNull(token.expires(), "a named token lasts until revoked");
		assertEquals(List.of("claude-code"), names(tokens.list()));
		assertEquals(issued.bearer(), tokens.key("claude-code"), "the venue keeps the key to show again");
		assertEquals(owner, resolves(issued.bearer()));

		Issued rotated = tokens.newKey("claude-code");
		assertNotEquals(issued.bearer(), rotated.bearer());
		assertEquals(rotated.bearer(), tokens.key("claude-code"));
		assertNull(store().lookup(issued.bearer()), "a new key retires the old one");
		assertEquals(owner, resolves(rotated.bearer()));

		tokens.revoke("claude-code");
		assertTrue(tokens.list().isEmpty());
		assertNull(store().lookup(rotated.bearer()), "a revoked token's key stops working");
		assertThrows(NotFoundException.class, () -> tokens.key("claude-code"));
	}

	@Test
	void aTokenGivenALifetimeExpiresThenAndStillWorksBefore() {
		AString owner = owner("tokens-lifetime");
		Tokens tokens = new Tokens(engine(), owner);
		long before = System.currentTimeMillis();
		Issued issued = tokens.create("thirty-days", TokenPreset.READ_ONLY.scope("Tau"), Tokens.DEFAULT_LIFETIME_SECONDS);
		long after = System.currentTimeMillis();
		Long expires = issued.token().expires();
		assertNotNull(expires, "a lifetime sets an expiry");
		assertTrue(expires >= before + Tokens.DEFAULT_LIFETIME_SECONDS * 1000
			&& expires <= after + Tokens.DEFAULT_LIFETIME_SECONDS * 1000, "thirty days from when it was made");
		var reference = store().lookup(issued.bearer());
		assertNotNull(store().resolve(reference, expires - 1), "it works until then");
		assertNull(store().resolve(reference, expires), "and stops at its expiry");
		var row = new tau.ui.settings.AccessPanel.Row("thirty-days", "", 0, "you", false, expires);
		assertFalse(row.expired(expires - 1));
		assertTrue(row.expired(expires), "the list calls it expired when the venue stops its key");
		assertThrows(IllegalArgumentException.class,
			() -> tokens.create("never-lives", TokenPreset.READ_ONLY.scope("Tau"), 0L));
		tokens.revoke("thirty-days");
	}

	@Test
	void collaborateRequiresAnIdAndCannotMistakeALegacyGrantForOneRoom() {
		for (String invalid : List.of("", "*", "docs/other", "Two Rooms")) {
			assertThrows(IllegalArgumentException.class, () -> TokenPreset.COLLABORATE.scope(invalid));
		}
		Tokens.Scope single = TokenPreset.COLLABORATE.scope("b".repeat(32));
		assertEquals("b".repeat(32), TokenPreset.collaborationRoom(single));
		var rooms = Strings.create("x/social/room");
		Tokens.Scope wide = new Tokens.Scope(single.tools(), Vectors.of(
			convex.auth.ucan.Capability.create(rooms, convex.auth.ucan.Capability.CRUD_READ),
			convex.auth.ucan.Capability.create(rooms, tau.rooms.Rooms.POST)));
		assertNull(TokenPreset.matching(wide, "Tau"));
		assertNull(TokenPreset.matching(new Tokens.Scope(single.tools(), Vectors.empty()), "Tau"));
	}

	@Test
	void aNewKeyStartsTheTokensLifetimeAgainExpiredOrNot() {
		AString owner = owner("tokens-renew");
		Tokens tokens = new Tokens(engine(), owner);
		long day = 24L * 3600 * 1000, week = 7 * day;
		Tokens.Scope scope = TokenPreset.COLLABORATE.scope("c".repeat(32));
		var started = store().lookup(tokens.create("weekly", scope, week / 1000).bearer());
		assertAWeekFromNow(tokens, "weekly");
		assertNull(store().resolve(started, now()), "work the old key started stops, as for a revoked token");

		// Made eight days ago, as the store would hold it a day after it expired.
		long then = System.currentTimeMillis() - 8 * day;
		store().update(owner, Strings.create("weekly"), record -> record
			.assoc(Fields.CREATED, CVMLong.create(then)).assoc(Fields.EXPIRES, CVMLong.create(then + week)));
		Issued renewed = assertAWeekFromNow(tokens, "weekly");
		assertNotNull(store().resolve(store().lookup(renewed.bearer()), now()), "its new key works");
		assertEquals(scope, Tokens.scope(renewed.token()), "with the tools and caps it had");
		assertAWeekFromNow(tokens, "weekly"); // and a week again, however often

		tokens.create("standing", scope);
		assertNull(tokens.newKey("standing").token().expires(), "one made until revoked stays so");
	}

	/** Which tokens reach rooms is what a room would let them do, however their caps say it. */
	@Test
	void theTokensThatReachRoomsAreThoseARoomWouldLetIn() {
		AString owner = owner("tokens-rooms");
		Tokens tokens = new Tokens(engine(), owner);
		tokens.create("full", TokenPreset.UNRESTRICTED.scope("Tau"));
		tokens.create("collaborate", TokenPreset.COLLABORATE.scope("d".repeat(32)));
		tokens.create("all-of-x", reading("x/"));
		tokens.create("one-room", reading("x/social/room/" + "d".repeat(32)));
		tokens.create("workspace", reading("w/"));
		tokens.create("ended", TokenPreset.COLLABORATE.scope("d".repeat(32)), 60L);
		store().update(owner, Strings.create("ended"), record -> record.assoc(Fields.EXPIRES, CVMLong.create(now() - 1)));

		java.util.Set<String> every = java.util.Set.of("full", "all-of-x");
		assertEquals(every, java.util.Set.copyOf(tokens.reachingEveryRoom()));
		assertEquals(every, java.util.Set.copyOf(tokens.reachingRoom(room(owner, "two", false))));
		assertEquals(java.util.Set.of("full", "collaborate", "all-of-x", "one-room"),
			java.util.Set.copyOf(tokens.reachingRoom(room(owner, "d".repeat(32), false))));
		assertEquals(List.of(), tokens.reachingRoom(room(owner("tokens-rooms-other"), "d".repeat(32), false)), "nobody else's rooms");
	}

	private static tau.rooms.Rooms.Room room(AString owner, String name, boolean open) {
		return new tau.rooms.Rooms.Room(name, name, owner.toString(), null, open, open, 0, 0);
	}

	/** A room opens on a venue without tokens too, so asking which reach it answers none. */
	@Test
	void aVenueWithTokensTurnedOffHasNoneToReachARoom(@org.junit.jupiter.api.io.TempDir java.nio.file.Path home) throws Exception {
		var config = SharedVenue.config(home);
		var adapters = convex.core.lang.RT.ensureMap(config.get(covia.venue.Config.ADAPTERS));
		try (EmbeddedVenue venue = EmbeddedVenue.launch(config.assoc(covia.venue.Config.ADAPTERS,
				adapters.assoc(Strings.create(TokenAdapter.NAME), Maps.of("enabled", false))))) {
			AString owner = Strings.create(Identity.of("tokens-off").userDID(venue.did()));
			assertEquals(List.of(), new Tokens(venue.engine(), owner).reachingRoom(room(owner, "d".repeat(32), true)));
		}
	}

	private static Tokens.Scope reading(String path) {
		return new Tokens.Scope(Vectors.empty(), Vectors.of(convex.auth.ucan.Capability.create(Strings.create(path), convex.auth.ucan.Capability.CRUD_READ)));
	}

	@Test
	void aTokenAcceptedBeyondMcpIsNotMadeAgain() {
		AString owner = owner("tokens-beyond");
		Tokens tokens = new Tokens(engine(), owner);
		TokenAdapter adapter = (TokenAdapter) engine().getAdapter(TokenAdapter.NAME);
		var access = Maps.of(MCPAdapter.ACCESS_POINT, Maps.of(Fields.TOOLS, Vectors.empty()), "test", Maps.empty());
		String bearer = adapter.create(RequestContext.of(owner), Strings.create("wide"), access, null, null,
			adapter.administration()).bearer();
		assertThrows(IllegalStateException.class, () -> tokens.newKey("wide"));
		assertEquals(bearer, tokens.key("wide"), "left as it was");
		assertThrows(NotFoundException.class, () -> tokens.newKey("never-made"));
	}

	@Test
	void aTokenAnAgentMadeIsNotMadeAgainAsTheOwners() throws Exception {
		AString owner = owner("tokens-agent-made");
		new ChatSession(shared.venue().clientAs(owner.toString()), new AppConfig.Chat("maker", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "You are a test assistant."), "Maker").ensureAgent();
		// A new main assistant gets the scoped set, which can't administer tokens
		// directly; this agent stands for one given Unrestricted.
		Tau.setAgentCaps(shared.venue().clientAs(owner.toString()), "maker", true);
		RequestContext agent = engine().context(owner, Principals.agentDID(owner, Strings.create("maker")));
		TokenAdapter adapter = (TokenAdapter) engine().getAdapter(TokenAdapter.NAME);
		String bearer = adapter.create(agent, Strings.create("agents"), Tokens.access(TokenPreset.READ_ONLY.scope("maker")),
			null, null, adapter.administration()).bearer();
		Tokens tokens = new Tokens(engine(), owner);
		assertThrows(IllegalStateException.class, () -> tokens.newKey("agents"));
		assertNotNull(store().lookup(bearer), "left as the agent made it");
	}

	/** Gives token {@code name} a new key, and checks it now lasts a week from then. */
	private static Issued assertAWeekFromNow(Tokens tokens, String name) {
		long week = 7L * 24 * 3600 * 1000;
		long before = System.currentTimeMillis();
		Issued issued = tokens.newKey(name);
		long after = System.currentTimeMillis();
		Long expires = issued.token().expires();
		assertTrue(expires != null && expires >= before + week && expires <= after + week,
			() -> name + " lasts a week from its new key, not until " + expires);
		return issued;
	}

	@Test
	void everyPresetMakesATokenWithinTheOwnersAuthority() {
		AString owner = owner("tokens-presets");
		Tokens tokens = new Tokens(engine(), owner);
		for (TokenPreset preset : TokenPreset.values()) {
			String name = preset.name().toLowerCase().replace('_', '-');
			Tokens.Scope scope = preset.scope(preset == TokenPreset.COLLABORATE ? "e".repeat(32) : "Tau");
			AccessToken token = tokens.create(name, scope).token();
			assertEquals(scope, Tokens.scope(token), preset + " reads back as it was made");
			assertEquals(preset, TokenPreset.matching(Tokens.scope(token), "Tau"), "the list names its preset");
		}
		assertEquals(TokenPreset.values().length, tokens.list().size());
	}

	@Test
	void anAssistantRevokesTheOwnersTokenOnceGrantedAndApproved() throws Exception {
		AString owner = owner("tokens-assistant");
		new ChatSession(shared.venue().clientAs(owner.toString()), new AppConfig.Chat("helper", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "You are a test assistant."), "Helper").ensureAgent();
		Tokens tokens = new Tokens(engine(), owner);
		String bearer = tokens.create("tool", TokenPreset.READ_ONLY.scope("helper")).bearer();
		RequestContext assistant = engine().context(owner, Principals.agentDID(owner, Strings.create("helper")));
		assertThrows(java.util.concurrent.ExecutionException.class, () -> engine().jobs().invokeInternal("v/ops/token/delete",
			Maps.of(Fields.NAME, "tool"), assistant).get(30, TimeUnit.SECONDS), "not in the standard set");
		engine().jobs().invokeInternal("v/ops/agent/update", Maps.of("agentId", "helper", "config", Maps.of("caps",
			tau.model.AgentPermissions.ASSISTANT.conj(Maps.of("with", "x/token", "can", "admin/token",
				"nb", Maps.of("gate", tau.model.AgentPermissions.GATE))))), RequestContext.of(owner)).get(30, TimeUnit.SECONDS);
		// Granted under the gate, its delete asks the owner first; approved, the same call goes ahead.
		java.util.concurrent.CompletableFuture<convex.core.data.ACell> revoke = engine().jobs()
			.invokeInternal("v/ops/token/delete", Maps.of(Fields.NAME, "tool"), assistant);
		Inbox.Request card = null;
		long until = System.currentTimeMillis() + 10_000;
		while (card == null && System.currentTimeMillis() < until) {
			card = Inbox.parse(shared.venue().inbox(owner.toString()), owner.toString()).stream()
				.filter(Inbox.Request::open).findFirst().orElse(null);
		}
		assertNotNull(card, "the revoke waits for the owner");
		assertFalse(tokens.list().isEmpty(), "nothing is revoked while it waits");
		Inbox.answer(shared.venue().clientAs(owner.toString()), card.id(),
			new Inbox.Answer(java.util.Map.of("ok", true), java.util.Map.of(), java.util.List.of(), null));
		try {
			revoke.get(30, TimeUnit.SECONDS);
		} catch (java.util.concurrent.ExecutionException waitedOut) {
			// The call stopped waiting before the answer came (other classes shorten the gate's
			// wait): once the card is answered, the same call goes ahead.
			var answered = card.id();
			long by = System.currentTimeMillis() + 10_000;
			while (System.currentTimeMillis() < by && Inbox.parse(shared.venue().inbox(owner.toString()), owner.toString())
				.stream().anyMatch(r -> r.open() && r.id().equals(answered))) {
				Thread.onSpinWait();
			}
			engine().jobs().invokeInternal("v/ops/token/delete", Maps.of(Fields.NAME, "tool"), assistant).get(30, TimeUnit.SECONDS);
		}
		assertTrue(tokens.list().isEmpty(), "the revoke deletes the owner's token");
		assertNull(store().lookup(bearer));
	}

	@Test
	void aCustomScopeMatchesNoPreset() {
		Tokens tokens = new Tokens(engine(), owner("tokens-custom"));
		Tokens.Scope custom = new Tokens.Scope(Vectors.of(Strings.create("v/ops/covia/read")), Strings.create("unrestricted"));
		AccessToken token = tokens.create("custom", custom).token();
		assertEquals(custom.tools(), Tokens.scope(token).tools());
		assertNull(TokenPreset.matching(Tokens.scope(token), "Tau"));
		assertNull(TokenPreset.matching(TokenPreset.ASK_ASSISTANT.scope("Tau"), "Another"),
			"asking the assistant names the chat agent");
	}

	/** The namespace a key resolves to, or null when no token stands for it. */
	private static AString resolves(String bearer) {
		var reference = store().lookup(bearer);
		return (reference == null) ? null : RT.ensureString(reference.get(Fields.OWNER));
	}

	private static List<String> names(List<AccessToken> tokens) {
		return tokens.stream().map(t -> t.name().toString()).toList();
	}

	private static AccessTokens store() {
		return ((TokenAdapter) engine().getAdapter(TokenAdapter.NAME)).tokens();
	}

	/** The venue's clock, which judges expiry. */
	private static long now() {
		return engine().currentTimestamp().longValue();
	}

	private static Engine engine() {
		return shared.venue().engine();
	}

	private static AString owner(String name) {
		AString did = Strings.create(Identity.of(name).userDID(shared.venue().did()));
		engine().getVenueState().users().ensure(did.toString());
		return did;
	}
}
