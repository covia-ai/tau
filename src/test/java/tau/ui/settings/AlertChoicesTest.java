package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;
import tau.ui.inbox.Alerts.About;

/** Each kind of alert has a box of its own, which shows and changes that kind alone. */
@ReadsLook
@OnEventThread
class AlertChoicesTest {

	@Test
	void eachKindIsTheOwnersToTurnOff() {
		List<Object> told = new ArrayList<>();
		GeneralPanel page = new GeneralPanel((GeneralPanel.Host) Proxy.newProxyInstance(getClass().getClassLoader(),
			new Class<?>[] { GeneralPanel.Host.class }, (proxy, method, args) -> {
				if (method.getName().equals("setAlertsOn")) told.addAll(List.of(args));
				return method.getReturnType() == boolean.class ? false : null;
			}));
		page.refreshAlerts(about -> about != About.NEWS);
		assertTrue(told.isEmpty(), "showing them changes none");
		for (About about : About.values()) {
			assertEquals(about != About.NEWS, page.alertBox(about).isSelected(), about.name());
			told.clear();
			page.alertBox(about).doClick();
			assertEquals(List.of(about, about == About.NEWS), told);
		}
	}
}
