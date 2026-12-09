package tau.ui;

import com.formdev.flatlaf.FlatDarkLaf;

/**
 * Tau's own dark theme, the default: the night field, a sunken sidebar, raised
 * cards, Tau sky actions with dark ink on them, and amber only for what is
 * yours and what is waiting. Its colours are
 * in {@code tau/ui/TauDarkLaf.properties}, loaded after FlatLaf's dark
 * defaults and after Tau's shared {@code FlatLaf.properties}, so it
 * wins over both. A dark pass of its own: never an inversion of
 * {@link TauLightLaf}.
 */
@SuppressWarnings("serial")
public class TauDarkLaf extends FlatDarkLaf {

	public static final String NAME = "Tau Dark";

	@Override
	public String getName() {
		return NAME;
	}
}
