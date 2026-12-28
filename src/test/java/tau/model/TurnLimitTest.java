package tau.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** What may be typed as an agent's limit on tool steps: a count Covia would follow, or nothing for the default. */
class TurnLimitTest {

	@Test
	void nothingTypedAsksForTheDefault() {
		assertNull(TurnLimit.parse(""));
		assertNull(TurnLimit.parse("  "));
	}

	@Test
	void aCountIsTakenAsItIsShown() {
		assertEquals(1L, TurnLimit.parse("1"));
		assertEquals(40L, TurnLimit.parse(" 040 "));
		for (long n : new long[] { 1000, TurnLimit.MOST }) {
			assertEquals(n, TurnLimit.parse(Long.toString(n)));
			assertEquals(n, TurnLimit.parse(TurnLimit.words(n)));
		}
	}

	@Test
	void whatCoviaWouldPassOverIsRefused() {
		for (String typed : new String[] { "0", "000", "-1", "+5", "1.5", "1,5", "1,00", "1e3", "ten", "2147483648",
			"99999999999999999999999" }) {
			assertThrows(IllegalArgumentException.class, () -> TurnLimit.parse(typed), typed);
		}
	}
}
