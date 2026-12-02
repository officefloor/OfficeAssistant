# OfficeAssistant architecture

This is the architecture of OfficeAssistant and the system around it.
It is the one place the architecture is described.
OfficeBootstrap links here, and keeps only its own configuration.

## The whole system

OfficeAssistant is built from ready made parts, so the AI assembles proven code for a small business rather than writing everything itself.

| Layer | Repository | Published to | Holds |
| --- | --- | --- | --- |
| Framework | `OfficeFloor` | Maven Central | Builds any application on its own |
| Components | `OfficeCloud`, `OfficePayment`, later others | Maven Central | Cloud capabilities, each describing its own CloudFormation, and payments |
| Tools | `OfficeBuild` | Maven Central | Building, the MCP servers, running applications on AWS Emulator, deploying to AWS |
| Assistant | `OfficeAssistant`, this repository | `ghcr.io` | The assistant, its web interface, and the browser the person uses. Contains OfficeBuild, which provides the MCP server and the build tools |
| AI | `OfficeAI_Claude`, `OfficeAI_Antigravity`, `OfficeAI_Copilot` | `ghcr.io` | One image for each AI provider. Each implements the same agent interface |
| Bootstrap | `OfficeBootstrap` | GitHub Releases | The program people download. It installs what is needed and starts the containers |
| Support | `OfficeHQ` | Its own site | People and booked support calls, later |

Each layer depends only on the layers above it in this table.

OfficeCloud is separate from the bootstrap and build environments.
It is a framework on top of OfficeFloor that gives an application cloud capabilities and describes its own infrastructure.
Application code stays separate from the programs that install and build it.

## The two containers

OfficeAssistant runs as two Docker containers on the person's computer.

```
+---------------------------------------------------------------+
|  Docker                                                       |
|                                                               |
|  +---------------------------+   +-------------------------+  |
|  | officeassistant           |   | officeassistant-ai      |  |
|  |                           |   |                         |  |
|  |  OfficeFloor server       |   |  Chosen AI provider     |  |
|  |  React web interface      |<--+  Agent SDK and model    |  |
|  |  OfficeBuild MCP, tools   |   |  Agent interface        |  |
|  |  Build tools              |   |                         |  |
|  |  AWS Emulator             |   |                         |  |
|  |  Chromium and xpra server |   |                         |  |
|  +---------------------------+   +-------------------------+  |
|          |            |                                        |
|  127.0.0.1:7878   127.0.0.1:14500                             |
+----------+------------+----------------------------------------+
           |            |
      web interface   xpra client on the host shows Chromium
```

Only two ports are published, and only on the computer's own `127.0.0.1`.
The AI container is reached only through the Docker network, by its name `officeassistant-ai`.

The `officeassistant` container holds:

* The OfficeFloor web server, from WoOF, serving the front end and the API.
* The React front end, with TanStack Router and TanStack Query, built by Vite.
* OfficeBuild's MCP server and command line tools. These build, try and deploy the applications.
* Java, Maven, Node, AWS Emulator and the AWS command line, which OfficeBuild's tools use.
* Chromium and xpra, for the AI's browsers. For now a short testing window confirms the display works.

The `officeassistant-ai` container holds one AI provider's agent.
It implements the agent interface in [ai-interface.md](ai-interface.md).
Each provider has its own image and its own repository, so each keeps up with its own SDK without changing OfficeAssistant.

OfficeBuild provides the MCP server. It is contained in OfficeAssistant's image, and the AI container reaches it over the Docker network.
The AI container asks OfficeBuild's tools to build, test and try the person's applications.
OfficeBuild also provides the command line tools that build OfficeFloor, OfficeCloud and the other components locally, so the same tools serve developers outside OfficeAssistant.
OfficeAssistant itself has no MCP server. It provides the web interface where the person types or speaks, and shows the AI's feedback and the running application.

## What is kept, and where

Both containers mount the same two folders from the person's home:

| Folder on the computer | In the containers | Holds |
| --- | --- | --- |
| `~/.officefloor/user` | `/home/assistant` | Settings, sign ins, the browser profile and the AI's own state |
| `~/.officefloor/dev` | `/work` | One folder for each application the person is building |

Most small businesses have one application, so OfficeAssistant uses it without asking.
The person chooses an application only when there is more than one.

Nothing else of the person's computer is mounted.

## How it starts

1. The person runs OfficeBootstrap. It is one native program for Mac, Windows and Linux.
2. OfficeBootstrap downloads `https://bootstrap.officefloor.net/configuration.json`.
   The configuration names the image versions to run, so everyone gets the same versions.
3. It makes sure Docker is installed and running.
   It installs Docker where it is missing, with the person's approval.
4. On Mac and Windows, it makes sure xpra is installed.
5. It creates `~/.officefloor/user` and `~/.officefloor/dev` if they are missing.
6. It starts the `officeassistant` container, and the `officeassistant-ai` container for the chosen AI.
   The images come from the local cache when they are there. Otherwise they are pulled.
7. It starts the xpra client, which shows a short testing window on the person's screen.
   The setup page then opens OfficeAssistant in the person's own browser.
8. OfficeAssistant greets the person and starts the AI session.

OfficeBootstrap never contains an AI, a build tool or a business rule.
Those live in the images, which update without a new download.

## The browser

OfficeAssistant's web interface opens in the person's own browser at `http://localhost:7878`.
The host browser gives the person voice, sound and their usual accessibility settings.

Chromium and the xpra server are in the `officeassistant` container for the AI's browsers.
For now a short testing window opens when the xpra client connects, stays for 5 seconds, and closes.
It confirms the xpra path works before the AI's sign in and testing browsers are added.

The xpra server listens on port 14500.
OfficeBootstrap runs `xpra attach tcp://127.0.0.1:14500`, which shows the testing window on the host's display.

The browser profile is in the user folder, so sign ins survive a new image.
When the AI's browsers are added, the person signs in to each service themselves in the sign in browser, and OfficeAssistant never sees a password.

## The buttons

The person and the AI prototype changes together.
The AI writes the prototype in the application's folder.
When the person is happy, they press one of the buttons in the web interface.
The buttons are fixed steps. They are never MCP tools, so the AI can never press them.

| Button | What it does |
| --- | --- |
| Happy with changes | Captures the prototype on a branch. Pushes the branch to the application's Git origin only if the person says so |
| Prepare release | Writes tests from the person's actions and stated requirements. Rebuilds the change cleanly if prototyping caused churn. Runs every test. Shows the result for the person's final review, then merges to `main` with the tests |
| Push live | Deploys the release to the person's AWS account through OfficeBuild. Walks the person through creating the AWS account when they do not have one |

Every button says what it will do, and what it will cost, before it does it.

## The AI providers

`OfficeAI_Claude`, `OfficeAI_Antigravity` and `OfficeAI_Copilot` are separate repositories and separate images.
Each implements the agent interface in [ai-interface.md](ai-interface.md).
That lets each provider:

* Keep up with its own SDK and version.
* Be replaced without changing OfficeAssistant.
* Be added by other vendors, by implementing the same interface.

An image receives OfficeBuild's MCP server address, the work folder and the user folder.
It starts a session, sends prompts, receives the agent's output, and asks the person questions through the interface.

The person chooses the AI in OfficeAssistant, not in OfficeBootstrap.
The choice is kept in the user folder, and OfficeBootstrap starts the matching image from its configuration.

## What is made of what

* OfficeFloor's web server serves both the front end and the API.
* The API is YAML files under `src/main/resources/officefloor/rest`, one for each endpoint, naming a Java method.
* The front end is React with TanStack Router and TanStack Query, in `web`, built by Vite into `target/classes/PUBLIC`.
* Versions come from OfficeFloor's BOM. OfficeBuild's MCP server and command line tools are contained in the image.
* OfficeAssistant itself is the web interface and the session. It does not have an MCP server of its own.
* The work happens inside the container. No AWS account is needed until the person deploys an application.
* AWS Emulator runs in the container only to prototype the person's application locally, never for OfficeAssistant itself.

## The people it serves

Often non technical. So:

* Every step is plain and fixed, never a sequence the AI decides.
* Messages are plain words, saying what happened and what to do next.
* Nothing costs money without the person approving it first, and nothing surprises them with a bill.
* The person signs in to each service themselves, agrees to terms themselves, and types passwords themselves, on a page the AI never sees.

## Local development

Everything builds and runs locally with nothing published:

* Components such as OfficeFloor, OfficeCloud and OfficeBuild are installed to the local Maven repository with `mvn install`.
* `./build-image.sh` builds the image into the local container cache as `ghcr.io/officefloor/officeassistant:local`.
* `./run-image.sh` runs that image with the local Maven repository mounted.
* `OfficeBootstrap/try.sh --local` starts the same local image through OfficeBootstrap.

The local Maven repository mount is only for development.
People get their Maven repository in the user folder, so components are downloaded from Maven Central once.

## Status

The first version has the welcome page, the status API, OfficeBuild's MCP server and command line tools in the image, and the image that starts the server and a short testing window on xpra.
OfficeAssistant opens in the person's own browser.
Next is the AI's sign in and testing browsers, wired to OfficeBuild's MCP, then the first `OfficeAI_Claude` image.
