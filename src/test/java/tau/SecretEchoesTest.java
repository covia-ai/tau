package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMLong;
import covia.exception.JobFailedException;

/** The helper on its own: each form a secret comes back in, inside answers of every shape, and answers left alone. */
class SecretEchoesTest {

	static final String KEY = "test-key+123/echo=";
	static final SecretEchoes ECHOES = SecretEchoes.of("TEST_KEY", KEY);
	static final String GONE = SecretEchoes.placeholder("TEST_KEY");

	@Test
	void everyFormOfTheKeyIsReplaced() {
		String said = ECHOES.clean(EchoChecks.echo("Bearer " + KEY, KEY, "q=" + KEY));
		EchoChecks.assertNoKey("the cleaned echo", said, KEY);
		assertTrue(said.contains("header=Bearer " + GONE), said);
		assertTrue(said.contains("basic=Basic " + GONE), "basic auth for any user: " + said);
		String b64url = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(KEY.getBytes());
		assertFalse(ECHOES.clean("x " + b64url + " y").contains(b64url), "URL-safe base64 without padding");
		assertTrue(ECHOES.found("in the middle" + KEY + "of words"));
	}

	@Test
	void structuredAnswersAreCleanedThroughout() {
		AMap<AString, ACell> answer = Maps.of("headers", Maps.of("authorization", "Bearer " + KEY, KEY, "as a key"),
			"list", Vectors.of("fine", "also " + KEY, CVMLong.create(7)), "n", CVMLong.ONE);
		ACell clean = ECHOES.clean(answer);
		EchoChecks.assertNoKey("the cleaned answer", clean.toString(), KEY);
		assertEquals("Bearer " + GONE, ((AMap<?, ?>) ((AMap<?, ?>) clean).get(Strings.create("headers")))
			.get(Strings.create("authorization")).toString());
		assertEquals(Strings.create("as a key"), ((AMap<?, ?>) ((AMap<?, ?>) clean).get(Strings.create("headers")))
			.get(Strings.create(GONE)));
		assertEquals(CVMLong.create(7), ((convex.core.data.AVector<?>) ((AMap<?, ?>) clean).get(Strings.create("list"))).get(2));
	}

	@Test
	void anAnswerWithoutTheKeyIsTheSameObject() {
		AMap<AString, ACell> answer = Maps.of("text", "nothing secret here, dGVzdA== is just base64", "list", Vectors.of("a", "b"));
		assertSame(answer, ECHOES.clean(answer));
		String text = "plain words";
		assertSame(text, ECHOES.clean(text));
		assertSame(answer, SecretEchoes.NONE.clean(answer));
		assertSame(answer, SecretEchoes.of("BLANK", " ").clean(answer), "a blank secret is nothing to find");
		assertNull(ECHOES.clean((String) null));
	}

	@Test
	void aFailureNamingTheKeyIsReplacedWithoutItsCause() {
		RuntimeException plain = new IllegalStateException("no key here");
		assertSame(plain, ECHOES.clean(plain));
		RuntimeException echoed = new JobFailedException("the server said Bearer " + KEY);
		RuntimeException clean = ECHOES.clean(echoed);
		assertTrue(clean instanceof JobFailedException, "the same broad kind");
		assertEquals("the server said Bearer " + GONE, clean.getMessage());
		RuntimeException deep = ECHOES.clean(new RuntimeException("outer", new RuntimeException("inner " + KEY)));
		assertNull(deep.getCause(), "the chain that held the key is dropped");
		EchoChecks.assertNoKey("the cleaned failure", deep.toString(), KEY);
	}

	@Test
	void severalSecretsAreEachNamed() {
		SecretEchoes two = ECHOES.and("OTHER", "test-key-other-456");
		String said = two.clean("a " + KEY + " b test-key-other-456");
		assertEquals("a " + GONE + " b " + SecretEchoes.placeholder("OTHER"), said);
	}
}
