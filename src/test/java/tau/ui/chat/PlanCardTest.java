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
