package tau;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import covia.adapter.token.AccessToken;
import covia.adapter.token.TokenAdapter;
import covia.api.Fields;
import covia.exception.ConflictException;
import covia.exception.InvalidInputException;
import covia.exception.NotFoundException;
import covia.lattice.Caps;
import covia.venue.Engine;
import covia.venue.RequestContext;
import covia.venue.SecretStore;
import tau.model.AgentPermissions;

/**
 * The owner's access tokens as agents may work on them ({@code docs/PERMISSIONS.md}):
 * {@code v/ops/tau/create-token}, {@code v/ops/tau/update-token} and
 * {@code v/ops/tau/revoke-token}. Creating, which renewing counts as, and
 * revoking are privileges of their own ({@link Privilege}), so an agent may be
 * given one without the other.
 *
 * <p>A token made here is the owner's, as one they make in Settings is
 * ({@link Tokens}). Its key is never in a result: it is behind the owner's
 * passphrase in Settings and, when asked for, in a new stored secret, which an
 * agent may be allowed to use without seeing it. A token that would do more
 * than the agent asking for it always waits for the owner.</p>
 *
 * <p>A token revoked without the owner's yes to that call leaves a notice in
 * their Inbox, raised here so that it never depends on the agent that did it
 * saying so.</p>
 */
final class TokenOperations {

	private static final Logger log = LoggerFactory.getLogger(TokenOperations.class);

	static final String OP_CREATE = "v/ops/tau/create-token";
	static final String OP_UPDATE = "v/ops/tau/update-token";
	static final String OP_REVOKE = "v/ops/tau/revoke-token";

	/** The longest a token made or extended here lasts, in days: one lasting until revoked is made in Settings. */
	static final int MAX_DAYS = 90;
	static final int DEFAULT_DAYS = 30;
	private static final long DAY_SECONDS = 86_400L;

	/** Why an agent revokes a token, as it says: it is being misused, or the owner asked. */
	static final String THREAT = "threat", OWNER_ASKED = "owner-asked";
	/** Where a token's key is, for an answer that never holds it. */
	static final String KEY_IN_SETTINGS = "The key is in Settings, under Access, behind the owner's passphrase.";

	private static final AString K_ACCESS = Strings.intern("access");
	private static final AString K_AGENT = Strings.intern("agent");
	private static final AString K_TOOLS = Strings.intern("tools");
	private static final AString K_CAPS = Strings.intern("caps");
	private static final AString K_DAYS = Strings.intern("days");
	private static final AString K_SECRET = Strings.intern("secret");
	private static final AString K_NEW_KEY = Strings.intern("newKey");
	private static final AString K_CAUSE = Strings.intern("cause");
	private static final AString K_KEY = Strings.intern("key");
	private static final AString K_REVOKED = Strings.intern("revoked");
	private static final AString K_NOTICE = Strings.intern("notice");
	private static final String CUSTOM = "custom";
	private static final AString K_ROOM = Strings.intern("room");
	private static final int MAX_REASON = 1000;

	private final Engine engine;
	private final TauAdapter tau;
	private final Privileges privileges;

	TokenOperations(Engine engine, TauAdapter tau) {
		this.engine = Objects.requireNonNull(engine, "engine");
		this.tau = Objects.requireNonNull(tau, "tau");
		this.privileges = tau.privileges();
	}

	/** Runs {@code op}, by its name under {@code v/ops/tau/}. Blocks while the owner is asked. */
	ACell invoke(String op, RequestContext ctx, ACell input) {
		return switch (op) {
			case "create-token" -> create(ctx, input);
			case "update-token" -> update(ctx, input);
			case "revoke-token" -> revoke(ctx, input);
			default -> throw new IllegalArgumentException(op);
		};
	}

	private ACell create(RequestContext ctx, ACell input) {
		Privileges.Call call = privileges.begin(ctx, Privilege.CREATE_TOKENS, OP_CREATE);
		String name = TokenAdapter.requireName(input).toString();
		AString owner = ctx.getUserDID();
		Tokens.Scope scope = scope(owner, input);
		int days = days(input, DEFAULT_DAYS);
		String secret = secret(owner, input);
		Tokens tokens = new Tokens(engine, owner);
		if (tokens.find(name) != null) {
			throw new ConflictException("A token called " + name + " already exists: revoke it, or name this one differently");
		}
		call.approve(input, "create the access token " + name + ", lasting " + days(days), can(scope) + " Its key stays in Settings"
			+ (secret == null ? "." : ", and is stored as your secret " + secret + " too."), call.beyond(scope.caps()));
		String room = TokenPreset.collaborationRoom(scope);
		if (room != null && !tokens.collaborationRooms().contains(room)) {
			throw new InvalidInputException("Choose one of the owner's existing rooms");
		}
		TokenAdapter.Issued issued = tokens.create(name, scope, days * DAY_SECONDS);
		if (secret != null) {
			try {
				keep(owner, secret, issued.bearer());
			} catch (RuntimeException e) {
				tokens.revoke(name); // a token whose key went nowhere it was meant to is not left behind
				throw e;
			}
		}
		log.info("{} created the access token {}, lasting {} days", call.name(), name, days);
		AMap<AString, ACell> out = Maps.of(Fields.NAME, name, Fields.EXPIRES, CVMLong.create(issued.token().expires()),
			K_KEY, KEY_IN_SETTINGS);
		return (secret == null) ? out : out.assoc(K_SECRET, Strings.create("s/" + secret));
	}

	private ACell update(RequestContext ctx, ACell input) {
		Privileges.Call call = privileges.begin(ctx, Privilege.CREATE_TOKENS, OP_UPDATE);
		String name = TokenAdapter.requireName(input).toString();
		AString owner = ctx.getUserDID();
		boolean newKey = CVMBool.TRUE.equals(RT.getIn(input, K_NEW_KEY));
		boolean extend = RT.getIn(input, K_DAYS) != null;
		if (!newKey && !extend) throw new InvalidInputException("Give days, newKey, or both: nothing was asked for");
		int days = days(input, DEFAULT_DAYS);
		Tokens tokens = new Tokens(engine, owner);
		AccessToken token = existing(tokens, name);
		if (tau.envoy(owner, name) != null) {
			throw new InvalidInputException(name + " is an envoy's token: extend it with " + Envoys.OP_MANAGE
				+ ", or revoke it and give the envoy a new one with " + Envoys.OP_MAKE);
		}
		Tokens.Scope scope = Tokens.scope(token);
		if (newKey && (scope == null || !owner.equals(token.issuer()))) {
			throw new ConflictException(name + (scope == null ? " is accepted beyond the MCP endpoint" : " was made by one of the owner's agents")
				+ ", so it can't be given a new key: revoke it, and create another");
		}
		call.approve(input, (newKey ? "give the access token " + name + " a new key" : "extend the access token " + name)
				+ (extend ? ", lasting " + days(days) + " from now" : ""),
			(scope == null ? "" : can(scope)) + (newKey ? " Its old key stops working at once, on work it started too." : ""),
			call.beyond(TokenAdapter.shownCaps(token)));
		Long expires = newKey ? tokens.newKey(name).token().expires() : token.expires();
		if (extend) expires = tokens.extend(name, days * DAY_SECONDS);
		log.info("{} {} the access token {}", call.name(), newKey ? "gave a new key to" : "extended", name);
		AMap<AString, ACell> out = Maps.of(Fields.NAME, name, Fields.EXPIRES, (expires == null) ? null : CVMLong.create(expires));
		return newKey ? out.assoc(K_KEY, Strings.create(KEY_IN_SETTINGS)) : out;
	}

	private ACell revoke(RequestContext ctx, ACell input) {
		Privileges.Call call = privileges.begin(ctx, Privilege.REVOKE_TOKENS, OP_REVOKE);
		String name = TokenAdapter.requireName(input).toString();
		AString owner = ctx.getUserDID();
		String cause = null, reason = null;
		if (!call.ownersOwn()) {
			// The owner reads these, so neither may be left out.
			cause = TauAdapter.requiredText(input, K_CAUSE, 20).toLowerCase(Locale.ROOT);
			if (!List.of(THREAT, OWNER_ASKED).contains(cause)) {
				throw new InvalidInputException("cause must be " + THREAT + " or " + OWNER_ASKED + ", not " + cause);
			}
			reason = TauAdapter.requiredText(input, Fields.REASON, MAX_REASON);
		}
		Tokens tokens = new Tokens(engine, owner);
		existing(tokens, name);
		Privileges.Ruling ruling = call.approve(input, "revoke the access token " + name,
			"Its key stops working at once, on work it started too." + (reason == null ? "" : " " + why(call.name(), cause, reason)), false);
		tokens.revoke(name);
		log.info("{} revoked the access token {}", call.name(), name);
		AMap<AString, ACell> out = Maps.of(Fields.NAME, name, K_REVOKED, CVMBool.TRUE);
		// What the owner did, or said yes to, needs no notice.
		return (ruling != Privileges.Ruling.ALLOWED) ? out
			: out.assoc(K_NOTICE, CVMBool.create(tell(owner, call.name(), name, cause, reason)));
	}

	/** Why {@code who} revokes a token, in their own account of it: the venue can't vouch for either. */
	private static String why(String who, String cause, String reason) {
		return (THREAT.equals(cause) ? who + " says it is a credible threat: " : who + " says you asked for this: ") + sentence(reason);
	}

	/**
	 * Puts the notice of a token revoked without asking in {@code owner}'s
	 * Inbox: which token, why, and what they can do next. The token is already
	 * gone, so a notice that can't be raised is logged, and false tells the
	 * agent to say so itself.
	 */
	private boolean tell(AString owner, String who, String name, String cause, String reason) {
		boolean threat = THREAT.equals(cause);
		boolean envoys = tau.envoy(owner, name) != null;
		String title = threat ? "Security action: access token " + name + " revoked" : "Access token " + name + " revoked";
		String description = (threat
				? who + " took a security action on your behalf, because of a credible threat, and revoked your access token " + name + "."
				: who + " revoked your access token " + name + ", saying you asked for it.")
			+ "\n\nIts key no longer works, and work it had started has stopped."
			+ (envoys ? " It was the envoy " + name + "'s, so the remote agent can no longer reach that envoy, which is still here." : "")
			+ "\n\nWhat you can do: if something you use has stopped working, " + (envoys ? "ask your assistant to give the envoy a new token."
				: "make it a new token in Settings, under Access.")
			+ (threat ? " If you think there was no threat, tell your assistant, who can let " + who + " know."
				: " If you didn't ask for this, tell your assistant, and look at who can revoke tokens in Settings, under Access.");
		return Notifications.told(engine, owner, new Notifications.Raise(
			threat ? Notifications.Kind.SECURITY : Notifications.Kind.NEWS, null, title, description)
			.with(Notifications.REASON, reason).with(Notifications.PLACE, Privileges.ACCESS).with(Notifications.ACTION, "Open Access"));
	}

	private static AccessToken existing(Tokens tokens, String name) {
		AccessToken token = tokens.find(name);
		if (token == null) throw new NotFoundException("There is no access token called " + name, name);
		return token;
	}

	/** What {@code scope} lets a token's holder do, for a card. */
	static String can(Tokens.Scope scope) {
		String room = TokenPreset.collaborationRoom(scope);
		if (room != null) return "Anyone with its key could read, wait and post in the room " + room + " only.";
		if (UnrestrictedGuard.unrestricted(scope.caps())) {
			return "Anyone with its key could do everything you can, through these tools: " + listed(scope.tools()) + ".";
		}
		return "Anyone with its key could: " + String.join("; ", AgentPermissions.words(scope.caps())) + ", through these tools: "
			+ listed(scope.tools()) + "." + (scope.tools().contains(Strings.create("v/ops/agent/request")) ? " " + TokenPreset.RUNS_COMMANDS : "");
	}

	private static String listed(AVector<ACell> tools) {
		return String.join(", ", tools.stream().map(String::valueOf).toList());
	}

	/** The scope {@code input} asks for: a preset's, or the tools and caps it writes. */
	private Tokens.Scope scope(AString owner, ACell input) {
		String access = TauAdapter.requiredText(input, K_ACCESS, 40).toLowerCase(Locale.ROOT);
		if (RT.getIn(input, K_ROOM) != null && !id(TokenPreset.COLLABORATE).equals(access)) {
			throw new InvalidInputException("room goes with collaborate access only");
		}
		ACell tools = RT.getIn(input, K_TOOLS), caps = RT.getIn(input, K_CAPS);
		if (CUSTOM.equals(access)) {
			AVector<ACell> ops = RT.ensureVector(tools);
			if (ops == null || ops.isEmpty() || caps == null) {
				throw new InvalidInputException("Custom access needs tools, a list of operations, and caps, a list of {with, can}");
			}
			Caps.parse(caps); // malformed ones are refused here, never shown to the owner to approve
			for (ACell op : ops) if (!(op instanceof AString)) throw new InvalidInputException("Each tool is an operation's path, such as v/ops/covia/read");
			return new Tokens.Scope(ops, caps);
		}
		TokenPreset preset = Arrays.stream(TokenPreset.values()).filter(p -> id(p).equals(access)).findFirst().orElse(null);
		if (preset == null) {
			throw new InvalidInputException("access must be one of " + String.join(", ", Arrays.stream(TokenPreset.values())
				.map(TokenOperations::id).toList()) + ", " + CUSTOM + ", not " + access);
		}
		if (tools != null || caps != null) throw new InvalidInputException("tools and caps go with " + CUSTOM + " access only");
		if (preset == TokenPreset.COLLABORATE) {
			String room = TauAdapter.requiredText(input, K_ROOM, 64);
			if (!new Tokens(engine, owner).collaborationRooms().contains(room)) {
				throw new InvalidInputException("Choose one of the owner's existing rooms");
			}
			return preset.scope(room);
		}
		String agent = "";
		if (preset == TokenPreset.ASK_ASSISTANT) {
			agent = TauAdapter.requiredText(input, K_AGENT, 200);
			if (EmbeddedVenue.agentRecord(engine, owner.toString(), agent) == null) {
				throw new InvalidInputException("agent must be the id of one of the owner's agents: there is no " + agent);
			}
		}
		return preset.scope(agent);
	}

	/** A preset's name, as operations take it: {@code read-only}. */
	static String id(TokenPreset preset) {
		return preset.name().toLowerCase(Locale.ROOT).replace('_', '-');
	}

	private static int days(ACell input, int otherwise) {
		ACell cell = RT.getIn(input, K_DAYS);
		if (cell == null) return otherwise;
		CVMLong n = RT.ensureLong(cell);
		if (n == null || n.longValue() < 1 || n.longValue() > MAX_DAYS) {
			throw new InvalidInputException("days must be a whole number from 1 to " + MAX_DAYS);
		}
		return (int) n.longValue();
	}

	/** {@code days} in words: "1 day", "30 days". */
	static String days(int days) {
		return days + (days == 1 ? " day" : " days");
	}

	/**
	 * The new secret {@code input} asks for the key to be kept as, or null:
	 * refused when one of that name is stored, or when Tau takes that name for a
	 * connection's key.
	 */
	private String secret(AString owner, ACell input) {
		AString given = TauAdapter.optionalText(input, K_SECRET, 100);
		if (given == null) return null;
		String name = given.toString();
		if (name.startsWith("s/")) name = name.substring(2);
		if (!name.matches("[A-Za-z0-9_-]{1,64}")) throw new InvalidInputException("A secret's name is letters, digits, hyphens and underscores");
		if (UnrestrictedGuard.connectionKey(name)) throw new InvalidInputException(name + " is a connection's key: name the secret differently");
		var user = engine.getVenueState().users().user(owner);
		if (user != null && user.secrets().list().contains(Strings.create(name))) {
			throw new ConflictException("A secret called " + name + " is already stored: name this one differently");
		}
		return name;
	}

	/** Stores a new token's key as the owner's secret {@code name}, unless one of that name has arrived meanwhile. */
	private void keep(AString owner, String name, String key) {
		SecretStore.Keys keys = SecretStore.keys(engine.getKeyPair());
		boolean[] stored = { false };
		engine.getVenueState().execute(draft -> {
			stored[0] = draft.users().ensure(owner).secrets().storeIfAbsent(Strings.create(name), Strings.create(key), keys);
		});
		if (!stored[0]) throw new ConflictException("A secret called " + name + " is already stored: name this one differently");
	}

	/** {@code text} ending as a sentence does. */
	private static String sentence(String text) {
		char last = text.charAt(text.length() - 1);
		return (last == '.' || last == '!' || last == '?') ? text : text + ".";
	}
}
