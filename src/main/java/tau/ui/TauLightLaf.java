package tau.ui;

import com.formdev.flatlaf.FlatLightLaf;

/**
 * Tau's Light theme: the gold family, with white content and cards, a gold
 * sidebar and chrome, navy text, Tau sky actions with dark ink on them, and
 * deep sky for links, focus and the active edge. Its colours are in {@code tau/ui/TauLightLaf.properties},
 * loaded after FlatLaf's light defaults and after Tau's shared
 * {@code FlatLaf.properties}.
 */
@SuppressWarnings("serial")
public class TauLightLaf extends FlatLightLaf {

	public static final String NAME = "Tau Light";

	@Override
	public String getName() {
		return NAME;
	}
}
