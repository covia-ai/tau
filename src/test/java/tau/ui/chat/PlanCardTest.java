package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import tau.plan.PlanRefusal;
import tau.plan.PlanStatus;
import tau.ui.ReadsLook;

/** A refused included-model turn shows the plan's card; any other failure, and any failure with the plan off, does not. */
@ReadsLook
class PlanCardTest {

	private static final ChatPanel.PlanCards CARDS = new ChatPanel.PlanCards() {
		public PlanStatus status() {
			return null;
		}

		public void act(PlanRefusal.Action action) {
		}
	};

	@Test
	void withThePlanOffNoFailureIsAPlanCard() {
		ChatPanel chat = new ChatPanel();
		assertFalse(chat.appendPlanRefusal(new RuntimeException("HTTP 402, plan_limit_reached: used up")));
	}

	@Test
	void onlyThePlansCodesMakeACard() {
		ChatPanel chat = new ChatPanel();
		chat.setPlanCards(CARDS);
		assertTrue(chat.appendPlanRefusal(new RuntimeException("wrapped",
			new RuntimeException("LLM call failed: HTTP 402, plan_daily_limit_reached: today"))));
		assertFalse(chat.appendPlanRefusal(new RuntimeException("HTTP 500 from the provider")));
		assertFalse(chat.appendPlanRefusal(new RuntimeException("HTTP 402, insufficient_credits")));
		assertTrue(chat.appendPlanRefusal(new RuntimeException("(HTTP 429, plan_rate_limited: Too many)")));
	}

	/** A plan's cards whose status and refresh the test controls. */
	static class Cards implements ChatPanel.PlanCards {
		volatile PlanStatus status;
		volatile boolean included;
		final java.util.List<Runnable> refreshed = new java.util.concurrent.CopyOnWriteArrayList<>();
		volatile java.util.concurrent.CompletableFuture<Boolean> raise = new java.util.concurrent.CompletableFuture<>();

		public PlanStatus status() {
			return status;
		}

		public void act(PlanRefusal.Action action) {
		}

		public boolean includedInUse() {
			return included;
		}

		public void onRefreshed(Runnable r) {
			refreshed.add(r);
		}

		public java.util.concurrent.CompletionStage<Boolean> raiseToday() {
			return raise;
		}
	}

	static PlanStatus status(int dailyLimitPercent, boolean stopped) {
		String json = tau.plan.PlanStub.status("active", 10).replace("\"dailyLimitPercent\":100", "\"dailyLimitPercent\":" + dailyLimitPercent);
		if (stopped) json = json.replace("\"backgroundAllowed\":true", "\"backgroundAllowed\":true,\"serviceStopped\":true");
		return PlanStatus.parse(json);
	}

	static javax.swing.JComponent card(ChatPanel chat) {
		return (javax.swing.JComponent) find(chat, "plan-refusal");
	}

	static java.awt.Component find(java.awt.Container c, String name) {
		for (java.awt.Component k : c.getComponents()) {
			if (name.equals(k.getName())) return k;
			if (k instanceof java.awt.Container cc) {
				java.awt.Component f = find(cc, name);
				if (f != null) return f;
			}
		}
		return null;
	}

	static javax.swing.AbstractButton action(ChatPanel chat, PlanRefusal.Action a) {
		return (javax.swing.AbstractButton) find(card(chat), "plan-action-" + a.name());
	}

	static void settle() throws Exception {
		javax.swing.SwingUtilities.invokeAndWait(() -> {
		});
	}

	private static final String DAILY = "LLM call failed: (HTTP 402, plan_daily_limit_reached: Today's limit)";

	@Test
	void aCardIsDrawnAgainWhenTheRefreshedStatusLands() throws Exception {
		Cards cards = new Cards();
		ChatPanel chat = new ChatPanel();
		chat.setPlanCards(cards);
		assertTrue(chat.appendPlanRefusal(new RuntimeException(DAILY)));
		assertNull(action(chat, PlanRefusal.Action.RAISE_TODAY), "not offered while the limit is unknown");
		cards.status = status(50, false);
		for (Runnable r : cards.refreshed) r.run();
		settle();
		assertNotNull(action(chat, PlanRefusal.Action.RAISE_TODAY), "the refreshed status shows today's limit is lowered");
	}

	@Test
	void raisingTodaysLimitReplacesTheCardsNextSteps() throws Exception {
		Cards cards = new Cards();
		cards.status = status(50, false);
		ChatPanel chat = new ChatPanel();
		chat.setPlanCards(cards);
		assertTrue(chat.appendPlanRefusal(new RuntimeException(DAILY)));
		action(chat, PlanRefusal.Action.RAISE_TODAY).doClick();
		cards.raise.complete(true);
		settle();
		settle();
		for (PlanRefusal.Action a : PlanRefusal.Action.values()) assertNull(action(chat, a), "no step left after a raise: " + a);
	}

	@Test
	void theStopSwitchInTheStatusMakesTheStoppedCard() {
		Cards cards = new Cards();
		cards.status = status(100, true);
		ChatPanel chat = new ChatPanel();
		chat.setPlanCards(cards);
		assertTrue(chat.appendPlanRefusal(new RuntimeException("(HTTP 402, plan_paused: plan_paused: x)")));
		assertEquals(PlanRefusal.STOPPED, card(chat).getClientProperty("plan-code"));
		assertNull(action(chat, PlanRefusal.Action.MANAGE_BILLING));
	}

	@Test
	void aMissingTokenIsACardOnAnyModel() {
		ChatPanel chat = new ChatPanel();
		chat.setPlanCards(new Cards());
		assertTrue(chat.appendPlanRefusal(new RuntimeException("API key not found for provider 'openrouter' at s/TAU_PLAN_TOKEN")));
		assertEquals(PlanRefusal.NOT_LINKED, card(chat).getClientProperty("plan-code"));
	}

	@Test
	void aRefusedTokenSaysToSendAgainUntilTheNewOneIsRefusedToo() throws Exception {
		boolean[] refused = new boolean[1];
		Cards cards = new Cards() {
			public boolean signInRefused() {
				return refused[0];
			}
		};
		ChatPanel chat = new ChatPanel();
		chat.setPlanCards(cards);
		assertTrue(chat.appendPlanRefusal(new RuntimeException("LLM call failed: (HTTP 401, plan_token_expired: x)")));
		assertEquals(PlanRefusal.TOKEN, card(chat).getClientProperty("plan-code"));
		refused[0] = true;
		for (Runnable r : cards.refreshed) r.run();
		settle();
		assertEquals(PlanRefusal.SIGN_IN_REFUSED, card(chat).getClientProperty("plan-code"));
	}

	private static final String UNREACHABLE = "LLM call failed (v/ops/langchain/openrouter): Could not reach model provider "
		+ "openrouter for model anthropic/claude-haiku-5.5, or the connection failed; check the url and retry";

	@Test
	void anUnreachableGatewayIsACardOnlyOnAnIncludedModel() {
		ChatPanel onPlan = new ChatPanel();
		onPlan.setPlanCards(new ChatPanel.PlanCards() {
			public PlanStatus status() {
				return null;
			}

			public void act(PlanRefusal.Action action) {
			}

			public boolean includedInUse() {
				return true;
			}
		});
		assertTrue(onPlan.appendPlanRefusal(new RuntimeException(UNREACHABLE)));
		// On the owner's own OpenRouter key the same failure is the provider's, and keeps the usual problem.
		ChatPanel ownKey = new ChatPanel();
		ownKey.setPlanCards(CARDS);
		assertFalse(ownKey.appendPlanRefusal(new RuntimeException(UNREACHABLE)));
	}
}
