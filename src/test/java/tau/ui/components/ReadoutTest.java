package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** The fold behind a {@link Readout} excerpt: what is shown while folded. */
@ReadsLook
class ReadoutTest {

	@Test
	void textThatFitsIsNotClamped() {
		assertNull(Readout.clamp("one\ntwo\nthree", 3, 100));
		assertNull(Readout.clamp("", 3, 100));
	}

	@Test
	void clampsToTheLineCount() {
		assertEquals("one\ntwo", Readout.clamp("one\ntwo\nthree\nfour", 2, 100));
	}

	@Test
	void clampsToTheCharacterCountAtASpace() {
		String clamped = Readout.clamp("the quick brown fox jumps over the lazy dog", 5, 20);
		assertEquals("the quick brown fox", clamped);
		assertTrue(clamped.length() <= 20);
	}

	@Test
	void cutsMidWordOnlyWhenNoSpaceFallsInTheSecondHalf() {
		assertEquals("abcdefghij", Readout.clamp("abcdefghijklmnopqrstuvwxyz", 5, 10));
		assertEquals("ab cdefghij", Readout.clamp("ab cdefghijklmnop", 5, 11),
			"a space in the first half is not a good cut");
	}

	@Test
	void aLineClampThatIsStillTooLongIsAlsoCut() {
		String text = "x".repeat(50) + "\n" + "y".repeat(50) + "\nz";
		String clamped = Readout.clamp(text, 2, 60);
		assertEquals(60, clamped.length());
		assertTrue(clamped.startsWith("x".repeat(50) + "\n"));
	}

	/** Tab goes through the links in order, Enter follows the one it is on, and at either end Tab leaves. */
	@Test
	@OnEventThread
	void theKeyboardGoesFromLinkToLink() {
		List<String> followed = new ArrayList<>();
		Readout r = new Readout().prose("words").link("first", () -> followed.add("first"))
			.pair("key", new Readout.Link("second", () -> followed.add("second")));
		assertEquals(2, r.links().size());
		r.follow();
		assertTrue(followed.isEmpty(), "no link chosen yet");
		assertTrue(r.step(true));
		assertEquals("first", r.getSelectedText());
		r.follow();
		assertTrue(r.step(true));
		assertEquals("second", r.getSelectedText());
		r.follow();
		assertFalse(r.step(true));
		assertEquals(List.of("first", "second"), followed);
		assertTrue(r.step(false));
		assertEquals("first", r.getSelectedText());
		assertFalse(r.step(false));
	}
}
