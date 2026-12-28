package tau.ui.settings;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.function.ToIntBiFunction;

import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JPanel;
import javax.swing.JPasswordField;

import com.formdev.flatlaf.FlatClientProperties;

import tau.KeyCheck;
import tau.model.ModelReach;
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
import net.miginfocom.swing.MigLayout;

/**
 * The <b>Model</b> settings page: the owner's default model, and the API key of
 * its provider, with a link to where the provider hands one out. Neither
 * belongs to one agent, and the page says so: by name, which agents a new
 * default changes and which keep a model of their own ({@link ModelReach}),
 * and that a key is shared by all of them. <b>Save key</b> stores a key and
 * leaves the default as it is; only a default saved while it had no key comes
 * into use with it. Both apply live: a new
 * key is stored encrypted in the venue's secret stores, which model calls read
 * each time. On first run it opens once the chat is up. The main action stays
 * disabled until something changes, and is named for what it saves. <b>Test</b> sends the selected model one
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

		/** A key was stored by itself: a default saved before it, and waiting for it, comes into use. */
		default void keyStored(String providerId) {
		}

		/** The agents that follow the default model, and those that keep their own. */
		default ModelReach reach() {
			return ModelReach.NONE;
		}

		/** Opens the chat, once what was tested is saved. */
		default void startChatting() {
		}
	}

	private final Handler handler;
	private final ModelSelector modelSelector = new ModelSelector();
	private final JPasswordField keyField = Fields.secret(new JPasswordField(24));
	private final PressButton keyLink = Buttons.web("Get an API key →", this::openKeyPage);
	/** Whom the default model reaches, now or once what is chosen is saved. */
	private final SelectableText reachText = SelectableText.description(" ").small();
	/** Whose key the field takes. */
	private final SelectableText keyText = SelectableText.description(" ").small();
	/** Stores the key and nothing else. */
	private final JButton saveKey = Buttons.small("Save key");
	private final KeyTest keyTest = new KeyTest(this::keyTestCall);
	/** The plan's included models, in their own group. */
	private final JComboBox<Providers.Model> includedField = new JComboBox<>();
	/** The plan's row when it offers no models: a way to Settings → Plan. */
	private final PressButton freeRow = Buttons.web(" ", () -> { });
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
	/** The same after a passed test of a model other than the default, which saving makes the default. */
	static final String DEFAULT_AND_CHAT = "Save as your default and start chatting";
	/** The main action, by what it would save. */
	static final String SAVE = "Save", SAVE_DEFAULT = "Save default model", SAVE_BOTH = "Save key and default model";
	static final String NEEDS_KEY = "This provider needs a key: paste one, or choose the echo bot to look around without.";

	private boolean unsavedNote;
	private boolean wasShowing;
	private String baselineProvider;
	private String baselineModel;
	/** The saved choice as it is, which may be a model the lists do not hold. */
	private String inForce;
	private boolean syncing;
	private ModelReach reach = ModelReach.NONE;
	/** Whether a key is stored for the provider on the form. */
	private boolean hasKey;

	public ModelPanel(Handler handler, String currentModelOp) {
		super(SAVE);
		this.handler = handler;
		build();
		preselect(currentModelOp);
		addHierarchyListener(e -> {
			if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) == 0) return;
			if (isShowing()) {
				wasShowing = true;
				readReach();
				onModelSelection(); // the stored key may have changed elsewhere
				modelSelector.opened(); // this page on view, not Settings as a whole, is what asks a provider
			} else if (wasShowing) {
				wasShowing = false;
				javax.swing.SwingUtilities.invokeLater(this::offerToSaveOnLeave);
			}
		});
	}

	private void build() {
		keyField.setToolTipText("Your provider's API key. Stored encrypted in your Home and used from your next message.");
		saveKey.addActionListener(e -> onSaveKey());
		saveKey.setToolTipText("Store this key for all your agents, and leave your default model as it is");
		Styles.classes(keyField, Styles.MONOSPACED);
		modelSelector.addSelectionListener(this::onOwnSelection);
		Documents.onChange(keyField, this::updateDirty);
		Documents.onChange(keyField, keyTest::reset);

		primary.setEnabled(false);
		primary.setToolTipText("Make the selected model your default and store any new key");
		onPrimary(this::savePressed);

		// Models come two ways: through your own keys, and included with a paid plan (only while it is on).
		group("Default model");
		setupRow = rows(() -> addSpan(tau.ui.components.SelectableText.description(
			"One last step: choose what your agents think with. A provider needs a key; a model on this computer doesn't.")));
		setupRow.setVisible(false);
		addSpan(reachText, "w 10::");
		addField("Provider", modelSelector.providerField());
		addField("Model", modelSelector.modelField());
		guideRow = rows(() -> addField("", modelSelector.guide()));
		addField("", modelSelector.refreshRow());
		group("API key, shared by all your agents");
		addSpan(keyText, "w 10::");
		addField("API key", keyRow());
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

	/** The key field with its own Save beside it. */
	private JPanel keyRow() {
		JPanel row = new JPanel(new MigLayout("insets 0, fillx, hidemode 3", "[grow,fill]8[]", ""));
		row.setOpaque(false);
		row.add(keyField, "growx, wmin 0");
		row.add(saveKey, "wmin pref");
		return row;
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
		readKey(p);
		keyTest.reset();
		// An included model is tested by using it: the plan holds the key, not this form.
		keyTest.setVisible(!tau.plan.IncludedModels.PROVIDER.equals(p.id()));
		updateDirty();
	}

	/** Reads whether {@code p}'s key is stored, which the field's hint and the words on who changes go by. */
	private void readKey(Providers.Provider p) {
		hasKey = p.needsApiKey() && handler.hasKey(p.id());
		keyField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, keyPlaceholder(p, hasKey));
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

	/** Whose key it is, said before one is pasted. */
	static String keySharing(Providers.Provider p) {
		if (tau.plan.IncludedModels.PROVIDER.equals(p.id())) return "Your plan covers this model, so it needs no key of yours.";
		if (p.secretName() == null) return p.label() + " needs no key.";
		return "This is your " + p.label() + " key, not one agent's: every agent on a model from " + p.label() + " uses it.";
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

	/** Your own providers' picker, for wiring it to model discovery and for tests. */
	public ModelSelector ownModels() {
		return modelSelector;
	}

	/** The API key field, for tests. */
	JPasswordField keyField() {
		return keyField;
	}

	/** Offers the models a provider itself lists; the choice in force stands. */
	public void offerListed(String providerId, List<Providers.Model> models) {
		boolean was = syncing;
		syncing = true;
		modelSelector.offerListed(providerId, models);
		syncing = was;
		updateGuide();
	}

	/** Offers the models the venue reports each provider serving right now, by provider id. */
	public void offer(Map<String, List<String>> served) {
		// The venue's list changes your own providers' models, never which group's choice is in force.
		String model = currentModelId();
		boolean was = syncing;
		syncing = true;
		modelSelector.offer(served);
		syncing = was;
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
			out.add("The default model: " + inForceName() + ((p == null) ? "" : ", from " + p.label()));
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
		boolean model = modelChanged(), key = keyTyped();
		saveKey.setVisible(!finishingSetup);
		saveKey.setEnabled(key);
		if (!finishingSetup) primary.setText(!model ? SAVE : key ? SAVE_BOTH : SAVE_DEFAULT);
		Providers.Provider p = selectedProvider();
		keyText.setText((p == null) ? " " : keySharing(p) + (finishingSetup || !p.needsApiKey() ? ""
			: !hasKey && p.id().equals(baselineProvider) ? " Saving it puts your default, " + inForceName() + ", into use."
			: " Save key stores it and changes no agent's model."));
		// In setup's last step the page's own button does this.
		keyTest.onPass(model ? DEFAULT_AND_CHAT : SAVE_AND_CHAT, () -> !finishingSetup && (modelChanged() || keyTyped()), () -> {
			if (onSave()) handler.startChatting();
		});
		showReach();
		// A different model chosen but not saved: say so, since the chat keeps the saved one until Save.
		// Setup's last step has its own words for that at the top.
		boolean unsavedModel = modelChanged() && !finishingSetup;
		if (unsavedModel) {
			setNote("Not saved yet: your default is still " + inForceName() + ".", false);
			unsavedNote = true;
		} else if (unsavedNote) {
			clearNote();
			keyField.putClientProperty(FlatClientProperties.OUTLINE, null);
			unsavedNote = false;
		}
		keyTest.setTestEnabled(currentModelId() != null);
	}

	/** Says whom the default reaches: as it stands, or once the model chosen is saved. */
	private void showReach() {
		reachText.setVisible(!finishingSetup); // setup's first choice changes nobody's
		Providers.Provider p = selectedProvider();
		Providers.Model m = selectedModel();
		boolean changes = modelChanged() && m != null;
		// Nobody is moved to a model whose provider has no key: with one typed, saving stores it first.
		boolean waits = p != null && p.needsApiKey() && !hasKey && !(changes && keyTyped());
		reachText.setText(waits ? reach.waiting(changes ? m.label() : inForceName(), p.label())
			: changes ? reach.changing(m.label()) : reach.standing());
	}

	/** Reads again who follows the default: agents come and go, and are given models of their own, elsewhere. */
	private void readReach() {
		reach = handler.reach();
		showReach();
	}

	/** The saved default, by name. */
	private String inForceName() {
		return tau.plan.IncludedModels.isIncluded(inForce) ? tau.plan.IncludedModels.label(inForce) : Providers.label(inForce);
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
		updateDirty();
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
		// Discard is last, where Enter lands, so nothing is stored by reflex.
		boolean stored = leaving((title, text) -> {
			if (!modelChanged() || !keyTyped()) {
				return tau.ui.components.Dialogs.choose(this, title, text, new String[] { "Save", "Discard" });
			}
			int chosen = tau.ui.components.Dialogs.choose(this, title, text, "Save both", "Save key only", "Discard");
			return (chosen == 1) ? 2 : (chosen == 2) ? 1 : chosen;
		});
		if (!stored) {
			tau.ui.components.Dialogs.warn(this, "Key not saved",
				"The key couldn't be stored. Paste it again in Settings → Models and press Save.");
		}
	}

	/**
	 * Leaving with a model chosen or a key typed but not saved: asks whether to
	 * save, since otherwise the chat goes on without them and nothing says so.
	 * {@code ask} takes a title and a question and answers 0 to save, 1 to
	 * discard, which puts the form back as it was and forgets the key, 2 to
	 * save the key alone, or anything else to leave the form as it stands.
	 *
	 * @return false when a key was to be saved and couldn't be
	 */
	boolean leaving(ToIntBiFunction<String, String> ask) {
		boolean model = modelChanged(), key = keyTyped();
		if (!model && !key) return true;
		Providers.Model m = selectedModel();
		String name = (m != null) ? m.label() : "the model you chose";
		String title = model ? "Make " + name + " your default model?" : "Save your " + selectedProvider().label() + " key?";
		String text = model
			? "You chose " + name + (key ? " and entered a key" : "") + " in Settings → Models but didn't save "
				+ (key ? "them." : "it.") + "\n\n" + reachText.getText()
			: "You entered a key in Settings → Models but didn't save it,\nso your chats can't use it.";
		return switch (ask.applyAsInt(title, text)) {
			case 0 -> onSave();
			case 1 -> {
				clearSensitive();
				yield true;
			}
			case 2 -> onSaveKey();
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

	/**
	 * Stores the key alone. Another provider than the default's was chosen to
	 * say whose key it is, so the form goes back to the default in force; a
	 * model chosen from the default's own stays on it, still to be saved.
	 * False when the key couldn't be stored.
	 */
	boolean onSaveKey() {
		Providers.Provider p = selectedProvider();
		if (p == null || !keyTyped()) return true;
		if (!handler.storeApiKey(p.id(), new String(keyField.getPassword()))) {
			setNote("The key couldn't be stored. Paste it again and press Save key.", true);
			unsavedNote = false;
			Fields.flag(keyField);
			return false;
		}
		boolean defaults = p.id().equals(baselineProvider);
		handler.keyStored(p.id());
		if (defaults) keyField.setText("");
		else clearSensitive();
		onModelSelection(); // a key is stored now, which the field's hint says
		boolean unsaved = modelChanged();
		setNote(p.label() + " key saved. " + (!defaults ? "No agent's model has changed."
			: "Agents on " + p.label() + " use it from the next message."
				+ (unsaved ? " Your default is still " + inForceName() + "." : "")), false);
		unsavedNote = unsaved;
		return true;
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
		readKey(p);
		if (keyOk) endSetup();
		readReach();
		boolean keyless = p.needsApiKey() && !keyStored && !handler.hasKey(p.id());
		unsavedNote = false; // what follows is the outcome, not that note
		setNote(!keyOk ? "Model saved, but the key couldn't be stored. Paste it again and press Save."
			: keyStored ? "Saved. The new key applies from the next message, for every agent on " + p.label() + "."
			: keyless ? "Saved, but it can't answer yet. Paste your " + p.label() + " key here and press Save." : "Saved.",
			!keyOk || keyless);
		if (!keyOk || keyless) Fields.flag(keyField);
		keyTest.reset(); // what it offered to save is saved
		updateDirty();
		return keyOk;
	}
}
