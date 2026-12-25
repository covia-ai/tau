package tau.ui.components;

import javax.swing.text.AbstractDocument;
import javax.swing.text.LabelView;
import javax.swing.text.StyledEditorKit;
import javax.swing.text.View;
import javax.swing.text.ViewFactory;

/**
 * Another styled kit's views, except that a run of text can break mid-word
 * where a word alone is wider than the line. Otherwise one long address makes
 * the whole text as wide as itself, and every other line runs out of sight.
 */
@SuppressWarnings("serial")
public final class WrapAnywhereKit extends StyledEditorKit {

	private final ViewFactory factory;

	public WrapAnywhereKit(StyledEditorKit styled) {
		ViewFactory rest = styled.getViewFactory();
		this.factory = e -> {
			if (!AbstractDocument.ContentElementName.equals(e.getName())) return rest.create(e);
			return new LabelView(e) {
				@Override
				public float getMinimumSpan(int axis) {
					return (axis == View.X_AXIS) ? 0 : super.getMinimumSpan(axis);
				}
			};
		};
	}

	@Override
	public ViewFactory getViewFactory() {
		return factory;
	}
}
