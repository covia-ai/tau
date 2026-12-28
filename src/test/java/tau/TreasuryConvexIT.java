package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;

import convex.api.Convex;
import convex.core.Result;
import convex.core.crypto.AKeyPair;
import convex.core.cvm.Address;
import convex.core.cvm.Keywords;
import convex.core.cvm.Migrations;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Keyword;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.init.Init;
import convex.core.lang.RT;
import convex.peer.API;
import convex.peer.Server;
import covia.venue.RequestContext;

/**
 * The treasury paying over Convex on a local network of one peer: an account
 * whose key is in Njord's treasury, a budget within the owner's limit, and a
 * payment that reaches the recipient and the ledger. A payment the network
 * refuses gives the budget its draw back; one without a clear answer stays
 * drawn.
 */
class TreasuryConvexIT {

	private static final long TIMEOUT_SECONDS = 30;
	private static final String KEY = "TREASURY_CONVEX_KEY";
	private static final long FLOAT = 1_000_000_000L;

	@TempDir
	static Path home;

	private static EmbeddedVenue venue;
	private static Server peer;
	private static String endpoint;
	private static Convex genesis;
	private static RequestContext asVenue;
	private static Address account;

	@BeforeAll
	static void boot() throws Exception {
		AKeyPair genesisKey = AKeyPair.generate();
		HashMap<Keyword, Object> network = new HashMap<>();
		network.put(Keywords.KEYPAIR, genesisKey);
		network.put(Keywords.STATE, Migrations.applyAll(Init.createState(List.of(genesisKey.getAccountKey()))));
		network.put(Keywords.PORT, 0);
		peer = API.launchPeer(network);
		endpoint = "localhost:" + peer.getPort();
		genesis = Convex.connect(endpoint);
		genesis.setAddress(Init.GENESIS_ADDRESS);
		genesis.setKeyPair(genesisKey);

		// Another peer on this computer is allowed, so an account can name one that isn't there, or hangs up.
		ACell config = RT.assocIn(SharedVenue.config(home), Maps.of("peer", endpoint, "anyPeer", true),
			Strings.create("adapters"), Strings.create("convex"));
		config = RT.assocIn(config, Vectors.of("localhost"), Strings.create("adapters"), Strings.create("http"),
			Strings.create("allowedHosts"));
		venue = EmbeddedVenue.launch(RT.castMap(config));
		asVenue = venue.engine().venueContext();
		Gods.ensureAll(venue, SharedVenue.GOD_LLM);
		// A key in Njord's treasury, made as he would make it, for an account the test funds.
		RequestContext njord = GodContexts.of(venue, Njord.AGENT_ID);
		ACell made = venue.engine().jobs().invokeOperation(Njord.OP_RUN, Maps.of("operation", "v/ops/convex/generate-key",
			"user", Njord.TREASURY, "input", Maps.of("name", KEY, "overwrite", true), "reason", "A key for the test treasury."),
			njord).future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		AString accountKey = RT.ensureString(RT.getIn(made, "accountKey"));
		account = fromGenesis("(let [a (create-account 0x" + accountKey + ")] (transfer a " + FLOAT + ") a)");

		run("account-add", Maps.of("id", "convex-main", "rail", "convex", "network", "convex:local", "peer", endpoint,
			"address", account.toString(), "credential", "s/" + KEY, "custody", Njord.treasury(venue.did())));
		run("limit-set", Maps.of("account", "convex-main", "limit", 2 * FLOAT));
	}

	@AfterAll
	static void close() {
		if (venue != null) venue.close();
		if (genesis != null) genesis.close();
		if (peer != null) peer.close();
	}

	@Test
	void aPaymentReachesTheRecipientAndTheLedger() throws Exception {
		run("budget-create", Maps.of("id", "hosting", "account", "convex-main", "amount", 5_000L));
		Address payee = fromGenesis("(create-account 0x" + AKeyPair.generate().getAccountKey().toHexString() + ")");

		ACell line = run("pay", Maps.of("budget", "hosting", "recipient", payee.toString(), "amount", 1_234L,
			"reason", "Hosting, as the owner agreed."));
		assertEquals(Strings.create("paid"), RT.getIn(line, "status"), String.valueOf(line));
		Result held = genesis.query("(balance " + payee + ")").get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		assertEquals(1_234L, RT.ensureLong(held.getValue()).longValue(), "the payee has it");

		ACell main = RT.ensureVector(RT.getIn(run("account-list", Maps.empty()), "accounts")).stream()
			.filter(a -> Strings.create("convex-main").equals(RT.getIn(a, "id"))).findFirst().orElseThrow();
		assertEquals(Strings.create("convex:local/slip44:864"), RT.getIn(main, "currency"), "spent in CVM");
		assertNotNull(RT.getIn(main, "balance"), "the rail reads the balance: " + main);
	}

	@Test
	void aPaymentTheNetworkRefusesReturnsItsDraw() throws Exception {
		run("budget-create", Maps.of("id", "too-much", "account", "convex-main", "amount", 2 * FLOAT - 10_000L));
		Address payee = fromGenesis("(create-account 0x" + AKeyPair.generate().getAccountKey().toHexString() + ")");
		assertThrows(ExecutionException.class, () -> run("pay", Maps.of("budget", "too-much",
			"recipient", payee.toString(), "amount", FLOAT + 1, "reason", "More than the account holds.")));
		assertEquals(Strings.create("not-paid"), RT.getIn(lastPayment("too-much"), "status"));
		assertEquals(0L, drawn("convex-main", "too-much"), "the budget has it back");
	}

	@Test
	void aPaymentWithoutAClearAnswerStaysDrawn() throws Exception {
		// A peer that takes the connection and hangs up once something is sent may have passed it on.
		AtomicBoolean heard = new AtomicBoolean();
		try (ServerSocket hangsUp = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
			Thread.ofVirtual().start(() -> {
				while (!hangsUp.isClosed()) {
					try (Socket s = hangsUp.accept()) {
						if (s.getInputStream().read() >= 0) heard.set(true);
					} catch (IOException e) {
						// closed: the loop ends
					}
				}
			});
			payFrom("convex-hangs-up", "localhost:" + hangsUp.getLocalPort(), "stranded");
		}
		assertTrue(heard.get(), "something was sent");
		assertEquals(Strings.create("unknown"), RT.getIn(lastPayment("stranded"), "status"));
		assertEquals(1_000L, drawn("convex-hangs-up", "stranded"), "it stays drawn until someone finds out");
	}

	@Test
	void aPaymentThatNeverReachedItsPeerReturnsItsDraw() throws Exception {
		payFrom("convex-unreachable", "localhost:" + ClosedPorts.closed(), "unsent");
		assertEquals(Strings.create("not-paid"), RT.getIn(lastPayment("unsent"), "status"));
		assertEquals(0L, drawn("convex-unreachable", "unsent"), "nothing was sent, so the budget has it back");
	}

	/** Tries a payment of 1,000 from {@code budget}, on an account at {@code peer}, which fails. */
	private static void payFrom(String id, String peer, String budget) throws Exception {
		run("account-add", Maps.of("id", id, "rail", "convex", "network", "convex:local", "peer", peer,
			"address", account.toString(), "credential", "s/" + KEY, "custody", Njord.treasury(venue.did())));
		run("limit-set", Maps.of("account", id, "limit", 10_000L));
		run("budget-create", Maps.of("id", budget, "account", id, "amount", 5_000L));
		assertThrows(ExecutionException.class, () -> run("pay", Maps.of("budget", budget,
			"recipient", account.toString(), "amount", 1_000L, "reason", "To a peer that does not answer.")));
	}

	private static ACell lastPayment(String budget) throws Exception {
		var payments = RT.ensureVector(RT.getIn(run("ledger", Maps.of("budget", budget)), "payments"));
		return payments.get(payments.count() - 1);
	}

	private static long drawn(String account, String budget) throws Exception {
		ACell found = RT.ensureVector(RT.getIn(run("budget-list", Maps.of("account", account)), "budgets")).stream()
			.filter(b -> Strings.create(budget).equals(RT.getIn(b, "id"))).findFirst().orElseThrow();
		return RT.ensureLong(RT.getIn(found, "drawn")).longValue();
	}

	private static ACell run(String op, AMap<AString, ACell> input) throws Exception {
		return venue.engine().jobs().invokeOperation("v/ops/treasury/" + op, input, asVenue).future()
			.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
	}

	private static Address fromGenesis(String source) throws Exception {
		Result result = genesis.transact(source).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		assertFalse(result.isError(), String.valueOf(result));
		return RT.ensureAddress(result.getValue());
	}
}
