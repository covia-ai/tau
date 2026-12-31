package tau.ui.inspect;

import org.junit.jupiter.api.Test;

import tau.ui.ChangesLook;
import tau.ui.LAF;
import tau.ui.OnEventThread;

/** An agent's page fits in Tau's own looks and faces, whose measures are other than Java's. Headless. */
@ChangesLook
@OnEventThread
class AgentCardsLookTest {

	@Test
	void nothingRunsPastThePageInTausOwnLooks() throws Exception {
		LAF.init(null, LAF.LIGHT, null, false, null);
		AgentCardsTest.nothingRunsPast();
		LAF.init(null, LAF.DARK, null, true, null);
		AgentCardsTest.nothingRunsPast();
	}
}
