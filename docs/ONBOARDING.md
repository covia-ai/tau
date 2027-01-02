# Onboarding, unlock and recovery

First run creates the identity and vault before the venue starts. Returning
users unlock the same installation; recovery restores access using the phrase
and retained store.

- **Explain the choices.** Keep the flow short, but make recovery and any
  plaintext remembered passphrase an informed decision.
- **Save the phrase offline.** It restores the identity; it cannot recreate a
  lost store.
- **Choose the processing provider.** Model calls send context to that provider;
  the echo bot needs no key.
- **Keep later changes in Settings.** Key and file protection belong in
  [SECURITY.md](SECURITY.md), configuration in [CONFIGURATION.md](CONFIGURATION.md).

## Three entry states

- **First run:** with no encrypted identity on disk, the first-run wizard,
  in the main window.
- **Returning:** with the identity there, the unlock dialog on its own, and the
  main window once the passphrase is accepted.
- **Running:** later changes go through Settings.

The identity seed and the store key are needed before the venue can launch, so
the wizard and unlock both run before it; the model is chosen after, with the
venue up. The code is `OnboardingWizard`, `UnlockDialog` and `RecoveryDialog`
under `ui/onboarding`, `Vault` and `Mnemonic` under `vault`, with `Tau`
orchestrating.

## First run

With an older install's folder on the computer, Tau first offers to bring it
over ([CONFIGURATION.md](CONFIGURATION.md#moving-an-older-install-to-tau)); one
brought over goes to unlock, not to this wizard.

1. **Welcome to Tau:** introduce the local agent; *Get started* proceeds
   to setup.
2. **Secure your Tau:** choose and confirm the vault passphrase, at least
   8 characters.
3. **Your identity:** *Create a new identity* shows a new twelve-word phrase
   (*Your recovery phrase*, with *Copy* and *I've saved it*), then *Confirm
   your phrase* asks for two of its words by number; *Import an existing
   recovery phrase* takes a BIP39 phrase of twelve to twenty-four words, from
   Tau or a Convex wallet. If Tau's data is already here, the phrase must open
   it before anything is saved.
4. **Name** (*What should I call you?*): what the assistant calls the owner.
   *Finish* starts the venue.
5. **Model:** once the venue is up, the chat opens with *Settings → Models* in
   front of it. The page says it is the last step, *Test* can try a model and
   key first, and its main button is *Save and start chatting*: it saves and
   opens the chat, with the welcome showing and the cursor in the message box.
   With no key for a provider that needs one, it says so and stays. Once saved,
   the button is the usual *Save*, and a button that saves and opens the chat is
   offered there only when a test passes. Nothing is saved without being asked: leaving with a model or key
   not saved asks whether to keep it, and one still unsaved when Tau quits is
   gone. The owner is in either way. Until a model can answer, the dialog after
   each start says so, and a message that fails for it has a button back to
   *Settings → Models*. The echo bot, in the provider list, needs no key.

*Back* and *Continue* move between the wizard's steps. Each step opens with the
cursor in its first box, or on the primary button when it has none, and Enter
presses the primary button.

## Unlock

A small window of its own, shown before the main window: *Welcome
back*, the passphrase, *Open Tau*, and *Forgot passphrase?*. A wrong
passphrase fails the authenticated decryption and is reported there, not in
the log. Once it is accepted the main window takes the dialog's place, ready to
write in [while the venue starts](LAUNCH.md#while-the-venue-starts). *Lock* (Settings → General) hides the window and
brings the dialog back; the venue keeps running, so named tokens made for
outside tools keep working. *Store my passphrase in plaintext on this
computer* stores it after explicit opt-in (unticking it deletes the stored
passphrase), a trade-off SECURITY.md spells out. With it stored, Settings →
General → Starting and closing (*Open Tau with my stored passphrase, without asking*) can
have a launch unlock with it, with no dialog at all; Lock still asks ([LAUNCH.md](LAUNCH.md#startup)).

## Recovery from the phrase

*Forgot passphrase?* opens *Recover Tau*, which takes the recovery phrase
and a new passphrase (at least 8 characters) and *Recover*. Tau
verifies the recovered seed against the retained store before touching any
credential file, then rewrites the identity envelope and reopens the existing
store. Conversations, memory, skills and the secret stores, provider keys
included, come back with the store. The phrase alone, without the store,
restores the identity only.

When setup's first start failed and Tau was quit, the name was never saved:
opening it later asks for the name, then goes on as setup does.

A missing or damaged `identity.enc` or `vault.salt` is said to be that on the
unlock window, never a wrong passphrase, and recovery works without either
([SECURITY.md](SECURITY.md#recovery-procedure)).

## Settings afterwards

- **Models:** the default model, and its provider's key. Neither belongs to
  one agent, and the page says so. The default is what new agents start with.
  The gods are kept on it, and so is your main assistant until you give it a
  model of its own; an agent your assistant made without one follows the
  assistant's. An agent with a model of its own keeps it, and is changed on its
  page ([IDENTITY.md](IDENTITY.md#an-agents-model)). The page names the agents of both kinds, and with
  another model chosen says which of them saving would change (`ModelReach`).
  A key is shared by every agent on that provider's models. *Save key* stores
  one and leaves the default as it is, going back to the default's provider if
  another was chosen to say whose key it is. The default
  persists in Tau's venue state ([APP_STATE.md](APP_STATE.md)) and applies on
  the next message, or, saved without its provider's key, as soon as that key
  is stored, here or in *Settings → Secrets*. Until then no agent moves to it,
  and the page says so. *Settings → Secrets* changes your copy of a key and not
  the gods', while this page sets both; the key goes to the venue's
  secret stores at once and never to `config.json`. Stored values are viewable,
  passphrase-gated, under *Settings → Secrets* (a passphrase remembered on
  this computer passes the gate unasked). *Test* sends the chosen model one
  short request, with the key in the field or else the stored one, and saves
  no key or setting; the request is a job like any other, its record without
  the key. The answer is the venue's: whether the setup needs fixing or the
  provider may answer later, then the venue's reason with the provider's own
  error (`KeyCheck`). When the app recognises that reason (a refused or
  missing key, no credit, a model the key can't use, a busy or unreachable
  provider), a line between them says what to try.
- **Identity:** name, DIDs, public key, the seed behind the passphrase, and
  switching to the operator ([IDENTITY.md](IDENTITY.md)).
- **Passphrase:** *Settings → Vault* (*Vault → Passphrase* in the sidebar
  layout) changes it. It asks for the current passphrase, even when that is
  stored on this computer, then the new one twice, under the same rule as
  first run (`NewPassphrase`). Nothing restarts. A stored passphrase is
  forgotten, along with opening Tau without asking; storing the new one is a
  choice for the next unlock. A wrong current passphrase or a failed save
  changes nothing. Each backup still opens with the passphrase it was made under;
  *Settings → General → Delete backups…* removes them
  ([SECURITY.md](SECURITY.md#changing-the-passphrase)). Without the current
  passphrase, *Forgot passphrase?* on the unlock window sets a new one from
  the phrase.
- **Recovery phrase:** there is no screen to show it again; *Settings →
  Identity* shows the seed behind the passphrase.

The model catalogue and discovery rules are owned by `model/Providers` and
the venue. The app also offers provider-discovered models, and preserves the
current selection if it leaves the catalogue. For Ollama the list is only what
is installed there. With nothing installed, or Ollama not running, the picker
suggests the model Tau recommends and says how to get it; the suggestion gives
way to an installed model once there is one.

A model that cannot use tools leaves an agent able only to talk. The venue
checks this whenever an agent is created or updated, from what the model's
provider declares and, for Ollama, from what the installed model says it can
do, and answers with a warning. Tau asks the model nothing itself: when that
warning comes back, the chat says once that the model may not be able to use
tools and to choose another, on a change of an agent's model or of the default, for
a new agent, and with the first message of a launch (`chat/ToolWarnings`).

A chat with no messages offers three things to try under the greeting, each a
request that works with nothing connected. Choosing one puts it in the
composer to change or send; nothing is sent for the person
(`chat/EmptyChatState`). The `introduction` skill gives the agent the same
three as its examples for when it is asked what it can do, and a test fails
if the skill stops naming one; the agent may still fit its answer to the
person.
