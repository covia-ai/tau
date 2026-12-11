package tau.connections.signin;

import java.util.function.Supplier;

import convex.core.data.AString;
import convex.core.data.Strings;
import tau.EmbeddedVenue;

/**
 * Where sign-in keeps its secrets: the owner's encrypted secret store in the
 * venue, written and read directly (never through {@code secret/set}, whose
 * input would be a job record holding the value).
 */
public interface Secrets {

	/** The value stored as {@code name}, decrypted in memory; null when there is none. */
	String get(String name);

	/** Stores {@code value} as {@code name}, replacing what was there; false when it couldn't. */
	boolean put(String name, String value);

	/** Deletes {@code name}; false when there was nothing to delete. */
	boolean delete(String name);

	/** Every name in the store. */
	java.util.List<String> names();

	/** The owner's store on {@code venue}, for the principal {@code did} names at each call. */
	public static Secrets of(EmbeddedVenue venue, Supplier<String> did) {
		return new Secrets() {
			@Override
			public java.util.List<String> names() {
				String d = did.get();
				covia.venue.SecretStore store = (d == null) ? null : venue.secrets(d, false);
				java.util.List<String> out = new java.util.ArrayList<>();
				if (store == null) return out;
				var listed = store.list();
				for (long i = 0; i < listed.count(); i++) out.add(listed.get(i).toString());
				return out;
			}

			@Override
			public String get(String name) {
				String d = did.get();
				covia.venue.SecretStore store = (d == null) ? null : venue.secrets(d, false);
				if (store == null) return null;
				try {
					AString v = store.decrypt(name, venue.secretKey());
					return (v == null) ? null : v.toString();
				} catch (RuntimeException e) {
					return null;
				}
			}

			@Override
			public boolean put(String name, String value) {
				String d = did.get();
				if (d == null) return false;
				venue.secrets(d, true).store(name, value, venue.secretKey());
				venue.durable();
				return true;
			}

			@Override
			public boolean delete(String name) {
				String d = did.get();
				covia.venue.SecretStore store = (d == null) ? null : venue.secrets(d, false);
				if (store == null || !store.deleteIfPresent(Strings.create(name))) return false;
				venue.durable();
				return true;
			}
		};
	}
}
