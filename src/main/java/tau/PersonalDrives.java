package tau;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import convex.core.data.ACell;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import convex.dlfs.DLFSDriveManager;
import covia.adapter.DLFSAdapter;
import covia.venue.RequestContext;

/** Personal DLFS storage, always bound to a captured principal rather than the selected agent. */
public final class PersonalDrives {

	public static final String DEFAULT = "personal";
	/** The drive the vault's operations use. They find it by this name, so it keeps it. */
	public static final String VAULT = "vault";
	static final String INITIALISED = "w/settings/storage/default-drive-initialised";
	private static final long TIMEOUT_SECONDS = 30;
	private final EmbeddedVenue venue;
	private final String did;

	public PersonalDrives(EmbeddedVenue venue, String did) {
		this.venue = venue;
		this.did = did;
	}

	public List<String> list() throws Exception {
		ACell result = adapter().listDrives(RequestContext.of(Strings.create(did)));
		List<String> names = new ArrayList<>();
		if (RT.getIn(result, "drives") instanceof AVector<?> drives) {
			for (long i = 0; i < drives.count(); i++) names.add(drives.get(i).toString());
		}
		names.sort(String.CASE_INSENSITIVE_ORDER);
		return List.copyOf(names);
	}

	/** Once per user; an intentionally deleted default stays deleted on later launches. */
	public void initialise() throws Exception {
		synchronized (PersonalDrives.class) {
			if (CVMBool.TRUE.equals(venue.resolve(did, INITIALISED))) return;
			if (list().isEmpty()) create(DEFAULT);
			venue.clientAs(did).run("v/ops/covia/write", Maps.of("path", INITIALISED, "value", true))
				.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		}
	}

	/** Why {@code name} can't name a drive, or null when it can. */
	public static String nameProblem(String name) {
		return (name == null || name.isBlank() || name.length() > 64 || !DLFSDriveManager.isValidDriveName(name))
			? "Use a drive name of 1–64 characters without slashes or colons." : null;
	}

	public void create(String name) throws Exception {
		String problem = nameProblem(name);
		if (problem != null) throw new IllegalArgumentException(problem);
		if (list().contains(name)) throw new IllegalArgumentException("That drive already exists.");
		askAgainAbout(name);
		venue.clientAs(did).run("v/ops/dlfs/create-drive", Maps.of("name", name)).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
	}

	/**
	 * Renames a drive with everything in it, on the drives' own lattice
	 * component: Covia has no operation for it, so it leaves no job record.
	 */
	public void rename(String from, String to) throws Exception {
		if (VAULT.equals(from)) throw new IllegalArgumentException("The vault keeps its name, so your assistant can find it.");
		String problem = nameProblem(to);
		if (problem != null) throw new IllegalArgumentException(problem);
		if (VAULT.equals(to)) throw new IllegalArgumentException("Only the vault can be called that.");
		if (from.equals(to)) return;
		RequestContext owner = RequestContext.of(Strings.create(did));
		DLFSAdapter adapter = adapter();
		// Asked first: a user who never had a drive has no key to open their drives with.
		if (!list().contains(from)) throw new IllegalArgumentException("That drive is no longer there.");
		askAgainAbout(to);
		boolean renamed = venue.engine().application().transact(draft -> adapter.drives(owner, draft).renameDrive(from, to));
		if (!renamed) {
			throw new IllegalArgumentException(list().contains(from) ? "That drive already exists." : "That drive is no longer there.");
		}
		askAgainAbout(from);
		venue.durable();
	}

	/** Deletes a drive and everything in it, as the person's own operation, so it leaves a record. */
	public void delete(String name) throws Exception {
		venue.clientAs(did).run("v/ops/dlfs/delete-drive", Maps.of("drive", name)).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		askAgainAbout(name);
		venue.durable();
	}

	/**
	 * Takes back what agents were always allowed to do in the drive called
	 * {@code name}. It is kept by name, so another drive given the name would
	 * otherwise come under it.
	 */
	private void askAgainAbout(String name) {
		TauAdapter tau = venue.tau();
		if (tau == null) return;
		for (AllowedChange change : tau.allowedChanges(Strings.create(did))) {
			if (change.place().equals("dlfs/" + name)) tau.askAgain(Strings.create(did), change);
		}
	}

	private DLFSAdapter adapter() {
		DLFSAdapter adapter = (DLFSAdapter) venue.engine().getAdapter("dlfs");
		if (adapter == null) throw new IllegalStateException("Personal drives are unavailable.");
		return adapter;
	}
}
