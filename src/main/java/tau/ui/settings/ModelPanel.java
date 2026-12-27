package tau.ui.settings;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.function.ToIntBiFunction;

import javax.swing.DefaultComboBoxModel;
import javax.swing.JComboBox;
import javax.swing.JPasswordField;

import com.formdev.flatlaf.FlatClientProperties;

import tau.KeyCheck;
import tau.ModelLists;
import tau.model.Providers;
import tau.ui.components.Buttons;
import tau.ui.components.Documents;
import tau.ui.components.Fields;
import tau.ui.components.KeyTest;
import tau.ui.components.Links;
import tau.ui.components.ModelSelector;
import tau.ui.components.PressButton;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.components.Times;

/**
 * The <b>Model</b> settings page: pick the provider and model, and replace the API
 * key, with a link to where the provider hands one out. Both apply live: a new
 * key is stored encrypted in the venue's secret stores, which model calls read
 * each time. On first run it opens once the chat is up. The <b>Save</b> action stays
 * disabled until something changes. <b>Test</b> sends the selected model one
 * short request with the key in the field, or the stored key when the field is
 * blank, and saves no key or setting; when it passes, a button beneath the
 * answer saves what was tested and opens the chat. Leaving with a model or key
 * not saved asks about it.
 * <p>
 * With the paid plan on, its included models have a group of their own,
 * below your own providers, as in the model picker. One choice is in force
 * across the two groups: choosing an included model clears the own-keys
 * choice from the page's selection, and choosing a provider or model of your
 * own clears the included one.
 */
@SuppressWarnings("serial")
public final class ModelPanel extends SettingsPage {

	/** What Save and Test do; {@code apiKey} is null when left blank. */
	public interface Handler {
		void applyModel(String providerId, String modelId);

		boolean storeApiKey(String providerId, String apiKey);

		/** One short request to the model, with {@code apiKey} or else the stored key. Blocks: call off the event thread. */
		KeyCheck.Result testModel(String providerId, String modelId, String apiKey);

		/** Whether a key is already stored for {@code providerId}, so the field can offer to keep it. */
		default boolean hasKey(String providerId) {
			return false;
		}

		/** How the provider's own list of models stands, or null when it isn't asked for one. */
		default ModelLists.Status listStatus(String providerId) {
			return null;
		}

		/** Asks the provider for its models again; what comes of it is told through {@link ModelPanel#offer}. */
		default void refreshModels(String providerId) {
		}

		/** Opens the chat, once what was tested is saved. */
		default void startChatting() {
		}
	}

	private final Handler handler;
	private final ModelSelector modelSelector = new ModelSelector();
	private final JPasswordField keyField = Fields.secret(new JPasswordField(24));
	private final PressButton keyLink = Buttons.web("Get an API key →", this::openKeyPage);
	private final KeyTest keyTest = new KeyTest(this::keyTestCall);
	/** The plan's included models, in their own group. */
	private final JComboBox<Providers.Model> includedField = new JComboBox<>();
	/** The plan's row when it offers no models: a way to Settings → Plan. */
	private final PressButton freeRow = Buttons.web(" ", () -> { });
	/** Where the list of models is from: when the provider was last asked, or why it couldn't be. */
	private final SelectableText listNote = SelectableText.description(" ").small().wrapAt(400);
	private final PressButton refreshList = Buttons.quiet("Refresh", this::refreshPressed);
	private Rows listRows;
	/** How to get a model that isn't installed. */
	private Rows guideRow;
	private Rows includedSection;
	private Rows includedRows;
	private Runnable seePlan;
	/** The included model in force on the page, or null while one of your own is. */
	private Providers.Model includedChoice;
	/** The free row's words, or null when the plan offers models or the group is away. */
	private String freeText;
	/** How an included model in force reads once the plan no longer offers it, as in the picker. */
	private static final String NOT_IN_PLAN = " · Not in your plan";

	/** Setup's last step: says so at the top, and saving goes on to the chat. */
	private Rows setupRow;
	private boolean finishingSetup;
	static final String SAVE_AND_CHAT = "Save and start chatting";
	static final String NEEDS_KEY = "This provider needs a key: paste one, or choose the echo bot to look around without.";

	private boolean unsavedNote;
	private boolean wasShowing;
	private String baselineProvider;
	private String baselineModel;
	/** The saved choice as it is, which may be a model the lists do not hold. */
	private String inForce;
	private boolean syncing;

	public ModelPanel(Handler handler, String currentModelOp) {
		super("Save");
		this.handler = handler;
		build();
		preselect(currentModelOp);
		addHierarchyListener(e -> {
			if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) == 0) return;
			if (isShowing()) {
				wasShowing = true;
				onModelSelection(); // the stored key may have changed elsewhere
			} else if (wasShowing) {
				wasShowing = false;
				javax.swing.SwingUtilities.invokeLater(this::offerToSaveOnLeave);
			}
		});
	}

	private void build() {
		keyField.setToolTipText("Your provider's API key. Stored encrypted in your Home and used from your next message.");
		Styles.classes(keyField, Styles.MONOSPACED);
		modelSelector.addSelectionListener(this::onOwnSelection);
		Documents.onChange(keyField, this::updateDirty);
		Documents.onChange(keyField, keyTest::reset);
		// In setup's last step the page's own button does this.
		keyTest.onPass(SAVE_AND_CHAT, () -> !finishingSetup && (modelChanged() || keyTyped()), () -> {
			if (onSave()) handler.startChatting();
		});

		primary.setEnabled(false);
		primary.setToolTipText("Apply the selected model and store any new key");
		onPrimary(this::savePressed);

		// Models come two ways: through your own keys, and included with a paid plan (only while it is on).
		group("Model");
		setupRow = rows(() -> addSpan(tau.ui.components.SelectableText.description(
			"One last step: choose what your agents think with. A provider needs a key; a model on this computer doesn't.")));
		setupRow.setVisible(false);
		addField("Provider", modelSelector.providerField());
		addField("Model", modelSelector.modelField());
		refreshList.setToolTipText("Ask the provider which models it has now");
		listRows = rows(() -> {
			addField("", listNote);
			addField("", refreshList);
		});
		guideRow = rows(() -> addField("", modelSelector.guide()));
		addField("API key", keyField);
		addField("", keyLink);
		addField("", keyTest);
		includedField.setRenderer(ModelSelector.renderer());
		includedField.setToolTipText("Which model to use");
		includedField.addActionListener(e -> onIncludedSelection());
		freeRow.addActionListener(e -> {
			if (seePlan != null) seePlan.run();
		});
		includedSection = section(() -> {
			group("Included with your plan");
			includedRows = rows(() -> addField("Model", includedField));
			addSpanLeft(freeRow);
		});
		includedSection.setVisible(false);
	}

	/** Read on the event thread when Test is pressed: the selection and any typed key. */
	private Supplier<KeyCheck.Result> keyTestCall() {
		String providerId = currentProviderId();
		String modelId = currentModelId();
		char[] typed = keyField.getPassword();
		String key = (typed.length > 0) ? new String(typed) : null;
		return () -> handler.testModel(providerId, modelId, key);
	}

	/** Where the selected provider hands out API keys, in the browser. */
	private void openKeyPage() {
		Providers.Provider p = selectedProvider();
		if (p != null && p.consoleUrl() != null) Links.open(p.consoleUrl());
	}

	/** The link to a provider's key page: "an" before a vowel ("Get an Anthropic key"). */
	static String keyLinkText(String label) {
		boolean vowel = !label.isEmpty() && "AEIOUaeiou".indexOf(label.charAt(0)) >= 0;
		return "Get " + (vowel ? "an " : "a ") + label + " key →";
	}

	/** A provider or model of your own chosen: it takes over from an included model. */
	private void onOwnSelection() {
		if (!syncing && includedChoice != null) {
			includedChoice = null;
			syncing = true;
			includedField.setSelectedIndex(-1);
			syncing = false;
		}
		onModelSelection();
	}

	/** An included model chosen in its group. */
	private void onIncludedSelection() {
		if (syncing) return;
		Providers.Model m = (Providers.Model) includedField.getSelectedItem();
		if (m == null) return;
		includedChoice = m;
		onModelSelection();
	}

	/** The provider in force on the page: the plan's while an included model is chosen. */
	private Providers.Provider selectedProvider() {
		if (includedChoice != null) {
			return new Providers.Provider(tau.plan.IncludedModels.PROVIDER, "Included with your plan", null, null,
				List.of(includedChoice), false);
		}
		return modelSelector.selectedProvider();
	}

	private Providers.Model selectedModel() {
		return (includedChoice != null) ? includedChoice : modelSelector.selectedModel();
	}

	private void onModelSelection() {
		Providers.Provider p = selectedProvider();
		if (p == null) return;
		boolean needsKey = p.secretName() != null;
		keyField.setEnabled(needsKey);
		updateGuide();
		updateListNote();
		keyField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, keyPlaceholder(p, needsKey && handler.hasKey(p.id())));
		keyTest.reset();
		// An included model is tested by using it: the plan holds the key, not this form.
		keyTest.setVisible(!tau.plan.IncludedModels.PROVIDER.equals(p.id()));
		updateDirty();
	}

	/**
	 * How to get a model that isn't installed, while one of those is chosen,
	 * and the link: to the provider's keys, or to what runs the model.
	 */
	private void updateGuide() {
		Providers.Provider p = selectedProvider();
		boolean install = includedChoice == null && modelSelector.needsInstalling();
		guideRow.setVisible(install);
		keyLink.setText(install ? "Get Ollama →" : keyLinkText(p.label()));
		keyLink.setVisible(p.consoleUrl() != null && (p.needsApiKey() || install));
	}

	/** Shown for a provider whose list can be asked for: one with a list of its own, or what is installed here. */
	private void updateListNote() {
		Providers.Provider p = selectedProvider();
		ModelLists.Status status = handler.listStatus(p.id());
		listRows.setVisible(status != null || p.runsInstalled());
		listNote.setText(listWords(p, status, System.currentTimeMillis()));
		refreshList.setEnabled(status == null || !status.checking());
	}

	private void refreshPressed() {
		handler.refreshModels(currentProviderId());
	}

	/** Where the list shown is from; {@code status} is null for a provider that lists what is installed. */
	static String listWords(Providers.Provider p, ModelLists.Status status, long now) {
		if (status == null) return "The models installed on this computer.";
		if (status.checking()) return "Asking " + p.label() + " for its models…";
		String problem = (status.problem() == null) ? "" : " " + status.problem();
		if (status.checked() == null) return "The list Tau came with." + problem;
		return "Checked " + Times.relative(status.checked().toEpochMilli(), now).toLowerCase(java.util.Locale.ROOT) + "."
			+ (problem.isEmpty() ? "" : " The last try failed:" + problem);
	}

	/** The line on where the list is from, for tests; null while it isn't on the page. */
	String listNote() {
		return listNote.isVisible() ? listNote.getText() : null;
	}

	/** The button that asks for the list again, for tests. */
	PressButton refreshList() {
		return refreshList;
	}

	/** The key field's hint: keep a stored key, paste a first one, or none needed. */
	static String keyPlaceholder(Providers.Provider p, boolean stored) {
		if (p.secretName() == null) return "No key needed for this provider";
		return stored ? "A key is stored; paste a new one to replace it" : "Paste your " + p.label() + " API key";
	}

	/**
	 * The paid plan's group (only while the plan is on): {@code models} to
	 * choose from when the plan is linked and working, or, with none, one row
	 * reading {@code freeRow} that runs {@code seePlan}. Null {@code freeRow}
	 * and no models takes the group away. An included model in force stays
	 * shown as the choice, marked when the plan no longer offers it.
	 */
	public void offerIncluded(List<Providers.Model> models, String freeRow, Runnable seePlan) {
		this.seePlan = seePlan;
		syncing = true;
		DefaultComboBoxModel<Providers.Model> list = new DefaultComboBoxModel<>(models.toArray(new Providers.Model[0]));
		includedField.setModel(list);
		includedChoice = (includedChoice == null) ? null : includedRow(list, includedChoice.id(), includedChoice.label());
		includedField.setSelectedItem(includedChoice);
		if (includedChoice == null) includedField.setSelectedIndex(-1);
		freeText = freeRow;
		showIncluded();
		syncing = false;
		onModelSelection();
	}

	/** The group as the plan stands: its models to choose (the one in force among them), and the free row. */
	private void showIncluded() {
		boolean models = includedField.getItemCount() > 0;
		freeRow.setText(freeText == null ? " " : freeText);
		includedSection.setVisible(models || freeText != null);
		includedRows.setVisible(models);
		freeRow.setVisible(freeText != null);
	}

	/**
	 * The row in {@code list} for the included model {@code id}, added (marked
	 * as not in the plan) when the plan does not offer it: the choice in force
	 * is shown, never swapped for another.
	 */
	private static Providers.Model includedRow(DefaultComboBoxModel<Providers.Model> list, String id, String label) {
		for (int i = 0; i < list.getSize(); i++) {
			if (list.getElementAt(i).id().equals(id)) return list.getElementAt(i);
		}
		String marked = label.endsWith(NOT_IN_PLAN) ? label : label + NOT_IN_PLAN;
		Providers.Model m = new Providers.Model(id, marked);
		list.addElement(m);
		return m;
	}

	/** The included models' list, for tests. */
	JComboBox<Providers.Model> includedField() {
		return includedField;
	}

	/** Whether the included group is on the page, for tests. */
	boolean includedShown() {
		return includedSection != null && freeRowOrModels();
	}

	private boolean freeRowOrModels() {
		return freeText != null || includedField.getItemCount() > 0;
	}

	/** The plan's row when it offers no models, for tests. */
	PressButton freeRow() {
		return freeRow;
	}

	/** Your own providers' picker, for tests. */
	ModelSelector ownModels() {
		return modelSelector;
	}

	/** The API key field, for tests. */
	JPasswordField keyField() {
		return keyField;
	}

	/** Offers each provider's own models as last heard from it, by provider id. */
	public void offer(Map<String, List<Providers.Model>> served) {
		// The venue's list changes your own providers' models, never which group's choice is in force.
		String model = currentModelId();
		boolean was = syncing;
		syncing = true;
		modelSelector.offer(served);
		syncing = was;
		updateListNote();
		// A model only suggested gives way to one that is installed.
		if (!Objects.equals(model, currentModelId())) onModelSelection();
		else updateGuide();
	}

	/** Shows {@code modelOp}, the choice in force, as Settings opens; a model or key not saved yet stays as it is. */
	public void refresh(String modelOp) {
		if (!modelChanged() && !keyTyped()) preselect(modelOp);
	}

	/** Forgets a typed key and anything else not saved: whoever uses the form next did not enter it. */
	public void clearSensitive() {
		String saved = inForce;
		preselect(Providers.modelOp(baselineProvider, baselineModel));
		inForce = saved;
	}

	/** The model in force, and any error shown. Never what is chosen or typed and not saved. */
	java.util.List<String> facts() {
		java.util.List<String> out = new java.util.ArrayList<>();
		if (inForce != null) {
			Providers.Provider p = Providers.byId(Providers.providerOf(inForce));
			String model = tau.plan.IncludedModels.isIncluded(inForce) ? tau.plan.IncludedModels.label(inForce) : Providers.label(inForce);
			out.add("The model in use: " + model + ((p == null) ? "" : ", from " + p.label()));
		}
		out.addAll(shownError());
		return out;
	}

	/** Preselect the provider/model for {@code modelOp} and re-baseline (Save disabled). */
	public void preselect(String modelOp) {
		inForce = modelOp;
		syncing = true;
		if (tau.plan.IncludedModels.isIncluded(modelOp)) {
			// An included model in force sits in its own group; your own providers keep their last choice.
			DefaultComboBoxModel<Providers.Model> list = (DefaultComboBoxModel<Providers.Model>) includedField.getModel();
			includedChoice = includedRow(list, tau.plan.IncludedModels.modelOf(modelOp), tau.plan.IncludedModels.label(modelOp));
			includedField.setSelectedItem(includedChoice);
			showIncluded();
		} else {
			includedChoice = null;
			includedField.setSelectedIndex(-1);
			modelSelector.selectModelOp(modelOp);
		}
		keyField.setText("");
		baselineProvider = currentProviderId();
		baselineModel = currentModelId();
		clearNote();
		syncing = false;
		keyTest.reset();
		updateDirty();
	}

	private void updateDirty() {
		if (syncing) return;
		boolean changed = !Objects.equals(currentProviderId(), baselineProvider)
			|| !Objects.equals(currentModelId(), baselineModel)
			|| keyField.getPassword().length > 0;
		// Nothing to save or test while a typed model id is still empty.
		// Setup's last step can always be pressed: it goes on, or says what is missing.
		primary.setEnabled((changed || finishingSetup) && currentModelId() != null);
		// A different model chosen but not saved: say so, since the chat keeps the saved one until Save.
		// Setup's last step has its own words for that at the top.
		boolean unsavedModel = modelChanged() && !finishingSetup;
		if (unsavedModel) {
			Providers.Model m = selectedModel();
			setNote("Not saved yet: press Save to use " + ((m != null) ? m.label() : "this model") + ".", false);
			unsavedNote = true;
		} else if (unsavedNote) {
			clearNote();
			keyField.putClientProperty(FlatClientProperties.OUTLINE, null);
			unsavedNote = false;
		}
		keyTest.setTestEnabled(currentModelId() != null);
	}

	/** The page as setup's last step, until something is saved: it says so, and Save goes on to the chat. */
	public void finishSetup() {
		finishingSetup = true;
		setupRow.setVisible(true);
		primary.setText(SAVE_AND_CHAT);
		updateDirty();
	}

	private void endSetup() {
		if (!finishingSetup) return;
		finishingSetup = false;
		setupRow.setVisible(false);
		primary.setText("Save");
	}

	/** The primary button: Save, or setup's last step. */
	void savePressed() {
		if (!finishingSetup) {
			onSave();
			return;
		}
		Providers.Provider p = selectedProvider();
		if (p != null && p.needsApiKey() && !keyTyped() && !handler.hasKey(p.id())) {
			setNote(NEEDS_KEY, true);
			unsavedNote = true; // goes with the next change, as that note does
			Fields.flag(keyField);
			return;
		}
		if (onSave()) handler.startChatting();
	}

	/** Whether the provider or model on the form differs from the one in use. */
	private boolean modelChanged() {
		return currentModelId() != null && (!Objects.equals(currentProviderId(), baselineProvider)
			|| !Objects.equals(currentModelId(), baselineModel));
	}

	/** Whether the form holds a key for the chosen provider, which only Save stores. */
	private boolean keyTyped() {
		Providers.Provider p = selectedProvider();
		return p != null && p.needsApiKey() && keyField.getPassword().length > 0;
	}

	/** The page has stopped showing: asks about anything not saved ({@link #leaving}). */
	private void offerToSaveOnLeave() {
		if (java.awt.GraphicsEnvironment.isHeadless()) return;
		// Only when the owner moved elsewhere in the window: not while it hides, locks or quits.
		java.awt.Window w = javax.swing.SwingUtilities.getWindowAncestor(this);
		if (w == null || !w.isShowing()) return;
		boolean stored = leaving((title, text) -> tau.ui.components.Dialogs.choose(this, title, text,
			new String[] { "Save", "Discard" }));
		if (!stored) {
			tau.ui.components.Dialogs.warn(this, "Key not saved",
				"The key couldn't be stored. Paste it again in Settings → Models and press Save.");
		}
	}

	/**
	 * Leaving with a model chosen or a key typed but not saved: asks whether to
	 * save, since otherwise the chat goes on without them and nothing says so.
	 * {@code ask} takes a title and a question and answers 0 to save, 1 to
	 * discard, which puts the form back as it was and forgets the key, or
	 * anything else to leave the form as it stands.
	 *
	 * @return false when a key was to be saved and couldn't be
	 */
	boolean leaving(ToIntBiFunction<String, String> ask) {
		boolean model = modelChanged(), key = keyTyped();
		if (!model && !key) return true;
		Providers.Model m = selectedModel();
		String name = (m != null) ? m.label() : "the model you chose";
		String title = model ? "Use " + name + "?" : "Save your " + selectedProvider().label() + " key?";
		String text = model
			? "You chose " + name + (key ? " and entered a key" : "") + " in Settings → Models but didn't save "
				+ (key ? "them" : "it") + ",\nso your chats still use the model saved before."
			: "You entered a key in Settings → Models but didn't save it,\nso your chats can't use it.";
		return switch (ask.applyAsInt(title, text)) {
			case 0 -> onSave();
			case 1 -> {
				clearSensitive();
				yield true;
			}
			default -> true;
		};
	}

	private String currentProviderId() {
		Providers.Provider p = selectedProvider();
		return (p != null) ? p.id() : null;
	}

	private String currentModelId() {
		Providers.Model m = selectedModel();
		return (m != null) ? m.id() : null;
	}

	/** Saves the key, if one is typed, then the model; false when the key couldn't be stored. */
	private boolean onSave() {
		Providers.Provider p = selectedProvider();
		Providers.Model m = selectedModel();
		if (p == null || m == null) return false;
		// The key first: applying a model whose provider has no key yet only saves it.
		char[] key = keyField.getPassword();
		boolean keyStored = false;
		boolean keyOk = true;
		if (key.length > 0 && p.needsApiKey()) {
			keyOk = handler.storeApiKey(p.id(), new String(key));
			keyStored = keyOk;
		}
		handler.applyModel(p.id(), m.id());
		modelSelector.accept();
		keyField.setText("");
		baselineProvider = p.id();
		baselineModel = m.id();
		inForce = Providers.modelOp(p.id(), m.id());
		if (keyOk) endSetup();
		boolean keyless = p.needsApiKey() && !keyStored && !handler.hasKey(p.id());
		unsavedNote = false; // what follows is the outcome, not that note
		setNote(!keyOk ? "Model saved, but the key couldn't be stored. Paste it again and press Save."
			: keyStored ? "Saved. The new key applies from the next message."
			: keyless ? "Saved, but it can't answer yet. Paste your " + p.label() + " key here and press Save." : "Saved.",
			!keyOk || keyless);
		if (!keyOk || keyless) Fields.flag(keyField);
		keyTest.reset(); // what it offered to save is saved
		updateDirty();
		return keyOk;
	}
}
