package tau;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import convex.auth.ucan.Capability;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import covia.adapter.token.AccessToken;
import covia.exception.AuthException;
import covia.exception.InvalidInputException;
import covia.grid.Principals;
import covia.lattice.Caps;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.Privilege.Who;

/**
 * The one check every privileged operation of Tau's makes
 * ({@code docs/PERMISSIONS.md}): is the caller the owner, or something that
 * acts for them and has been granted the {@link Privilege}; what does the
 * owner's setting for it say; and, when that is to ask, has the owner approved
 * this very call. The grant is read as Covia holds it and the setting from
 * {@link TauAdapter#who}, and the card goes through {@link ChangeGate}, so an
 * operation says only what it needs and what it is about to do.
 */
final class Privileges {

	/** Refusal of a caller with no grant: who, what, and who has it. */
	static final String NOT_GRANTED = "%s may not %s: it has not been granted that. The owner can grant it, or do it "
		+ "themselves.%s Nothing was changed.";
	/** Refusal when the owner has kept it to themselves: what, and the choice's name on screen. */
	static final String OWNER_ONLY = "Nobody but the owner may %s, and only in Tau itself: no agent, and no access token or "
		+ "login. The owner has set that to \"%s\", and can change it in Settings, under Access. Nothing was changed.";
	/** Refusal of the venue acting in its own name, which has no owner to ask. */
	static final String NAME_THE_USER = "This is done for one of the venue's users: run it in their namespace, naming them. "
		+ "Nothing was changed.";

	private static final AString K_PERMISSION = Strings.intern("permission");
	private static final AString K_PERMISSIONS = Strings.intern("permissions");
	private static final AString K_SETTING = Strings.intern("setting");
	private static final AString K_STARTING = Strings.intern("starting");
	private static final AString K_ALLOWS = Strings.intern("allows");
	private static final AString K_YOU = Strings.intern("you");
	private static final AString K_HELD_BY = Strings.intern("heldBy");

	/** How long the owner has to approve a call, in seconds: any privileged operation takes it. */
	static final AString K_APPROVAL_TIMEOUT = Strings.intern("approvalTimeout");
	private static final long MIN_SECONDS = 60, MAX_SECONDS = 30L * 24 * 3600;

	static final String OP_SET = "v/ops/tau/set-permission";
	/** The address of the owner's settings for these, and of their access tokens. */
	static final String ACCESS = "settings/access";

	/** How a call was let through. */
	enum Ruling {
		/** The owner did it in Tau, or their token with full access did, as their setting lets it. */
		OWNER,
		/** Someone else did it, and the owner approved this very call. */
		APPROVED,
		/** Someone else did it unasked, as their grant and the owner's setting let them. */
		ALLOWED
	}

	private final Engine engine;
	private final TauAdapter tau;

	Privileges(Engine engine, TauAdapter tau) {
		this.engine = Objects.requireNonNull(engine, "engine");
		this.tau = Objects.requireNonNull(tau, "tau");
	}

	/**
	 * Who acts for a user in a call: one of their agents, a god through its
	 * bridge, a holder of an access token or login of theirs, or work they left
	 * to run. {@code caller} is the principal an approval is kept under, and
	 * {@code whole} says the call has all of the user's authority: a login, or
	 * an access token with full access. One that {@code entered} the user's
	 * account, a god or another principal let in, acts there with authority
	 * lent for the call.
	 */
	private record Actor(String name, String caller, God god, boolean whole, boolean entered) {
		Actor(String name, String caller, boolean whole) {
			this(name, caller, null, whole, false);
		}
	}

	/** What a grant and a setting make of a call, each letting it go further than the last. */
	private enum Rule { REFUSED, ASKS, GOES }

	/** One call that may go ahead once {@link #approve} has let it. */
	final class Call {
		private final RequestContext ctx;
		private final Privilege privilege;
		private final String op;
		/** Null when the owner makes the call in Tau. */
		private final Actor actor;
		private final Who who;
		private final boolean asks;

		private Call(RequestContext ctx, Privilege privilege, String op, Actor actor, Who who, boolean asks) {
			this.ctx = ctx;
			this.privilege = privilege;
			this.op = op;
			this.actor = actor;
			this.who = who;
			this.asks = asks;
		}

		/** Whether the owner makes this call themselves, in Tau's own window. */
		boolean inTau() {
			return actor == null;
		}

		/** Whether this call has all of the owner's authority: theirs in Tau, or through a login or a token with full access. */
		boolean ownersOwn() {
			return actor == null || actor.whole();
		}

		/** Whether {@code god} makes this call, through its bridge. */
		boolean by(God god) {
			return actor != null && actor.god() == god;
		}

		/** Who makes this call, as the owner knows them. */
		String name() {
			return (actor == null) ? "You" : actor.name();
		}

		/**
		 * Whether {@code caps} would let their holder do more than this call's
		 * maker may do unasked, or anything the owner can: handing those on
		 * always asks, unless they have all of the owner's authority.
		 */
		boolean beyond(ACell caps) {
			if (ownersOwn()) return false;
			if (UnrestrictedGuard.wide(caps)) return true;
			AVector<ACell> list = engine.expandCaps(Caps.parse(caps));
			if (list == null) return true;
			if (!actor.entered()) return engine.capsDenial(ctx, list) != null;
			// Someone who entered the owner's account acts with all of its authority, which says nothing of their own.
			AVector<ACell> own = (actor.god() == null) ? Vectors.empty() : actor.god().givesUnasked();
			return engine.capsDenial(engine.requestContext(ctx.getUserDID(), null).narrowedTo(own), list) != null;
		}

		/**
		 * Lets the call go ahead, asking the owner first when their setting, the
		 * agent's own grant or {@code beyond} says to, and refuses it otherwise.
		 * An approval is for exactly {@code input}, never another. The input's
		 * {@code approvalTimeout} says how long the owner has to answer.
		 *
		 * @param what   what the call does, after "wants to": "revoke the access token grok"
		 * @param detail what else the owner needs to judge it by, in whole sentences; may be empty
		 * @param beyond whether this call would hand on more than its caller may do itself, which asks whatever the setting
		 */
		Ruling approve(ACell input, String what, String detail, boolean beyond) {
			if (inTau()) return Ruling.OWNER;
			if (!asks && ownersOwn()) return Ruling.OWNER;
			if (!asks && !beyond) return Ruling.ALLOWED;
			AMap<AString, ACell> given = RT.ensureMap(input);
			// How long the owner has is no part of what they approve.
			ACell asked = (given == null) ? input : given.dissoc(K_APPROVAL_TIMEOUT);
			tau.changeGate().approve(ctx, actor.name(), actor.caller(), actor.god() != null, op, asked, what, detail, seconds(input),
				who == Who.OWNER_APPROVES);
			return Ruling.APPROVED;
		}
	}

	/**
	 * Begins a call of {@code op}, one of Tau's own operations: refused at once
	 * unless the owner makes the call in Tau, or the caller has been granted
	 * {@code privilege} and the owner lets others use it. Nothing is asked yet,
	 * so an operation checks its input before {@link Call#approve}.
	 */
	Call begin(RequestContext ctx, Privilege privilege, String op) {
		AString owner = owner(ctx);
		if (inTau(ctx)) return new Call(ctx, privilege, op, null, Who.OWNER, false);
		Actor actor = actor(ctx);
		if (!held(ctx, actor, privilege, false)) {
			throw new AuthException(NOT_GRANTED.formatted(actor.name(), PrivilegeWords.does(privilege), whoHolds(privilege, actor)));
		}
		Who who = tau.who(owner, privilege);
		Rule rule = rule(ctx, actor, privilege, who);
		if (rule == Rule.REFUSED) {
			throw new AuthException(OWNER_ONLY.formatted(PrivilegeWords.does(privilege), PrivilegeWords.choice(privilege, who)));
		}
		return new Call(ctx, privilege, op, actor, who, rule == Rule.ASKS);
	}

	/** Begins a call that either of two privileges covers, under the one that lets it go furthest. */
	Call begin(RequestContext ctx, Privilege one, Privilege other, String op) {
		AString owner = owner(ctx);
		Actor actor = actor(ctx);
		Rule first = rule(ctx, actor, one, tau.who(owner, one)), second = rule(ctx, actor, other, tau.who(owner, other));
		return begin(ctx, (second.compareTo(first) > 0) ? other : one, op);
	}

	/**
	 * What the owner's setting {@code who} makes of a call by {@code actor}.
	 * The first two choices hold for everyone, a token with full access
	 * included; past them such a token goes ahead, a god granted it does, and
	 * anyone else does only when the setting says so and their grant isn't
	 * marked to ask.
	 */
	private Rule rule(RequestContext ctx, Actor actor, Privilege privilege, Who who) {
		if (who == Who.OWNER || !held(ctx, actor, privilege, false)) return Rule.REFUSED;
		if (who == Who.OWNER_APPROVES) return Rule.ASKS;
		if (actor.whole() || actor.god() != null) return Rule.GOES;
		return (who == Who.AGENTS && held(ctx, actor, privilege, true)) ? Rule.GOES : Rule.ASKS;
	}

	/** The {@code approvalTimeout} in {@code input}, or a card's usual time. */
	private static long seconds(ACell input) {
		ACell given = RT.getIn(input, K_APPROVAL_TIMEOUT);
		if (given == null) return ChangeGate.ASK_SECONDS;
		CVMLong n = RT.ensureLong(given);
		if (n == null || n.longValue() < MIN_SECONDS || n.longValue() > MAX_SECONDS) {
			throw new InvalidInputException(K_APPROVAL_TIMEOUT + " must be a whole number of seconds from " + MIN_SECONDS + " to " + MAX_SECONDS);
		}
		return n.longValue();
	}

	/** The user a call is made for; refused for nobody, and for the venue in its own name. */
	private AString owner(RequestContext ctx) {
		AString owner = (ctx == null) ? null : ctx.getUserDID();
		if (owner == null || engine.isPublicPrincipal(owner)) throw new AuthException("This needs a signed-in user of this venue");
		if (owner.equals(engine.getDIDString())) throw new AuthException(NAME_THE_USER);
		return owner;
	}

	/**
	 * Whether this request has all of the owner's authority: theirs in Tau, or
	 * through a login or an access token with full access. Not an agent, not a
	 * god or anyone else who entered their account, not a token held to less,
	 * and not work left to run.
	 */
	private boolean ownersOwn(RequestContext ctx) {
		return ctx.getCaller() == null && ctx.getCallable() == null && engine.inPersonDenial(ctx) == null
			&& engine.holdsAuthorityOf(ctx, ctx.getUserDID());
	}

	/**
	 * Whether the owner makes this request themselves in Tau: its route holds
	 * nothing but a direct start, which only this process makes, where a login
	 * or a token names the door it came through.
	 */
	private boolean inTau(RequestContext ctx) {
		AVector<ACell> route = ctx.getRoute();
		return ctx.getTokens().isEmpty() && ownersOwn(ctx) && route != null && route.count() == 1
			&& CVMBool.TRUE.equals(RT.getIn(route.get(0), RequestContext.ROUTE_DIRECT));
	}

	private Actor actor(RequestContext ctx) {
		AString owner = ctx.getUserDID(), acting = ctx.getAuthorityDID();
		AString agent = Engine.agentIdIn(owner, acting);
		if (agent != null) return new Actor(agent.toString(), acting.toString(), false);
		// Entered under sudo, which the venue records as the frame's caller: only a god's bridge lends that.
		AString entered = ctx.getCaller();
		if (entered != null && ctx.getCallable() == null) {
			for (God god : Gods.ALL) {
				if (entered.toString().equals(god.did(engine.getDIDString().toString()))) {
					return new Actor(god.id(), Principals.agentDID(owner, Strings.create(god.id())).toString(), god, false, true);
				}
			}
			return new Actor(entered.toString(), acting.toString(), null, false, true);
		}
		AVector<ACell> tokens = ctx.getTokens();
		if (!tokens.isEmpty()) {
			AccessToken token = engine.resolveToken(RT.ensureMap(tokens.get(tokens.count() - 1)));
			return new Actor((token == null) ? "A tool with an access token" : "The access token " + token.name(),
				acting.toString(), ownersOwn(ctx));
		}
		return ownersOwn(ctx) ? new Actor("A tool signed in as you", acting.toString(), true)
			: new Actor("Something you left to run", acting.toString(), false);
	}

	/**
	 * Whether {@code actor} has been granted {@code privilege}: a god in its own
	 * powers, anyone else by the authority the call carries. {@code unasked}
	 * leaves out a grant marked to ask.
	 */
	private boolean held(RequestContext ctx, Actor actor, Privilege privilege, boolean unasked) {
		if (actor.whole()) return true;
		if (actor.god() != null) return privilege.heldBy(actor.god());
		if (!unasked) return engine.authorityMayCover(ctx, privilege.resource, privilege.ability);
		return engine.capsDenial(ctx, Vectors.of(Capability.create(privilege.resource, privilege.ability))) == null;
	}

	/** The gods with {@code privilege}, as a refusal points to them; empty when none has it, or the caller is one. */
	private String whoHolds(Privilege privilege, Actor actor) {
		List<String> gods = new ArrayList<>();
		for (God god : privilege.gods()) if (god != actor.god()) gods.add(god.id() + " (" + god.askOp() + ")");
		return gods.isEmpty() ? "" : " Or ask " + UnrestrictedGuard.listed(gods) + ", who may.";
	}

	/** Who has been granted {@code privilege} for {@code owner}: the gods with it, then the owner's agents, by name. */
	List<String> holders(AString owner, Privilege privilege) {
		List<String> out = new ArrayList<>();
		for (God god : privilege.gods()) out.add(god.id());
		for (String id : EmbeddedVenue.agents(engine, owner.toString())) {
			RequestContext agent = engine.context(owner, covia.grid.Principals.agentDID(owner, Strings.create(id)));
			if (engine.authorityMayCover(agent, privilege.resource, privilege.ability)) out.add(id);
		}
		return out;
	}

	/** {@code v/ops/tau/permissions}: each privilege, the owner's setting, who holds it, and what the caller may do. */
	ACell list(RequestContext ctx) {
		AString owner = owner(ctx);
		Actor actor = inTau(ctx) ? null : actor(ctx);
		AVector<ACell> out = Vectors.empty();
		for (Privilege p : Privilege.values()) {
			Who who = tau.who(owner, p);
			String you = (actor == null) ? "yes" : switch (rule(ctx, actor, p, who)) {
				case REFUSED -> "no";
				case ASKS -> "asks";
				case GOES -> "yes";
			};
			AVector<ACell> holders = Vectors.empty();
			for (String h : holders(owner, p)) holders = holders.conj(Strings.create(h));
			out = out.conj(Maps.of(K_PERMISSION, p.ability, K_ALLOWS, PrivilegeWords.does(p), K_SETTING, who.id, K_STARTING, p.starting.id,
				K_HELD_BY, holders, K_YOU, you));
		}
		return Maps.of(K_PERMISSIONS, out);
	}

	/** The input of {@link #OP_SET} that lets {@code who} use {@code privilege}. */
	static AMap<AString, ACell> setting(Privilege privilege, Who who) {
		return Maps.of(K_PERMISSION, privilege.ability, K_SETTING, who.id);
	}

	/** {@code v/ops/tau/set-permission}: changes the owner's setting for one privilege. */
	ACell set(RequestContext ctx, ACell input) {
		Call call = begin(ctx, Privilege.PERMISSIONS, OP_SET);
		Privilege p = Privilege.of(TauAdapter.requiredText(input, K_PERMISSION, 64));
		if (p == null) throw new InvalidInputException("permission must be one of " + ids(List.of(Privilege.values()).stream().map(x -> x.ability.toString()).toList()));
		Who who = Who.of(TauAdapter.requiredText(input, K_SETTING, 64));
		if (who == null || !p.choices().contains(who)) {
			throw new InvalidInputException("setting for " + p.ability + " must be one of " + ids(p.choices().stream().map(x -> x.id).toList()));
		}
		Who before = tau.who(ctx.getUserDID(), p);
		String from = PrivilegeWords.choice(p, before), to = PrivilegeWords.choice(p, who);
		Ruling ruling = call.approve(input, "change who may " + PrivilegeWords.does(p) + " from \"" + from + "\" to \"" + to + "\"",
			who.withoutOwner() ? PrivilegeWords.opens(p) : "", false);
		tau.saveWho(ctx.getUserDID(), p, who);
		// A token with full access is told of too: it is the owner's authority, not the owner in Tau.
		if (!call.inTau() && ruling != Ruling.APPROVED && who != before) {
			Notifications.told(engine, ctx.getUserDID(), new Notifications.Raise(Notifications.Kind.SECURITY, null,
				"Permission changed: " + PrivilegeWords.label(p), call.name()
					+ " changed who may " + PrivilegeWords.does(p) + ", as your settings allow.\n\nIt was: " + from + "\nIt is now: " + to
					+ "\n\nWhat you can do: change it back in Settings, under Access, where you can also choose who may change these.")
				.with(Notifications.PLACE, ACCESS).with(Notifications.ACTION, "Open Access"));
		}
		return setting(p, who);
	}

	private static String ids(List<String> ids) {
		return String.join(", ", ids);
	}
}
