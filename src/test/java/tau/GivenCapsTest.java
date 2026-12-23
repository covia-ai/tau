package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import covia.exception.AuthException;
import covia.grid.Principals;
import covia.venue.RequestContext;
import tau.model.AgentPermissions;

/**
 * An agent's permissions given in any of the forms Covia takes a config in:
 * only one that can be read where it is given goes any further, whichever god
 * or agent gives it.
 */
class GivenCapsTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static final AMap<AString, ACell> READ = Maps.of("with", "w/", "can", "crud/read");
	private static final AMap<AString, ACell> ALL = Maps.of("with", "", "can", "*");
	private static final AMap<AString, ACell> MORE = Maps.of("caps", Vectors.of(READ, ALL));

	/** {@link #MORE} in each form but the plain one, the reference to one kept at {@code w/kept-config}. */
	private static final List<ACell> FORMS = List.of(
		Maps.of("agent", Maps.of("config", MORE)),
		Maps.of("agent", Maps.of("config", Maps.of("caps", "unrestricted"))),
		Maps.of("caps", Vectors.of(READ), "agent", Maps.of("config", MORE)),
		Vectors.of(MORE),
		Vectors.of(Maps.of("caps", Vectors.of(READ)), MORE),
		Strings.create("{\"caps\":[{\"with\":\"\",\"can\":\"*\"}]}"),
		Strings.create("w/kept-config"));

	@BeforeAll
	static void gods() {
		Gods.ensureAll(shared.venue(), SharedVenue.GOD_LLM);
	}

	@Test
	void onlyThePlainFormIsRead() {
		String create = "v/ops/agent/create", update = "v/ops/agent/update";
		for (ACell form : FORMS) {
			for (String op : List.of(create, update, "v/ops/agent/fork", "v/ops/agent/from-skills")) {
				GivenCaps given = GivenCaps.of(op, Maps.of("config", form));
				assertFalse(given.readable(), op + " " + form);
				assertTrue(given.sets(), "so it may set anything");
				assertTrue(TauAdapter.makesUnrestricted(given));
			}
		}
		GivenCaps plain = GivenCaps.of(update, Maps.of("config", MORE));
		assertTrue(plain.readable() && plain.sets());
		assertEquals(MORE.get(Strings.create("caps")), plain.caps());
		assertFalse(GivenCaps.of(update, Maps.of("config", Maps.of("model", "x"))).sets(), "an update that names none leaves them");
		assertFalse(GivenCaps.of(update, Maps.empty()).sets());
		assertTrue(GivenCaps.of(create, Maps.empty()).sets(), "a new agent has some whether named or not");
		assertFalse(GivenCaps.of(create, Maps.of("definition", "w/an-agent")).readable(), "a definition brings its own");
		assertTrue(GivenCaps.of(create, Maps.of("definition", "w/an-agent", "config", MORE)).readable(), "but not over the call's");
		assertFalse(GivenCaps.of("v/ops/agent/fork", Maps.of("sourceId", "other")).readable(), "a fork has its source's");
		assertFalse(GivenCaps.of("v/ops/agent/chat", Maps.of("config", FORMS.get(0))).sets(), "nothing else configures one");
	}

	@Test
	void noGodGivesPermissionsInAFormThatHidesThem() throws Exception {
		AString owner = owner("given-caps-gods");
		run(RequestContext.of(owner), "v/ops/covia/write", Maps.of("path", "w/kept-config", "value", MORE));
		run(RequestContext.of(owner), "v/ops/agent/create", Maps.of("agentId", "held", "config", Maps.of("caps", Vectors.of(READ))));
		for (God god : List.of(Odin.GOD, Thor.GOD, Eir.GOD)) {
			for (ACell form : FORMS) {
				refused(() -> as(god, owner, "v/ops/agent/update", Maps.of("agentId", "held", "config", form)));
				assertEquals(Vectors.of(READ), caps(owner, "held"), god.id() + " " + form);
			}
			refused(() -> as(god, owner, "v/ops/agent/update", Maps.of("agentId", "held", "controller", owner)));
		}
		refused(() -> as(Odin.GOD, owner, "v/ops/agent/create", Maps.of("agentId", "new", "definition", "w/kept-config")));
		refused(() -> as(Odin.GOD, owner, "v/ops/agent/create", Maps.of("agentId", "new", "config", FORMS.get(0))));
		assertNull(EmbeddedVenue.agentRecord(shared.venue().engine(), owner.toString(), "new"));
		assertEquals(0, open(owner), "refused, not asked: no card could say what it gives");

		as(Eir.GOD, owner, "v/ops/agent/update", Maps.of("agentId", "held", "config", Maps.of("systemPrompt", "Be brief.")));
		assertEquals("Be brief.", String.valueOf(RT.getIn(record(owner, "held"), "config", "systemPrompt")), "the plain form still works");
	}

	@Test
	void norDoesAnAssistantThroughTheChangeGate() throws Exception {
		AString owner = owner("given-caps-gate");
		run(RequestContext.of(owner), "v/ops/covia/write", Maps.of("path", "w/kept-config", "value", MORE));
		run(RequestContext.of(owner), "v/ops/agent/create", Maps.of("agentId", "Tau", "config", Maps.of("caps", AgentPermissions.ASSISTANT)));
		RequestContext tau = shared.venue().engine().context(owner, Principals.agentDID(owner, Strings.create("Tau")));
		for (ACell form : FORMS) {
			Throwable why = assertThrows(Exception.class, () -> run(tau, "v/ops/agent/create", Maps.of("agentId", "new", "config", form)));
			assertTrue(rootMessage(why).contains(ChangeGate.UNREADABLE), rootMessage(why));
			assertNull(record(owner, "new"));
		}
		assertEquals(0, open(owner));
		assertThrows(Exception.class, () -> run(tau, "v/ops/agent/create", Maps.of("agentId", "new", "config", Maps.of("caps", Vectors.of(READ)))));
		assertEquals(1, open(owner), "given plainly, the owner is asked");
	}

	private static ACell as(God god, AString owner, String op, ACell input) throws Exception {
		return run(GodContexts.of(shared.venue(), god.id()), god.runOp(),
			Maps.of("operation", op, "input", input, "user", owner, "reason", "Testing what a god may give."));
	}

	private static ACell run(RequestContext ctx, String op, ACell input) throws Exception {
		return shared.venue().engine().jobs().invokeInternal(op, input, ctx).get(20, TimeUnit.SECONDS);
	}

	private static void refused(org.junit.jupiter.api.function.Executable call) {
		Throwable root = assertThrows(Exception.class, call);
		while (root.getCause() != null && root.getCause() != root) root = root.getCause();
		assertInstanceOf(AuthException.class, root, String.valueOf(root));
	}

	private static String rootMessage(Throwable t) {
		while (t.getCause() != null && t.getCause() != t) t = t.getCause();
		return String.valueOf(t.getMessage());
	}

	private static ACell record(AString owner, String agent) {
		return EmbeddedVenue.agentRecord(shared.venue().engine(), owner.toString(), agent);
	}

	private static AVector<ACell> caps(AString owner, String agent) {
		return RT.ensureVector(RT.getIn(record(owner, agent), "config", "caps"));
	}

	private static int open(AString owner) {
		return (int) Inbox.parse(shared.venue().inbox(owner.toString()), owner.toString()).stream().filter(Inbox.Request::open).count();
	}

	private static AString owner(String name) {
		AString did = Strings.create(Identity.of(name).userDID(shared.venue().did()));
		shared.venue().engine().getVenueState().users().ensure(did.toString());
		// Every card here is left to stand once the call has given up.
		return ShortGateWaits.givingUpSoon(did);
	}
}
