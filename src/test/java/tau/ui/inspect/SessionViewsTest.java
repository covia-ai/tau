package tau.ui.inspect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.SessionHistory;
import tau.ui.ReadsLook;
import tau.ui.chat.ChatPanel;
import tau.ui.inspect.SessionViews.View;

/** The chat and its inspector views as the window's width docks and undocks the inspector. Headless. */
@ReadsLook
class SessionViewsTest {

	@Test
	void narrowingTheWindowKeepsTheChatInFront() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			SessionViews views = new SessionViews(new ChatPanel(), new Idle());
			views.setTabsVisible(true);
			views.setInspectorDocked(true);
			views.select(View.CONTEXT);
			assertEquals(View.CHAT, views.front(), "docked, the inspector shows beside the chat");
			views.setInspectorDocked(false);
			assertEquals(View.CHAT, views.front(), "undocked, the chat stays in front");

			views.setInspectorDocked(true);
			assertEquals(View.CONTEXT, views.beside(), "docked again, the inspector keeps its page");

			views.setInspectorDocked(false);
			views.select(View.AGENT);
			views.setInspectorDocked(true);
			assertEquals(View.CHAT, views.front());
			assertEquals(View.AGENT, views.beside(), "docking moves the tab in front beside the chat");
		});
	}

	@Test
	void leavingAndComingBackKeepsWhatWasChosen() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			SessionViews views = new SessionViews(new ChatPanel(), new Idle());
			views.setTabsVisible(true);
			views.setInspectorDocked(true);
			views.select(View.CONTEXT);
			// Home: the tabs go, and the inspector with them, as the window does.
			views.setTabsVisible(false);
			views.setInspectorDocked(false);
			views.setInspectorDocked(true);
			views.setTabsVisible(true);
			assertEquals(View.CHAT, views.front());
			assertEquals(View.CONTEXT, views.beside(), "back on a wide window, the inspector's page");

			views.setInspectorDocked(false);
			views.select(View.AGENT);
			views.setTabsVisible(false);
			views.setTabsVisible(true);
			assertEquals(View.AGENT, views.front(), "on a narrow one, the tab that was in front");
		});
	}

	@Test
	void revealingPermissionsEndsWithTheReadingItWaitedFor() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			Idle host = new Idle();
			SessionViews views = new SessionViews(new ChatPanel(), host);
			views.setTabsVisible(true);
			views.setAgent("a");
			views.select(View.AGENT);
			views.revealPermissions();
			assertTrue(views.revealingPermissions(), "a reading is to come");
			views.showAgent("a", host.agentVersion, null, null, false);
			assertFalse(views.revealingPermissions(), "an agent that couldn't be read leaves nothing for the next opening");

			views.agentChanged(); // read again
			views.revealPermissions();
			views.setAgent("b");
			assertFalse(views.revealingPermissions(), "another agent's page opens at its top");

			// As the window opens another agent's permissions: its page first, then the
			// switch to that agent rebinds the view (through no agent) before the reading comes.
			views.revealPermissions();
			views.setAgent(null);
			views.setAgent("b");
			assertTrue(views.revealingPermissions(), "still waiting for b's reading");
			views.showAgent("b", host.agentVersion, null, null, false);
			assertFalse(views.revealingPermissions());

			views.agentChanged();
			views.revealPermissions();
			views.showNotMade("a", host.agentVersion);
			assertTrue(views.revealingPermissions(), "news of an agent no longer on screen");
			views.showNotMade("b", host.agentVersion);
			assertFalse(views.revealingPermissions(), "an agent not made yet has none to show");
		});
	}

	/** While the owner writes on an agent's page, nothing that happens to the agent, and no way out, takes the words. */
	@Test
	void wordsBeingWrittenStayUntilTheOwnerLeavesThem() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			Idle host = new Idle();
			SessionViews views = new SessionViews(new ChatPanel(), host);
			boolean[] leave = { false };
			int[] asked = { 0 };
			views.discard = name -> {
				asked[0]++;
				return leave[0];
			};
			views.setTabsVisible(true);
			views.setAgent("a");
			views.select(View.AGENT);
			views.showAgent("a", host.agentVersion, AgentCardsTest.scout(), null, true);
			AgentCards cards = views.agentCards();
			assertTrue(views.leaveEdits(), "nothing is being written");
			cards.edit();
			cards.editor().text().append(" More.");

			views.agentChanged();
			views.showAgent("a", host.agentVersion, AgentCardsTest.scout(), null, true);
			assertSame(cards, views.agentCards(), "the page stays as it is");
			views.agentChanged();
			views.showAgent("a", host.agentVersion, null, null, false);
			assertSame(cards, views.agentCards(), "and when the agent can't be read");
			views.settingChanged("a", AgentSetting.MODEL, true, "Saved.");
			assertTrue(cards.editing());

			views.select(View.CONTEXT);
			assertEquals(View.AGENT, views.front(), "the owner stayed");
			assertEquals(1, asked[0]);
			assertFalse(views.leaveEdits());
			views.setInspectorDocked(true);
			views.setInspectorDocked(false);
			views.setTabsVisible(false);
			views.setTabsVisible(true);
			assertTrue(cards.editing(), "a window changing shape and a visit to Home are not leaving");
			assertEquals(2, asked[0]);

			views.select(View.AGENT);
			views.settingChanged("a", AgentSetting.INSTRUCTIONS, false, "It didn't go through.");
			assertTrue(cards.editing());
			views.settingChanged("a", AgentSetting.INSTRUCTIONS, true, "Saved.");
			assertFalse(cards.editing());
			views.agentChanged();
			views.showAgent("a", host.agentVersion, AgentCardsTest.scout(), null, true);
			assertNotSame(cards, views.agentCards(), "saved, it shows what is kept");

			AgentCards next = views.agentCards();
			next.edit();
			next.editor().text().append(" More.");
			leave[0] = true;
			views.select(View.CONTEXT);
			assertEquals(View.CONTEXT, views.front());
			assertFalse(next.editing());
		});
	}

	/** The agent can be read again before word comes that the save went through: the page follows that reading all the same. */
	@Test
	void aSaveHeardOfAfterTheReadingShowsIt() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			Idle host = new Idle();
			SessionViews views = new SessionViews(new ChatPanel(), host);
			views.setTabsVisible(true);
			views.setAgent("a");
			views.select(View.AGENT);
			views.showAgent("a", host.agentVersion, AgentCardsTest.scout(), null, true);
			AgentCards cards = views.agentCards();
			cards.edit();
			cards.editor().text().append(" More.");
			cards.editor().saveButton().doClick();
			views.agentChanged();
			views.showAgent("a", host.agentVersion, AgentCardsTest.scout(), null, true);
			assertSame(cards, views.agentCards());
			int read = host.agentVersion;
			views.settingChanged("a", AgentSetting.INSTRUCTIONS, true, "Saved.");
			assertFalse(cards.editing());
			assertTrue(host.agentVersion > read, "read again, whoever else asks");
			views.showAgent("a", host.agentVersion, AgentCardsTest.scout(), null, true);
			assertNotSame(cards, views.agentCards());
		});
	}

	/** Left without saving, the page is read again when the agent was read meanwhile. */
	@Test
	void whatWasReadMeanwhileShowsOnceTheEditorCloses() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			Idle host = new Idle();
			SessionViews views = new SessionViews(new ChatPanel(), host);
			views.setTabsVisible(true);
			views.setAgent("a");
			views.select(View.AGENT);
			views.showAgent("a", host.agentVersion, AgentCardsTest.scout(), null, true);
			views.agentCards().edit();
			views.agentChanged();
			views.showAgent("a", host.agentVersion, AgentCardsTest.scout(), null, true);
			int read = host.agentVersion;
			assertTrue(views.leaveEdits());
			assertTrue(host.agentVersion > read);
		});
	}

	/** A host that reads nothing, keeping the version of the last agent asked for. */
	static final class Idle implements SessionViews.Host {
		int agentVersion = -1;

		@Override
		public void loadSession(String sessionId, int version) {
		}

		@Override
		public void loadAgent(String agentId, int version) {
			agentVersion = version;
		}

		@Override
		public void saveInstructions(String agentId, String from, String instructions) {
		}

		@Override
		public void stopAgent(String agentId) {
		}

		@Override
		public void showSkill(String path) {
		}

		@Override
		public void sessionsChanged(List<SessionHistory.Session> sessions, String selectedId) {
		}

		@Override
		public void agentsChanged() {
		}
	}
}
