package tau;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import tau.vault.Vault;

/** What changing the passphrase does around the vault: the stored one, the backups, and what was typed. */
@Execution(ExecutionMode.CONCURRENT)
class PassphraseChangeTest {

	private static final String SEED = "5e".repeat(32);
	private static final String OLD = "the old passphrase", NEW = "a new passphrase";

	@TempDir
	Path account;

	private Path home;

	private Tau app;
	private Vault vault;

	@BeforeEach
	void anUnlockedInstallThatRemembersItsPassphrase() throws Exception {
		home = Files.createDirectories(account.resolve(".tau"));
		Path file = home.resolve("config.json");
		app = new Tau(AppConfig.load(file), file, Prefs.load(home));
		vault = Vault.open(home, OLD.toCharArray());
		vault.storeSeed(SEED);
		RememberedPassphrase.store(home, OLD.toCharArray());
		app.setUnlockWithoutAsking(true);
	}

	@Test
	void theStoredPassphraseIsForgottenAndOldBackupsAreCounted() throws Exception {
		Files.createDirectories(Backups.dir(home).resolve("20261201-120000-manual"));
		Path older = Files.createDirectories(home.resolveSibling(".brightside-before-tau"));
		Files.writeString(older.resolve(Vault.IDENTITY_FILE), "an older install's");
		char[] current = OLD.toCharArray(), next = NEW.toCharArray();

		Tau.PassphraseChange done = app.changePassphrase(vault, SEED, current, next);

		assertEquals(new Tau.PassphraseChange(true, false, 1, List.of(older)), done);
		assertFalse(app.hasRememberedPassphrase());
		assertFalse(app.unlockWithoutAsking(), "unlocking without asking is something to opt back into");
		assertEquals(SEED, Vault.open(home, NEW.toCharArray()).seedHex());
		assertArrayEquals(new char[current.length], current, "wiped");
		assertArrayEquals(new char[next.length], next, "wiped");
	}

	@Test
	void aChangeThatIsRefusedLeavesEverythingAsItWas() throws Exception {
		char[] wrong = "not the passphrase".toCharArray();
		assertThrows(Vault.WrongPassphrase.class, () -> app.changePassphrase(vault, SEED, wrong, NEW.toCharArray()));
		assertThrows(IOException.class, () -> app.changePassphrase(vault, SEED, OLD.toCharArray(), "short".toCharArray()));
		assertThrows(IOException.class, () -> app.changePassphrase(null, null, OLD.toCharArray(), NEW.toCharArray()),
			"not while Tau is locked");

		assertArrayEquals(new char[wrong.length], wrong, "wiped");
		assertTrue(app.unlockWithoutAsking());
		assertArrayEquals(OLD.toCharArray(), RememberedPassphrase.load(home), "the stored one still works, so it stays");
		assertEquals(SEED, Vault.open(home, OLD.toCharArray()).seedHex());
	}
}
