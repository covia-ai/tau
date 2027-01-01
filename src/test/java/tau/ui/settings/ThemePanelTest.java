package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.function.Consumer;

import javax.swing.AbstractButton;
import javax.swing.JList;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.ui.ChangesLook;
import tau.ui.LAF;

/** Settings → Theme's mode switch, as the window refreshes it. Headless. */
@ChangesLook
class ThemePanelTest {

	@Test
	void choosingTheModeShownLeavesMatchingTheSystem() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			List<String> modes = new ArrayList<>();
			ThemePanel page = new ThemePanel(new Recorder(modes));
			page.refresh(LAF.DARK, null, null, false);
			button(page, "Dark").doClick(0);
			assertEquals(List.of(), modes, "Dark already in force: nothing to do");

			// Following a dark system: Dark is the mode shown, and choosing it stops following.
			page.refreshSystem(true);
			page.refresh(LAF.DARK, null, null, false); // as after a change of accent or look
			assertTrue(button(page, "Match the system").isSelected(), "the switch still shows it follows the system");
			button(page, "Dark").doClick(0);
			assertEquals(List.of(LAF.DARK), modes);
		});
	}

	@Test
	void oneOfTausOwnCanChangeTheModeAndStopsFollowing() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			LAF.init(null, LAF.DARK, null, false, null); // loads the themes there are
			List<String> modes = new ArrayList<>();
			ThemePanel page = new ThemePanel(new Recorder(modes));
			page.refreshSystem(true);
			page.refresh(LAF.DARK, LAF.TAU_DARK, null, false);
			tile(page, LAF.TAU_DARK).doClick(0);
			assertEquals(List.of(), modes, "already in use: nothing to do");
			tile(page, LAF.TAU_LIGHT).doClick(0);
			assertEquals(List.of("theme " + LAF.TAU_LIGHT, LAF.LIGHT), modes);

			modes.clear();
			page.refreshSystem(false);
			page.refresh(LAF.DARK, LAF.TAU_DARK, null, false);
			tile(page, LAF.TAU_LIGHT).doClick(0);
			assertEquals(List.of("theme " + LAF.TAU_LIGHT), modes, "the theme brings its mode");
		});
	}

	/** An arrow key selects the next choice of a group without running its action. */
	@Test
	void whatTheArrowKeysSelectIsChosen() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			List<String> modes = new ArrayList<>();
			ThemePanel page = new ThemePanel(new Recorder(modes));
			page.refresh(LAF.DARK, null, null, false);
			button(page, "Light").setSelected(true);
			assertEquals(List.of(LAF.LIGHT), modes);
		});
	}

	@Test
	void findingAThemeListsItAndChoosesNone() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			LAF.init(null, LAF.DARK, null, false, null);
			List<String> said = new ArrayList<>();
			ThemePanel page = new ThemePanel(new Recorder(said));
			List<LAF.Choice> rest = LAF.themes(LAF.DARK).stream().filter(c -> !LAF.GROUP_TAU.equals(c.group())).toList();
			LAF.Choice used = rest.getFirst();
			LAF.Choice other = rest.getLast();
			page.refresh(LAF.DARK, used.id(), null, false);
			JList<?> list = part(page, JList.class);
			JTextField find = part(page, JTextField.class);
			assertEquals(rest.size(), list.getModel().getSize(), "Tau's own are not listed twice");
			assertEquals(used, list.getSelectedValue());

			find.setText(other.name().toUpperCase(Locale.ROOT));
			assertEquals(other, list.getModel().getElementAt(list.getModel().getSize() - 1));
			assertNull(list.getSelectedValue(), "the one in use is not among those found");
			find.setText("no theme is called this");
			assertEquals(0, list.getModel().getSize());
			find.setText("");
			assertEquals(used, list.getSelectedValue());
			assertEquals(List.of(), said, "looking for a theme changes none");

			list.setSelectedIndex(list.getModel().getSize() - 1);
			assertEquals(List.of("theme " + other.id()), said);
		});
	}

	/** The pictures are painted in the two looks' own colours, which only the look in use has loaded. */
	@Test
	void thePicturesKeepToTheThemesColours() throws Exception {
		assertEquals(ThemeTile.DARK, colours("TauDarkLaf"));
		assertEquals(ThemeTile.LIGHT, colours("TauLightLaf"));
	}

	private static ThemeTile.Colours colours(String laf) throws Exception {
		Properties p = new Properties();
		try (InputStream in = LAF.class.getResourceAsStream(laf + ".properties")) {
			p.load(in);
		}
		return new ThemeTile.Colours(colour(p, "Tau.sidebar.background"), colour(p, "@background"), colour(p, "@foreground"),
			colour(p, "@disabledForeground"), colour(p, "Separator.foreground"));
	}

	private static Color colour(Properties p, String key) {
		String v = p.getProperty(key);
		while (v != null && !v.startsWith("#")) v = p.getProperty(v.replace("$", ""));
		assertNotNull(v, key);
		return Color.decode(v);
	}

	private static ThemeTile tile(Container c, String theme) {
		ThemeTile[] found = new ThemeTile[1];
		each(c, k -> {
			if (k instanceof ThemeTile t && t.theme.id().equals(theme)) found[0] = t;
		});
		return found[0];
	}

	private static <T extends Component> T part(Container c, Class<T> type) {
		List<T> found = new ArrayList<>();
		each(c, k -> {
			if (type.isInstance(k)) found.add(type.cast(k));
		});
		return found.getFirst();
	}

	private static void each(Container c, Consumer<Component> see) {
		for (Component k : c.getComponents()) {
			see.accept(k);
			if (k instanceof Container kc) each(kc, see);
		}
	}

	private static AbstractButton button(Container c, String text) {
		for (Component k : c.getComponents()) {
			if (k instanceof AbstractButton b && text.equals(b.getText())) return b;
			if (k instanceof Container kc) {
				AbstractButton found = button(kc, text);
				if (found != null) return found;
			}
		}
		return null;
	}

	/** A host that notes each mode and theme chosen and does nothing else. */
	private record Recorder(List<String> modes) implements ThemePanel.Host {
		@Override
		public void setMode(String mode) {
			modes.add(mode);
		}

		@Override
		public void setTheme(String id) {
			modes.add("theme " + id);
		}

		@Override
		public void setAccent(String accent) {
		}

		@Override
		public void setHigherContrast(boolean on) {
		}

		@Override
		public void openThemesFolder() {
		}
	}
}
