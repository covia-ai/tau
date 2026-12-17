package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Strings;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.grid.Venue;
import covia.venue.RequestContext;
import tau.vault.Vault;

/**
 * Keys outlive the vault. Tau keeps provider keys and the Moltbook key in the
 * secret stores inside the venue store, which is keyed from the identity seed,
 * so a forgotten-passphrase recovery (a new passphrase, {@code keys.enc}
 * deleted) reopens the same store and still finds them: the provider key for
 * the owner's agents and for the gods, the Moltbook key and its claim record,
 * by the same resolution the operations and the Settings pages use. Two real
 * launches of the encrypted store, nothing mocked.
 */
class RecoveryKeepsKeysIT {

	/** Any 32 bytes are an Ed25519 seed; this one stands in for the owner's. */
	private static final String SEED = "7f".repeat(32);

	@Test
	void keysAndRecordSurviveAForgottenPassphrase() throws Exception {
		try (StoreTestDirectory directory = new StoreTestDirectory()) {
			keyAndRecordRoundTrip(directory.path());
		}
	}

	private static void keyAndRecordRoundTrip(Path home) throws Exception {
		String userDID;
		try (Launched first = launch(home, "the first passphrase")) {
			userDID = Identity.of("owner").userDID(first.venue().did());
			Venue user = first.venue().clientAs(userDID);
			Moltbook.storeKey(user, "moltbook_persisted");
			first.venue().moltbook().saveRecord(Strings.create(userDID),
				Moltbook.record("Molty", "https://www.moltbook.com/claim/molty", "code-1"));
			// Where Settings → Models puts a provider key: the owner's store and the operator's.
			storeProviderKey(first.venue(), userDID, "sk-ant-persisted");
		}

		// Recovery: keys.enc goes, the seed is re-encrypted under a new passphrase,
		// and the venue is launched from the same seed and store.
		Files.deleteIfExists(home.resolve(Vault.KEYS_FILE));
		try (Launched second = launch(home, "a different passphrase")) {
			assertEquals(userDID, Identity.of("owner").userDID(second.venue().did()),
				"the same seed gives the same venue and user");
			String key = second.venue().engine().resolveSecret(MoltbookAdapter.SECRET_REF,
				RequestContext.of(Strings.create(userDID)));
			assertEquals("moltbook_persisted", key, "the key is still in the owner's store");
			ACell record = second.venue().moltbook().record(Strings.create(userDID));
			assertNotNull(record, "the claim record is still there");
			assertEquals(Strings.create("Molty"), RT.getIn(record, "name"));
			assertEquals("sk-ant-persisted", second.venue().engine().resolveSecret("s/" + PROVIDER_KEY,
				RequestContext.of(Strings.create(userDID))), "the owner's agents still resolve the provider key");
			assertEquals("sk-ant-persisted", second.venue().engine().resolveSecret("s/" + PROVIDER_KEY,
				RequestContext.of(Strings.create(second.venue().did()))), "the gods still resolve the provider key");
		}
	}

	private static final String PROVIDER_KEY = "ANTHROPIC_API_KEY";

	private static void storeProviderKey(EmbeddedVenue v, String userDID, String value) {
		v.engine().getVenueState().execute(state -> {
			state.users().ensure(Strings.create(userDID)).secrets().store(PROVIDER_KEY, value, v.secretKey());
			state.users().ensure(Strings.create(v.did())).secrets().store(PROVIDER_KEY, value, v.secretKey());
		});
		v.durable();
	}

	private record Launched(EmbeddedVenue venue) implements AutoCloseable {
		@Override
		public void close() {
			venue.close();
		}
	}

	/** Launches the venue the way Tau does: the store keyed from the seed, the vault from the passphrase. */
	private static Launched launch(Path home, String passphrase) throws IOException {
		Vault.open(home, passphrase.toCharArray());
		AMap<AString, ACell> config = Vault.secure(SharedVenue.withTestAdapter(AppConfig.defaultVenue(home)), SEED)
			.assoc(Fields.PORT, CVMLong.create(0));
		return new Launched(EmbeddedVenue.launch(config));
	}
}
