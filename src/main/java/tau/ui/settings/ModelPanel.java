package tau.ui.settings;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

import javax.swing.JPasswordField;

import com.formdev.flatlaf.FlatClientProperties;

import tau.KeyCheck;
import tau.model.Providers;
import tau.ui.components.Buttons;
import tau.ui.components.Documents;
import tau.ui.components.Fields;
import tau.ui.components.KeyTest;
import tau.ui.components.Links;
import tau.ui.components.ModelSelector;
import tau.ui.components.PressButton;
import tau.ui.components.Styles;

/**
 * The <b>Model</b> settings page: pick the provider and model, and replace the API
 * key, with a link to where the provider hands one out. Both apply live: a new
 * key is stored encrypted in the venue's secret stores, which model calls read
 * each time. On first run it opens once the chat is up. The <b>Save</b> action stays
 * disabled until something changes. <b>Test</b> sends the selected model one
 * short request with the key in the field, or the stored key when the field is
 * blank, and saves no key or setting.
 */
@SuppressWarnings("serial")
public final class ModelPanel extends SettingsPage {

	/** What Save and Test do; {@code apiKey} is null when left blank. */
	public interface Handler {
		void applyModel(String providerId, String modelId);

		boolean storeApiKey(String providerId, String apiKey);

		/** One short request to the model, with {@code apiKey} or else the stored key. Blocks: call off the event thread. */
		KeyCheck.Result testModel(String providerId, String modelId, String apiKey);
	}

	private final Handler handler;
	private final ModelSelector modelSelector = new ModelSelector();
	private final JPasswordField keyField = Fields.secret(new JPasswordField(24));
	private final PressButton keyLink = Buttons.link("Get an API key →", this::openKeyPage);
	private final KeyTest keyTest = new KeyTest(this::keyTestCall);

	private String baselineProvider;
	private String baselineModel;
	private boolean syncing;

	public ModelPanel(Handler handler, String currentModelOp) {
		super("Save");
		this.handler = handler;
		build();
		preselect(currentModelOp);
	}

	private void build() {
		keyField.setToolTipText("The provider's API key, stored encrypted on the venue and used from the next message");
		Styles.classes(keyField, Styles.MONOSPACED);
		modelSelector.addSelectionListener(this::onModelSelection);
		keyField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Paste a new key to replace it (leave blank to keep)");
		Documents.onChange(keyField, this::updateDirty);
		Documents.onChange(keyField, keyTest::reset);

		primary.setEnabled(false);
		primary.setToolTipText("Apply the selected model and store any new key");
		onPrimary(this::onSave);

		// Models come two ways: included with a paid plan, and through your own keys.
		if (TreasuryPanel.Plan.stub() == TreasuryPanel.Plan.PAID) {
			group("Included with your plan");
			addSpan(tau.ui.components.SelectableText.description("Frontier models included through Covia "
				+ "appear here once the plan service is connected; choose one and it is marked Included.").small(),
				"wmin 0, w 10::");
		}
		group("Your keys");
		addField("Provider", modelSelector.providerField());
		addField("Model", modelSelector.modelField());
		addField("API key", keyField);
		addField("", keyLink);
		addField("", keyTest);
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
		Providers.Provider p = modelSelector.selectedProvider();
		if (p != null && p.consoleUrl() != null) Links.open(p.consoleUrl());
	}

	/** The link to a provider's key page: "an" before a vowel ("Get an Anthropic key"). */
	static String keyLinkText(String label) {
		boolean vowel = !label.isEmpty() && "AEIOUaeiou".indexOf(label.charAt(0)) >= 0;
		return "Get " + (vowel ? "an " : "a ") + label + " key →";
	}

	private void onModelSelection() {
		Providers.Provider p = modelSelector.selectedProvider();
		if (p == null) return;
		boolean needsKey = p.secretName() != null;
		keyField.setEnabled(needsKey);
		keyLink.setText(keyLinkText(p.label()));
		keyLink.setVisible(needsKey && p.consoleUrl() != null);
		keyField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT,
			needsKey ? "Paste a new key to replace it (leave blank to keep)" : "No key needed for this provider");
		keyTest.reset();
		// An included model is tested by using it: the plan holds the key, not this form.
		keyTest.setVisible(!tau.plan.IncludedModels.PROVIDER.equals(p.id()));
		updateDirty();
	}

	/** The paid plan's entry in the provider list (only while the plan is on); see {@link ModelSelector#offerIncluded}. */
	public void offerIncluded(List<Providers.Model> models, String freeRow, Runnable seePlan) {
		modelSelector.offerIncluded(models, freeRow, seePlan);
		onModelSelection();
	}

	/** Offers the models the venue reports each provider serving right now, by provider id. */
	public void offer(Map<String, List<String>> served) {
		modelSelector.offer(served);
	}

	/** Preselect the provider/model for {@code modelOp} and re-baseline (Save disabled). */
	public void preselect(String modelOp) {
		syncing = true;
		modelSelector.selectModelOp(modelOp);
		keyField.setText("");
		baselineProvider = currentProviderId();
		baselineModel = currentModelId();
		clearNote();
		syncing = false;
		updateDirty();
	}

	private void updateDirty() {
		if (syncing) return;
		boolean changed = !Objects.equals(currentProviderId(), baselineProvider)
			|| !Objects.equals(currentModelId(), baselineModel)
			|| keyField.getPassword().length > 0;
		// Nothing to save or test while a typed model id is still empty.
		primary.setEnabled(changed && currentModelId() != null);
		keyTest.setTestEnabled(currentModelId() != null);
	}

	private String currentProviderId() {
		Providers.Provider p = modelSelector.selectedProvider();
		return (p != null) ? p.id() : null;
	}

	private String currentModelId() {
		Providers.Model m = modelSelector.selectedModel();
		return (m != null) ? m.id() : null;
	}

	private void onSave() {
		Providers.Provider p = modelSelector.selectedProvider();
		Providers.Model m = modelSelector.selectedModel();
		if (p == null || m == null) return;
		// The key first: applying a model whose provider has no key yet only saves it.
		char[] key = keyField.getPassword();
		boolean keyStored = false;
		boolean keyOk = true;
		if (key.length > 0 && p.needsApiKey()) {
			keyOk = handler.storeApiKey(p.id(), new String(key));
			keyStored = keyOk;
		}
		handler.applyModel(p.id(), m.id());
		keyField.setText("");
		baselineProvider = p.id();
		baselineModel = m.id();
		setNote(!keyOk ? "Couldn't store the key."
			: keyStored ? "Saved. The new key applies from the next message." : "Saved.", !keyOk);
		if (!keyOk) Fields.flag(keyField);
		updateDirty();
	}
}
