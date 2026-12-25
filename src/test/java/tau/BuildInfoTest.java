package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class BuildInfoTest {

	@Test
	void theBuildNamesItsVersions() {
		assertNotEquals("unknown", BuildInfo.version(), "Maven filled in Tau's version");
		assertNotEquals("unknown", BuildInfo.coviaVersion(), "Maven filled in the Covia version");
		assertFalse(BuildInfo.coviaVersion().contains("${"));
		assertNotEquals("unknown", BuildInfo.built(), "Maven filled in when it was built");
	}

	@Test
	void aBuildNamesOnlyTheCommitsItWasTold() {
		assertEquals("Tau a, Covia b, Convex c", BuildInfo.commits("a", "b", "c"));
		assertEquals("Tau a", BuildInfo.commits("a", "unknown", "unknown"));
		assertNull(BuildInfo.commits("unknown", "unknown", "unknown"));
	}
}
