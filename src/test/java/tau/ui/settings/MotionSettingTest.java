package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.ui.character.Motion;

/** Settings → Theme's Motion list reports the owner's choice, and shows a saved one without reporting it back. */
@tau.ui.ReadsLook
class MotionSettingTest {

	/** What the panel told its host: a level, or null for Match the system. */
	private final List<Optional<Motion>> told = new ArrayList<>();

	@Test
	void choosingReportsTheLevelAndRefreshingDoesNot() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			ThemePanel panel = new ThemePanel(new ThemePanel.Host() {
				public void setMode(String mode) {
				}

				public void setTheme(String id) {
				}

				public void setAccent(String accent) {
				}

				public void openThemesFolder() {
				}

				public void setHigherContrast(boolean on) {
				}

				@Override
				public void setMotion(Motion motion) {
					told.add(Optional.ofNullable(motion));
				}
			});
			// Choosing each entry in turn tells the host each level, and Match the system, once.
			Map<Optional<Motion>, Integer> entries = new HashMap<>();
			for (int i = 0; i < panel.motion.getItemCount(); i++) {
				panel.motion.setSelectedIndex(i);
				assertEquals(1, told.size(), "choosing entry " + i + " tells the host");
				entries.put(told.remove(0), i);
			}
			Set<Optional<Motion>> offered = new HashSet<>();
			offered.add(Optional.empty());
			for (Motion m : Motion.values()) offered.add(Optional.of(m));
			assertEquals(offered, entries.keySet(), "every level and Match the system are on offer");

			// A saved choice shows as the entry that means it, and the host is told nothing.
			for (Optional<Motion> saved : entries.keySet()) {
				panel.refreshMotion(saved.orElse(null));
				assertEquals(entries.get(saved), panel.motion.getSelectedIndex(), "the saved " + saved + " shows");
			}
			assertTrue(told.isEmpty(), "refreshing told nothing");
		});
	}
}
