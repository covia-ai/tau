package tau;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import convex.core.data.Maps;

/**
 * PrivateChats.privateOperation's javadoc says an operation not listed as
 * safe counts as private when it reads a path that is not public. Its
 * {@code default -> false} never looks at the input, and privatePaths knows
 * no {@code ref} key. Unlisted operations count unless allowlisted as
 * reading nothing of the owner's, and an allowlisted one still counts when
 * it names a private path.
 */
class UnlistedOperationsTest {

	static final String OWNER = "did:web:example.test:u:test-owner";

	@Test
	void anUnlistedOperationReadingAPrivatePathCounts() {
		assertAll(
			// covia-speech SpeechAdapterTest.save(): ref is "<owner>/dlfs/<drive>/<file>"; its text comes back to the model.
			() -> assertTrue(PrivateChats.privateOperation("v/ops/speech/transcribe",
				Maps.of("ref", OWNER + "/dlfs/vault/memo.ogg")), "transcribing the owner's own recording"),
			() -> assertTrue(PrivateChats.privateOperation("v/ops/speech/transcribe",
				Maps.of("ref", "dlfs/vault/memo.ogg")), "the same, by a relative ref"));
	}

	@Test
	void unlistedListingsOfTheOwnersStateCount() {
		assertAll(
			() -> assertTrue(PrivateChats.privateOperation("v/ops/scheduler/list", Maps.empty()),
				"the owner's schedules, with their inputs and descriptions"),
			() -> assertTrue(PrivateChats.privateOperation("v/ops/agent/info", Maps.of("agentId", "Tau")),
				"another agent's config and status"),
			() -> assertTrue(PrivateChats.privateOperation("v/ops/agent/sessions", Maps.of("agentId", "Tau")),
				"another agent's chats"),
			() -> assertTrue(PrivateChats.privateOperation("v/ops/agent/list", Maps.empty()), "the owner's agents"),
			() -> assertTrue(PrivateChats.privateOperation("v/ops/secret/list", Maps.empty()), "the names of the owner's secrets"));
	}

	@Test
	void allowlistedOperationsStayCleanUnlessTheyNameAPrivatePath() {
		assertAll(
			() -> assertFalse(PrivateChats.privateOperation("v/ops/speech/say", Maps.of("text", "hello"))),
			() -> assertFalse(PrivateChats.privateOperation("v/ops/schema/validate", Maps.of("value", "x"))),
			() -> assertFalse(PrivateChats.privateOperation("v/ops/agent/completeTask", Maps.of("result", "done"))),
			() -> assertTrue(PrivateChats.privateOperation("v/ops/skills/read", Maps.of("path", "w/skills/mine")),
				"an allowed operation reading the owner's path"),
			() -> assertTrue(PrivateChats.privateOperation("v/ops/made-up/thing", Maps.empty()),
				"an operation nobody listed counts"));
	}
}
