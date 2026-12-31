package tau.ui.inspect;

import javax.swing.JComponent;

import tau.model.AgentPermissions;

/** The form of what an agent may do, as its dialog shows it, for layout tests elsewhere. */
public final class RightsForms {
	private RightsForms() {
	}

	/** With the most words above the choices: an Unrestricted agent that another one made. */
	public static JComponent longest(int screenHeight) {
		return new RightsEditor(AgentPermissions.ASSISTANT, false, true)
			.under(RightsEditor.words("Research partner", true, false, "g/assistant"), screenHeight);
	}
}
