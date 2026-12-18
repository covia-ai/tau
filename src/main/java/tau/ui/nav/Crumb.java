package tau.ui.nav;

/** One level of where the owner is: its name on screen, and the point it leads to. */
public record Crumb(String name, NavPoint point) {
}
