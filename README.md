<div align="center">

# τ Tau

**Your own agent. On your own machine. Under your own identity.**

*And it writes its own skills.*

[![Licence: EPL 2.0](https://img.shields.io/badge/licence-EPL--2.0-blue.svg)](LICENSE)
[![Java 25+](https://img.shields.io/badge/Java-25%2B-orange.svg)](https://adoptium.net/)
[![Built on Covia](https://img.shields.io/badge/built%20on-Covia%20Grid-7c4dff.svg)](https://covia.ai)
[![Status: early preview](https://img.shields.io/badge/status-early%20preview-yellow.svg)](#where-this-is-going)

</div>

---

Tau (τ, two times π) is a desktop personal agent built on Covia. It runs a
venue on your computer and keeps conversations, memory and skills in a local
encrypted store. It is an early preview, in daily use by the people building
it: things will change until the first release.

Model providers receive the context sent to them; tools and integrations can
send data to other services. Tau has no telemetry. Local storage does not mean
all processing is local: see [security and its limits](docs/SECURITY.md) and
[privacy on your machine](docs/PRIVACY-ON-YOUR-MACHINE.md), which covers private
agents and seeing in the Record what left this computer.

<div align="center">
<img src="docs/images/screenshot.png" alt="Tau stellar map" width="820">
</div>

## What it does

- Chats with your chosen model, keeps conversation history and uses shared and
  per-agent memory across sessions.
- Loads skills for a task and can write its own. Imports `SKILL.md` folders
  from `~/.tau/skills/` at launch.
- Offers voice typing, reading aloud, and connections to the tools you use
  (GitHub, Slack, Linear, Notion, Jira and more), Discord and Claude Code.
- Brings requests for decisions to an Inbox. Five specialist agents handle
  administration, security reports, treasury requests, repairs and remote
  agents' envoys ([the gods](docs/GODS.md)).
- Connects the platforms you already use (GitHub, Linear, Jira, Notion, Slack
  and more) and remote MCP servers. Every stored key and signed-in account is
  bound to its own platform's addresses, so it can't be sent anywhere else,
  and an MCP server's tools that make changes stay off until you switch them
  on ([CONNECTIONS.md](docs/CONNECTIONS.md)).
- Gives Claude Code, Codex and Cursor their own scoped, expiring access under
  *Settings → Access*, with the narrowest choice first
  ([TOOL_ACCESS.md](docs/TOOL_ACCESS.md)).
- Shows in the Record every call that left this computer, to a model, a
  platform or an MCP server, by name and host
  ([PRIVACY-ON-YOUR-MACHINE.md](docs/PRIVACY-ON-YOUR-MACHINE.md)).
- Shows a tool call that runs for more than ten seconds on its own row, with
  its own time ([CONFIGURATION.md](docs/CONFIGURATION.md)).
- Exposes HTTP, MCP and A2A interfaces, authenticated and bound to loopback by
  default, for other tools on your computer.

New to Tau? Start with the [quickstart](docs/QUICKSTART.md).

For coding agents and the people who run them: the design documents are in
[`docs/`](docs/), and [AGENTS.md](AGENTS.md#where-the-detail-lives) maps every
one. The user documentation will be published at docs.covia.ai/tau with the
first release. To connect a coding agent, choose
*Connect a tool…* under *Settings → Access* and pick the narrowest access that
does the job. To give your assistant the tools you already use (platforms,
remote MCP servers and a web search key), open *Settings → Connections*
([CONNECTIONS.md](docs/CONNECTIONS.md)).

Skills organise tools and instructions; they are not permission boundaries.
A new install's assistant holds a scoped set of permissions: overwrites,
deletes and giving an agent permissions ask you first in the Inbox, where you
can always allow changes in a folder or drive
([IDENTITY.md](docs/IDENTITY.md#what-an-agent-may-do)). Specialist agents have narrower capabilities, with the limits described in
[GODS.md](docs/GODS.md).

## Where this is going

Federation, skill sharing and delegated payments are proposals, not finished
features ([NETWORK.md](docs/proposals/NETWORK.md)). The Peers map shows your Home, its
agents and the peers you have saved or are connected to. Another node's agents
show only where its Covia advertises them. Starting a request from the map and
following a peer are still proposals
([PEERS.md](docs/proposals/PEERS.md)). Other planned work includes signed installer releases,
a receipt for each job that you can verify, Telegram setup in
the app, richer messages and an offline model default.
Ideas and disagreement are welcome in issues.

## Try it

You need **Java 25+** and **Maven 3.9+**.

```bash
git clone https://github.com/covia-ai/tau.git
cd tau
mvn package
java -jar target/tau.jar
```

While `covia.version` in `pom.xml` ends in `-SNAPSHOT`, Tau builds on an
unreleased Covia: install it first, as in
[building against a local Covia checkout](#building-against-a-local-covia-checkout)
below, or `mvn package` cannot resolve `ai.covia:venue`.

For an existing installation, see [data directories and manual setup](docs/CONFIGURATION.md#selecting-an-existing-installation).

On first launch, choose a passphrase, save the recovery phrase and choose what
it should call you. *Settings → Models* then opens: choose a model, enter its
key and press *Test*. When the model answers, *Save and start chatting* keeps
the key and opens the chat; nothing is saved before that. Without a key, choose
the echo bot; the app works end to end, with echoed replies.

**Enter** sends and **Shift+Enter** starts a new line. Right-click a message, a
conversation or an agent for what you can do with it; everything else is under
**Settings**.

Tau's character comes with every build, from source or an installer, and
*Settings → Theme → Add character pack…* adds another
([CHARACTER.md](docs/CHARACTER.md)).

### Installers

CI builds native installers with their own Java runtime, so no separate Java
is needed to run them: a `.dmg` for macOS (Apple silicon and Intel), an
`.msi` for Windows and a `.deb` and AppImage for Linux, each for x64 and
arm64 where the platform has both. Each run of the *Installers* workflow
installs every one the way a person would, runs the installed app's
[self-test](docs/LAUNCH.md#self-test) twice, uninstalls it and checks the data
folder was left alone, then attaches the installers as artefacts with SHA-256
checksums. A `v*` tag also gathers them, with the jar and one
`SHA256SUMS.txt`, into a draft GitHub release that a maintainer publishes
([RELEASE.md](docs/RELEASE.md)).

| Platform | Architectures | Built and tested on |
|---|---|---|
| macOS | Apple silicon (arm64), Intel (x64) | `macos-latest`, `macos-15-intel` |
| Windows | x64, arm64 | `windows-latest`, `windows-11-arm` |
| Linux | x64, arm64 | `ubuntu-latest`, `ubuntu-24.04-arm` (installers on `ubuntu-22.04` and `ubuntu-22.04-arm`) |

Tau is a desktop app: phones and tablets (iOS, iPadOS, Android) are not a
target, and there is no mobile build.
The installers are unsigned until signing credentials are configured, so macOS and
Windows warn on first launch. Installing, upgrading or uninstalling never
touches `~/.tau`. Tau looks once a day for
a new version and tells you in its Inbox, with a link; it never downloads or
installs one, and you can turn this off
([what it sends](docs/PRIVACY-ON-YOUR-MACHINE.md#what-leaves-and-when)).

To build the installer for your own platform after `mvn package`:

```bash
packaging/package.sh all     # → target/installer/
```

This needs the JDK's `jlink` and `jpackage`, plus WiX on Windows and
`fakeroot` (and `appimagetool` for the AppImage) on Linux. Where things are
installed, and how to point other tools at an installed copy, is in
[CONFIGURATION.md](docs/CONFIGURATION.md#installed-copies).

### Building against a local Covia checkout

`covia.version` in `pom.xml` names the Covia line. A release resolves from
Maven Central; a SNAPSHOT needs Covia cloned beside Tau and installed locally:

```bash
git clone https://github.com/covia-ai/covia.git ../covia   # once, beside tau
cd ../covia
mvn -pl venue,workbench,covia-discord,covia-telegram,covia-claude-code,covia-speech -am install -DskipTests
cd ../tau
mvn package
```

If the build cannot resolve `ai.covia:venue`, install the matching Covia
version first. Covia normally resolves Convex from Maven Central; if its
`convex.version` is a SNAPSHOT, first run
`../covia/.github/scripts/install-convex.sh`, which builds the Convex commit
Covia pins. Install every module listed above together so the embedded
runtime, shared UI and integrations all use the same snapshot.

## Under the hood

Tau runs a complete [Covia](https://covia.ai) venue inside a Swing/FlatLaf
desktop application. Skills are stored as data; the tools they expose may
execute code or act on external services. Configuration is a JSON5 file with
defaults for every key.

- [docs/DESIGN.md](docs/DESIGN.md): the product principles
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): the shape and the decisions behind it
- [docs/SKILLS.md](docs/SKILLS.md): how the assistant gets its abilities
- [docs/GODS.md](docs/GODS.md): the team of super-user agents
- [docs/SECURITY.md](docs/SECURITY.md): keys, recovery and what is encrypted
- [docs/PRIVACY-ON-YOUR-MACHINE.md](docs/PRIVACY-ON-YOUR-MACHINE.md): what stays here, what leaves, private agents
- [docs/CONFIGURATION.md](docs/CONFIGURATION.md): every file and setting
- [docs/TOOL_ACCESS.md](docs/TOOL_ACCESS.md): reaching your agent from other tools
- [docs/proposals/NETWORK.md](docs/proposals/NETWORK.md): where this is going
- [AGENTS.md](AGENTS.md#where-the-detail-lives): the map of every doc

## Data and model choices

The default data directory is `~/.tau/`. The venue store is encrypted;
configuration, logs, imported skills and checked-out code are separate files
and are not all encrypted. Backups and custom paths are described in
[CONFIGURATION.md](docs/CONFIGURATION.md).

Choose a model under *Settings → Models*. A local model or the echo bot avoids
remote model processing; networked tools and integrations still need their
services. The echo bot lets you exercise chat without an API key.

## Join in

Contributions are very welcome, especially now.

```bash
mvn test      # boots real venues, headless; no API key needed
mvn package   # → target/tau.jar
mvn verify    # also the process- and store-level integration tests
```

CI runs one job on Linux for every push: it checks the images, the docs map
and links (`scripts/check-docs.sh`) and the release script
(`packaging/release-test.sh`), scans the whole history for committed secrets,
then builds and tests with `mvn package` and runs the jar's self-test
(`.github/workflows/ci.yml`). Images
other than the app icon, the Lucide icons and the documentation screenshots
fail CI until they are added to `packaging/allowed-images.txt`.

A release is tested on the `qa` branch first ([RELEASE.md](docs/RELEASE.md)).
A push there also builds and tests on each platform and architecture in the
table above, with the integration tests, renders every screen at four window
sizes in dark and light with the screenshot harness (kept as artefacts), and
scans the shipped dependencies for known vulnerabilities
(`.github/workflows/platforms.yml`). The same checks run on `develop` each
night.

Branch from `develop` and PR into it. [AGENTS.md](AGENTS.md) is the short
guide for anyone, human or AI, working here; read it and
[docs/DESIGN.md](docs/DESIGN.md) before a first PR. The `docs/` folder explains
*why* things are the way they are.

## Licence

Eclipse Public License 2.0: see [LICENSE](LICENSE). The τ character's art in
`character/` is © Covia Labs Pte. Ltd., all rights reserved, and is not
covered by that licence: see [character/NOTICE.md](character/NOTICE.md).

Built on the [Covia Grid](https://covia.ai).
