package tau.ui.chat;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;

import javax.swing.BorderFactory;
import javax.swing.JScrollPane;
import javax.swing.event.DocumentListener;
import javax.swing.text.Document;
import javax.swing.text.JTextComponent;

import covia.gui.components.TextComponents;
import covia.gui.markdown.MarkdownPane;
import tau.ui.components.Card;
import tau.ui.components.Documents;
import tau.ui.components.Links;
import tau.ui.components.MarkdownStyles;
import tau.ui.components.SelectableText;
import tau.ui.components.Theme;
import tau.ui.components.Tone;
import tau.ui.components.WrapAnywhereKit;

/**
 * A rounded message bubble — a {@link Card} — around a run of text: the
 * user's words {@linkplain #plain as typed}, the assistant's reply
 * {@linkplain #markdown rendered from Markdown}. The text is read-only: the
 * bubble never takes keyboard focus (so the chat input keeps it) and shows no
 * insert caret, but stays mouse-selectable with the selection painted even
 * without focus. Its width reflows to a share of the viewport, and a short
 * message gets a short bubble.
 *
 * <p>The user's side is the accent {@linkplain Theme#accentDark darkened until
 * white text reads on it}; the assistant's is the theme's surface in the
 * ordinary text colour. A {@linkplain #request request} on the user's side — a
 * scheduled run's task, or one another principal sent — is the muted tone's
 * faint ground instead, so words nobody typed here don't shout like the
 * owner's own. All are read from the theme when painted, so a theme change
 * carries through.
 *
 * <p>The bubble is deliberately dumb — selection tracking and the context menu
 * are wired by {@link ChatPanel} onto {@link #textComponent()}, so a bubble can
 * be reused wherever a rounded, selectable run of text is wanted.
 */
@SuppressWarnings("serial")
final class Bubble extends Card {
	private static final int ARC = 20;
	private static final int PAD_H = 14;
	private static final int PAD_V = 10;
	// The text view needs a hair more width than its measure, or it wraps the
	// last word at its own natural width — leaving a too-thin, extra-line bubble.
	private static final int WRAP_SLACK = 6;

	// A reply holds tables, code and long prose, so it may use more of a wide chat than the words someone typed.
	private static final int WIDEST_TYPED = 660;
	private static final int WIDEST_REPLY = 1000;

	private final JTextComponent text;
	/** A Markdown reply's kit and the scroll its text sits in; both null around plain text. */
	private final WrapAnywhereKit markdownKit;
	private final JScrollPane markdownScroll;
	private int maxWidth = 460;

	private Bubble(JTextComponent text, boolean user, WrapAnywhereKit markdownKit) {
		super(ARC);
		this.text = text;
		this.markdownKit = markdownKit;
		setLayout(new BorderLayout());
		if (user) {
			fill(Theme::accentDark);
			text.setForeground(Color.WHITE);
		}
		text.setBorder(BorderFactory.createEmptyBorder(PAD_V, PAD_H, PAD_V, PAD_H));
		if (markdownKit != null) {
			markdownScroll = new JScrollPane(text, JScrollPane.VERTICAL_SCROLLBAR_NEVER, JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
			markdownScroll.setBorder(BorderFactory.createEmptyBorder());
			markdownScroll.setOpaque(false);
			markdownScroll.getViewport().setOpaque(false);
			markdownScroll.getHorizontalScrollBar().setUnitIncrement(16);
			add(markdownScroll, BorderLayout.CENTER);
		} else {
			markdownScroll = null;
			add(text, BorderLayout.CENTER);
		}
		followText();
	}

	/** The text exactly as given: the user's own words. */
	static Bubble plain(String text, boolean user) {
		SelectableText ta = new SelectableText(text).unfocusable().size(1f);
		return new Bubble(ta, user, null);
	}

	/** An agent request's task as given, on the user's side but quiet: the muted tone's faint ground, in the ordinary text colour. */
	static Bubble request(String text) {
		SelectableText ta = new SelectableText(text).unfocusable().size(1f);
		Bubble bubble = new Bubble(ta, false, null);
		bubble.fill(Tone.MUTED::tint);
		return bubble;
	}

	/**
	 * Markdown rendered in the theme's type — the assistant's side; links open
	 * in the browser. A transcript holds many, mostly out of view, so each
	 * renders again (for a theme change or new text) only while it is showing.
	 */
	static Bubble markdown(String markdown) {
		MarkdownPane pane = new MarkdownPane(MarkdownStyles::current);
		// Code and tables keep their width and scroll; the prose wraps in what can be seen, a long word broken.
		WrapAnywhereKit kit = new WrapAnywhereKit((javax.swing.text.StyledEditorKit) pane.getEditorKit());
		pane.setEditorKit(kit);
		pane.setMarkdown(markdown); // rendered now, so its size is known before it shows
		pane.renderWhenShowing()
			.unfocusable()
			.onLink(Links::open);
		pane.setOpaque(false);
		return new Bubble(pane, false, kit);
	}

	/** Shows {@code markdown} instead: a reply growing as it is written. */
	void setMarkdown(String markdown) {
		if (text instanceof MarkdownPane pane) pane.setMarkdown(markdown);
		revalidate();
	}

	/** The bubble's text component — for wiring selection tracking and a context menu. */
	JTextComponent textComponent() {
		return text;
	}

	void setAvailableWidth(int viewportWidth) {
		int w = (viewportWidth > 0) ? (int) (viewportWidth * 0.78) : 460;
		int widest = (markdownKit == null) ? WIDEST_TYPED : WIDEST_REPLY;
		int most = Math.max(200, Math.min(widest, w));
		if (most == maxWidth) return;
		maxWidth = most;
		measured = null;
		revalidate();
	}

	/**
	 * The words' own width, and the size they take in {@link #maxWidth}: kept
	 * until the words, their font or the look change. A layout asks each bubble
	 * several times over, a long chat has hundreds, and each answer lays the
	 * whole text out.
	 */
	private int naturalWidth = -1;
	private Dimension measured;

	private void forget() {
		naturalWidth = -1;
		measured = null;
	}

	/** Swing tells an invalid parent nothing more, so what the text is made of is followed here instead. */
	private void followText() {
		DocumentListener words = Documents.listener(this::forget);
		text.getDocument().addDocumentListener(words);
		text.addPropertyChangeListener(e -> {
			forget();
			if (!"document".equals(e.getPropertyName())) return;
			if (e.getOldValue() instanceof Document old) old.removeDocumentListener(words);
			if (e.getNewValue() instanceof Document now) now.addDocumentListener(words);
		});
	}

	@Override
	public Dimension getPreferredSize() {
		if (measured == null) measured = measure();
		return new Dimension(measured);
	}

	private Dimension measure() {
		int maxTextWidth = Math.max(40, maxWidth - 2 * PAD_H);
		var insets = text.getInsets();
		if (naturalWidth < 0) naturalWidth = TextComponents.naturalWidth(text) - insets.left - insets.right;
		int textWidth = Math.min(naturalWidth + WRAP_SLACK, maxTextWidth);
		// The text component's border already supplies PAD_H/PAD_V. Size it to
		// the complete bubble width and return its complete preferred height;
		// adding the padding again leaves a conspicuous blank band at the bottom.
		int bubbleWidth = textWidth + 2 * PAD_H;
		int viewWidth = markdownScroll == null ? bubbleWidth : Math.max(bubbleWidth, text.getMinimumSize().width);
		// A table or code may make the text wider than the bubble; the prose still wraps in the part that shows.
		if (markdownKit != null) markdownKit.wrapWithin(textWidth);
		int height = TextComponents.sizeForWidth(text, viewWidth).height;
		if (markdownScroll != null && viewWidth > bubbleWidth) height += markdownScroll.getHorizontalScrollBar().getPreferredSize().height;
		return new Dimension(bubbleWidth, height);
	}

	@Override
	public Dimension getMaximumSize() {
		return getPreferredSize();
	}
}
