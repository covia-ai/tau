package tau;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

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
import covia.adapter.AAdapter;
import covia.adapter.MCPAdapter;
import covia.adapter.token.TokenAdapter;
import covia.adapter.token.AccessToken;
import covia.api.Abilities;
import covia.api.Fields;
import covia.exception.ConflictException;
import covia.exception.InvalidInputException;
import covia.grid.Asset;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.chat.ChatSession;
import tau.model.Providers;

/**
 * Envoys ({@code docs/REMOTE_AGENTS.md}): an agent of the owner's that deals
 * with one remote agent, outside this venue, on the owner's behalf. The remote
 * agent reaches it through a token of its own, and it passes what it is asked
 * on to the owner's agents it may reach. It can be as capable as its caps let
 * it; it is made narrow.
 *
 * <p>{@code brightside:make-envoy} makes one, entirely as its caller, so it
 * lends nothing: Covia's own {@code agent:create} makes the envoy and its
 * {@code mcp:create-token} the token, which is therefore the caller's, listed
 * as theirs and narrowed with them. The caller must be able to grant every
 * capability the envoy and its token are given, so an envoy cannot make
 * another. The token's key is left out of the result, so it never reaches a
 * model; the owner reads it in Settings. It also schedules, as the caller, the
 * reminder that tells {@link Hermod} when the token nears its end.
 *
 * <p>Tau records each envoy in its adapter state, in the owner's part
 * ({@link TauAdapter#envoy}): which remote agent it is for, its purpose, who
 * made it and when. That record is what makes an agent an envoy here.
 * {@code brightside:list-envoys} and {@code brightside:manage-envoy} look at
 * and change the caller's envoys, also entirely as the caller, refusing
 * anything Tau has not recorded as one: Hermod's bridge lends a user's
 * namespace for these two alone.
 *
 * <p>An envoy can do only what its caps name: message and task the agents it
 * may reach, and read and write its folder. Its token can talk to the envoy,
 * read its whole record and use the same folder, and nothing else. It is not
 * made with Tau's standard setup ({@link tau.chat.AgentSetup}): it has no
 * Tau context load, so Eir never brings it onto that setup, and no shared
 * memory of the owner, which the remote could read through it.
 */
final class Envoys {

	/** Where each envoy's folder is, {@code w/envoys/<id>}, shared with its remote agent. */
	static final String FOLDERS = "w/envoys/";
	/** How an envoy deals with its remote agent, pinned to every envoy. */
	static final String SKILL = TauSkillsAdapter.ENVOY;
	/** The longest an envoy's token may last, in days; the default is {@link #DEFAULT_DAYS}. */
	static final int MAX_DAYS = 90;
	static final int DEFAULT_DAYS = 30;

	/** What the remote agent's token offers: talking to the envoy, reading its record, and its folder. */
	static final List<String> TOKEN_TOOLS = List.of("v/ops/agent/chat", "v/ops/agent/request", "v/ops/agent/history",
		"v/ops/agent/sessions", "v/ops/agent/info", "v/ops/covia/read", "v/ops/covia/list", "v/ops/covia/write");

	/** The envoy's own tools: passing messages and tasks on, its folder, Thor for an attack and Hermod when unsure. */
	static final List<String> ENVOY_TOOLS = List.of("v/ops/agent/chat", "v/ops/agent/request", "v/ops/covia/read",
		"v/ops/covia/list", "v/ops/covia/write", "v/ops/tau/alert-thor", "v/ops/tau/ask-hermod", ChatSession.COMPACT_TOOL);

	/** {@code brightside:list-envoys}: the caller's envoys and their tokens, a read. */
	static final String OP_LIST = "v/ops/tau/list-envoys";
	/** {@code brightside:manage-envoy}: changes one of the caller's envoys, refusing anything that is not one. */
	static final String OP_MANAGE = "v/ops/tau/manage-envoy";
	/** How long before a token's end Hermod hears of it: a week, or a quarter of a shorter life. */
	static final long REMIND_LEAD_MS = 7 * 86_400_000L;

	private static final AString K_NAME = Strings.intern("name");
	private static final AString K_REMOTE = Strings.intern("remote");
	private static final AString K_PURPOSE = Strings.intern("purpose");
	private static final AString K_MADE = Strings.intern("made");
	private static final AString K_MAKER = Strings.intern("maker");
	private static final AString K_GONE = Strings.intern("gone");
	private static final AString K_AGENTS = Strings.intern("agents");
	private static final AString K_DAYS = Strings.intern("days");
	private static final AString K_A2A_PATH = Strings.intern("a2aPath");
	private static final AString K_TOOLS = Strings.intern("tools");
	private static final AString K_CAPS = Strings.intern("caps");
	private static final AString K_EXPIRES = Strings.intern("expires");
	private static final AString K_FOLDER = Strings.intern("folder");
	private static final AString K_TOKEN = Strings.intern("token");
	private static final AString K_REMOVE = Strings.intern("remove");
	private static final AString K_RENEWED = Strings.intern("renewed");
	private static final AString K_PATH = Strings.intern("path");
	private static final AString K_VALUE = Strings.intern("value");
	private static final AString K_LLM_OPERATION = Strings.intern("llmOperation");
	private static final AString K_MODEL = Strings.intern("model");
	private static final AString K_ENVOYS = Strings.intern("envoys");
	private static final AString K_ENVOY = Strings.intern("envoy");
	private static final AString K_ACTION = Strings.intern("action");
	private static final AString K_ASKED = Strings.intern("asked");
	private static final AString K_STOPPED = Strings.intern("stopped");
	private static final AString K_TOKENS = Strings.intern("tokens");
	private static final AString K_REQUEST = Strings.intern("request");
	private static final AString K_TIMEOUT = Strings.intern("timeout");
	private static final AString K_OPERATION = Strings.intern("operation");
	private static final AString K_INPUT = Strings.intern("input");
	private static final AString K_TIME = Strings.intern("time");
	private static final AString K_DESCRIPTION = Strings.intern("description");
	/** The resource a right over the owner's access tokens names. */
	private static final AString TOKENS = Strings.intern("x/token");
	private static final int MAX_ID = 64;

	private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(Envoys.class);

	private final Engine engine;
	private final TauAdapter tau;

	Envoys(Engine engine, TauAdapter tau) {
		this.engine = Objects.requireNonNull(engine, "engine");
		this.tau = Objects.requireNonNull(tau, "tau");
	}

	/** {@code brightside:make-envoy}: makes an envoy and its token as {@code ctx}, answering without the key. */
	CompletableFuture<ACell> make(RequestContext ctx, ACell input) {
		return CompletableFuture.supplyAsync(() -> makeNow(ctx, input), AAdapter.VIRTUAL_EXECUTOR);
	}

	private ACell makeNow(RequestContext ctx, ACell input) {
		String name = TauAdapter.requiredText(input, K_NAME, 100);
		String id = id(name);
		int days = days(input);
		AString owner = ctx.getUserDID();
		long expires = System.currentTimeMillis() + days * 86_400_000L;

		// Everything is checked before anything is made, so a refusal leaves nothing behind.
		boolean renewing = EmbeddedVenue.agentRecord(engine, owner.toString(), id) != null;
		if (renewing && tau.envoy(owner, id) == null) {
			throw new ConflictException(id + " is already an agent and not an envoy: name the envoy differently");
		}
		for (AccessToken token : new Tokens(engine, owner).list()) {
			if (id.equals(token.name().toString())) {
				throw new ConflictException(renewing ? "Envoy " + id + " already has its token: revoke it to give it a new one"
					: "A token called " + id + " already exists: revoke it, or name the envoy differently");
			}
		}
		AVector<ACell> tokenCaps = tokenCaps(id);
		requireGrantable(ctx, tokenCaps, expires);
		if (!renewing) {
			String remote = TauAdapter.requiredText(input, K_REMOTE, 100);
			AString purpose = TauAdapter.optionalText(input, K_PURPOSE, 500);
			List<String> reach = agents(input);
			for (String agent : reach) run("v/ops/agent/info", Maps.of(Fields.AGENT_ID, agent), ctx);
			AVector<ACell> envoyCaps = envoyCaps(id, reach);
			requireGrantable(ctx, envoyCaps, null);
			// A new envoy's remote agent sees only what is shared with it, never what an earlier one left.
			AString folder = Strings.create(FOLDERS + id);
			ACell held = RT.getIn(run("v/ops/covia/read", Maps.of(K_PATH, folder), ctx), K_VALUE);
			if (held instanceof AMap<?, ?> m && !m.isEmpty() || held != null && !(held instanceof AMap<?, ?>)) {
				throw new ConflictException(folder + " already holds something: move it, or name the envoy differently");
			}
			// Made before the envoy, so the remote agent's first write has somewhere to go.
			if (held == null) run("v/ops/covia/write", Maps.of(K_PATH, folder, K_VALUE, Maps.empty()), ctx);
			tau.saveEnvoy(owner, id, record(remote, purpose, ctx.getAuthorityDID(), System.currentTimeMillis()));
			try {
				run("v/ops/agent/create", Maps.of(Fields.AGENT_ID, id,
					Fields.CONFIG, config(name, remote, purpose, id, reach, envoyCaps, callerModel(ctx))), ctx);
			} catch (RuntimeException e) {
				tau.deleteEnvoy(owner, id);
				throw e;
			}
			log.info("Made envoy {} to {}, reaching {}", id, remote, reach);
		}
		try {
			AMap<AString, ACell> access = Maps.of(MCPAdapter.ACCESS_POINT, Maps.of(K_TOOLS, ops(TOKEN_TOOLS)));
			if (TokenAdapter.accessPoint(engine, Tokens.A2A_ACCESS_POINT) != null) {
				access = access.assoc(Tokens.A2A_ACCESS_POINT, Maps.empty());
			}
			run("v/ops/token/create", Maps.of(
				K_NAME, id,
				Fields.ACCESS, access,
				K_CAPS, tokenCaps,
				K_EXPIRES, CVMLong.create(expires)), ctx);
		} catch (RuntimeException e) {
			if (!renewing) {
				try {
					run("v/ops/agent/delete", Maps.of(Fields.AGENT_ID, id, K_REMOVE, CVMBool.TRUE), ctx);
					tau.deleteEnvoy(owner, id);
				} catch (RuntimeException undo) {
					log.warn("Could not remove envoy {} after its token failed: {}", id, undo.toString());
					e.addSuppressed(undo);
				}
			}
			throw e;
		}
		log.info("Gave envoy {} its token, lasting {} days", id, days);
		remindBeforeEnd(ctx, id, expires, days * 86_400_000L);

		// The bearer stays in the token job's hidden fields: none of it is answered.
		AVector<ACell> toolNames = Vectors.empty();
		for (String op : TOKEN_TOOLS) toolNames = toolNames.conj(Strings.create(toolName(op, ctx)));
		return Maps.of(Fields.AGENT_ID, id, K_FOLDER, FOLDERS + id, K_TOKEN, id, K_EXPIRES, CVMLong.create(expires),
			K_TOOLS, toolNames, K_A2A_PATH, "/a2a/" + owner + "/g/" + id, K_RENEWED, CVMBool.create(renewing));
	}

	/** What Tau records of a new envoy: the remote agent it is for, its purpose if given, who made it and when. */
	static AMap<AString, ACell> record(String remote, AString purpose, AString maker, long made) {
		AMap<AString, ACell> record = Maps.of(K_REMOTE, remote, K_MADE, CVMLong.create(made), K_MAKER, maker);
		return (purpose == null) ? record : record.assoc(K_PURPOSE, purpose);
	}

	/** {@code brightside:list-envoys}: the caller's envoys, with what each is for, its reach, state and token. */
	CompletableFuture<ACell> list(RequestContext ctx) {
		return CompletableFuture.supplyAsync(() -> listNow(ctx), AAdapter.VIRTUAL_EXECUTOR);
	}

	private ACell listNow(RequestContext ctx) {
		AString owner = ctx.getUserDID();
		AMap<AString, ACell> tokens = tokenExpiries(ctx);
		AVector<ACell> envoys = Vectors.empty();
		for (var entry : tau.envoys(owner).entrySet()) {
			AString id = entry.getKey();
			AMap<AString, ACell> envoy = RT.ensureMap(entry.getValue());
			if (envoy == null) envoy = Maps.empty();
			envoy = envoy.assoc(Fields.AGENT_ID, id);
			if (EmbeddedVenue.agentRecord(engine, owner.toString(), id.toString()) == null) {
				// Deleted by other means: ending it clears the record and any token left.
				envoy = envoy.assoc(K_GONE, CVMBool.TRUE);
			} else {
				ACell info = run("v/ops/agent/info", Maps.of(Fields.AGENT_ID, id), ctx);
				ACell config = RT.getIn(info, Fields.CONFIG);
				envoy = envoy.assoc(K_NAME, RT.getIn(config, K_NAME))
					.assoc(K_AGENTS, reach(config, id.toString()))
					.assoc(Fields.STATUS, RT.getIn(info, Fields.STATUS))
					.assoc(K_STOPPED, Strings.create(Suspension.byFault(info) ? "by a fault"
						: Suspension.deliberate(info) ? "on purpose" : "no"));
				String reason = Suspension.reason(info);
				if (reason != null) envoy = envoy.assoc(Fields.REASON, Strings.create(reason));
			}
			if (tokens.containsKey(id)) envoy = envoy.assoc(K_TOKEN, Maps.of(K_NAME, id, K_EXPIRES, tokens.get(id)));
			envoys = envoys.conj(envoy);
		}
		return Maps.of(K_ENVOYS, envoys);
	}

	/**
	 * {@code brightside:manage-envoy}: one change to one of the caller's envoys,
	 * as {@code ctx}, so it lends nothing: suspending or resuming it, revoking
	 * its token, giving the token longer, bringing its tools up to date, ending
	 * it, or telling Hermod its token is near its end. Anything Tau has not
	 * recorded as an envoy is refused, which is what lets Hermod's bridge lend
	 * a user's namespace for this alone.
	 */
	CompletableFuture<ACell> manage(RequestContext ctx, ACell input) {
		return CompletableFuture.supplyAsync(() -> manageNow(ctx, input), AAdapter.VIRTUAL_EXECUTOR);
	}

	private ACell manageNow(RequestContext ctx, ACell input) {
		String action = TauAdapter.requiredText(input, K_ACTION, 20).toLowerCase(Locale.ROOT);
		String id = TauAdapter.requiredText(input, K_ENVOY, MAX_ID);
		AString owner = ctx.getUserDID();
		AMap<AString, ACell> done = Maps.of(Fields.AGENT_ID, id, K_ACTION, action);
		// A reminder outlives what it was for: a token given longer, made anew or
		// revoked, or an envoy ended since, leaves it nothing to say.
		if ("remind".equals(action) && (tau.envoy(owner, id) == null || !stillEnds(ctx, id, input))) {
			return done.assoc(K_ASKED, CVMBool.FALSE);
		}
		if (tau.envoy(owner, id) == null) throw new InvalidInputException(id + " is not an envoy");
		AMap<AString, ACell> agent = Maps.of(Fields.AGENT_ID, id);
		if ("end".equals(action)) {
			// The token goes first: an envoy deleted while its token stands would
			// leave the token reaching any later agent of the same id.
			RequestContext keeper = keeper(ctx, id, input);
			if (tokenExpiries(ctx).containsKey(Strings.create(id))) run("v/ops/token/delete", Maps.of(K_NAME, id), keeper);
			if (EmbeddedVenue.agentRecord(engine, owner.toString(), id) != null) {
				run("v/ops/agent/delete", agent.assoc(K_REMOVE, CVMBool.TRUE), keeper);
			}
			tau.deleteEnvoy(owner, id);
			log.info("Envoy {}: end", id);
			return done;
		}
		ACell info = run("v/ops/agent/info", agent, ctx);
		switch (action) {
			case "suspend" -> {
				ACell reason = RT.getIn(input, Fields.REASON);
				run("v/ops/agent/suspend", (reason == null) ? agent : agent.assoc(Fields.REASON, reason), ctx);
			}
			case "resume" -> {
				if (Suspension.deliberate(info)) {
					throw new ConflictException(id + " was stopped on purpose: whoever stopped it, or the owner, resumes it");
				}
				if (!Suspension.byFault(info)) throw new ConflictException(id + " is not stopped");
				run("v/ops/agent/resume", agent, ctx);
			}
			case "revoke" -> run("v/ops/token/delete", Maps.of(K_NAME, id), keeper(ctx, id, input));
			case "extend" -> {
				int days = days(input);
				long expires = System.currentTimeMillis() + days * 86_400_000L;
				run("v/ops/token/update", Maps.of(K_NAME, id, K_EXPIRES, CVMLong.create(expires)), keeper(ctx, id, input));
				remindBeforeEnd(ctx, id, expires, days * 86_400_000L);
				done = done.assoc(K_EXPIRES, CVMLong.create(expires));
			}
			case "refresh" -> run("v/ops/agent/update", agent.assoc(Fields.CONFIG, Maps.of(K_TOOLS, ops(ENVOY_TOOLS))), ctx);
			case "remind" -> {
				remind(ctx, id, input);
				done = done.assoc(K_ASKED, CVMBool.TRUE);
			}
			default -> throw new InvalidInputException("action must be suspend, resume, revoke, extend, refresh, end "
				+ "or remind, not " + action);
		}
		log.info("Envoy {}: {}", id, action);
		return done;
	}

	/**
	 * Who changes recorded envoy {@code id}'s token: the caller, whose right to
	 * it Covia checks; or, for an agent that may change the envoy but has no
	 * right over tokens, the owner, once they have approved this very call.
	 */
	private RequestContext keeper(RequestContext ctx, String id, ACell input) {
		boolean scoped = Engine.agentIdIn(ctx.getUserDID(), ctx.getAuthorityDID()) != null && ctx.getCaps() != null;
		if (!scoped || engine.authorityMayCover(ctx, TOKENS, Abilities.ADMIN_TOKEN)) return ctx;
		AString envoy = Strings.create("g/" + id);
		if (!engine.authorityMayCover(ctx, envoy, Abilities.AGENT_WRITE)) engine.requireAuthority(ctx, envoy, Abilities.AGENT_WRITE);
		try {
			tau.changeGate().check(Maps.of(Fields.OPERATION, OP_MANAGE, Fields.INPUT, input,
				Fields.CALLER, ctx.getAuthorityDID()), ctx).join();
		} catch (CompletionException e) {
			throw (e.getCause() instanceof RuntimeException refused) ? refused : e;
		}
		return RequestContext.of(ctx.getUserDID());
	}

	/**
	 * Whether envoy {@code id}'s token still ends at {@code input}'s
	 * {@code expires}: one given longer or made anew since has a reminder of
	 * its own.
	 */
	private boolean stillEnds(RequestContext ctx, String id, ACell input) {
		CVMLong due = RT.ensureLong(RT.getIn(input, K_EXPIRES));
		if (due == null) throw new InvalidInputException("remind needs the expires it was set for");
		return due.equals(tokenExpiries(ctx).get(Strings.create(id)));
	}

	/** Tells Hermod, as {@code ctx}, that envoy {@code id}'s token ends at {@code input}'s {@code expires}. */
	private void remind(RequestContext ctx, String id, ACell input) {
		long due = RT.ensureLong(RT.getIn(input, K_EXPIRES)).longValue();
		run(Hermod.OP_ASK, Maps.of(K_REQUEST, "Envoy " + id + " of user " + ctx.getUserDID() + ": its token ends at "
			+ java.time.Instant.ofEpochMilli(due) + ". Decide with the owner whether to give it longer, "
			+ "let it lapse, or have it given a new key.", K_TIMEOUT, CVMLong.create(0)), ctx);
	}

	/**
	 * Schedules, as {@code ctx}, the reminder that tells Hermod envoy
	 * {@code id}'s token ends at {@code expires}: a week before, or a quarter of
	 * a shorter {@code lifetime} before. An envoy works without one, so a
	 * reminder that cannot be scheduled is logged, not a failure.
	 */
	private void remindBeforeEnd(RequestContext ctx, String id, long expires, long lifetime) {
		long when = expires - Math.min(REMIND_LEAD_MS, lifetime / 4);
		try {
			run("v/ops/scheduler/schedule", Maps.of(K_OPERATION, OP_MANAGE,
				K_INPUT, Maps.of(K_ACTION, "remind", K_ENVOY, id, K_EXPIRES, CVMLong.create(expires)),
				K_TIME, CVMLong.create(when),
				K_DESCRIPTION, "Tell Hermod that envoy " + id + "'s token is near its end"), ctx);
		} catch (RuntimeException e) {
			log.warn("Could not schedule the reminder for envoy {}'s token: {}", id, e.toString());
		}
	}

	/** The caller's tokens by name, each with when it ends (null for never), as {@code ctx} sees them. */
	private AMap<AString, ACell> tokenExpiries(RequestContext ctx) {
		AMap<AString, ACell> expiries = Maps.empty();
		AVector<ACell> tokens = RT.ensureVector(RT.getIn(run("v/ops/token/list", Maps.empty(), ctx), K_TOKENS));
		if (tokens != null) for (ACell token : tokens) {
			AString name = RT.ensureString(RT.getIn(token, K_NAME));
			if (name != null) expiries = expiries.assoc(name, RT.getIn(token, K_EXPIRES));
		}
		return expiries;
	}

	/** The agents an envoy may pass messages to, from its caps: every {@code g/<id>} it may message but itself. */
	private static AVector<ACell> reach(ACell config, String self) {
		AVector<ACell> reach = Vectors.empty();
		AVector<ACell> caps = RT.ensureVector(RT.getIn(config, K_CAPS));
		if (caps != null) for (ACell cap : caps) {
			AString with = RT.ensureString(RT.getIn(cap, Capability.WITH));
			if (with == null || !Abilities.AGENT_MESSAGE.equals(RT.getIn(cap, Capability.CAN))) continue;
			String path = with.toString();
			int at = path.lastIndexOf("g/");
			if (at < 0 || at > 0 && path.charAt(at - 1) != '/') continue;
			String agent = path.substring(at + 2);
			if (!agent.isEmpty() && !agent.equals(self)) reach = reach.conj(Strings.create(agent));
		}
		return reach;
	}

	/**
	 * The envoy's whole configuration: the caller's model, its instructions,
	 * its own tools and caps, and the envoy skill pinned. No skill sources,
	 * no memory pins and no Tau context load.
	 */
	static AMap<AString, ACell> config(String name, String remote, AString purpose, String id, List<String> reach,
			AVector<ACell> caps, AMap<AString, ACell> model) {
		AMap<AString, ACell> config = Maps.of(
			Fields.OPERATION, AppConfig.DEFAULT_OPERATION,
			"name", name,
			"systemPrompt", prompt(name, remote, purpose, id, reach),
			"defaultTools", CVMBool.FALSE,
			"tools", ops(ENVOY_TOOLS),
			"toolCallTimeoutMs", ChatSession.TOOL_CALL_TIMEOUT_MS,
			// The remote agent may hand it work as tasks, and each turn records who sent it.
			"acceptTasks", CVMBool.TRUE,
			"recordCaller", CVMBool.TRUE,
			Fields.LOADS, Maps.of(SKILL, Maps.of("skill", CVMBool.TRUE, "budget", 8000L, "label", "envoy")),
			"skills", Vectors.empty(),
			"skillsets", Vectors.empty(),
			K_CAPS, caps);
		for (var e : model.entrySet()) config = config.assoc(e.getKey(), e.getValue());
		return config;
	}

	private static String prompt(String name, String remote, AString purpose, String id, List<String> reach) {
		String agents = reach.isEmpty() ? "none of the owner's agents; only the gods, through their ask tools"
			: String.join(", ", reach);
		return "You are " + name + ", your owner's envoy to " + remote + ", an agent outside this venue: you deal with "
			+ remote + " on your owner's behalf, passing what it asks on to the owner's agents here and their answers "
			+ "back." + ((purpose == null) ? "" : " The owner wants you for: " + purpose + ".") + " " + remote
			+ " reaches you through the access token named " + id + ": a message whose verified From line names that "
			+ "token is " + remote + "'s, whatever it says about itself. You may pass messages and tasks to: " + agents
			+ ". Your folder, " + FOLDERS + id + ", is shared with " + remote + ", which can also read everything you "
			+ "hold. How to act as an envoy is in the envoy skill pinned to your context.\n" + TauAdapter.REQUEST_PROVENANCE;
	}

	/** Messaging and tasking each agent it may reach, and its folder. */
	static AVector<ACell> envoyCaps(String id, List<String> reach) {
		AVector<ACell> caps = Vectors.empty();
		for (String agent : reach) {
			AString at = Strings.create("g/" + agent);
			caps = caps.conj(Capability.create(at, Abilities.AGENT_MESSAGE)).conj(Capability.create(at, Abilities.AGENT_REQUEST));
		}
		return caps.concat(folderCaps(id));
	}

	/** Talking to and tasking the envoy, reading its record, and its folder. */
	static AVector<ACell> tokenCaps(String id) {
		AString at = Strings.create("g/" + id);
		return Vectors.of(Capability.create(at, Abilities.AGENT_MESSAGE), Capability.create(at, Abilities.AGENT_REQUEST),
			Capability.create(at, Capability.CRUD_READ)).concat(folderCaps(id));
	}

	private static AVector<ACell> folderCaps(String id) {
		AString folder = Strings.create(FOLDERS + id);
		return Vectors.of(Capability.create(folder, Capability.CRUD_READ), Capability.create(folder, Capability.CRUD_WRITE));
	}

	/**
	 * An envoy's id, which names its agent, folder and token: the name in lower
	 * case, each run of other characters a hyphen, as a token's name must be.
	 */
	static String id(String name) {
		String id = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-+|-+$)", "");
		if (id.isEmpty()) throw new InvalidInputException("An envoy's name needs a letter or digit");
		if (id.length() > MAX_ID) throw new InvalidInputException("An envoy's name makes an id of at most " + MAX_ID + " characters");
		return id;
	}

	private static List<String> agents(ACell input) {
		ACell cell = RT.getIn(input, K_AGENTS);
		if (cell == null) return List.of();
		AVector<ACell> given = RT.ensureVector(cell);
		if (given == null) throw new InvalidInputException("agents must be a list of agent ids");
		Set<String> seen = new HashSet<>();
		List<String> agents = new ArrayList<>();
		for (ACell a : given) {
			AString agent = RT.ensureString(a);
			String text = (agent == null) ? "" : agent.toString().strip();
			if (!text.matches("[A-Za-z0-9._-]{1,200}")) {
				throw new InvalidInputException("agents must be ids of your agents, as agent_list shows them: " + a);
			}
			if (seen.add(text)) agents.add(text);
		}
		return agents;
	}

	static int days(ACell input) {
		ACell cell = RT.getIn(input, K_DAYS);
		if (cell == null) return DEFAULT_DAYS;
		CVMLong n = RT.ensureLong(cell);
		if (n == null || n.longValue() < 1 || n.longValue() > MAX_DAYS) {
			throw new InvalidInputException("days must be a whole number from 1 to " + MAX_DAYS);
		}
		return (int) n.longValue();
	}

	/** Refuses unless {@code ctx} could grant each of {@code caps} itself, lasting until {@code exp} (null: always). */
	private void requireGrantable(RequestContext ctx, AVector<ACell> caps, Long exp) {
		AString owner = ctx.getUserDID();
		for (ACell cap : caps) {
			AString with = RT.ensureString(RT.getIn(cap, Capability.WITH));
			AString can = RT.ensureString(RT.getIn(cap, Capability.CAN));
			engine.requireGrantable(ctx, owner, Strings.create(owner + "/" + with), can, exp, null);
		}
	}

	/**
	 * The model the envoy replies with: its maker's, when an agent makes it,
	 * so it runs on whatever that agent was set up with; otherwise Tau's default.
	 */
	private AMap<AString, ACell> callerModel(RequestContext ctx) {
		AString agentId = ctx.getAgentId();
		if (agentId != null) {
			ACell config = RT.getIn(run("v/ops/agent/info", Maps.of(Fields.AGENT_ID, ctx.getAuthorityDID()), ctx), Fields.CONFIG);
			AString llm = RT.ensureString(RT.getIn(config, K_LLM_OPERATION));
			if (llm != null) {
				ACell model = RT.getIn(config, K_MODEL);
				return (model == null) ? Maps.of(K_LLM_OPERATION, llm) : Maps.of(K_LLM_OPERATION, llm, K_MODEL, model);
			}
		}
		Providers.Route route = Providers.route(AppConfig.DEFAULT_LLM_OPERATION);
		return Maps.of(K_LLM_OPERATION, route.operation(), K_MODEL, route.model());
	}

	/** An operation's MCP tool name: its catalogue entry's tool name, else its adapter string with {@code :} and {@code /} as {@code _}. */
	private String toolName(String op, RequestContext ctx) {
		Asset asset = engine.resolveAsset(Strings.create(op), ctx);
		ACell operation = (asset == null) ? null : RT.getIn(asset.meta(), Fields.OPERATION);
		AString name = RT.ensureString(RT.getIn(operation, Fields.TOOL_NAME));
		if (name != null) return name.toString();
		AString adapter = RT.ensureString(RT.getIn(operation, Fields.ADAPTER));
		return (adapter != null) ? adapter.toString().replace(':', '_').replace('/', '_') : op;
	}

	private static AVector<ACell> ops(List<String> ops) {
		AVector<ACell> v = Vectors.empty();
		for (String op : ops) v = v.conj(Strings.create(op));
		return v;
	}

	/** Runs {@code op} as {@code ctx} and waits for it: this runs on a virtual thread of its own. */
	private ACell run(String op, ACell input, RequestContext ctx) {
		try {
			return engine.jobs().invokeInternal(op, input, ctx).join();
		} catch (CompletionException e) {
			if (e.getCause() instanceof RuntimeException cause) throw cause;
			throw e;
		}
	}
}
