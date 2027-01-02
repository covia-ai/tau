package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.AbstractButton;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** Settings → General: deleting backups is on offer only while there are any, and refreshing the page changes nothing. */
@ReadsLook
@OnEventThread
class GeneralBackupsTest {

	@Test
	void deletingIsOfferedWhileThereAreAny() {
		AtomicBoolean any = new AtomicBoolean();
		GeneralPanel page = page(any, new ArrayList<>());
		AbstractButton delete = button(page, "Delete backups…");
		assertFalse(delete.isEnabled());
		any.set(true);
		page.showBackupsWhere();
		assertTrue(delete.isEnabled());
		delete.doClick(0); // the host deletes them
		assertFalse(delete.isEnabled());
	}

	@Test
	void showingWhatIsSetSetsNothing() {
		List<String> told = new ArrayList<>();
		GeneralPanel page = page(new AtomicBoolean(), told);
		told.clear();
		page.refresh(true, true, true, true, true);
		page.refreshStartup(true, true, true);
		page.refreshSignIn(true, true, true, null);
		page.refreshVoice(true, 5);
		page.refreshAlerts(a -> false);
		page.refreshUpdates(true, true);
		page.refreshModelSilence(300);
		assertEquals(List.of(), told);
	}

	private GeneralPanel page(AtomicBoolean any, List<String> told) {
		return new GeneralPanel((GeneralPanel.Host) Proxy.newProxyInstance(getClass().getClassLoader(),
			new Class<?>[] { GeneralPanel.Host.class }, (proxy, method, args) -> {
				if (method.getName().startsWith("set")) told.add(method.getName());
				if (method.getName().equals("deleteBackups")) any.set(false);
				return method.getName().equals("anyBackups") ? any.get() : null;
			}));
	}

	private static AbstractButton button(Container c, String text) {
		for (Component k : c.getComponents()) {
			if (k instanceof AbstractButton b && text.equals(b.getText())) return b;
			if (k instanceof Container kc) {
				AbstractButton found = button(kc, text);
				if (found != null) return found;
			}
		}
		return null;
	}
}
