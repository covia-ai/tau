# Privacy on your machine

Tau runs a Covia venue inside the app on your computer. This page says what
stays on the computer, what leaves it and when, how to make an agent whose
work never leaves, and how to see afterwards what did. It describes the code
as it is; the limits at the end are part of the answer.

## What runs here

- **The venue.** It runs in Tau's own process and listens only on loopback
  (`127.0.0.1` and `::1`) unless you change that
  ([SECURITY.md](SECURITY.md#authentication-and-network-exposure)).
- **What it keeps.** Conversations, agents' records, memory, the workspace,
  skills, the Inbox, the job record and your stored keys are in the venue's
  encrypted store under `~/.tau/` ([CONFIGURATION.md](CONFIGURATION.md)).
  Tau has no telemetry.
- **Files.** File operations read and write the folders you have given
  agents, on this computer.
- **Ollama models.** A model served by Ollama at a loopback address runs on
  this computer. The venue finds Ollama at `venue.adapters.langchain.ollamaUrl`
  in `config.json` when that is set, else at `OLLAMA_BASE_URL`, else at
  `http://localhost:11434`.

## What leaves, and when

Something leaves the computer only when a step sends it. These are the steps
that do:

| Step | What is sent | Where |
|---|---|---|
| A model call | the conversation and context the agent gives its model | the model's provider (Anthropic, OpenAI, OpenRouter and so on); an Ollama model at a loopback address stays here |
| A web or API call (`http`) | the request the agent makes, with any stored key or connected account it uses | the host it names; the venue's address policy refuses this computer and the local network |
| A WebSocket (`websocket`) | opening one: the connection, with any stored key it uses; then each message sent on it | the host it was opened to; a message's step names only the socket, so it is listed as unknown |
| Reading a web page or searching (`tau/fetch`, `tau/search`) | a page: a plain GET with no key, cookie or sign-in. A search: the search words, with your own key when you connected a search provider | the page's site, or your search provider (Tavily or Exa) or the search site you set; once a chat has used your private data, Tau asks first, unless you let that agent search without asking ([SKILLS.md](SKILLS.md#reading-the-web)) |
| A tool server call (`mcp`) | the tool's input | the server you added |
| A Claude Code run | the prompt, and whatever Claude Code then reads | Claude Code runs here and calls its own model provider |
| A remote agent or another venue (`a2a`, `remoteagent`, `grid`) | the request | that agent or venue |
| A peer agent request (`p2p/send`), only in an [experimental Covia build](CONFIGURATION.md#p2p-discovery) so far | the text and agent address, encrypted for the destination node | the other Home, which sees your node as the caller and can keep a task record. Relays see routing information |
| A message (Telegram, Discord, Moltbook) | the message | that service |
| Speech to text or text to speech | the audio or text | the speech engine, which may be on this computer or a provider's |
| A payment (`treasury`) | the payment | the rail it is paid on |
| A Convex query or transaction, or joining a peer (`convex`, `p2p`) | the query, transaction or connection | the Convex peer |
| Any other operation the venue does not run itself, a callable among them | whatever that operation sends | listed as unknown |

Tau itself, outside any agent:

- if you [join the P2P network](CONFIGURATION.md#p2p-discovery), exchanges
  signed discovery records. Confirming *Connect…* on a peer card contacts
  the TCP address you enter, or a starting point's, and checks the peer's key. Once
  Home finishes connecting at that address, it reconnects there until Tau closes. The peer can learn
  your network address and public Home identity. Your node may also
  [forward messages for others](CONFIGURATION.md#p2p-discovery) unless you turn that off. In the
  experimental build the records include any agent addresses you publish.
  The Record lists each *Connect…*, but not connections to starting points or to
  peers your Home discovers, nor these records or messages;
- reaches the plan service when you start a plan sign-up or have linked a
  plan, signing as your identity; it sends no messages or files
  (`tau.plan.PlanClient`);
- reaches Moltbook when you register or check a Moltbook account in Settings;
- keeps a Discord bot you set up in Settings connected to Discord, which
  sends its replies there;
- tests a platform connection or an MCP server when you connect, add or test
  it: one request to that platform's or server's own address, with your token
  ([CONNECTIONS.md](CONNECTIONS.md#testing));
- runs a browser sign-in to a service you choose, renews its token at that
  provider while you stay signed in, and revokes it there when you sign out
  ([CONNECTIONS.md](CONNECTIONS.md#signing-in));
- asks GitHub, at most once a day, which release of Tau is the latest, unless
  you turn that off (*Settings → General → Tell me when there's a new version of
  Tau*). It is a plain request to `api.github.com` with no key, no cookie and
  nothing about you, this computer or your version; GitHub sees your network
  address, as any site does. Tau downloads nothing, and a build from source
  never asks (`tau.UpdateCheck`);
- downloads the speech model and its engine libraries once you agree, sending
  nothing of yours ([VOICE.md](VOICE.md#voice-typing)).

Its other connections are to its own venue on this computer.

## When reading the web asks first

Once a chat has used your private data, it asks you before it opens a new
site or runs a search, so your data can't leave in an address or in search
words without you seeing it. Anything your assistant remembers counts: memory
goes into every turn, so once an assistant remembers anything about you, each
of its chats asks from the start.

This covers reading the web only. What you connect yourself, such as a tool
server, a platform or Claude Code, gets what your assistant sends it without
a card, private chat or not.

- In a chat you are in, you answer a card once per new site, or once per
  search. If you would rather an agent searched without asking, press *Let it
  search without asking* on its page. It then sends its words to your search
  provider unseen, in scheduled runs and in work other agents hand it too.
- A scheduled task has nobody to ask, so it can read only the sites you
  trusted on *Settings → Connections → Web reading*, and it cannot search
  unless you let that agent search without asking.
  What it was refused is noted in the Inbox.
- With nothing remembered, an ordinary chat asks nothing until it uses your
  data.

You can see when this applies: a chat that has used your private data
shows an amber *Private* chip with a lock in its header, and clicking it
opens *Settings → Connections → Web reading*. The chip only shows what Tau
already does; the one switch is the agent's own, for its searches.

This is deliberate: Tau never guesses which memories are safe to send. The
full rule is in [SKILLS.md](SKILLS.md#reading-the-web).

## Making a private agent

Choose **Private (stays on this computer)** as the template when you make an
agent. Such an agent:

- runs on an Ollama model on this computer. The dialog offers only the models
  Ollama reports installed, and holds Create until there is one. When Ollama
  is missing, has no model, or is set to another computer, the dialog says
  what to do, with a link to get Ollama and a *Check again* button;
- may run only the workspace, memory, file and Inbox operations and Tau's own
  context and change-approval operations. Web and API calls, tool servers,
  Claude Code, remote agents, other venues, messaging and other agents are
  all outside what it may run, and the venue refuses them;
- has no stored keys, connected accounts, rooms or schedules, cannot hand work
  to your other agents or ask a god, and does not write to the shared
  workspace or shared memory, which agents on cloud models read. It keeps its
  own notes, and replacing or deleting something in your folders waits for
  your approval, unless you always allow it there;
- cannot be made Unrestricted.

While all that holds, its chat shows **Stays on this computer** beside its
model. If its permissions are widened beyond the template's, or its model is
changed to one that is not an Ollama model on this computer, the label goes
and its page says it is no longer private. Tau reads this from the agent's
record each time, so it follows changes made anywhere.

The details and the grants are in [IDENTITY.md](IDENTITY.md#what-an-agent-may-do).

## Seeing what left

On the Record, turn on **Left this computer**. The table then lists every step
the venue's records show sending something off the computer, newest first,
with its time, agent, destination and kind:

- a model call shows the provider and model it went to; Ollama on this computer
  is not listed, and Ollama elsewhere shows as "Ollama at" its host. One that
  failed for want of a key sent nothing, so it is not listed;
- a web or API call shows the host only, never the full address, its query
  string, headers or body;
- reading a web page shows the page's host, and a search the host it went to
  (your search provider's, or the search site's), never the address or the
  words; when a site redirected it, each
  site it was sent on to is listed too, in order, even if Tau then stopped;
  a page or search Tau held for your answer, or that you blocked, before
  anything went out sent nothing and is not listed;
- a link you approve for an agent opens in your own browser, like one you
  press in a chat, so it is not listed; its card stays in the Inbox
  ([NAVIGATION.md](NAVIGATION.md#what-an-agent-can-ask-to-do-on-your-desktop));
- Tau's own look for a new version shows as "Update check", to
  `api.github.com`;
- a tool server call shows the server's host, and a call to one added in Tau shows the name it was given there with its host ("notion · mcp.notion.com").
  A call that failed while Tau was connecting to the server is not listed,
  since the tool's input never left; one that was sent and got no answer is,
  since the tool may have run. A call an agent makes through Covia's own MCP operations, not
  Tau's, is listed either way;
- a Claude Code run shows "Claude Code (its own model provider)";
- a peer connection or peer agent request shows the destination node's key DID;
- a remote agent, another venue or a message shows where it went, and
  completing a connected account shows its provider;
- a payment, and a Convex query or transaction, show with an unknown
  destination;
- an operation Tau does not know as staying here shows as "Other operation".

A step whose destination cannot be read shows **Unknown destination**; it is
never left out. A web call, a page or search through Tau, a Claude Code run,
or a call to an MCP server added in Tau is not listed when its result shows
for certain that the agent wasn't allowed to run it. Any other refused call
is listed, since the record doesn't always show that it was refused
before anything was sent. A call that was tried and then failed, for example
because the host did not answer, is listed too. Choosing an hour on the strip narrows the list, and
**Export** then writes these steps (time, agent, kind, destination, operation
and job) rather than the job records. When nothing left in the period, it
says "Nothing has left this computer in this period." It says so only once it
has read the records: until then it says it is reading them, and if it can't
read them it says that.

The steps come from two records the venue keeps: the job record, for what you,
a schedule or a god ran directly, with each *Connect…* to a peer, and each
agent's own record, for the model and tool calls it made, which leave no job
record of their own. An agent's record has a timeline with every call of each
turn that ran to its end or failed, its subgoals' included, and it keeps them
when a chat is deleted. A turn whose calls the timeline lacks (one still running,
one a crash cut short, most that you stopped) is read from its chat. The gods' records are included, since
they act for you. Only the
venue's and Tau's own words on a call decide whether it is left out or which
redirects it went through, never text a page or a server sent back.

## Limits

- **Some model calls show the agent's model of today.** A call in a turn that is
  still running, that was cut short, or that is older than the venue's record of
  each call's model is listed with the agent's model as it is set now, and so
  are most calls in a turn you stopped.
- **Some sends are not listed.** Apart from its look for a new version and each
  *Connect…* to a peer, what Tau itself sends (above) is not in the records
  read, nor are a bot's replies, the model call that summarises a chat, or the
  calls of an agent you deleted.
- **A subgoal's calls can come late.** They are listed while it runs, and again
  once the turn it was part of has ended, but not in between. If that turn is
  stopped or cut short, they stay out, and so does a call to a model that
  hadn't answered. Meanwhile a chat with a finished subgoal counts as private
  ([SKILLS.md](SKILLS.md#reading-the-web)).
- **A failed connection to a tool server is not listed.** The tool's input
  never left, but if the server answered and then stopped, it did receive the
  token you gave Tau for it, if it has one.
- **A message to a linked agent that could not be connected to is not
  listed** (Covia's `a2a:not-sent`). One the agent may have received without
  confirming it (`a2a:no-response`) is.
- **Some listed steps sent nothing.** A call that was stopped before sending,
  for example a Claude Code run for a project that does not exist, is still
  listed, and so is a refused call of most kinds ([above](#seeing-what-left)).
  A web call to this computer, which the venue refuses, is not.
- **What reads from outside is not here.** Access tokens, connected tools,
  envoys and remote agents read the venue from outside; this list covers
  what leaves, not what is read in. The Access settings list who holds a way in.
- **The hour strip counts jobs.** Choosing an hour narrows the list of steps,
  but the strip's bars count the jobs of every kind.
- **A private agent is private in what it sends, not in what it holds.**
  Your other agents that may read your agents' records, the main assistant
  among them, can read its conversations and notes, and can ask it things;
  what they read or are told is then theirs, and goes to their models.
- **Ollama is trusted as configured.** A private agent stays here only while
  Ollama's address, as the venue is given it, is a loopback one; Tau checks
  the address, not what Ollama does with it.
- **The list is the latest 500 steps.**
