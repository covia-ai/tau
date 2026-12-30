package tau.rooms;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Who was asked by name and has not posted since: names found only where an
 * {@code @} starts a word, resolved against one account case ignored, and
 * cleared by the one named posting, never by what anyone writes.
 */
class AskedTest {

	private static final String YOU = "did:key:z6MkVenue:u:sam";
	private static final Asked.Names NAMES = Asked.Names.of(YOU, List.of("Improver", "Brightside", "twin"),
		List.of("antigravity-collab", "claude-code", "Twin"));

	@Test
	void aNameStartsAfterWhitespaceOrABracketAndEndsAtPunctuation() {
		assertEquals(List.of("Claude", "antigravity-collab", "Improver"),
			Asked.mentions("@Claude — and @antigravity-collab: see (@Improver), @Claude again"));
		assertEquals(List.of(), Asked.mentions("write to sam@example.com"), "an email address asks nobody");
	}

	@Test
	void aMistypedNameIsUnknownNotTheNameItResembles() {
		Rooms.Post typo = post(0, YOU, null, "@antigravity-collab- look");
		assertEquals(List.of(new Asked.Ask("antigravity-collab-", "0", Asked.Kind.UNKNOWN)), Asked.in(typo, NAMES));
	}

	@Test
	void anAskWaitsUntilTheOneNamedPostsWhateverOthersWrite() {
		List<Rooms.Post> posts = List.of(
			post(0, YOU, null, "@improver and @Brightside, review this; @Claude too"),
			post(1, YOU, "antigravity-collab", "Improver says done"),
			post(2, YOU + ":g:Brightside", null, "looked"),
			post(3, YOU + ":g:Improver", null, "@antigravity-collab over to you"));
		List<Asked.Ask> waiting = Asked.waiting(posts, NAMES);
		assertEquals(List.of(new Asked.Ask("antigravity-collab", "3", Asked.Kind.OUTSIDE)), waiting,
			"Improver posted after being asked, so did Brightside; the token has not; Claude is nobody, so nobody waits");
	}

	@Test
	void theOwnerIsAskedByUserNameAndAnswersOnlyInPerson() {
		List<Rooms.Post> asked = List.of(post(0, YOU + ":g:Improver", null, "@Sam, approve?"),
			post(1, YOU, "claude-code", "a token of yours is not you in person"));
		assertEquals(List.of(new Asked.Ask("sam", "0", Asked.Kind.OWNER)), Asked.waiting(asked, NAMES));
		List<Rooms.Post> answered = List.of(asked.get(0), asked.get(1), post(2, YOU, null, "yes"));
		assertEquals(List.of(), Asked.waiting(answered, NAMES));
	}

	@Test
	void aNameThatIsMoreThanOneIsFlaggedAndNeverAnswered() {
		List<Rooms.Post> posts = List.of(post(0, YOU, null, "@twin?"), post(1, YOU + ":g:twin", null, "here"),
			post(2, YOU, "Twin", "and here"));
		assertEquals(List.of(new Asked.Ask("twin", "0", Asked.Kind.AMBIGUOUS)), Asked.in(posts.get(0), NAMES));
		assertEquals(List.of(), Asked.waiting(posts, NAMES), "told to whoever wrote it, and waited on by no one");
	}

	@Test
	void namingYourselfAsksNobody() {
		Rooms.Post own = post(4, YOU, "claude-code", "@claude-code will look tomorrow");
		assertEquals(List.of(), Asked.in(own, NAMES));
	}

	private static Rooms.Post post(long n, String from, String via, String text) {
		return new Rooms.Post(String.valueOf(n), n, from, via, text);
	}
}
