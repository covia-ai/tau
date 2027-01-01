package tau.ui.inbox;

import static tau.Tau.APP_NAME;

import static tau.ui.inspect.Blocks.body;
import static tau.ui.inspect.Blocks.heading;

import java.awt.Component;
import java.awt.Dimension;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JTextArea;
import javax.swing.JTextField;

import com.formdev.flatlaf.FlatClientProperties;

import tau.Inbox;
import tau.ui.components.Borders;
import tau.ui.components.Buttons;
import tau.ui.components.Dialogs;
import tau.ui.components.Labels;
import tau.ui.components.Panels;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;

/**
 * The body of one request: the description, every ask with the control to
 * answer it, and the offered grants as explicit consent boxes that only come
 * alive when the choice that triggers them is made. A resolved request shows
 * its response instead. The title and provenance are the {@link RequestCard}
 * header's. Descriptions and prompts are agent-written: rendered as plain
 * text, never as markup.
 *
 * <p>Dumb: it collects an {@link Inbox.Answer} and reports through the
 * {@link Listener}; the app performs the operation.
 */
@SuppressWarnings("serial")
public final class RequestForm extends JPanel {

	/** The owner's decision; the app resolves it through {@code hitl:respond}. */
	public interface Listener {
		void onAnswer(Inbox.Request request, Inbox.Answer answer);

		/** {@code reason} may be empty. */
		void onReject(Inbox.Request request, String reason);
	}

	private final Inbox.Request request;
	private final Listener listener;
	private final LinkedHashMap<String, AskInput> inputs = new LinkedHashMap<>();
	private final JLabel status = Labels.small(" ");
	final JTextArea comment = textArea(2);
	/** The comment and its label, which {@link #commentButton} opens. */
	private final JPanel commentBox = Panels.column();
	/** Opens the comment box, and hides it again while it is empty, so what is written there is always in view when it is sent. */
	final tau.ui.components.PressButton commentButton = Buttons.quiet("Add a comment", this::toggleComment);
	final JButton answerButton = Buttons.primary("Answer");
	final JButton rejectButton = Buttons.small("Reject…");
	/** For a request that is one approval: Decline answers it with no, beside Approve. */
	final JButton declineButton = Buttons.secondary("Decline");
	/** Beside Approve on a change's card that offers it: approves, and lets such changes there go ahead from now on. */
	final JButton alwaysButton = Buttons.secondary("Always allow");
	private ApprovalInput single;
	/** The card's offer to always allow, or null. */
	private ApprovalInput always;
	private boolean primaryActive = true;

	public RequestForm(Inbox.Request request, Listener listener) {
		this.request = request;
		this.listener = listener;
		setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
		setOpaque(false);
		setBorder(BorderFactory.createEmptyBorder(0, 18, 16, 18));

		// The title and provenance are the card's header; the body starts with
		// the description, which may be long.
		if (request.description() != null && !request.description().isBlank()) {
			String[] parts = splitDetails(request.description());
			add(body(parts[0], false));
			if (parts[1] != null) {
				// The exact path and operation, kept, folded under the plain words.
				tau.ui.components.Disclosure details = new tau.ui.components.Disclosure(Labels.small(DETAILS),
					body(parts[1], false), 12).compact();
				details.setAlignmentX(LEFT_ALIGNMENT);
				add(details);
			}
			add(gap(6));
			add(Panels.rule());
		}

		// Tau's check before a web request: the exact address or query in monospace, and a button per choice.
		boolean web = request.asks().size() == 1 && tau.WebGateway.ASK.equals(request.asks().get(0).id())
			&& "choice".equals(request.asks().get(0).type());
		// A card whose yes does exactly what it shows: the link or text in full, then Approve and Decline.
		boolean exact = exact(request);
		for (Inbox.Ask ask : request.asks()) {
			AskInput input = web ? new ExactInput(ask) : switch (ask.type() == null ? "" : ask.type()) {
				case "text" -> new TextInput(ask);
				case "approval" -> new ApprovalInput(ask, exact);
				case "choice" -> new ChoiceInput(ask);
				case "checkboxes" -> new CheckboxesInput(ask);
				default -> new TokenInput(ask);
			};
			inputs.put(ask.id(), input);
			// An answered request keeps its answer line below and drops the choices.
			if (!request.open() && !web && !exact) continue;
			add(gap(10));
			add(input);
		}

		// An answered request shows no choices, so no second rule under its description.
		if (request.open() || web || exact) {
			add(gap(10));
			add(Panels.rule());
		}
		if (request.open() && web) {
			add(gap(10));
			add(webButtons((ExactInput) inputs.values().iterator().next()));
			add(gap(4));
			add(status);
			for (AskInput in : inputs.values()) in.setEnabled(true);
		} else if (request.open()) {
			add(gap(6));
			comment.getAccessibleContext().setAccessibleName("Comment");
			commentBox.add(Labels.small("Comment (optional)"));
			commentBox.add(comment);
			commentBox.setAlignmentX(LEFT_ALIGNMENT);
			commentBox.setVisible(false);
			comment.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
				@Override
				public void insertUpdate(javax.swing.event.DocumentEvent e) {
					showComment(true);
				}

				@Override
				public void removeUpdate(javax.swing.event.DocumentEvent e) {
					showComment(commentBox.isVisible());
				}

				@Override
				public void changedUpdate(javax.swing.event.DocumentEvent e) {
					// attributes only: the words are the same
				}
			});
			showComment(false);
			add(commentBox);
			add(gap(8));
			// The labelled box is the card's one comment: each question's own comment field stands down.
			for (AskInput in : inputs.values()) if (in.comment != null) in.comment.setVisible(false);
			// One approval: verb buttons, Approve and Decline, which choose and send in one go.
			always = offersAlways(request) ? (ApprovalInput) inputs.get(tau.OwnAsks.ALWAYS) : null;
			if (request.asks().size() == (always == null ? 1 : 2)
					&& inputs.values().iterator().next() instanceof ApprovalInput a) {
				single = a;
				answerButton.setText("Approve");
				// One question, one answer: the verb buttons choose, and the radio choices stand down.
				single.hideChoices();
				if (always != null) {
					always.hideChoices();
					alwaysButton.setToolTipText(always.ask.prompt() + ". The agent's page undoes it.");
					alwaysButton.addActionListener(e -> {
						always.yes.setSelected(true);
						single.yes.setSelected(true);
						send();
					});
				}
				answerButton.setToolTipText("Answer yes and send");
				declineButton.setToolTipText(exact ? "Answer no: nothing happens" : "Answer no and send: the agent is told you declined");
				declineButton.addActionListener(e -> {
					if (always != null) always.clear();
					single.no.setSelected(true);
					send();
				});
			}
			answerButton.addActionListener(e -> {
				if (always != null) always.clear();
				if (single != null) single.yes.setSelected(true);
				send();
			});
			rejectButton.addActionListener(e -> {
				String reason = Dialogs.prompt(this, "Reject request", "Reason (optional):", "");
				if (reason == null) return;
				setBusy(true);
				listener.onReject(request, reason.trim());
			});
			JPanel buttons = Panels.row();
			buttons.add(answerButton);
			buttons.add(Box.createHorizontalStrut(8));
			if (always != null) {
				buttons.add(alwaysButton);
				buttons.add(Box.createHorizontalStrut(8));
			}
			if (single != null) {
				buttons.add(declineButton);
				buttons.add(Box.createHorizontalStrut(8));
			}
			buttons.add(rejectButton);
			rejectButton.setToolTipText("Turn the request down without answering it, with a reason if you like");
			buttons.add(Box.createHorizontalStrut(8));
			buttons.add(commentButton);
			add(buttons);
			if (single != null) {
				JLabel hint = Labels.small("Decline answers no. Reject turns the request down without answering it.");
				Styles.classes(hint, Styles.SMALL, Styles.MUTED);
				add(gap(4));
				add(hint);
			}
			add(gap(4));
			add(status);
			for (AskInput in : inputs.values()) in.setEnabled(true);
		} else {
			add(gap(6));
			add(response(request));
			for (AskInput in : inputs.values()) in.setEnabled(false);
		}
		refreshGrants();
	}

	private void toggleComment() {
		boolean opening = !commentBox.isVisible();
		showComment(opening);
		if (opening) javax.swing.SwingUtilities.invokeLater(() -> {
			comment.requestFocusInWindow();
			// The box and the buttons that send it, both in view, once they have been laid out.
			java.awt.Container row = commentButton.getParent();
			javax.swing.SwingUtilities.invokeLater(() -> scrollRectToVisible(commentBox.getBounds().union(row.getBounds())));
		});
	}

	private void showComment(boolean shown) {
		commentBox.setVisible(shown);
		commentButton.setText(shown ? "Hide the comment" : "Add a comment");
		commentButton.setIcon(tau.ui.components.Lucide.icon(shown ? "chevron-down" : "plus", 14, commentButton::getForeground));
		commentButton.setVisible(!shown || comment.getDocument().getLength() == 0);
		revalidate();
		repaint();
	}

	/** Whether {@code r}'s one question shows exactly what a yes does ({@link tau.OwnAsks#EXACT}). */
	private static boolean exact(Inbox.Request r) {
		return r.asks().size() == 1 && tau.OwnAsks.EXACT.equals(r.asks().get(0).id()) && "approval".equals(r.asks().get(0).type());
	}

	/** Whether {@code r} is an approval with the offer to always allow beside it, as a change's card has. */
	private static boolean offersAlways(Inbox.Request r) {
		List<Inbox.Ask> asks = r.asks();
		return asks.size() == 2 && "approval".equals(asks.get(0).type()) && "approval".equals(asks.get(1).type())
			&& tau.OwnAsks.ALWAYS.equals(asks.get(1).id());
	}

	/** The buttons in a row, one per choice, each choosing and sending in one go; the first is the card's primary. */
	private JPanel webButtons(ExactInput exact) {
		JPanel row = Panels.row();
		boolean first = true;
		for (Inbox.Option o : exact.ask.options()) {
			JButton b = first ? answerButton : Buttons.secondary(o.label());
			b.setText(o.label());
			for (java.awt.event.ActionListener l : b.getActionListeners()) b.removeActionListener(l);
			b.addActionListener(e -> {
				exact.chosen = o.id();
				send();
			});
			webChoices.add(b);
			if (!first) row.add(Box.createHorizontalStrut(8));
			row.add(b);
			first = false;
		}
		return row;
	}

	/** The choice buttons of Tau's web check, so they go quiet while the answer is sent. */
	private final List<JButton> webChoices = new ArrayList<>();

	private void send() {
		Inbox.Answer answer = collect();
		if (answer == null) return;
		setBusy(true);
		listener.onAnswer(request, answer);
	}

	/** The request's one approval, when it is a single yes or no; else null. */
	ApprovalInput single() {
		return single;
	}


	/**
	 * Only one card in the Inbox carries the filled primary at a time: the one
	 * being worked on. The others show the same action as a secondary.
	 */
	public void setPrimaryActive(boolean active) {
		primaryActive = active;
		Styles.classes(answerButton, active ? Styles.PRIMARY : Styles.SECONDARY);
	}

	public boolean primaryActive() {
		return primaryActive;
	}

	public Inbox.Request request() {
		return request;
	}

	/** Buttons off while the response is in flight; back on if it failed. */
	void setBusy(boolean busy) {
		answerButton.setEnabled(!busy);
		for (JButton b : webChoices) b.setEnabled(!busy);
		rejectButton.setEnabled(!busy);
		alwaysButton.setEnabled(!busy);
		commentButton.setEnabled(!busy);
		declineButton.setEnabled(!busy);
		Styles.classes(status, Styles.SMALL, busy ? Styles.MUTED : Styles.ERROR);
		status.setText(busy ? "Sending…" : " ");
	}

	/** The answer as entered, or null (with the reason shown) if a required ask is unanswered. */
	Inbox.Answer collect() {
		Map<String, Object> answers = new LinkedHashMap<>();
		Map<String, String> comments = new LinkedHashMap<>();
		List<Inbox.Grant> echoes = new ArrayList<>();
		for (AskInput in : inputs.values()) {
			Object value = in.value();
			if (value == null) {
				if (in.ask.required()) {
					fail(in instanceof TokenInput
						? "\"" + in.ask.prompt() + "\" needs a token signed with your own key, which " + APP_NAME + " "
							+ "can't provide yet; reject the request instead."
						: "Answer the required questions first.");
					return null;
				}
				continue;
			}
			answers.put(in.ask.id(), value);
			echoes.addAll(in.echoes());
			if (in.comment != null && in.comment.isVisible() && !in.comment.getText().isBlank()) {
				comments.put(in.ask.id(), in.comment.getText().trim());
			}
		}
		status.setText(" ");
		return new Inbox.Answer(answers, comments, echoes, comment.getText());
	}

	AskInput input(String askId) {
		return inputs.get(askId);
	}

	private void fail(String message) {
		Styles.classes(status, Styles.SMALL, Styles.ERROR);
		status.setText(message);
	}

	private void refreshGrants() {
		for (AskInput in : inputs.values()) in.refreshGrants();
	}

	private static JPanel response(Inbox.Request r) {
		JPanel p = Panels.column();
		p.add(heading(outcomeLabel(r)));
		Inbox.Response resp = r.response();
		if (resp != null) {
			for (Inbox.Ask ask : r.asks()) {
				String a = resp.answers().get(ask.id());
				if (a == null) continue;
				if (tau.WebGateway.ASK.equals(ask.id()) && ask.option(a) != null) {
					// Tau's web check: the choice by its button's words; the exact address is shown above.
					p.add(body(ask.option(a).label(), false));
				} else if (exact(r)) {
					p.add(body(answerWords(ask, a), false)); // what it was is shown above
				} else {
					p.add(body(ask.prompt() + "  →  " + answerWords(ask, a), false));
				}
			}
			// A withdrawn request's line says why it was closed, in Tau's words rather than the owner's.
			if (resp.comment() != null) {
				p.add(body(("cancelled".equals(r.status()) ? "" : "Comment: ") + resp.comment(), false));
			}
			for (Inbox.Grant g : resp.grants()) p.add(body("Granted " + grantLabel(g), false));
		}
		return p;
	}

	/** The fold under a card's plain first line that keeps its exact path and operation. */
	static final String DETAILS = "Details";
	/** Where a description's details begin: what follows it is folded under {@link #DETAILS}. */
	static final String DETAILS_MARK = "\n\nDetails: ";

	/** {@code description} as its plain words and its folded details (null when it has none). */
	static String[] splitDetails(String description) {
		int at = description.indexOf(DETAILS_MARK);
		if (at < 0) return new String[] { description, null };
		return new String[] { description.substring(0, at), description.substring(at + DETAILS_MARK.length()) };
	}

	/** An answer as the owner gave it: Approved or Declined for a yes or no, an option by its words. */
	static String answerWords(Inbox.Ask ask, String a) {
		if ("approval".equals(ask.type())) {
			if ("true".equalsIgnoreCase(a)) return "Approved";
			if ("false".equalsIgnoreCase(a)) return "Declined";
		}
		if (ask.option(a) != null) return ask.option(a).label();
		return a;
	}

	private static String outcomeLabel(Inbox.Request r) {
		return switch (r.status() == null ? "" : r.status()) {
			case "answered" -> "Answered";
			case "rejected" -> "Rejected";
			case "expired" -> "Expired unanswered";
			case "cancelled" -> "Withdrawn by the requester";
			default -> r.status();
		};
	}

	/** "Asked by Bob · 27 Aug 2026, 14:02 · expires in 2 h". */
	static String meta(Inbox.Request r) {
		return meta(r, System.currentTimeMillis());
	}

	static String meta(Inbox.Request r, long at) {
		StringBuilder sb = new StringBuilder("Asked by ");
		// The asker's display name, as the sidebar and the route line name it.
		tau.ui.orbit.Orbit.Node asker = tau.ui.orbit.Orbit.asker(r, r.owner());
		sb.append((asker != null) ? asker.name() : "unknown");
		sb.append("  ·  ").append(when(r.created()));
		if (r.open() && r.expires() > 0) sb.append("  ·  ").append(expiry(r.expires(), at));
		return sb.toString();
	}

	static String expiry(long expires, long now) {
		long left = expires - now;
		if (left <= 0) return "expiring now";
		if (left < 60_000L) return "expires in under a minute";
		if (left < 3_600_000L) return "expires in " + (left / 60_000L) + " min";
		if (left < 86_400_000L) return "expires in " + (left / 3_600_000L) + " h";
		return "expires " + when(expires);
	}

	static String when(long ms) {
		return (ms <= 0) ? "—" : new SimpleDateFormat("d MMM yyyy, HH:mm").format(new Date(ms));
	}

	static String grantLabel(Inbox.Grant g) {
		String s = g.can() + " on " + g.with();
		return (g.exp() != null) ? s + " until " + when(g.exp() * 1000) : s;
	}

	private static Component gap(int h) {
		return Box.createVerticalStrut(h);
	}

	private static JTextArea textArea(int rows) {
		JTextArea ta = new JTextArea(rows, 30);
		ta.setLineWrap(true);
		ta.setWrapStyleWord(true);
		ta.setBorder(Borders.field());
		ta.setAlignmentX(LEFT_ALIGNMENT);
		ta.setMaximumSize(new Dimension(Integer.MAX_VALUE, ta.getPreferredSize().height + 8));
		// Swing gives Tab to the text here. It moves on instead, as in every other control, so the buttons can be reached.
		ta.setFocusTraversalKeys(java.awt.KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, null);
		ta.setFocusTraversalKeys(java.awt.KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS, null);
		return ta;
	}

	// ------------------------------------------------------------------
	// Ask inputs
	// ------------------------------------------------------------------

	/** One echo-consent box: the grant it stands for, and whether the answer currently triggers it. */
	record GrantBox(JCheckBox box, Inbox.Grant grant, BooleanSupplier live) {
	}

	/** An ask's prompt and control(s); {@link #value()} is null while unanswered. */
	abstract static class AskInput extends JPanel {
		final Inbox.Ask ask;
		final List<GrantBox> grantBoxes = new ArrayList<>();
		final JTextField comment;

		AskInput(Inbox.Ask ask) {
			this(ask, true);
		}

		/** With {@code prompt} false the subclass shows the prompt its own way. */
		AskInput(Inbox.Ask ask, boolean prompt) {
			this.ask = ask;
			setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
			setOpaque(false);
			setAlignmentX(LEFT_ALIGNMENT);
			if (prompt) add(new SelectableText(ask.prompt() + (ask.required() ? "  *" : "")).bold());
			comment = ask.allowComment() ? new JTextField(30) : null;
		}

		/** Called by subclasses once their controls are added: the consent boxes and comment go last. */
		void finish() {
			for (GrantBox g : grantBoxes) add(g.box());
			if (comment != null) {
				comment.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Comment (optional)");
				comment.getAccessibleContext().setAccessibleName("Comment, optional");
				comment.setAlignmentX(LEFT_ALIGNMENT);
				comment.setMaximumSize(new Dimension(420, comment.getPreferredSize().height));
				add(Box.createVerticalStrut(4));
				add(comment);
			}
		}

		/** The answer value (Boolean / String / List of option ids), or null while unanswered. */
		abstract Object value();

		/** Offers grants as consent boxes, live only while {@code trigger} holds. */
		void offer(List<Inbox.Grant> grants, BooleanSupplier trigger) {
			for (Inbox.Grant g : grants) {
				JCheckBox box = new JCheckBox("Also grant " + grantLabel(g));
				box.setOpaque(false);
				box.setAlignmentX(LEFT_ALIGNMENT);
				box.setToolTipText("Conferred only if you tick this and make the choice that offers it");
				grantBoxes.add(new GrantBox(box, g, trigger));
			}
		}

		/** A consent box is enabled only while its choice is made; an unmade choice unticks it. */
		void refreshGrants() {
			for (GrantBox g : grantBoxes) {
				boolean live = isEnabled() && g.live().getAsBoolean();
				g.box().setEnabled(live);
				if (!live) g.box().setSelected(false);
			}
		}

		/** The grants the owner ticked, among those the answer triggers. */
		List<Inbox.Grant> echoes() {
			List<Inbox.Grant> out = new ArrayList<>();
			for (GrantBox g : grantBoxes) if (g.box().isEnabled() && g.box().isSelected()) out.add(g.grant());
			return out;
		}

		@Override
		public void setEnabled(boolean enabled) {
			super.setEnabled(enabled);
			for (Component c : getComponents()) c.setEnabled(enabled);
			if (comment != null) comment.setEnabled(enabled);
		}

		void onChange() {
			refreshGrants();
		}
	}

	static final class TextInput extends AskInput {
		final JTextArea text = textArea(3);

		TextInput(Inbox.Ask ask) {
			super(ask);
			text.getAccessibleContext().setAccessibleName(ask.prompt());
			add(text);
			finish();
		}

		@Override
		Object value() {
			String s = text.getText().trim();
			return s.isEmpty() ? null : s;
		}
	}

	static final class ApprovalInput extends AskInput {
		final JRadioButton yes = radio("Approve");
		final JRadioButton no = radio("Decline");
		private final ButtonGroup group = new ButtonGroup();

		/** {@code exact}: the prompt is what a yes does, shown as {@link ExactInput} shows an address. */
		ApprovalInput(Inbox.Ask ask, boolean exact) {
			super(ask, !exact);
			if (exact) add(exactly(ask.prompt()));
			group.add(yes);
			group.add(no);
			yes.addItemListener(e -> onChange());
			no.addItemListener(e -> onChange());
			add(yes);
			add(no);
			offer(ask.grants(), yes::isSelected);
			finish();
			if (exact) hideChoices();
		}

		/** The card's buttons choose instead of the radio choices. */
		void hideChoices() {
			yes.setVisible(false);
			no.setVisible(false);
		}

		/** Leaves the question unanswered again. */
		void clear() {
			group.clearSelection();
		}

		@Override
		Object value() {
			return yes.isSelected() ? Boolean.TRUE : no.isSelected() ? Boolean.FALSE : null;
		}
	}

	static final class ChoiceInput extends AskInput {
		final Map<String, JRadioButton> buttons = new LinkedHashMap<>();

		ChoiceInput(Inbox.Ask ask) {
			super(ask);
			ButtonGroup group = new ButtonGroup();
			for (Inbox.Option o : ask.options()) {
				JRadioButton b = radio(o.label());
				b.addItemListener(e -> onChange());
				group.add(b);
				buttons.put(o.id(), b);
				add(b);
				offer(o.grants(), b::isSelected);
			}
			finish();
		}

		@Override
		Object value() {
			for (Map.Entry<String, JRadioButton> e : buttons.entrySet()) if (e.getValue().isSelected()) return e.getKey();
			return null;
		}
	}

	/**
	 * Tau's web check: the exact address or search words, in monospace on a
	 * field ground so every character shows, and the choice made by the
	 * buttons below rather than radio buttons.
	 */
	static final class ExactInput extends AskInput {
		String chosen;

		ExactInput(Inbox.Ask ask) {
			super(ask, false);
			add(exactly(ask.prompt()));
			finish();
		}

		@Override
		Object value() {
			return chosen;
		}
	}

	/** {@code text} in monospace on a field ground, every character of it. */
	private static SelectableText exactly(String text) {
		SelectableText exact = SelectableText.technical(text);
		exact.setWrapStyleWord(false); // an address breaks anywhere, filling each line
		exact.setBorder(BorderFactory.createCompoundBorder(Borders.field(), BorderFactory.createEmptyBorder(6, 8, 6, 8)));
		exact.setAlignmentX(LEFT_ALIGNMENT);
		return exact;
	}

	static final class CheckboxesInput extends AskInput {
		final Map<String, JCheckBox> boxes = new LinkedHashMap<>();

		CheckboxesInput(Inbox.Ask ask) {
			super(ask);
			for (Inbox.Option o : ask.options()) {
				JCheckBox b = new JCheckBox(o.label());
				b.setOpaque(false);
				b.setAlignmentX(LEFT_ALIGNMENT);
				b.addItemListener(e -> onChange());
				boxes.put(o.id(), b);
				add(b);
				offer(o.grants(), b::isSelected);
			}
			finish();
		}

		@Override
		Object value() {
			List<String> selected = new ArrayList<>();
			for (Map.Entry<String, JCheckBox> e : boxes.entrySet()) if (e.getValue().isSelected()) selected.add(e.getKey());
			return selected.isEmpty() ? null : selected;
		}
	}

	/** A token ask wants a UCAN signed with the owner's own key — nothing here can sign one yet. */
	static final class TokenInput extends AskInput {

		TokenInput(Inbox.Ask ask) {
			super(ask);
			for (Inbox.Grant cap : ask.tokenCaps()) add(body("Wants " + grantLabel(cap), false));
			add(Labels.small("Needs a token signed with your own key; " + APP_NAME + " can't sign one yet.", Styles.ERROR));
			finish();
		}

		@Override
		Object value() {
			return null;
		}
	}

	private static JRadioButton radio(String label) {
		JRadioButton b = new JRadioButton(label);
		b.setOpaque(false);
		b.setAlignmentX(LEFT_ALIGNMENT);
		return b;
	}

}
