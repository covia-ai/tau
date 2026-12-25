package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertSame;

import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

@ReadsLook
@OnEventThread
class SettingsPageTest {

	/** A label speaks for the one input inside what it stands beside. */
	@Test
	void aLabelFindsTheInputItIsFor() {
		JTextArea area = new JTextArea();
		assertSame(area, SettingsPage.input(new JScrollPane(area)));
		JPanel row = new JPanel();
		JTextField key = new JTextField();
		row.add(key);
		row.add(new JButton("Connect"));
		assertSame(key, SettingsPage.input(row));
		row.add(new JTextField());
		assertSame(row, SettingsPage.input(row));
	}
}
