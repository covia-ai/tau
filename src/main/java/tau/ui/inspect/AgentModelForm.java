package tau.ui.inspect;

import java.awt.Component;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

import javax.swing.ButtonGroup;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRadioButton;

import net.miginfocom.swing.MigLayout;
import tau.model.AgentModel;
import tau.model.PrivateAgent;
import tau.model.Providers;
import tau.plan.IncludedModels;
import tau.ui.components.Dialogs;
import tau.ui.components.Labels;
import tau.ui.components.ModelSelector;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;

/**
 * Asks for another model for one agent, which its title names. It says who
 * else the change reaches and whose key the agent would then use. The
 * standard assistant can also go back to the owner's default. It opens on the
 * model in force and changes nothing until another is chosen. A model the
 * agent could not run on is refused in the form, before anything changes.
 */
@SuppressWarnings("serial")
public final class AgentModelForm extends JPanel {

	/**
	 * The agent asked about.
	 *
	 * @param name       its name
	 * @param now        the model it uses
	 * @param defaultOp  the owner's default, for the standard assistant, which may follow it; null for any other agent
	 * @param followers  the agents that follow it, and so change with it
	 * @param stranded   those it made for the very model it uses now, which it may let them use no longer
	 * @param isPrivate  whether it stays on this computer, which only a model here keeps true
	 */
	public record Subject(String name, AgentModel now, String defaultOp, List<String> followers, List<String> stranded,
			boolean isPrivate) {
	}

	/** The answer: a model for the agent alone, or null {@code op} to follow the default. */
	public record Choice(String op) {
	}

	private final Subject subject;
	private final Predicate<String> hasKey;
	private final ModelSelector models = new ModelSelector();
	private final JRadioButton follow = new JRadioButton(), own = new JRadioButton("A model of its own");
	private final SelectableText reach, key = new SelectableText(" ").wrapAt(400);
	private final JPanel pays;
	private final JLabel problem = Labels.small(" ", Styles.ERROR);

	/** {@code hasKey}: whether the owner's key for a provider, by id, is stored. */
	AgentModelForm(Subject subject, Map<String, List<String>> served, List<Providers.Model> included, Predicate<String> hasKey) {
		super(new MigLayout("insets 8, fillx, wrap 1, gapy 8, hidemode 3", "[grow,fill]", ""));
		this.subject = subject;
		this.hasKey = hasKey;
		setOpaque(false);
		reach = Styles.classes(new SelectableText(reach(subject)).wrapAt(420), Styles.STRONG);
		add(reach, "wmin 0");
		add(SelectableText.description(rest(subject)).small().wrapAt(420), "wmin 0, gaptop -4, gapbottom 4");
		boolean mayFollow = subject.defaultOp() != null;
		if (mayFollow) {
			follow.setText("Your default, " + Providers.shortLabel(subject.defaultOp()));
			ButtonGroup choice = new ButtonGroup();
			for (JRadioButton b : List.of(follow, own)) {
				b.setOpaque(false);
				choice.add(b);
				b.addActionListener(e -> changed());
				add(b);
			}
			boolean follows = subject.now().source() == AgentModel.Source.DEFAULT;
			follow.setSelected(follows);
			own.setSelected(!follows);
		}
		models.offer(served);
		String now = subject.now().op();
		// An included model in force stays shown as the choice while the plan offers none.
		if (!included.isEmpty() || IncludedModels.isIncluded(now)) models.offerIncluded(included, "Included with your plan", null);
		models.selectModelOp(now);
		// One the pickers can't name leaves the field empty, never on a model nobody chose.
		if (now == null || !now.equals(models.selectedModelOp())) models.modelField().setSelectedItem(null);
		models.addSelectionListener(this::changed);
		add(models, mayFollow ? "gapleft 22" : "");
		pays = new JPanel(new MigLayout("insets 0, fillx, gapx 8", "[][grow,fill]", ""));
		pays.setOpaque(false);
		pays.add(Labels.icon(tau.ui.components.Lucide.icon("key-round", 16, tau.ui.components.Theme::muted)), "aligny top, gaptop 1");
		pays.add(key, "wmin 0");
		add(pays, "wmin 0, gaptop 4");
		add(problem);
		changed();
	}

	/** Who changes. */
	private static String reach(Subject s) {
		return "Only " + s.name() + " changes"
			+ (s.followers().isEmpty() ? "" : ", with the agents that follow it: " + String.join(", ", s.followers())) + ".";
	}

	/** What it uses now, and who does not change. */
	private static String rest(Subject s) {
		return (s.now().op() == null ? "" : s.name() + " uses " + Providers.shortLabel(s.now().op()) + " now. ")
			+ "Your default model and your other agents stay as they are."
			+ (s.stranded().isEmpty() ? "" : " " + s.name() + " made " + String.join(", ", s.stranded())
				+ " for the model it uses now: they can't use that model once " + s.name() + " has another, until it changes theirs too.");
	}

	private void changed() {
		boolean chooses = !follow.isSelected();
		models.setEnabled(chooses);
		String op = chosen();
		pays.setVisible(op != null);
		key.setText((op == null) ? " " : pays(op));
		problem.setText(" ");
	}

	/** Whose key pays for {@code op}, as a sentence. */
	private String pays(String op) {
		if (subject.now().keepsKey(op)) return "Uses a" + subject.now().keyWords().substring(1) + ".";
		String shared = AgentModel.sharedKey(op);
		if (shared.startsWith("Your ")) return "Uses your " + shared.substring(5) + ".";
		return shared.equals("None needed") ? "Needs no key." : "Key: " + shared + ".";
	}

	/** The model the form is on now; null while none is chosen. */
	private String chosen() {
		return follow.isSelected() ? subject.defaultOp() : models.selectedModelOp();
	}

	/** Why the agent couldn't run on the model chosen, or null when it can. */
	String problem() {
		String op = chosen();
		if (op == null) return "Choose a model.";
		if (subject.isPrivate() && !PrivateAgent.localModel(op)) {
			return subject.name() + " is private: choose an Ollama model on this computer.";
		}
		Providers.Provider p = Providers.byId(Providers.providerOf(op));
		if (p != null && p.needsApiKey() && !IncludedModels.isIncluded(op)
			&& !subject.now().keepsKey(op) && !hasKey.test(p.id())) {
			return "No " + p.label() + " key is stored. Save one in Settings → Models first.";
		}
		return null;
	}

	/** What the form asks for, or null when that is how the agent already is. */
	Choice choice() {
		boolean follows = subject.now().source() == AgentModel.Source.DEFAULT;
		if (follow.isSelected()) return follows ? null : new Choice(null);
		String op = chosen();
		return (!follows && op.equals(subject.now().op())) ? null : new Choice(op);
	}

	SelectableText reach() {
		return reach;
	}

	SelectableText key() {
		return key;
	}

	ModelSelector models() {
		return models;
	}

	JRadioButton follow() {
		return follow;
	}

	JRadioButton own() {
		return own;
	}

	/**
	 * Asks until the answer is one the agent can run on; null when cancelled or
	 * unchanged. {@code shown} takes the picker while the form is open, and
	 * null after, so the models a provider lists reach it.
	 */
	public static Choice ask(Component parent, Subject subject, Map<String, List<String>> served,
			List<Providers.Model> included, Predicate<String> hasKey, Consumer<ModelSelector> shown) {
		AgentModelForm form = new AgentModelForm(subject, served, included, hasKey);
		shown.accept(form.models);
		try {
			while (Dialogs.form(parent, subject.name() + "'s model", form)) {
				String why = form.problem();
				if (why == null) return form.choice();
				form.problem.setText(why);
			}
			return null;
		} finally {
			shown.accept(null);
		}
	}
}
