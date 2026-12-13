package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Blob;
import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.grid.Principals;
import covia.venue.RequestContext;
import tau.model.AgentPermissions;

/**
 * An overwrite or delete the owner answers in the Inbox after the agent's
 * call gave up waiting carries that chat on with Tau's fixed line, approved
 * or declined, and the approval is still taken by the same call made again.
 */
class ChangeGateResumeTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@BeforeAll
	static void shortWaits() {
		ShortGateWaits.hold();
	}

	@AfterAll
	static void restoreWaits() {
		ShortGateWaits.release();
	}

	@Test
	void anApprovalGivenLateCarriesTheChatOnAndTheSameCallGoesAhead() throws Exception {
		AString owner = owner("gate-late-yes");
		RequestContext tau = inChat(owner);
		run("v/ops/covia/write", Maps.of("path", "w/notes/plan", "value", "first"), tau);
		CompletableFuture<WebGateway.Resumed> carried = watching(owner, () -> {
			Exception waiting = assertThrows(Exception.class,
				() -> run("v/ops/covia/write", Maps.of("path", "w/notes/plan", "value", "second"), tau));
			assertTrue(String.valueOf(rootMessage(waiting)).contains("Waiting for the owner's approval"), rootMessage(waiting));
			answer(owner, true);
		});
		WebGateway.Resumed r = carried.get(10, TimeUnit.SECONDS);
		assertEquals(ChangeGate.RESUME_APPROVED.formatted("change w/notes/plan"), r.text());
		assertEquals("Tau", r.agent());
		run("v/ops/covia/write", Maps.of("path", "w/notes/plan", "value", "second"), tau);
		assertEquals(0, open(owner), "taken by the same call, with no new card");
	}

	@Test
	void aDeclineGivenLateCarriesTheChatOnSayingSo() throws Exception {
		AString owner = owner("gate-late-no");
		RequestContext tau = inChat(owner);
		run("v/ops/covia/write", Maps.of("path", "w/notes/old", "value", "x"), tau);
		CompletableFuture<WebGateway.Resumed> carried = watching(owner, () -> {
			assertThrows(Exception.class, () -> run("v/ops/covia/delete", Maps.of("path", "w/notes/old"), tau));
			answer(owner, false);
		});
		assertEquals(ChangeGate.RESUME_DECLINED.formatted("delete w/notes/old"), carried.get(10, TimeUnit.SECONDS).text());
	}

	@Test
	void theAssistantMintingAnMcpTokenAsksFirst() throws Exception {
		AString owner = owner("gate-mcp-token");
		RequestContext tau = inChat(owner);
		Exception waiting = assertThrows(Exception.class, () -> run("v/ops/mcp/create-token",
			Maps.of("name", "helper", "tools", convex.core.data.Vectors.of("v/ops/covia/read")), tau));
		assertTrue(String.valueOf(rootMessage(waiting)).contains("Waiting for the owner's approval"), rootMessage(waiting));
		assertEquals(1, open(owner), "a card asks the owner before any token is made");
	}

	/** Runs {@code body} while catching what Tau carries on for {@code owner}'s chats, treated as open; others pass through. */
	private static CompletableFuture<WebGateway.Resumed> watching(AString owner, Body body) throws Exception {
		WebGateway web = shared.venue().engine().findAdapter(WebGateway.class);
		CompletableFuture<WebGateway.Resumed> got = new CompletableFuture<>();
		var was = web.resumer;
		var open = web.chatOpen;
		web.resumer = r -> {
			if (r.owner().equals(owner.toString())) got.complete(r);
			else was.accept(r);
		};
		web.chatOpen = c -> c.owner().equals(owner.toString()) || open.test(c);
		try {
			body.run();
			got.get(10, TimeUnit.SECONDS);
		} finally {
			web.resumer = was;
			web.chatOpen = open;
		}
		return got;
	}

	interface Body {
		void run() throws Exception;
	}

	/** The owner's assistant, in a chat. */
	private static RequestContext inChat(AString owner) throws Exception {
		run("v/ops/agent/create", Maps.of("agentId", "Tau", "config", Maps.of("caps", AgentPermissions.ASSISTANT)),
			RequestContext.of(owner));
		AString id = Strings.create("Tau");
		Blob session = Blob.fromHex(String.format("%016x", System.nanoTime()));
		return shared.venue().engine().context(owner, Principals.agentDID(owner, id))
			.inExecution(new RequestContext.ExecutionScope(owner, id, null, session, null, -1L, null));
	}

	private static List<Inbox.Request> requests(AString owner) {
		return Inbox.parse(shared.venue().inbox(owner.toString()), owner.toString());
	}

	private static int open(AString owner) {
		return (int) requests(owner).stream().filter(Inbox.Request::open).count();
	}

	private static void answer(AString owner, boolean ok) throws Exception {
		Inbox.Request r = requests(owner).stream().filter(Inbox.Request::open).findFirst().orElseThrow();
		Inbox.answer(shared.venue().clientAs(owner.toString()), r.id(),
			new Inbox.Answer(Map.of("ok", ok), Map.of(), List.of(), null));
	}

	private static AString owner(String name) {
		AString did = Strings.create(Identity.of(name).userDID(shared.venue().did()));
		shared.venue().engine().getVenueState().users().ensure(did.toString());
		// Every card here is answered after the call gave up, never while it waits.
		return ShortGateWaits.givingUpSoon(did);
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return shared.venue().engine().jobs().invokeInternal(op, input, ctx).get(30, TimeUnit.SECONDS);
	}

	private static String rootMessage(Throwable t) {
		Throwable c = t;
		while (c.getCause() != null && c.getCause() != c) c = c.getCause();
		return String.valueOf(c.getMessage());
	}
}
