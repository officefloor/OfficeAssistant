# OfficeAssistant architecture

This is the architecture of OfficeAssistant and the system around it.
It is the one place the architecture is described.
OfficeBootstrap links here, and keeps only its own configuration.

## The approach

OfficeAssistant takes the software development lifecycle built for people, and puts an AI agent where the developer was.
That lifecycle is decades of learning how to get working software from workers who make mistakes.
OfficeAssistant keeps the structure fixed and deterministic, and lets the AI do the work inside it.

Agentic pipelines differ.
They make the process itself out of agents, such as a planner, a coder and a reviewer, each trusting the judgement of the one before.
Their quality is whatever the models give, checked by more models.
OfficeAssistant puts the checking in structure instead, which gives the same answer every time and cannot be talked round.

What is kept, as it comes from the nature of software:

* Requirements are unclear until someone asks, so questions come before any change.
* Changes break other things, so every change is built and tested.
* Done needs a check from outside whoever did the work, so the build, the tests and the application running in its window decide it, never the AI.
* Release is its own step, taken by the person.

What drops away, as it comes from the limits of people: estimates, stand ups, and handing work between roles.
Writing code is now cheap and quick, so checking it is the bottleneck, and the process is weighted that way.

What matters more, as an AI fails in its own ways:

* It remembers nothing between conversations. The written requirements and each change's history file are its memory.
* It says it is finished when it is not. Checks it cannot argue with matter more than with a careful person.
* It varies from one run to the next. One commit for each prompt keeps every mistake small and easy to undo.

The roles collapse.
The person is the product owner and accepts the work.
The AI is the developer, and writes the tests.
The structure is the build server, the reviewer and the release manager.
So one person who is not technical, with an AI, can run the whole lifecycle, as the structure fills the roles nobody is there to fill.

This is also why the AI can be swapped, and why the mock AI can test the whole system without a model: correctness lives outside the AI.
A better model gives better work inside the same checks, without being trusted more.

The structure checks outcomes. It does not script how the AI thinks.
Checks age well as models improve, and guidance on how to think can hold a better model back, so the questions' guidance is reviewed as models change.
See [lifecycle](lifecycle.md) for the steps themselves.

## The whole system

OfficeAssistant is built from ready made parts, so the AI assembles proven code for a small business rather than writing everything itself.

| Layer | Repository | Published to | Holds |
| --- | --- | --- | --- |
| Framework | `OfficeFloor` | Maven Central | Builds any application on its own |
| Components | `OfficeCloud`, `OfficePayment`, later others | Maven Central | Cloud capabilities, each describing its own CloudFormation, and payments |
| Tools | `OfficeBuild` | Maven Central | Building, the MCP servers, running applications on AWS Emulator, deploying to AWS |
| Assistant | `OfficeAssistant`, this repository | `ghcr.io` | The assistant, its web interface, and the browser the person uses. Contains OfficeBuild, which provides the MCP server and the build tools |
| AI | `OfficeAI_Claude`, `OfficeAI_Gemini`, `OfficeAI_OpenAI`, `OfficeAI_Antigravity`, `OfficeAI_Copilot` | `ghcr.io` | One image for each AI provider. Each implements the same agent interface |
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
|  |  AWS Emulator             |   |  Chromium and xpra      |  |
|  |  Chromium and xpra server |   |  for the AI's browser   |  |
|  +---------------------------+   +-------------------------+  |
|          |            |                    |                  |
|  127.0.0.1:7878   127.0.0.1:14500   127.0.0.1:14501          |
+----------+------------+--------------------+-----------------+
           |            |                    |
      web interface   xpra client      xpra client
                      shows the         shows the AI's
                      application's     browser
                      window
```

Only three ports are published, and only on the computer's own `127.0.0.1`.
The AI's agent interface is reached only through the Docker network, by its name `officeassistant-ai`.
Its browser display is published on `127.0.0.1:14501`, and is not the agent interface.

The `officeassistant` container holds:

* The OfficeFloor web server, from WoOF, serving the front end and the API.
* The React front end, with TanStack Router and TanStack Query, built by Vite.
* OfficeBuild's MCP server and command line tools. These build, try and deploy the applications.
* Java, Maven, Node, AWS Emulator and the AWS command line, which OfficeBuild's tools use.
* Whisper, from whisper.cpp, and its base model, which turn a spoken prompt into text.
* Chromium and xpra, for the application's window, which shows from the start, so the person sees the display works.

The `officeassistant-ai` container holds one AI provider's agent, and its own Chromium and xpra server for its browser.
It implements the agent interface in [ai-interface.md](ai-interface.md).
Each provider has its own image and its own repository, so each keeps up with its own SDK without changing OfficeAssistant.
The AI's browser is where the person signs in to the provider and to services the applications need.
Its profile is in the AI's own home folder, so sign ins survive a new image.

OfficeBuild provides the MCP server. It is contained in OfficeAssistant's image, listening on port 7879 on the Docker network only, and the AI container reaches it over that network.
The AI container asks OfficeBuild's tools to build, test and try the person's applications.
OfficeBuild also provides the command line tools that build OfficeFloor, OfficeCloud and the other components locally, so the same tools serve developers outside OfficeAssistant.
OfficeAssistant provides the web interface where the person types or speaks, and shows the AI's feedback and the running application.
Its own MCP server, on port 7880 on the Docker network only, holds only what is not about building: the web window, where the AI looks around the internet as the person watches, and sees, read only, the browsers the person has, with a read only console of its own for their AWS account, and the example files the person gives while prototyping, kept only on their computer. Building stays with OfficeBuild, so the two can be changed and limited apart.

## What is kept, and where

The containers mount these folders from the person's home:

| Folder on the computer | In the containers | Holds |
| --- | --- | --- |
| `~/.officefloor/user` | `/home/assistant` in `officeassistant` | OfficeAssistant's settings, sign ins and browser profile |
| `~/.officefloor/ai/<provider>/home` | `/home/assistant` in `officeassistant-ai` | The AI's sign in, settings and browser profile |
| `~/.officefloor/dev` | `/work` in both containers | One folder for each application the person is building |
| `~/.officefloor/m2` | `/home/assistant/.m2` in `officeassistant` | The Maven repository, so components are downloaded from Maven Central once |

The AI's home is separate, so its sign in and settings do not mix with OfficeAssistant's.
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
7. It starts the xpra clients, which show the application's window and the AI's browser on the person's screen.
   The setup page is shown for at least 3 seconds from when it opens, then opens OfficeAssistant in the person's own browser.
   If the setup takes longer, OfficeAssistant opens as soon as it is ready.
   The 3 seconds let the person see the setup, and still press Set up again.
8. OfficeAssistant greets the person and starts the AI session.

OfficeBootstrap never contains an AI, a build tool or a business rule.
Those live in the images, which update without a new download.

## The browser

OfficeAssistant's web interface opens in the person's own browser at `http://localhost:7878`.
The host browser gives the person voice, sound and their usual accessibility settings.

Chromium and xpra are in both images.
OfficeAssistant's container shows the application's window from the start, so the person sees windows appear, which confirms the xpra path works.
Until there is an application to try, it says the application will be shown in a window like it. If the application can not start, it says so, and asks the person to have OfficeAssistant fix it.
The AI's container shows its own browser, where the person signs in to Claude and later to services the application needs.
Its profile is in the AI's home folder, so sign ins survive a new image.

OfficeAssistant's xpra server listens on port 14500.
The AI's xpra server listens on port 14500 inside its container, published as `127.0.0.1:14501`.
OfficeBootstrap runs an `xpra attach` for each, which shows the application's window and the AI's browser on the host's display.

The person signs in to each service themselves in the AI's browser, and the AI never sees a password.

The application being tried has a window of its own, Chromium in OfficeAssistant's container, shown on its xpra display.
The AI sees and works it a little through Playwright's MCP server, attached to that Chromium inside the container, whose chosen tools OfficeBuild's MCP server passes on. See The application's window in [lifecycle](lifecycle.md#the-applications-window).

## The interface

The web interface in the person's browser is where the person works.
Simple messages and progress indicators are key parts of its design, not decoration.
A person who is not technical must always know what is happening, whether it is working, and whether it waits for them.
So every action and every wait follows these rules:

* A plain message says what is happening now, in words the person knows.
* A progress bar is always shown while something runs. It fills when the time is known, and keeps moving when it is not.
* After ten seconds on one step, the interface says how long it has been working.
* A question pauses the progress and says it waits for the person's answer.
* The steps already taken are listed, newest last.
* When something ends, the interface says what happened, and what to do next.

This covers waits on the AI, and every long button step, such as Prepare release and Push live.
OfficeBootstrap's setup page, which starts the containers before this interface opens, follows the same rules.

When the AI is signed in, the page is one column, read down like a document, so the conversation and what the person does next never look apart.
The conversation comes first, and is the focus. It reads like a messaging app, familiar to the person: the AI's answers and questions in bubbles on the left, and what the person said in bubbles of another shade on the right. Sending empties the box, as a message does, and a send that fails puts the words back.
Beneath them is one bar: the prompt box, with one big button to its right, as tall as the box. Below it is the release button while prototyping, greyed until it can be pressed.
The big button is Speak, with a microphone, while the box is empty, and Send once something is typed. Emptying the box makes it Speak again. So one button moves between speaking and sending typed words.
While answers are read aloud, the page follows the words being read down, and ends at the bar.

The person speaks a prompt with two presses.
Speak starts recording, and the page says it is listening and for how long. The button becomes Send, right under the pointer that pressed Speak.
Send ends the recording, and the page shows a progress bar while the words are turned into text.
Cancel, as big as Send and to its left while listening, throws away what was said, sending nothing, and the button is Speak again.
The text then appears in the prompt box and is sent to the AI straight away. The AI copes with a word or two heard wrongly.
A recording stops and is sent by itself just before two minutes.

A typed or spoken prompt stays in the box, where it cannot be changed, while the AI works.
When the AI has answered, the box clears for the next prompt.
If the AI could not answer, the prompt stays so the person can send it again.

The person's voice never leaves their computer.
The browser records it, and sends the sound to OfficeAssistant's own back end as plain samples, in parts of at most half a megabyte, as the web server accepts only small requests.
Whisper turns it into text inside the `officeassistant` container, one recording at a time.
The sound is kept only until Whisper has finished, and neither the sound nor the text is written to a log.
The browser tells Whisper its language, such as English, and Whisper works out the language itself when it does not know that one.
So voice works the same with every AI provider, and the AI interface has nothing for it.

The settings menu, behind the menu button at the top right, has a toggle, Read answers aloud.
Off, the answers are only shown. On, each answer and question is also read aloud, so the person can speak and be spoken to.
A browser lets a page talk only once the person has pressed or clicked on it. Until then, a Click to start button shows at the top of the page. Pressing it starts the reading, and it goes.
The person's own browser does the reading, with a voice on their computer for their language where it has one, so nothing is added to the image.
Reading stops when the person presses Speak, sends another prompt or turns the toggle off.
The browser remembers the choice.
OfficeAssistant checks the browser has the feature and at least one voice. Without both, the toggle is greyed and cannot be turned on, and hovering over it says reading aloud is not supported in this browser.

OfficeAssistant's AI Agent name and icon sit in the top bar. Clicking them shows "Powered by" the provider, such as "Powered by Claude", and the model in use, and lets the person change it. OfficeAssistant never shows the provider's own picture, so it never appears to be the provider's product.
The settings button beside it shows OfficeAssistant's checks, such as its version and whether its folders can be written.
Nothing in the settings can be changed yet.

While the AI is not signed in, the page instead shows the AI panel with one Sign in button.
The top bar then shows only the settings button.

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

`OfficeAI_Claude`, `OfficeAI_Gemini`, `OfficeAI_OpenAI`, `OfficeAI_Antigravity` and `OfficeAI_Copilot` are separate repositories and separate images.
Each implements the agent interface in [ai-interface.md](ai-interface.md).
That lets each provider:

* Keep up with its own SDK and version.
* Be replaced without changing OfficeAssistant.
* Be added by other vendors, by implementing the same interface.

An image receives OfficeBuild's MCP server address, the work folder and its own home folder.
It has its own Chromium and xpra server for its browser, so the person signs in to the provider and to services the applications need.
It starts a session, sends prompts, receives the agent's output, and asks the person questions through the interface.

OfficeAssistant shows the AI's name and picture, and whether it is signed in.
The model is kept out of the way, because it is not what the person cares about most.
When signed in, the AI's picture appears in the top bar. Clicking it shows the model and how the provider is paid for, and lets the person choose another model when the provider offers more than one.
The AI container keeps the chosen model in its own home folder.
While it is not signed in, the page shows one Sign in button.
The button asks the AI container to start the sign in.
The AI container opens its login browser: the provider's page, or its own API key page.
No AI window opens before the button is pressed.
OfficeAssistant never opens or proxies the sign in page, and never handles the credentials.

The person chooses the AI the first time OfficeBootstrap sets up, before the containers start.
The choice is kept in OfficeBootstrap's settings folder, so a normal start uses it without asking, and OfficeBootstrap starts the matching image from its configuration.
The person chooses again with Set up again, which shows all the choices.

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
* The interface never mentions AI. OfficeAssistant is the assistant, and it is what works, answers and asks. The chosen AI is its brain, named only in the top right menu, and where the person signs in to it.
* Every wait shows a plain message and a progress bar that keeps moving, so the person never thinks it has hung. This is a key part of the interface, not decoration.
* Nothing costs money without the person approving it first, and nothing surprises them with a bill. The one exception is the release pipeline, about a dollar a month at most, set up at the first going live with nothing asked, as asking would only hold the person up. It is shown in the running costs.
* The person signs in to each service themselves, agrees to terms themselves, and types passwords themselves, on a page the AI never sees.

## Local development

Everything builds and runs locally with nothing published:

* Components such as OfficeFloor, OfficeCloud and OfficeBuild are installed to the local Maven repository with `mvn install`.
* `./build-image.sh` builds the image into the local container cache as `ghcr.io/officefloor/officeassistant:local`.
* `./run-image.sh` runs that image with the local Maven repository mounted.
* The AI images are built by their own `./build-image.sh` in `OfficeAI_Claude`, `OfficeAI_Gemini` and `OfficeAI_OpenAI`.
* `OfficeBootstrap/try.sh --local` starts the same local image through OfficeBootstrap, and asks which AI to use.

The local Maven repository mount is only for development. It takes the place of `~/.officefloor/m2`.
People get their Maven repository in `~/.officefloor/m2`, so components are downloaded from Maven Central once.

## Status

The first version has the welcome page, the status API, OfficeBuild's MCP server and command line tools in the image, and the image that starts the server and the xpra display for the application's window.
OfficeBuild's MCP server listens on 7879 on the Docker network, where the AI container reaches it.
While the AI is not signed in, the AI panel shows the AI Agent name and icon, "Powered by" the provider, and the sign in state, with a Sign in button.
The button asks the AI container to show its own sign in window.
When signed in, the AI Agent icon sits in the top bar. Clicking it shows "Powered by" the provider and the model, and lets the person change it.
The page then shows prompts on the left and the AI's answers in a rolling window on the right.
OfficeAssistant's checks are in the settings menu in the top bar.
OfficeAssistant opens in the person's own browser.
`OfficeAI_Claude` is the first AI image. It implements the agent interface, with its own browser and home folder, and reaches OfficeBuild's MCP tools.
`OfficeAI_Gemini` is the free tier option, with a Google AI Studio key, its own browser and home folder, and the same OfficeBuild tools.
OfficeBootstrap asks which one to use, and starts only that image. Set up again asks again.
OfficeAssistant's sessions are wired to the AI interface, so the person can type a prompt and read the AI's answers.
The person can speak a prompt, which Whisper turns into text in the prompt box and sends to the AI.
A toggle has the browser read the answers aloud.
Next is simplifying the answer area as the conversation grows.
