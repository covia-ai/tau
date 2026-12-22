package tau.ui.shell;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.util.function.Supplier;

import com.formdev.flatlaf.util.UIScale;

import tau.Notifications;
import tau.ui.components.Theme;

/**
 * What the Inbox holds that the owner has not seen, apart from the requests
 * its count is for: a dot beside its name in the sidebar and the bottom bar,
 * red while a security notice has not been acknowledged.
 */
public enum News {
	NONE("", null),
	UNREAD("new notices", Theme::accentEdge),
	SECURITY("a security notice", Theme::error);

	/** For a tooltip and a screen reader, which can't see the dot. */
	public final String words;
	private final Supplier<Color> colour;

	News(String words, Supplier<Color> colour) {
		this.words = words;
		this.colour = colour;
	}

	public static News of(Notifications.Snapshot told) {
		if (told.unread(Notifications.Kind.SECURITY) > 0) return SECURITY;
		return (told.unread(null) > 0 || !told.expired().isEmpty()) ? UNREAD : NONE;
	}

	/** The dot's diameter, in this screen's pixels. */
	public static int size() {
		return UIScale.scale(8);
	}

	/** Paints the dot with its top left corner at {@code x}, {@code y}; nothing for {@link #NONE}. */
	public void paint(Graphics2D g2, int x, int y) {
		if (colour == null) return;
		g2.setColor(colour.get());
		g2.fill(new Ellipse2D.Float(x, y, size(), size()));
	}
}
