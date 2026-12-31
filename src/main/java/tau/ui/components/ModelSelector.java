package tau.ui.components;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.plaf.basic.BasicComboBoxEditor;
import javax.swing.text.JTextComponent;

import tau.model.Providers;
import net.miginfocom.swing.MigLayout;

/**
 * Shared provider/model picker used by Settings and agent creation.
 * For a provider that takes any model, the model field is editable and holds
 * the model's id: pick a listed one, or type any id the provider serves.
 * For one that runs only what is installed into it (Ollama), the list is what
 * the venue says is there; with nothing there, it suggests the model Tau
 * recommends, and {@link #guide} says how to get it.
 */
@SuppressWarnings("serial")
public final class ModelSelector extends JPanel {

	private final JComboBox<Providers.Provider> provider = new JComboBox<>();
	private final JComboBox<Providers.Model> model = new JComboBox<>();
	private final IdEditor idEditor = new IdEditor();
	private final List<Runnable> listeners = new ArrayList<>();
	private Map<String, List<String>> offered = Map.of();
	/** What each provider itself listed, by provider id: the labels for those ids. */
	private final Map<String, List<Providers.Model>> providerLists = new java.util.HashMap<>();
	private java.util.function.BiConsumer<String, Boolean> discover;
	private final PressButton refresh = Buttons.quiet("Refresh models", () -> discover(true));
	/** Why the last Refresh got no list; hidden otherwise. */
	private final SelectableText refreshNote = SelectableText.description(" ").small().wrapAt(400);
	private final JPanel refreshRow = new JPanel(new MigLayout("insets 0, wrap 1, hidemode 3", "[]", ""));
	private boolean syncing;
	/** How to get the chosen model, when it is one to install that isn't there; hidden otherwise. */
	private final SelectableText guide = SelectableText.description(" ").small().wrapAt(400);
	/** The model put forward because none is installed, until one is or the owner chooses; null otherwise. */
	private String suggested;
	/** The plan's entry in the provider list, while the plan is on; null otherwise. */
	private Providers.Provider included;
	private Runnable seePlan;
	private Providers.Provider lastChosen;

	public ModelSelector() {
		super(new MigLayout("insets 0, fillx, wrap 2", "[]12[grow,fill]", ""));
		setOpaque(false);
		provider.setModel(new DefaultComboBoxModel<>(Providers.ALL.toArray(new Providers.Provider[0])));
		provider.setRenderer(renderer());
		model.setRenderer(renderer());
		model.setEditor(idEditor);
		provider.setToolTipText("The model provider");
		provider.getAccessibleContext().setAccessibleName("Provider");
		model.getAccessibleContext().setAccessibleName("Model");
		provider.addActionListener(e -> providerChanged());
		model.addActionListener(e -> fireSelectionChanged());
		// A typed id is the choice as it stands, before Enter or a change of focus.
		Documents.onChange((JTextComponent) idEditor.getEditorComponent(), this::fireSelectionChanged);

		add(new JLabel("Provider"));
		add(provider, "growx, wmin 180");
		add(new JLabel("Model"));
		add(model, "growx, wmin 180");
		guide.setVisible(false);
		add(guide, "skip, growx, wmin 0, hidemode 3");
		refresh.setToolTipText("Ask the provider which models it offers now. Some may not chat, or not work with your key");
		refreshNote.setVisible(false);
		refreshRow.setOpaque(false);
		refreshRow.add(refresh, "wmin pref");
		refreshRow.add(refreshNote);
		add(refreshRow, "skip, alignx left, growx 0");
		model.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
			@Override
			public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
				discover(false);
			}

			@Override
			public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {
			}

			@Override
			public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) {
			}
		});
		providerChanged();
	}

	/**
	 * The provider picker, for a form that labels its own rows (Settings →
	 * Model): adding it there takes it out of this panel, which is then left
	 * unshown while it goes on choosing.
	 */
	public JComboBox<Providers.Provider> providerField() {
		return provider;
	}

	/** The model picker; as {@link #providerField}. */
	public JComboBox<Providers.Model> modelField() {
		return model;
	}

	/** The line on getting the chosen model; as {@link #providerField}. */
	public SelectableText guide() {
		return guide;
	}

	/** Whether the chosen model has to be installed first, so far as the venue has said. */
	public boolean needsInstalling() {
		Providers.Provider p = selectedProvider();
		Providers.Model m = selectedModel();
		if (p == null || m == null || !p.runsInstalled()) return false;
		List<String> installed = offered.get(p.id());
		return (installed != null) ? !Providers.has(installed, m.id()) : m.id().equals(suggested);
	}

	/** The choice as it stands is now the owner's, so a model only suggested no longer gives way to another. */
	public void accept() {
		suggested = null;
		updateGuide();
	}

	private void updateGuide() {
		boolean needed = needsInstalling();
		if (needed) {
			guide.setText("If Ollama isn't running, start it; then run ollama pull " + selectedModel().id()
				+ " in a terminal.");
		}
		guide.setVisible(needed);
	}

	/**
	 * Select an operation path such as {@code v/models/anthropic/claude-sonnet-5-6}.
	 * A model the list does not offer is added to it, so the field shows the
	 * choice in force rather than another one.
	 */
	public void selectModelOp(String modelOp) {
		syncing = true;
		String providerId = Providers.providerOf(modelOp);
		Providers.Provider selected = (providerId != null) ? listedProvider(providerId) : null;
		// An included model in force while the plan offers none (paused, ended, not linked here):
		// it stays shown as the choice in force, marked, never swapped for another.
		if (selected != null && selected == included && included.models().isEmpty()) {
			DefaultComboBoxModel<Providers.Provider> list = (DefaultComboBoxModel<Providers.Provider>) provider.getModel();
			int at = list.getIndexOf(included);
			String id = tau.plan.IncludedModels.modelOf(modelOp);
			included = new Providers.Provider(tau.plan.IncludedModels.PROVIDER, "Included with your plan", null, null,
				List.of(new Providers.Model(id, tau.plan.IncludedModels.label(modelOp) + " · Not in your plan")), false);
			list.removeElementAt(at);
			list.insertElementAt(included, at);
			selected = included;
		}
		provider.setSelectedItem((selected != null) ? selected : Providers.defaultProvider());
		reloadModels();
		String modelId = (selected != null) ? Providers.modelOf(modelOp) : null;
		if (modelId != null && !modelId.isEmpty()) {
			suggested = null; // a choice in force, even when it is the model Tau would suggest
			Providers.Model current = listed(modelId);
			if (current == null) {
				current = new Providers.Model(modelId, Providers.nameOf(selected, modelId));
				((DefaultComboBoxModel<Providers.Model>) model.getModel()).addElement(current);
			}
			model.setSelectedItem(current);
		}
		syncing = false;
		fireSelectionChanged();
	}

	/**
	 * Offers the models the venue catalogues and serves for each provider
	 * ({@link Providers#offered}), keeping the choice as it stands. Ids the
	 * list lacks are added after the provider's own. For a provider that runs
	 * only what the venue catalogues, a listed model the venue does not offer
	 * is dropped, unless it is the choice in force. For one that runs what is
	 * installed, the list is replaced, and a model only suggested gives way to
	 * one that is there.
	 */
	public void offer(Map<String, List<String>> offeredModels) {
		Map<String, List<String>> all = new java.util.HashMap<>(offeredModels);
		// A provider's own list stands in for the venue's catalogue of it, whichever arrives first.
		providerLists.forEach((providerId, models) -> all.put(providerId, models.stream().map(Providers.Model::id).toList()));
		offered = Map.copyOf(all);
		Providers.Provider p = selectedProvider();
		if (p != null && p.runsInstalled()) offerInstalled();
		else applyOffered(true);
		updateGuide();
	}

	/**
	 * Offers the models a provider itself lists
	 * ({@link tau.model.ModelDiscovery}), by their labels, in place of the
	 * venue's catalogue of it; the choice stands as in {@link #offer}.
	 */
	public void offerListed(String providerId, List<Providers.Model> models) {
		providerLists.put(providerId, List.copyOf(models));
		if (isChosen(providerId)) noteRefresh(null);
		offer(offered);
	}

	/**
	 * Has {@code ask} told, with the chosen provider's id, each time the owner
	 * opens the model list or changes the provider, and when they press
	 * {@link #refreshButton}, which passes true: the cue to find what that
	 * provider offers now.
	 */
	public void discoverWith(java.util.function.BiConsumer<String, Boolean> ask) {
		discover = ask;
	}

	/** Tells {@link #discoverWith}'s listener the picker is being looked at, as on opening its screen. */
	public void opened() {
		discover(false);
	}

	/** Says why {@code providerId}, asked again, gave no list, while it is still the one chosen. */
	public void listingFailed(String providerId, String why) {
		if (isChosen(providerId)) noteRefresh(why);
	}

	private boolean isChosen(String providerId) {
		Providers.Provider p = selectedProvider();
		return p != null && p.id().equals(providerId);
	}

	private void noteRefresh(String why) {
		refreshNote.setText((why == null) ? " " : why);
		refreshNote.setVisible(why != null);
	}

	private void discover(boolean refresh) {
		if (refresh) noteRefresh(null);
		Providers.Provider p = selectedProvider();
		if (discover != null && p != null && p != included) discover.accept(p.id(), refresh);
	}

	/** Asks the chosen provider for its models again; as {@link #providerField}. */
	public PressButton refreshButton() {
		return refresh;
	}

	/** {@link #refreshButton} with the line under it on why it got no list; as {@link #providerField}. */
	public JPanel refreshRow() {
		return refreshRow;
	}

	/** Lists what is installed now, keeping the choice unless it was only suggested. */
	private void offerInstalled() {
		Providers.Model was = selectedModel();
		boolean wasSuggested = was != null && was.id().equals(suggested);
		boolean wasListed = was != null && listed(was.id()) != null;
		boolean before = syncing;
		syncing = true;
		reloadModels();
		if (!wasSuggested) {
			suggested = null;
			if (was != null && wasListed && listed(was.id()) == null) {
				((DefaultComboBoxModel<Providers.Model>) model.getModel()).addElement(was);
			}
			model.setSelectedItem(was);
		}
		syncing = before;
		if (wasSuggested && suggested == null) fireSelectionChanged();
	}

	public Providers.Provider selectedProvider() {
		return (Providers.Provider) provider.getSelectedItem();
	}

	/** The chosen model; for an editable field, the id typed so far. Null when there is none. */
	public Providers.Model selectedModel() {
		if (!model.isEditable()) return (Providers.Model) model.getSelectedItem();
		String id = idEditor.text();
		if (id.isEmpty()) return null;
		Providers.Model current = listed(id);
		return (current != null) ? current : new Providers.Model(id, id);
	}

	public String selectedModelOp() {
		Providers.Provider p = selectedProvider();
		Providers.Model m = selectedModel();
		return (p != null && m != null) ? Providers.modelOp(p.id(), m.id()) : null;
	}

	public void addSelectionListener(Runnable listener) {
		if (listener != null) listeners.add(listener);
	}

	@Override
	public void setEnabled(boolean enabled) {
		super.setEnabled(enabled);
		if (provider != null) provider.setEnabled(enabled);
		if (model != null) model.setEnabled(enabled);
	}

	private void providerChanged() {
		Providers.Provider p = selectedProvider();
		// The free row in the plan's place is a way to the plan, never a choice.
		if (!syncing && p != null && p == included && p.models().isEmpty()) {
			provider.setSelectedItem(lastChosen != null ? lastChosen : Providers.defaultProvider());
			if (seePlan != null) seePlan.run();
			return;
		}
		if (p != lastChosen) noteRefresh(null);
		lastChosen = p;
		reloadModels();
		fireSelectionChanged();
		// The owner's own change of provider, not a choice set from outside: its models are now the ones looked at.
		if (!syncing) discover(false);
	}

	/**
	 * The plan's included models as an entry in the provider list, just before
	 * the echo bot: {@code models} when the plan is linked and working, or,
	 * with none, one row reading {@code freeRow} that runs {@code seePlan}.
	 * Null {@code freeRow} and no models takes the entry away. Never called
	 * while the plan is off, so the list is then exactly as before.
	 */
	public void offerIncluded(List<Providers.Model> models, String freeRow, Runnable seePlan) {
		this.seePlan = seePlan;
		DefaultComboBoxModel<Providers.Provider> list = (DefaultComboBoxModel<Providers.Provider>) provider.getModel();
		Object chosen = list.getSelectedItem();
		boolean wasIncluded = chosen != null && chosen == included;
		syncing = true;
		if (included != null) list.removeElement(included);
		included = null;
		if (!models.isEmpty() || freeRow != null) {
			included = new Providers.Provider(tau.plan.IncludedModels.PROVIDER,
				models.isEmpty() ? freeRow : "Included with your plan", null, null, List.copyOf(models), false);
			int at = list.getSize();
			if (at > 0 && Providers.ECHO.equals(list.getElementAt(at - 1).id())) at--;
			list.insertElementAt(included, at);
		}
		if (wasIncluded) {
			if (included != null && !included.models().isEmpty()) {
				Providers.Model was = (Providers.Model) model.getSelectedItem();
				provider.setSelectedItem(included);
				reloadModels();
				if (was != null) {
					Providers.Model again = listed(was.id());
					// A model that left the plan stays shown as the choice in force, never swapped.
					if (again == null) {
						again = new Providers.Model(was.id(), was.label());
						((DefaultComboBoxModel<Providers.Model>) model.getModel()).addElement(again);
					}
					model.setSelectedItem(again);
				}
			} else {
				provider.setSelectedItem(chosen);
			}
		} else {
			list.setSelectedItem(chosen);
		}
		syncing = false;
	}

	/** The provider in the list with this id (the plan's entry included), or null. */
	private Providers.Provider listedProvider(String id) {
		for (int i = 0; i < provider.getItemCount(); i++) {
			if (provider.getItemAt(i).id().equals(id)) return provider.getItemAt(i);
		}
		return null;
	}

	private void reloadModels() {
		Providers.Provider p = selectedProvider();
		if (p == null) return;
		List<Providers.Model> choices = choices(p);
		model.setModel(new DefaultComboBoxModel<>(choices.toArray(new Providers.Model[0])));
		model.setEditable(p.anyModel());
		model.setToolTipText(p.anyModel()
			? "Which model to use: pick one, or type the id of any model " + p.label() + " serves"
			: "Which model to use");
		applyOffered(false);
		// Last, as filling the field in reads as typing in it.
		suggested = (p.runsInstalled() && !choices.isEmpty()) ? choices.get(0).id() : null;
	}

	/** The provider's own models; for one that runs what is installed, a suggestion until the venue says what is. */
	private List<Providers.Model> choices(Providers.Provider p) {
		if (!p.runsInstalled()) return p.models();
		if (!offered.getOrDefault(p.id(), List.of()).isEmpty()) return List.of();
		String recommended = tau.model.PrivateAgent.RECOMMENDED_MODEL;
		return List.of(new Providers.Model(recommended, recommended));
	}

	/**
	 * Appends the selected provider's offered models that the list lacks,
	 * labelled by id, and drops the ones it cannot run (see {@link #offer}).
	 * Tau's default stays even when the provider's own list lacks it: the
	 * first of that list may be a model that cannot chat.
	 */
	private void applyOffered(boolean keepChoice) {
		Providers.Provider p = selectedProvider();
		if (p == null) return;
		DefaultComboBoxModel<Providers.Model> list = (DefaultComboBoxModel<Providers.Model>) model.getModel();
		List<String> ids = offered.getOrDefault(p.id(), List.of());
		if (!ids.isEmpty() && !p.anyModel()) {
			Object chosen = keepChoice ? list.getSelectedItem() : null;
			for (int i = list.getSize() - 1; i >= 0; i--) {
				Providers.Model m = list.getElementAt(i);
				boolean usual = providerLists.containsKey(p.id()) && m.id().equals(p.defaultModelId());
				if (m != chosen && !usual && !ids.contains(m.id())) list.removeElementAt(i);
			}
		}
		for (String id : ids) {
			if (listed(id) == null) list.addElement(new Providers.Model(id, listedLabel(p.id(), id)));
		}
	}

	/** The label the provider itself gave this id, or the name the id makes. */
	private String listedLabel(String providerId, String modelId) {
		for (Providers.Model m : providerLists.getOrDefault(providerId, List.of())) {
			if (m.id().equals(modelId)) return m.label();
		}
		Providers.Provider p = Providers.byId(providerId);
		return (p == null) ? modelId : Providers.nameOf(p, modelId);
	}

	/** The model in the list with this id, or null. */
	private Providers.Model listed(String modelId) {
		for (int i = 0; i < model.getItemCount(); i++) {
			if (model.getItemAt(i).id().equals(modelId)) return model.getItemAt(i);
		}
		return null;
	}

	private void fireSelectionChanged() {
		if (!syncing && suggested != null) {
			// Anything else typed or picked is the owner choosing, even if they come back to the suggestion.
			Providers.Model m = selectedModel();
			if (m == null || !m.id().equals(suggested)) suggested = null;
		}
		updateGuide();
		if (syncing) return;
		for (Runnable listener : List.copyOf(listeners)) listener.run();
	}

	/** The editable model field shows and takes a model's id, not its label. */
	private static final class IdEditor extends BasicComboBoxEditor {
		@Override
		public void setItem(Object item) {
			super.setItem((item instanceof Providers.Model m) ? m.id() : item);
		}

		String text() {
			return editor.getText().trim();
		}
	}

	/** Labels for providers and models; a typed id shows as itself. */
	/** How a provider or model reads in a list: its label. */
	public static DefaultListCellRenderer renderer() {
		return new DefaultListCellRenderer() {
			@Override
			public java.awt.Component getListCellRendererComponent(javax.swing.JList<?> list, Object value,
					int index, boolean selected, boolean focus) {
				java.awt.Component c = super.getListCellRendererComponent(list, value, index, selected, focus);
				if (c instanceof JLabel label && value != null) {
					label.setText((value instanceof Providers.Provider p) ? p.label()
						: (value instanceof Providers.Model m) ? m.label() : value.toString());
				}
				return c;
			}
		};
	}
}
