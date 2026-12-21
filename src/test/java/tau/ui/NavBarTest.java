package tau.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import tau.ui.components.PressButton;
import tau.ui.shell.Destination;

@ReadsLook
@OnEventThread
class NavBarTest {

	@Test
	void eachTabOpensOnceAndAScreenOutsideTheBarClearsSelection() {
		List<NavBar.Tab> opened = new ArrayList<>();
		NavBar bar = new NavBar(opened::add);
		List<PressButton> items = new ArrayList<>();
		for (Component c : ((javax.swing.JPanel) bar.getComponent(0)).getComponents()) {
			if (c instanceof PressButton b) items.add(b);
		}
		for (PressButton item : items) {
			item.doClick(0);
			bar.setActive(opened.getLast());
			assertTrue(item.isSelected());
			assertEquals(1, items.stream().filter(PressButton::isSelected).count());
		}
		bar.setActive(null);
		assertTrue(items.stream().noneMatch(PressButton::isSelected));
		assertEquals(List.of(NavBar.Tab.values()), opened);
		assertEquals(List.of(Destination.HOME, Destination.FILES, Destination.SKILLS, Destination.PEERS, Destination.INBOX),
			opened.stream().map(t -> t.destination).filter(java.util.Objects::nonNull).toList());
	}
}
