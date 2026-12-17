package tau.chat;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import tau.SessionHistory;
import tau.WebGateway;

/**
 * What became of the steps that stopped to wait for the owner: when the owner
 * answers in the Inbox after the call gave up, Tau carries the chat on with a
 * line in their name saying what they chose ({@link WebGateway#answerIn}). Each
 * such line answers the earliest waiting step not yet answered, so the step's
 * chip can say Approved, Allowed, Declined or Blocked rather than go on
 * waiting.
 */
public final class WaitAnswers {

	private WaitAnswers() {
	}

	/** Each answered waiting step in {@code items}, by identity, to the answer's words. */
	public static Map<SessionHistory.Step, String> of(List<SessionHistory.Item> items) {
		Map<SessionHistory.Step, String> out = new IdentityHashMap<>();
		Deque<SessionHistory.Step> waiting = new ArrayDeque<>();
		for (SessionHistory.Item it : items) {
			if (it instanceof SessionHistory.Activity a) {
				for (SessionHistory.Step s : a.steps()) if (ClaimCheck.waitingForOwner(s)) waiting.add(s);
			} else if (it instanceof SessionHistory.Message m && "user".equals(m.role()) && !waiting.isEmpty()) {
				String answer = WebGateway.answerIn(m.text());
				if (answer != null) out.put(waiting.poll(), answer);
			}
		}
		return out;
	}
}
