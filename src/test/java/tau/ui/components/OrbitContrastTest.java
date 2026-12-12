package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.swing.UIManager;

import org.junit.jupiter.api.Test;

import tau.ui.ChangesLook;
import tau.ui.LAF;

/**
 * The Orbit colours hold their contrast in both Tau themes, with every accent
 * on offer, with and without higher contrast: text at 4.5:1 (7:1 with higher
 * contrast) on every ground it sits on, boundaries and edges at 3:1, and the
 * primary button's text on its fill, for the presets and for a dark, a mid
 * and a pale accent of the owner's own.
 */
@ChangesLook
class OrbitContrastTest {

	/** Settings → Theme's presets: Tau sky first, then the rest. */
	private static final List<String> PRESETS = List.of(LAF.TAU_ACCENT, "#3B82F6", "#14B8A6", "#3FB950", "#F59E0B", "#EC4899");
	/** A dark, a mid and a pale accent an owner might choose. */
	private static final List<String> CUSTOM = List.of("#1A237E", "#777777", "#E0F7FA");

	@Test
	void textReadsOnEveryGround() {
		List<String> failures = new ArrayList<>();
		for (String id : List.of(LAF.TAU_DARK, LAF.TAU_LIGHT)) {
			for (String accent : PRESETS) {
				for (boolean higher : List.of(false, true)) {
					LAF.init(id, null, accent, higher, null);
					double target = higher ? Theme.AAA_CONTRAST : Theme.AA_CONTRAST;
					String where = id + " " + accent + (higher ? " higher" : "");
					Map<String, Color> content = new LinkedHashMap<>();
					content.put("panel", Theme.panel());
					content.put("card", Theme.card());
					content.put("surface", Theme.surface());
					Map<String, Color> all = new LinkedHashMap<>(content);
					all.put("sidebar", Theme.sidebar());
					all.put("chrome", Theme.chrome());
					all.put("warm surface", Theme.warmSurface());
					for (Map.Entry<String, Color> g : all.entrySet()) {
						check(failures, where, "text on " + g.getKey(), Theme.foreground(), g.getValue(), target);
						check(failures, where, "muted on " + g.getKey(), Theme.muted(), g.getValue(), target);
					}
					for (Map.Entry<String, Color> g : content.entrySet()) {
						check(failures, where, "accent text on " + g.getKey(), Theme.accentText(), g.getValue(), target);
						check(failures, where, "error on " + g.getKey(), Theme.error(), g.getValue(), target);
						check(failures, where, "success on " + g.getKey(), Theme.success(), g.getValue(), target);
						check(failures, where, "warning on " + g.getKey(), Theme.warning(), g.getValue(), target);
					}
					for (Tone t : Tone.values()) {
						check(failures, where, t + " label", t.text(), Theme.over(t.tint(), Theme.panel()), target);
					}
					check(failures, where, "count pill", Theme.countPillText(), Theme.countPill(), target);
				}
			}
		}
		assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
	}

	@Test
	void boundariesAndEdgesReachThreeToOne() {
		List<String> failures = new ArrayList<>();
		for (String id : List.of(LAF.TAU_DARK, LAF.TAU_LIGHT)) {
			for (String accent : PRESETS) {
				for (boolean higher : List.of(false, true)) {
					LAF.init(id, null, accent, higher, null);
					String where = id + " " + accent + (higher ? " higher" : "");
					double edge = Theme.NON_TEXT_CONTRAST;
					Color border = UIManager.getColor("Component.borderColor");
					check(failures, where, "field border on the panel", border, Theme.panel(), edge);
					check(failures, where, "field border on a field", border, UIManager.getColor("TextField.background"), edge);
					for (Color g : List.of(Theme.panel(), Theme.card(), Theme.sidebar())) {
						check(failures, where, "accent edge", Theme.accentEdge(), g, edge);
						check(failures, where, "sidebar bar", Theme.sidebarBar(), g, edge);
					}
					check(failures, where, "tab underline", UIManager.getColor("TabbedPane.underlineColor"), Theme.panel(), edge);
					check(failures, where, "check mark", UIManager.getColor("CheckBox.icon.checkmarkColor"),
						UIManager.getColor("CheckBox.icon.selectedBackground"), edge);
					check(failures, where, "selected check box edge", UIManager.getColor("CheckBox.icon.selectedBorderColor"), Theme.panel(), edge);
					if (id.equals(LAF.TAU_DARK) || id.equals(LAF.TAU_LIGHT) && accent.equals(LAF.TAU_ACCENT)) {
						check(failures, where, "focus", UIManager.getColor("Component.focusColor"), Theme.panel(), edge);
					}
					// The primary button's outline carries its edge where the fill alone would not.
					check(failures, where, "primary outline", Theme.accentEdge(), Theme.panel(), edge);
				}
			}
		}
		assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
	}

	@Test
	void primaryTextReadsOnItsFillForEveryAccent() {
		List<String> failures = new ArrayList<>();
		List<String> accents = new ArrayList<>(PRESETS);
		accents.addAll(CUSTOM);
		for (String id : List.of(LAF.TAU_DARK, LAF.TAU_LIGHT)) {
			for (String accent : accents) {
				for (boolean higher : List.of(false, true)) {
					LAF.init(id, null, accent, higher, null);
					double target = higher ? Theme.AAA_CONTRAST : Theme.AA_CONTRAST;
					String where = id + " " + accent + (higher ? " higher" : "");
					Color text = Theme.primaryText();
					for (String key : List.of("Tau.primary.background", "Tau.primary.hoverBackground", "Tau.primary.pressedBackground")) {
						check(failures, where, "primary text on " + key, text, UIManager.getColor(key), target);
					}
					check(failures, where, "default button", UIManager.getColor("Button.default.foreground"),
						UIManager.getColor("Button.default.background"), target);
				}
			}
		}
		assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
	}

	private static void check(List<String> failures, String where, String what, Color a, Color b, double target) {
		if (a == null || b == null) {
			failures.add(where + ": " + what + " is missing");
			return;
		}
		double c = Theme.contrast(a, b);
		if (c < target) failures.add(String.format("%s: %s at %.2f:1 (needs %.1f)", where, what, c, target));
	}
}
