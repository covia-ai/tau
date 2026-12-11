package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;

import org.junit.jupiter.api.Test;

/**
 * A copied secret is cleared from the clipboard later, but only while it is
 * still what the clipboard holds: something copied since is left alone.
 * Uses a private clipboard, never the system one. Headless.
 */
class ClipboardSecretTest {

	@Test
	void aSecretStillOnTheClipboardIsCleared() throws Exception {
		java.awt.datatransfer.Clipboard cb = new java.awt.datatransfer.Clipboard("test");
		cb.setContents(new StringSelection("seed-abc"), null);
		assertTrue(Clipboard.clearIfUnchanged(cb, "seed-abc"));
		assertEquals("", cb.getData(DataFlavor.stringFlavor));
	}

	@Test
	void somethingCopiedSinceIsLeftAlone() throws Exception {
		java.awt.datatransfer.Clipboard cb = new java.awt.datatransfer.Clipboard("test");
		cb.setContents(new StringSelection("seed-abc"), null);
		cb.setContents(new StringSelection("other"), null);
		assertFalse(Clipboard.clearIfUnchanged(cb, "seed-abc"));
		assertEquals("other", cb.getData(DataFlavor.stringFlavor));
	}

	@Test
	void anEmptyClipboardIsLeftAlone() {
		assertFalse(Clipboard.clearIfUnchanged(new java.awt.datatransfer.Clipboard("test"), "seed-abc"));
	}
}
