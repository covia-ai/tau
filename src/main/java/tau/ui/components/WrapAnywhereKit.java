package tau.ui.components;

import javax.swing.text.AbstractDocument;
import javax.swing.text.BoxView;
import javax.swing.text.Element;
import javax.swing.text.LabelView;
import javax.swing.text.StyledEditorKit;
import javax.swing.text.View;
import javax.swing.text.ViewFactory;

/**
 * Another styled kit's views, except that a run of text can break mid-word
 * where a word alone is wider than the line. Otherwise one long address makes
 * the whole text as wide as itself, and every other line runs out of sight.
 *
 * <p>A block that cannot wrap (code, a table) still makes the text as wide as
 * itself, for its host to scroll. The host says how much of that width
 * {@linkplain #wrapWithin can be seen}, and every block that can wrap keeps to
 * it, so the prose is read without scrolling.
 */
@SuppressWarnings("serial")
public final class WrapAnywhereKit extends StyledEditorKit {

	private final ViewFactory factory;
	private int seenWidth = Integer.MAX_VALUE;

	public WrapAnywhereKit(StyledEditorKit styled) {
		ViewFactory rest = styled.getViewFactory();
		this.factory = e -> switch (e.getName()) {
			case AbstractDocument.SectionElementName -> new Blocks(e);
			case AbstractDocument.ContentElementName -> new LabelView(e) {
				@Override
				public float getMinimumSpan(int axis) {
					return (axis == View.X_AXIS) ? 0 : super.getMinimumSpan(axis);
				}
			};
			default -> rest.create(e);
		};
	}

	/**
	 * Blocks that can wrap do so within {@code width}, measured as the views
	 * are: without the text component's insets. It holds for this document and
	 * any set later, and takes effect when the text is next laid out.
	 */
	public void wrapWithin(int width) {
		seenWidth = width;
	}

	@Override
	public ViewFactory getViewFactory() {
		return factory;
	}

	/** The document's blocks, top to bottom, as a styled kit lays them, each no wider than can be seen unless it cannot wrap. */
	private final class Blocks extends BoxView {
		private int laidOutWithin = seenWidth;

		Blocks(Element section) {
			super(section, View.Y_AXIS);
		}

		@Override
		protected void layout(int width, int height) {
			// A box lays out again only when its own size changes, and the width seen can change while the text's does not.
			if (laidOutWithin != seenWidth) {
				laidOutWithin = seenWidth;
				layoutChanged(View.X_AXIS);
			}
			super.layout(width, height);
		}

		@Override
		protected void layoutMinorAxis(int targetSpan, int axis, int[] offsets, int[] spans) {
			super.layoutMinorAxis(targetSpan, axis, offsets, spans);
			for (int i = 0; i < spans.length; i++) {
				int narrowest = (int) getView(i).getMinimumSpan(axis);
				spans[i] = Math.max(narrowest, Math.min(spans[i], laidOutWithin));
			}
		}
	}
}
