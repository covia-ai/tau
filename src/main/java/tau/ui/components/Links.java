package tau.ui.components;

import java.awt.Desktop;
import java.net.URI;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Opening things on the desktop. */
public final class Links {

	private static final Logger log = LoggerFactory.getLogger(Links.class);

	private Links() {
	}

	/** Whether this computer lets Tau open a browser. */
	public static boolean supported() {
		return Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE);
	}

	/** Opens {@code link} in the default browser, throwing when it can't. */
	public static void browse(URI link) throws java.io.IOException {
		Desktop.getDesktop().browse(link);
	}

	/** Whether this computer lets Tau start an email. */
	public static boolean mailSupported() {
		return Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.MAIL);
	}

	/** Starts an email from the {@code mailto:} link {@code link} in the owner's mail app, throwing when it can't. */
	public static void mail(URI link) throws java.io.IOException {
		Desktop.getDesktop().mail(link);
	}

	/** Opens {@code url} in the default browser; never throws. Returns whether the browser was asked to, for a caller that can say so. */
	public static boolean open(String url) {
		try {
			if (!supported()) return false;
			browse(URI.create(url));
			return true;
		} catch (Exception e) {
			log.warn("Could not open {}: {}", url, e.toString());
			return false;
		}
	}
}
