package tau;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import convex.etch.EtchStore;
import covia.venue.Config;
import tau.vault.Vault;

/** Recovery, setup tried again, and whose store it is: what Tau does around the vault to let an owner back in, and nobody else. */
@Execution(ExecutionMode.CONCURRENT)
class GettingBackInTest {

	private static final String SEED = "5e".repeat(32), OTHER = "7f".repeat(32);
	private static final String OLD = "the old passphrase", NEW = "a new passphrase";

	@TempDir
	Path account;

	private Path home;
	private Tau app;
	private OlderFolder older;

	@BeforeEach
	void aFreshAccount() throws Exception {
		home = Files.createDirectories(account.resolve(".tau"));
		older = new OlderFolder(account.resolve(".brightside"), home);
		app = tau();
	}

	private Tau tau() throws Exception {
		Path file = home.resolve("config.json");
		if (!Files.exists(file)) {
			Files.writeString(file, "{\"venue\": {\"store\": \"" + home.resolve("venue.etch").toString().replace('\\', '/') + "\"}}");
		}
		return new Tau(AppConfig.load(file), file, Prefs.load(home));
	}

	/** An install set up with {@link #SEED} under {@link #OLD}, which it remembers, its store there and closed. */
	private void setUp() throws Exception {
		Vault.open(home, OLD.toCharArray()).storeSeed(SEED);
		store(SEED);
		RememberedPassphrase.store(home, OLD.toCharArray());
		ToolToken.USER.write(home, "a.made-up.token");
		ToolToken.OPERATOR.write(home, "another.made-up.token");
		Tau.mirrorKeepToolToken(Prefs.load(home), true);
		app = tau();
	}

	private boolean toolLoginsKept() {
		return Files.exists(ToolToken.USER.file(home)) && Files.exists(ToolToken.OPERATOR.file(home))
			&& Prefs.load(home).getBool(McpStartup.KEEP_TOOL_TOKEN_PREF, false);
	}

	private void store(String seed) throws Exception {
		var venue = AppConfig.load(home.resolve("config.json")).venueConfig();
		EtchStore.create(home.resolve("venue.etch").toFile(), new Config(Vault.secure(venue, seed)).getEtchConfig()).close();
		assertTrue(Vault.hasStore(venue), "the store Tau would open");
	}

	private byte[] identity() throws IOException {
		return Files.readAllBytes(home.resolve(Vault.IDENTITY_FILE));
	}

	private boolean opens(String passphrase) throws IOException {
		try {
			return Vault.unlock(home, passphrase.toCharArray()).seedHex().equals(SEED);
		} catch (Vault.WrongPassphrase e) {
			return false;
		}
	}

	@Test
	void recoveryTakesOnlyThePhraseOfThisData() throws Exception {
		setUp();
		byte[] before = identity();

		assertThrows(Vault.WrongPhrase.class, () -> app.recoverVault(null, OTHER, NEW.toCharArray()), "the store's key is another");
		assertThrows(Vault.WrongPhrase.class, () -> app.recoverVault(SEED, OTHER, NEW.toCharArray()), "the running venue is another's");

		assertArrayEquals(before, identity());
		assertTrue(app.hasRememberedPassphrase(), "it still opens the vault");
		assertTrue(toolLoginsKept());

		assertEquals(SEED, app.recoverVault(null, SEED, NEW.toCharArray()).seedHex());
		assertTrue(opens(NEW));
		assertFalse(opens(OLD));
		assertFalse(app.hasRememberedPassphrase());
		assertFalse(Files.exists(ToolToken.USER.file(home)), "the tool logins are withdrawn");
		assertFalse(Files.exists(ToolToken.OPERATOR.file(home)));
		assertFalse(Prefs.load(home).getBool(McpStartup.KEEP_TOOL_TOKEN_PREF, true));
	}

	@Test
	void recoveryNeedsNoneOfTheOldFiles() throws Exception {
		setUp();
		Path salt = home.resolve(Vault.SALT_FILE);
		Files.delete(salt);
		app.recoverVault(null, SEED, NEW.toCharArray());
		assertTrue(opens(NEW));

		Files.write(salt, new byte[] { 1, 2, 3 });
		Files.write(home.resolve(Vault.IDENTITY_FILE), new byte[5]);
		app.recoverVault(null, SEED, OLD.toCharArray());
		assertTrue(opens(OLD));
	}

	@Test
	void aRecoveryThatCannotSaveForgetsNothing() throws Exception {
		setUp();
		Path identity = home.resolve(Vault.IDENTITY_FILE);
		Files.delete(identity);
		Files.createDirectories(identity.resolve("in the way")); // stands for a disk that refuses the save
		Files.writeString(home.resolve(Vault.KEYS_FILE), "an older install's");

		assertThrows(IOException.class, () -> app.recoverVault(null, SEED, NEW.toCharArray()));

		assertTrue(app.hasRememberedPassphrase());
		assertTrue(toolLoginsKept());
		assertTrue(Files.exists(home.resolve(Vault.KEYS_FILE)));
	}

	@Test
	void setupTriedAgainTakesThePassphraseChosenLast() throws Exception {
		app.setUpVault(SEED, OLD.toCharArray(), older); // and then the venue failed to start
		app.setUpVault(SEED, NEW.toCharArray(), older);
		assertTrue(opens(NEW));
		assertFalse(opens(OLD));
	}

	@Test
	void setupNeverReplacesWhatItDidNotWrite() throws Exception {
		app.setUpVault(SEED, OLD.toCharArray(), older);
		tau().recoverVault(SEED, SEED, NEW.toCharArray()); // another Tau, meanwhile
		byte[] theirs = identity();

		assertThrows(OlderFolder.NotNow.class, () -> app.setUpVault(SEED, OLD.toCharArray(), older));
		assertThrows(OlderFolder.NotNow.class, () -> tau().setUpVault(OTHER, OLD.toCharArray(), older));

		assertArrayEquals(theirs, identity());
	}

	@Test
	void setupChecksThePhraseAgainstAStoreAlreadyHere() throws Exception {
		store(SEED);
		assertThrows(Vault.WrongPhrase.class, () -> app.setUpVault(OTHER, NEW.toCharArray(), older));
		assertFalse(Vault.exists(home));

		app.setUpVault(SEED, OLD.toCharArray(), older);
		Files.delete(home.resolve("venue.etch"));
		store(OTHER);
		assertThrows(Vault.WrongPhrase.class, () -> app.setUpVault(SEED, NEW.toCharArray(), older), "on a second try too");
		assertTrue(opens(OLD));
	}

	@Test
	void aStoreKeepsItsOwnerWhateverNameIsTyped() throws Exception {
		try (EmbeddedVenue venue = EmbeddedVenue.launch(SharedVenue.config(home))) {
			String left = "{\"name\": \"Ada\", \"slug\": \"ada\", \"did\": \"%s:u:ada\"}";
			Files.writeString(home.resolve(Identity.FILE_NAME), left.formatted("did:key:z6MkAnother"));
			assertNull(Tau.ownerAtLaunch(venue, home, null), "nobody yet: another venue's owner could never be bound to this one");
			Identity typed = Identity.of("Michael");
			assertEquals(typed, Tau.ownerAtLaunch(venue, home, typed));

			Files.writeString(home.resolve(Identity.FILE_NAME), left.formatted(venue.did()));
			assertEquals("ada", Tau.ownerAtLaunch(venue, home, null).slug());

			Identity owner = Tau.ownerAtLaunch(venue, home, typed);
			assertEquals("ada", owner.slug(), "the same account");
			assertEquals("Michael", owner.name(), "called by the name typed");
			assertEquals(owner, Identity.fromCell(venue.tau().owner()), "and saved so");
		}
	}

	@Test
	void theUnlockWindowTellsADamagedFileFromAWrongPassphrase() throws Exception {
		setUp();
		String wrong = Tau.unlockProblem(assertThrows(Vault.WrongPassphrase.class, () -> Vault.unlock(home, NEW.toCharArray()).seedHex()));
		Files.delete(home.resolve(Vault.SALT_FILE));
		try (var expected = ExpectedLogs.warn(Tau.class, "Could not unlock")) {
			assertNotEquals(wrong, Tau.unlockProblem(assertThrows(Vault.FilesUnusable.class, () -> Vault.unlock(home, OLD.toCharArray()))));
		}
	}
}
