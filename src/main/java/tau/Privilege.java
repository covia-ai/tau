package tau;

import java.util.List;

import convex.core.data.AString;
import convex.core.data.Strings;

/**
 * A kind of thing Tau's own operations do for someone else only when two
 * things allow it ({@code docs/PERMISSIONS.md}): the caller has been granted
 * the ability this names, a cap of Tau's own that Covia checks like any other,
 * and the owner's setting for it ({@link Who}) lets them. {@link Privileges}
 * rules on every call the same way, so a new privileged operation needs an
 * entry here, never a check of its own. What the owner reads of it is in
 * {@link PrivilegeWords}.
 */
public enum Privilege {

	/** Making an access token, letting one last longer, and giving one a new key. */
	CREATE_TOKENS("x/tau/token", "tau/token/create", Who.OWNER_APPROVES),
	/** Revoking an access token: it only ever cuts access, so the gods start without a card, and the owner is told. */
	REVOKE_TOKENS("x/tau/token", "tau/token/revoke", Who.GODS),
	/** Making an envoy for a remote agent, and changing how long that agent may reach it. */
	ENVOYS("x/tau/envoy", "tau/envoy/manage", Who.OWNER_APPROVES),
	/** Answering the owner's approval requests for them ({@link Approvals}). */
	APPROVALS("x/tau/approval", "tau/approval/answer", Who.OWNER) {
		@Override
		public List<Who> choices() {
			// Approving an approval is the approval itself, so there is nothing between "only me" and letting others.
			return List.of(Who.OWNER, Who.GODS, Who.AGENTS);
		}
	},
	/** Changing these very settings. */
	PERMISSIONS("x/tau/permission", "tau/permission/manage", Who.OWNER);

	/**
	 * Who may do a privileged thing, as the owner sets it: each lets everyone
	 * the one before it does, and more. The owner's own token with full access
	 * needs no grant, and nothing but the first two holds it back.
	 */
	public enum Who {
		/** The owner alone, in Tau's own window: no agent, and no access token or login either. */
		OWNER("owner"),
		/** Whoever has been granted it, each call waiting for the owner's yes in Tau's own window. */
		OWNER_APPROVES("owner-approves"),
		/** The gods granted it, without asking; anyone else granted it still asks. */
		GODS("gods"),
		/** Whoever has been granted it, without asking. */
		AGENTS("agents");

		/** The setting's stored name, which operations take and give. */
		public final String id;

		Who(String id) {
			this.id = id;
		}

		/** The setting stored as {@code id}, or null for none of them. */
		public static Who of(String id) {
			for (Who w : values()) if (w.id.equals(id)) return w;
			return null;
		}

		/** Whether some may do it without the owner. */
		public boolean withoutOwner() {
			return this == GODS || this == AGENTS;
		}
	}

	/** The resource its grant names, in the owner's namespace. */
	public final AString resource;
	/**
	 * The ability its grant names, which the owner's setting for it is kept
	 * under too, and operations call it by; a grant of a parent
	 * ({@code tau/token}) covers it.
	 */
	public final AString ability;
	/** The setting it starts with. */
	public final Who starting;

	Privilege(String resource, String ability, Who starting) {
		this.resource = Strings.intern(resource);
		this.ability = Strings.intern(ability);
		this.starting = starting;
	}

	/** The settings the owner may choose for it. */
	public List<Who> choices() {
		return List.of(Who.values());
	}

	/** The gods who do this for the owner's agents, and so have been granted it. */
	public List<God> gods() {
		return Gods.ALL.stream().filter(this::heldBy).toList();
	}

	/** Whether {@code god} has this among its powers. */
	boolean heldBy(God god) {
		return covia.lattice.CapabilityChecker.allows(god.caps(), resource, ability, null) == null;
	}

	/** The privilege whose ability is {@code ability}, or null for none of them. */
	public static Privilege of(String ability) {
		for (Privilege p : values()) if (p.ability.toString().equals(ability)) return p;
		return null;
	}
}
