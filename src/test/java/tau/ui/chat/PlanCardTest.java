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
	}
}
