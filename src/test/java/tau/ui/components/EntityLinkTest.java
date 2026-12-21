package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

@ReadsLook
@OnEventThread
class EntityLinkTest {
	@Test
	void buttonsAndMenusKeepTheirOriginalTargets() {
		List<String> opened = new ArrayList<>();
		String id = "ab12".repeat(16);
		EntityLink job = EntityLink.job(id, opened::add);
		EntityLink room = EntityLink.room("ci-watch", opened::add);
		EntityLink chat = EntityLink.conversation("scout", "0123", (a, s) -> opened.add(a + "/" + s)).orElseThrow();
		for (EntityLink link : List.of(job, room, chat)) {
			var button = link.button();
			var item = link.menuItem();
			button.setText("changed");
			item.setText("changed");
			button.doClick(0);
			item.doClick(0);
		}
		assertEquals(List.of(id, id, "ci-watch", "ci-watch", "scout/0123", "scout/0123"), opened);
	}

	@Test
	void aPartialReferenceCannotOpenTheCurrentChatByAccident() {
		assertTrue(EntityLink.conversation(null, "0123", (a, s) -> {}).isEmpty());
		assertTrue(EntityLink.conversation("scout", null, (a, s) -> {}).isEmpty());
		assertTrue(EntityLink.conversation(" ", "0123", (a, s) -> {}).isEmpty());
		assertTrue(EntityLink.conversation("scout", "", (a, s) -> {}).isEmpty());
	}
}
