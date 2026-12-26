package tau.vault;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.util.JSON;
import convex.etch.EtchCorruptionError;
import convex.etch.EtchStore;
import covia.exception.ConfigurationException;
import covia.venue.Config;
import tau.StoreRepair;

/**
 * The encrypted vault. Two keys protect what Tau keeps on disk, and they
 * come from <em>different</em> roots on purpose:
 *
 * <ul>
 * <li>The <b>store key</b> (the Etch v3 / ChaCha20 key for {@code venue.etch}) is
 * derived from the <b>identity seed</b> — so it is reproducible from the BIP39
 * recovery phrase. Recovery therefore restores full access to the existing store,
 * not just the identity.</li>
 * <li>The <b>passphrase key</b> (Argon2id over a per-vault salt) protects only the
 * seed itself ({@code identity.enc}) and any provider API keys an older install
 * kept in {@code keys.enc}.</li>
 * </ul>
 *
 * <p>Unlocking is <em>passphrase → seed → store key → open store</em>; recovery is
 * <em>recovery phrase → seed → store key → open the same store</em>, then the seed
 * is re-encrypted under a new passphrase. The passphrase can be changed (or
 * recovered) without re-encrypting the store, because the store key never depended
 * on it. Design and threat model: {@code docs/SECURITY.md}.
 */
public final class Vault {

	/** File names under the data directory. */
	public static final String SALT_FILE = "vault.salt";
	public static final String IDENTITY_FILE = "identity.enc";
	public static final String KEYS_FILE = "keys.enc";
	/** Where {@link #renew} puts a salt that no vault can use. */
	static final String DAMAGED_SALT_FILE = "vault.salt.damaged";

	private static final int SALT_LEN = 16;
	private static final int KEY_LEN = 32;
	private static final int GCM_NONCE_LEN = 12;
	private static final int GCM_TAG_BITS = 128;
	private static final int IDENTITY_LEN = GCM_NONCE_LEN + 32 + GCM_TAG_BITS / 8; // the seed is 32 bytes

	// Domain-separation label so the store key is distinct from the raw seed.
	// Part of the encrypted-store format: renaming it would change every store key.
	private static final byte[] ETCH_LABEL = "brightside-etch-v1".getBytes(StandardCharsets.UTF_8);

	// Argon2id cost. ~64 MB / 3 passes: strong for an interactive desktop unlock.
	private static final int ARGON_MEMORY_KB = 64 * 1024;
	private static final int ARGON_ITERATIONS = 3;
	private static final int ARGON_PARALLELISM = 1;

	private static final SecureRandom RNG = new SecureRandom();

	private static final Logger log = LoggerFactory.getLogger(Vault.class);

	/** The passphrase does not open the vault: the authenticated decryption failed. */
	@SuppressWarnings("serial")
	public static final class WrongPassphrase extends IOException {
		private WrongPassphrase(Throwable cause) {
			super("could not decrypt (wrong passphrase?)", cause);
		}
	}

	/** An older install's provider keys are still in {@code keys.enc}, so the passphrase cannot change without losing them. */
	@SuppressWarnings("serial")
	public static final class KeysStillInside extends IOException {
		private KeysStillInside() {
			super(KEYS_FILE + " still holds provider keys under the current passphrase");
		}
	}

	/** {@code identity.enc} or {@code vault.salt} is missing or damaged, so no passphrase can be checked or changed. */
	@SuppressWarnings("serial")
	public static final class FilesUnusable extends IOException {
		private FilesUnusable() {
			super(IDENTITY_FILE + " or " + SALT_FILE + " is missing or damaged");
		}
	}

	/** The files a save can leave half done, settled before the vault is read. */
	private static final List<String> SAVED_FILES = List.of(SALT_FILE, IDENTITY_FILE, KEYS_FILE);

	private final Path home;
	private volatile byte[] passKey; // Argon2id(passphrase, salt): protects identity.enc and keys.enc
	private final SafeFile.Disk disk;

	private Vault(Path home, byte[] passKey, SafeFile.Disk disk) {
		this.home = home;
		this.passKey = passKey;
		this.disk = disk;
	}

	/**
	 * True once a vault has been set up in {@code home} (an encrypted identity
	 * exists). A save that a crash interrupted is settled first, so a copy set
	 * aside while saving counts as the identity it is.
	 */
	public static boolean exists(Path home) {
		try {
			settle(home);
		} catch (IOException e) {
			log.warn("Could not finish tidying the vault after an interrupted save: {}", e.toString());
			// A copy still set aside is the identity: unlocking reports the problem, onboarding would replace it.
			if (Files.exists(SafeFile.sibling(home.resolve(IDENTITY_FILE), SafeFile.ASIDE))) return true;
		}
		return Files.isRegularFile(home.resolve(IDENTITY_FILE));
	}

	/**
	 * Puts each vault file back the way its last finished save left it: a
	 * temporary file a crash left behind is removed, and a copy set aside is
	 * restored. The good copy is never the one removed.
	 */
	private static void settle(Path home) throws IOException {
		for (String name : SAVED_FILES) SafeFile.settle(home.resolve(name));
	}

	/**
	 * Derives the passphrase key, creating {@code vault.salt} only where there
	 * is no identity yet. Deriving succeeds for any passphrase — a wrong one is
	 * only detected when it fails to decrypt {@link #seedHex()}.
	 *
	 * @throws FilesUnusable when a file the identity needs is missing or
	 *         damaged: under a new salt the right passphrase would look wrong
	 */
	public static Vault open(Path home, char[] passphrase) throws IOException {
		return open(home, passphrase, SafeFile.REAL);
	}

	/** {@link #open(Path, char[])} saving through {@code disk}: a test's stand-in that fails partway. */
	static Vault open(Path home, char[] passphrase, SafeFile.Disk disk) throws IOException {
		settle(home);
		Path identity = home.resolve(IDENTITY_FILE);
		if (Files.isRegularFile(identity) && (!saltIsWhole(home) || Files.size(identity) != IDENTITY_LEN)) throw new FilesUnusable();
		return derive(home, passphrase, disk);
	}

	/**
	 * {@link #open(Path, char[])} for a vault there must already be, so nothing
	 * is made.
	 *
	 * @throws FilesUnusable when {@code identity.enc} or {@code vault.salt} is missing or damaged
	 */
	public static Vault unlock(Path home, char[] passphrase) throws IOException {
		return unlock(home, passphrase, SafeFile.REAL);
	}

	private static Vault unlock(Path home, char[] passphrase, SafeFile.Disk disk) throws IOException {
		if (!exists(home)) throw new FilesUnusable();
		return open(home, passphrase, disk);
	}

	/**
	 * A vault to {@linkplain #storeSeed store} an identity in again under
	 * {@code passphrase}, once the recovery phrase is proven to be this data's
	 * or for a new install. It needs nothing of the old envelope, so a missing
	 * salt is made anew and a damaged one is set aside.
	 */
	public static Vault renew(Path home, char[] passphrase) throws IOException {
		settle(home);
		Path salt = home.resolve(SALT_FILE);
		if (Files.exists(salt) && !saltIsWhole(home)) {
			Files.move(salt, home.resolve(DAMAGED_SALT_FILE), StandardCopyOption.REPLACE_EXISTING);
			log.warn("Set a damaged {} aside as {}", SALT_FILE, DAMAGED_SALT_FILE);
		}
		return derive(home, passphrase, SafeFile.REAL);
	}

	private static Vault derive(Path home, char[] passphrase, SafeFile.Disk disk) throws IOException {
		return new Vault(home, argon2id(passphrase, readOrCreateSalt(home, disk), KEY_LEN), disk);
	}

	private static boolean saltIsWhole(Path home) throws IOException {
		Path salt = home.resolve(SALT_FILE);
		return Files.isRegularFile(salt) && Files.size(salt) == SALT_LEN;
	}

	/** This vault, same key, saving through {@code disk}. */
	Vault savingThrough(SafeFile.Disk disk) {
		return new Vault(home, passKey, disk);
	}

	/** Encrypts and stores the 32-byte Ed25519 {@code seedHex} as {@code identity.enc}. */
	public void storeSeed(String seedHex) throws IOException {
		byte[] seed = unhex(seedHex);
		try {
			SafeFile.write(home.resolve(IDENTITY_FILE), aesGcmEncrypt(passKey, seed), disk);
		} finally {
			Arrays.fill(seed, (byte) 0);
		}
	}

	/**
	 * Changes the passphrase from {@code current}, which must open the vault,
	 * to {@code next}. {@code identity.enc} is the one file replaced, in one
	 * step ({@link SafeFile}), so a crash or a full disk at any moment leaves
	 * the old passphrase or the new one opening the vault. {@code vault.salt}
	 * is kept for that reason: a new salt would be a second file, and a crash
	 * between the two would leave neither. When this throws, the vault files
	 * are as they were.
	 *
	 * @param seedHex the identity the vault must hold, the running venue's
	 * @throws WrongPassphrase when {@code current} does not open the vault
	 * @throws FilesUnusable when a vault file is missing or damaged, which is not the passphrase's fault
	 * @throws KeysStillInside while {@code keys.enc} has keys to move out first
	 */
	public synchronized void changePassphrase(char[] current, char[] next, String seedHex) throws IOException {
		Vault old = unlock(home, current, disk);
		try {
			old.seedHex(); // a wrong passphrase stops here, before the second slow derivation
		} catch (WrongPassphrase e) {
			throw opensIdentity() ? e : new FilesUnusable();
		}
		Vault changed = open(home, next, disk);
		old.handOver(changed, seedHex);
		passKey = changed.passKey;
	}

	/** Puts the identity under {@code changed}'s key, once this vault's own is seen to open it and no provider key would be lost. */
	void handOver(Vault changed, String seedHex) throws IOException {
		if (!seedHex().equals(seedHex)) throw new IOException(IDENTITY_FILE + " holds another identity than the running one");
		// An older install's provider keys are under this passphrase, and would be lost with it.
		if (opensApiKeys()) throw new KeysStillInside();
		changed.storeSeed(seedHex);
	}

	/** Whether the key this vault was opened with still opens {@code identity.enc}: if not, the file has changed since. */
	private boolean opensIdentity() throws IOException {
		try {
			seedHex();
			return true;
		} catch (WrongPassphrase e) {
			return false;
		}
	}

	/** Whether there is a {@code keys.enc} that this passphrase opens. One it cannot open is already lost to it. */
	private boolean opensApiKeys() throws IOException {
		Path file = home.resolve(KEYS_FILE);
		if (!Files.exists(file)) return false;
		byte[] enc = Files.readAllBytes(file);
		if (enc.length <= GCM_NONCE_LEN) return false;
		try {
			Arrays.fill(aesGcmDecrypt(passKey, enc), (byte) 0);
			return true;
		} catch (WrongPassphrase e) {
			return false;
		}
	}

	/** The identity's 32-byte Ed25519 seed (hex), decrypting {@code identity.enc}. */
	public String seedHex() throws IOException {
		byte[] enc = Files.readAllBytes(home.resolve(IDENTITY_FILE));
		byte[] seed = aesGcmDecrypt(passKey, enc); // throws on a wrong passphrase (GCM tag)
		try {
			return hex(seed);
		} finally {
			Arrays.fill(seed, (byte) 0);
		}
	}

	/** The stored provider API keys (name → value), decrypting {@code keys.enc}; empty if none. */
	public Map<String, String> apiKeys() throws IOException {
		Path file = home.resolve(KEYS_FILE);
		if (!Files.isRegularFile(file)) return new LinkedHashMap<>();
		byte[] json = aesGcmDecrypt(passKey, Files.readAllBytes(file));
		Map<String, String> out = new LinkedHashMap<>();
		ACell parsed = JSON.parseJSON5(new String(json, StandardCharsets.UTF_8));
		if (parsed instanceof AMap<?, ?> map) {
			for (long i = 0; i < map.count(); i++) {
				var entry = map.entryAt(i);
				out.put(entry.getKey().toString(), entry.getValue().toString());
			}
		}
		return out;
	}

	/** Encrypts and stores a provider API key (merged with any existing ones). */
	public void storeApiKey(String name, String value) throws IOException {
		Map<String, String> keys = apiKeys();
		keys.put(name, value);
		writeKeys(keys);
	}

	/**
	 * Removes the legacy API-key file entirely. Provider keys live in the
	 * venue's encrypted secret stores; a {@code keys.enc} left by an earlier
	 * Tau is moved into them at launch, then deleted.
	 */
	public void clearApiKeys() throws IOException {
		Files.deleteIfExists(home.resolve(KEYS_FILE));
	}

	/** Forgets a stored key; nothing happens if there is none of that name. */
	public void removeApiKey(String name) throws IOException {
		Map<String, String> keys = apiKeys();
		if (keys.remove(name) == null) return;
		writeKeys(keys);
	}

	private void writeKeys(Map<String, String> keys) throws IOException {
		AMap<AString, ACell> map = Maps.empty();
		for (Map.Entry<String, String> e : keys.entrySet()) {
			map = map.assoc(Strings.create(e.getKey()), Strings.create(e.getValue()));
		}
		byte[] json = JSON.toStringPretty(map).getBytes(StandardCharsets.UTF_8);
		SafeFile.write(home.resolve(KEYS_FILE), aesGcmEncrypt(passKey, json), disk);
	}

	/**
	 * Returns {@code venueConfig} with the identity {@code seed} and Etch v3
	 * encryption injected. The Etch key is derived from the <b>seed</b> (not the
	 * passphrase), so the same seed always opens the same store — that is what lets
	 * recovery reopen it, and needs no open vault: a restart secures the config
	 * again while Tau is locked. Neither value is ever persisted; they live
	 * only in the in-memory config handed to the venue.
	 */
	public static AMap<AString, ACell> secure(AMap<AString, ACell> venueConfig, String seedHex) {
		byte[] seed = unhex(seedHex);
		String etchKeyHex;
		try {
			etchKeyHex = hex(deriveKey(seed, ETCH_LABEL));
		} finally {
			Arrays.fill(seed, (byte) 0);
		}
		AMap<AString, ACell> etch = Maps.of(
			"version", 3L,
			"cipher", "chacha20",
			"key", etchKeyHex);
		return venueConfig
			.assoc(Strings.create("seed"), Strings.create(seedHex))
			.assoc(Strings.create("etch"), etch);
	}

	/** A valid recovery phrase, but not the one this data belongs to. */
	@SuppressWarnings("serial")
	public static final class WrongPhrase extends IOException {
		public WrongPhrase(String message, Throwable cause) {
			super(message, cause);
		}
	}

	/** Whether {@code venueConfig}'s store is a file already here, for a recovered seed to be checked against. */
	public static boolean hasStore(AMap<AString, ACell> venueConfig) {
		String store = new Config(venueConfig).getStore();
		return store != null && !"temp".equals(store) && !"memory".equals(store) && Files.isRegularFile(Path.of(store));
	}

	/**
	 * Verifies that {@code seedHex} can open an existing persistent store without
	 * changing any vault credential files. Recovery uses this before replacing
	 * {@code identity.enc}; a mistyped but valid recovery phrase must not destroy
	 * the last usable encrypted identity.
	 *
	 * @throws WrongPhrase if the store belongs to another phrase
	 */
	public static void verifyStoreAccess(AMap<AString, ACell> venueConfig, String seedHex) throws IOException {
		Config secured = new Config(secure(venueConfig, seedHex));
		if (!hasStore(venueConfig)) return;
		Path storeFile = Path.of(secured.getStore());
		try (EtchStore ignored = EtchStore.create(storeFile.toFile(), secured.getEtchConfig())) {
			// Opening the authenticated Etch v3 header is the verification.
		} catch (ConfigurationException e) {
			throw new WrongPhrase("The recovery phrase does not unlock the encrypted store", e); // another key's store
		} catch (IOException | RuntimeException | EtchCorruptionError e) {
			// After a crash the key is checked first, and the launch then repairs the store.
			if (StoreRepair.isUncleanClose(e)) return;
			throw new IOException("The encrypted store could not be opened to check the recovery phrase", e);
		}
	}

	// ------------------------------------------------------------------
	// Key derivation
	// ------------------------------------------------------------------

	private static byte[] argon2id(char[] passphrase, byte[] salt, int length) {
		Argon2Parameters params = new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
			.withVersion(Argon2Parameters.ARGON2_VERSION_13)
			.withSalt(salt)
			.withMemoryAsKB(ARGON_MEMORY_KB)
			.withIterations(ARGON_ITERATIONS)
			.withParallelism(ARGON_PARALLELISM)
			.build();
		Argon2BytesGenerator generator = new Argon2BytesGenerator();
		generator.init(params);
		byte[] out = new byte[length];
		generator.generateBytes(passphrase, out);
		return out;
	}

	/** A 32-byte key derived from the high-entropy seed with domain separation. */
	private static byte[] deriveKey(byte[] seed, byte[] label) {
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			md.update(label);
			md.update(seed);
			return md.digest();
		} catch (Exception e) {
			throw new IllegalStateException("key derivation failed", e);
		}
	}

	// ------------------------------------------------------------------
	// AES-GCM (nonce ‖ ciphertext+tag)
	// ------------------------------------------------------------------

	private static byte[] aesGcmEncrypt(byte[] key, byte[] plaintext) {
		try {
			byte[] nonce = new byte[GCM_NONCE_LEN];
			RNG.nextBytes(nonce);
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(GCM_TAG_BITS, nonce));
			byte[] ct = cipher.doFinal(plaintext);
			byte[] out = new byte[nonce.length + ct.length];
			System.arraycopy(nonce, 0, out, 0, nonce.length);
			System.arraycopy(ct, 0, out, nonce.length, ct.length);
			return out;
		} catch (Exception e) {
			throw new IllegalStateException("vault encryption failed", e);
		}
	}

	private static byte[] aesGcmDecrypt(byte[] key, byte[] envelope) throws IOException {
		if (envelope.length <= GCM_NONCE_LEN) throw new IOException("encrypted file is truncated");
		try {
			byte[] nonce = Arrays.copyOfRange(envelope, 0, GCM_NONCE_LEN);
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(GCM_TAG_BITS, nonce));
			return cipher.doFinal(envelope, GCM_NONCE_LEN, envelope.length - GCM_NONCE_LEN);
		} catch (AEADBadTagException e) {
			throw new WrongPassphrase(e); // which is how a wrong passphrase shows
		} catch (Exception e) {
			throw new IOException("could not decrypt", e);
		}
	}

	// ------------------------------------------------------------------
	// Files & hex
	// ------------------------------------------------------------------

	/**
	 * Reads the vault salt, creating it only when there is none. An existing
	 * salt file is never overwritten: the vault key and seed key are derived
	 * from it, so replacing it would silently make {@code identity.enc} and
	 * {@code venue.etch} undecryptable even with the right passphrase. A
	 * malformed salt is therefore an error, not a reason to start afresh.
	 */
	private static byte[] readOrCreateSalt(Path home, SafeFile.Disk disk) throws IOException {
		Path saltFile = home.resolve(SALT_FILE);
		if (Files.exists(saltFile)) {
			byte[] salt = Files.readAllBytes(saltFile);
			if (salt.length != SALT_LEN) {
				throw new IOException(SALT_FILE + " is malformed (" + salt.length + " bytes, expected "
					+ SALT_LEN + "), so it is left as it is. Restore it from a backup");
			}
			return salt;
		}
		byte[] salt = new byte[SALT_LEN];
		RNG.nextBytes(salt);
		SafeFile.write(saltFile, salt, disk);
		return salt;
	}

	static String hex(byte[] bytes) {
		StringBuilder sb = new StringBuilder(bytes.length * 2);
		for (byte b : bytes) sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
		return sb.toString();
	}

	static byte[] unhex(String hex) {
		int n = hex.length() / 2;
		byte[] out = new byte[n];
		for (int i = 0; i < n; i++) {
			out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
		}
		return out;
	}
}
