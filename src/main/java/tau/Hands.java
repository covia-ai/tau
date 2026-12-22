package tau;

import java.util.Set;
import java.util.TreeSet;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Blob;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.adapter.AuthAdapter;
import covia.adapter.token.TokenAdapter;
import covia.api.Fields;
import covia.grid.Attribution;
import covia.grid.Principals;
import covia.venue.Agent;
import covia.venue.Engine;
import covia.venue.RequestContext;

/**
 * Who had a hand in a call: the agent or god that made it, whoever wrote in the
 * chat it was made from, and the access tokens they came by. Read from what
 * Covia records, a call's route and an agent's chat, never from what anyone
 * says. The owner is nobody's hand but their own, so is left out.
 * {@link Approvals} uses it to keep an agent from having its own request
 * approved.
 *
 * <p>Covia records one step back: who wrote to an agent, not who had asked
 * them to. So everyone is known only when each message was the owner's, in
 * Tau or through a login or an access token; one from another agent, a
 * schedule or a message channel adds {@link #UNKNOWN}. Swaying an agent by
 * what it reads, a file or a post in a room, isn't recorded at all, and nothing
 * here can tell.</p>
 */
final class Hands {

	/** Stands for someone the records don't name: what it is part of could be anyone's. */
	static final String UNKNOWN = "?";

	private static final AString K_HANDS = Strings.intern("hands");
	private static final AString TAU = Strings.intern("brightside");

	private final Engine engine;
	private final Set<String> hands = new TreeSet<>();
	private final String owner;

	private Hands(Engine engine, AString owner) {
		this.engine = engine;
		this.owner = String.valueOf(owner);
	}

	/** Who had a hand in the call {@code ctx} makes; {@link #UNKNOWN} among them when not everyone can be told. */
	static Set<String> in(Engine engine, RequestContext ctx) {
		Hands h = new Hands(engine, ctx.getUserDID());
		h.add(ctx.getAuthorityDID());
		h.add(ctx.getCaller());
		for (ACell token : ctx.getTokens()) h.token(token);
		RequestContext.ExecutionScope scope = ctx.getExecutionScope();
		if (scope != null && scope.agentId() != null) h.chat(scope.ownerDID(), scope.agentId(), scope.sessionId());
		else h.route(ctx.getRoute());
		return h.hands;
	}

	/** Who had a hand in what {@code owner}'s agent asks in one of its chats. */
	static Set<String> in(Engine engine, String owner, String agent, String chat) {
		AString did = Strings.create(owner), id = Strings.create(agent);
		Hands h = new Hands(engine, did);
		h.add(Principals.agentDID(did, id));
		h.chat(did, id, Blob.parse(String.valueOf(chat)));
		return h.hands;
	}

	/** Who had a hand in a request someone else than Tau put in the owner's Inbox. */
	static Set<String> in(Engine engine, OwnAsks.Open request) {
		Hands h = new Hands(engine, request.inbox());
		AString caller = Attribution.caller(request.record(), request.inbox());
		h.add(caller);
		if (Principals.isAgentDID(caller)) {
			h.chat(Principals.userOf(caller), Principals.agentIdOf(caller), RT.getIn(request.record(), Fields.SESSION_ID));
		} else {
			h.route(RT.ensureVector(request.record().get(Fields.ROUTE)));
		}
		return h.hands;
	}

	/**
	 * {@code ctx} carrying who had a hand in it, for a god to enter someone's
	 * account by: what is run there no longer says which of the god's chats it
	 * came from.
	 */
	static RequestContext carried(Engine engine, RequestContext ctx) {
		return ctx.via(TAU, Maps.of(K_HANDS, String.join(" ", in(engine, ctx))));
	}

	private void add(AString principal) {
		if (principal == null) return;
		String p = principal.toString();
		// The venue in its own name is Tau itself, or the owner as its operator.
		if (!p.equals(owner) && !principal.equals(engine.getDIDString())) hands.add(p);
	}

	private void token(ACell reference) {
		ACell name = RT.getIn(reference, Fields.NAME);
		hands.add((name == null) ? UNKNOWN : "token:" + name);
	}

	/** Adds whom {@code route} names, and {@link #UNKNOWN} unless it starts with the owner, a login or a token. */
	private void route(AVector<ACell> route) {
		boolean known = false;
		for (long i = 0; route != null && i < route.count(); i++) {
			ACell step = route.get(i), via = RT.getIn(step, Fields.VIA);
			if (RT.getIn(step, RequestContext.ROUTE_ELIDED) != null) hands.add(UNKNOWN);
			add(RT.ensureString(RT.getIn(step, Fields.PRINCIPAL)));
			if (Strings.create(TokenAdapter.NAME).equals(via)) token(step);
			if (i == 0) {
				known = CVMBool.TRUE.equals(RT.getIn(step, RequestContext.ROUTE_DIRECT))
					|| Strings.create(TokenAdapter.NAME).equals(via) || Strings.create(AuthAdapter.NAME).equals(via);
			}
			// Written by Tau alone, over every step before it.
			if (TAU.equals(via) && RT.getIn(step, K_HANDS) instanceof AString carried) {
				for (String hand : carried.toString().split(" ")) if (!hand.equals(owner)) hands.add(hand);
				known = true;
			}
		}
		if (!known) hands.add(UNKNOWN);
	}

	/** Adds whoever has written in an agent's chat, and {@link #UNKNOWN} when it can't be read. */
	private void chat(AString user, AString agent, ACell session) {
		AVector<ACell> turns = (user == null || agent == null || session == null) ? null
			: PrivateChats.conversation(PrivateChats.session(engine, user.toString(), agent.toString(), session));
		boolean asked = false;
		for (long i = 0; turns != null && i < turns.count(); i++) {
			AMap<AString, ACell> turn = RT.ensureMap(turns.get(i));
			if (turn == null || !Agent.ROLE_USER.equals(turn.get(Agent.K_ROLE))) continue;
			ACell source = turn.get(Agent.K_SOURCE);
			// The venue's own notes to the agent, and what its own calls gave back, ask nothing of it.
			if (Agent.SOURCE_TRANSITION.equals(source) || Agent.SOURCE_TOOL_OUTCOME.equals(source)) continue;
			asked = true;
			add(RT.ensureString(turn.get(Fields.CALLER)));
			route(RT.ensureVector(turn.get(Fields.ROUTE)));
		}
		if (!asked) hands.add(UNKNOWN);
	}
}
