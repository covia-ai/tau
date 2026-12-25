# Quickstart

For someone who has never used Tau: from installing it to your first chat,
your first helper agent and a backup. Allow about 15 minutes, most of it
getting a key for a model.

- **Tau is an app on your computer.** Your chats, memory and saved keys are
  kept there, encrypted.
- **You need a model for it to think with:** a key from a provider such as
  Anthropic or OpenAI, or a free model running on your own computer.
- **Save your recovery phrase.** Nobody, Covia included, can get you back in
  without it if you forget your passphrase.
- **Agents ask before they replace or delete your files and saved work.** Their
  requests wait in the Inbox.

Tau is an early preview, so a screen may differ a little from what is written
here.

## 1. Install Tau

> **Placeholder.** No installer has been released yet. This step will say
> where to download Tau for macOS, Windows and Linux once one is.

Until then, Tau is built from its source code, which takes some experience
with Java: follow [Try it](../README.md#try-it) in the README, then come back.
If you don't write software, wait for the installer.

## 2. Open it for the first time

Tau opens on **Welcome to Tau**. Press **Get started**, then:

1. **Choose a passphrase**, at least 8 characters, and type it twice. You will
   need it each time you open Tau. Press **Continue**.
2. **Choose *Create a new identity*** and press **Continue**. (*Import an
   existing recovery phrase* is for people who already have one.)
3. **Write down the twelve words.** This is your recovery phrase. Keep it on
   paper, away from the computer. Tau doesn't show it again after setup. Press
   **I've saved it**.
4. **Type two of the words** when Tau asks, to check that you have them.
5. **Tell Tau what to call you**, and press **Finish**.

Click into each box before you type, and use the buttons rather than the Enter
key: on some of these screens Enter takes you back a step.

| | What it does | If you lose it |
|---|---|---|
| **Passphrase** | Opens Tau on this computer | Set a new one with the recovery phrase: *Forgot passphrase?* on the opening screen |
| **Recovery phrase** | Sets a new passphrase, and opens a backup | You can still open Tau with your passphrase, but can't reset a forgotten one |

Lose both and nobody can open your data. The phrase alone doesn't bring back
your chats: for that you also need Tau's data or a [backup](#8-back-up).

## 3. Connect a model

Setup isn't quite over: Tau opens **Settings → Models**, where you choose what
your agents think with.

1. Choose a **Provider** and a **Model**.
2. Paste your **API key**. The link under the box opens the page where the
   provider gives you one. Providers usually charge for use, separately from
   any chat subscription you have with them.
3. Press **Test**. Tau sends the model one short message.
4. When it answers, press **Save and start chatting**, just under the test.

If the test fails, Tau says why and what to try.

What you say to your agents, and what they read to answer you, goes to the
provider you choose. To keep it on your computer, install
[Ollama](https://ollama.com), choose **Ollama (local)** as the provider and
follow what the page says. That means typing a command in a terminal and
waiting for a large download. To look around without any model, choose
**Echo bot (offline, no key)**, which only repeats what you type, so your agents
can't do step 6.

## 4. Have a first chat

You are now in **Home**, with your assistant, which is called Tau too. Press
**+ Chat** to see a few things to try. Choosing one puts it in the message box
for you to change or send. For example:

> Remember that I work Monday to Thursday

**Enter** sends; **Shift+Enter** starts a new line. Then press **+ Chat** again
and ask which days you work: your assistant should remember from one chat to
the next.

A **Private** label at the top means that the chat has used your own data, so
Tau is stricter about what it looks up on the web.

## 5. Make a helper agent

A helper is a second agent, with its own name, job and chats.

1. Open **Agents** in the sidebar, press **Add an agent** and choose
   **Create here**.
2. Give it a **Name**, such as *Organiser*.
3. Choose a **Starting point**. *Personal assistant* suits this guide.
4. Leave the rest as it is and press **Create**.

Open **Home** to talk to it. Your agents are listed at the top left there:
choose one to see its chats. Choose **Tau** to go back to your assistant.

## 6. Decide what it may do

Without asking, your helper can read what you keep in Tau, make new things,
keep notes, update the memory your agents share, read public web pages and give
work to your other agents. It asks before it replaces or deletes your files or
saved work. Try it in its chat:

1. Ask: *Make a file called hello.txt in my files, saying hello.*
2. Then: *Now delete hello.txt.*
3. A number appears beside **Inbox** in the sidebar. Open it, read the request
   and choose one:
   - **Approve**: yes, this once.
   - **Always allow**: yes, and don't ask again for this kind of change in the
     place the request names. Here that is deleting anything in Tau's *files*
     folder, not only hello.txt.
   - **Decline**: no. Nothing is changed. (You can ignore **Reject…**.)

You have seven days to answer. The agent itself stops waiting after
about 20 seconds and says so in the chat; once you answer, Tau tells it. If nothing more
happens after you approve, ask it again.

To see everything an agent may do, open **Agents**, right-click the agent and
choose **Permissions…**. Anything you always allow is listed there under
**Always allowed**. Press **Ask me first again** to take it back.

Leave **Unrestricted** off. It lets an agent do anything you can, without
asking.

## 7. See what your agents did

- **In a chat**, press **Show steps** under a reply to see each step the agent
  took. Their names are technical.
- **Jobs** lists what is running and what has finished, your messages among
  them. Double-click one for its details.
- **Record** keeps the same list as a log. Turn on **Left this computer** there
  to see when something was sent to a model or another service, and which one,
  though not what was sent.

Jobs and Record also show Tau's own housekeeping, under technical names. One or
two marked *Failed* just after setup, such as *Agent Info*, are Tau checking for
an agent before it makes it, and are nothing to worry about.

## 8. Back up

1. Open **Settings → General** and scroll down to **Data store**.
2. Press **Back up now**. Tau says which folder it put the backup in.
3. Copy that folder to another disk, since a backup kept only on this computer
   is lost with it. If you can't find it, press **Open logs folder** further
   down the page, go up one folder and open **backups**.

A backup holds your chats, memory, agents and saved keys. It opens with your
recovery phrase, or with the passphrase you had when you made it. Tau keeps the
last five, and the latest from before an upgrade that changed how data is stored.

It doesn't hold the files your agents made in Tau's *files* folder. Those are in
**files**, beside **backups**, so copy that too. Unlike a backup, they are not
encrypted.

There is no restore button yet. To go back to a backup, quit Tau and follow
*Restoring a snapshot* under [Backups](SECURITY.md#backups).

## Where to go next

- Connect the services you use, such as GitHub or Slack, in **Settings →
  Connections**. Your assistant can then do there whatever the access you give
  it allows, so give it no more than it needs.
- [What stays on your computer and what leaves](PRIVACY-ON-YOUR-MACHINE.md)
- For technical users: [every file and setting](CONFIGURATION.md)
- Stuck? Ask your assistant how something in Tau works, or
  [open an issue](https://github.com/covia-ai/tau/issues)
