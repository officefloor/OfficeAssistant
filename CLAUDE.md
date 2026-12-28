# OfficeAssistant

An AI assistant that is a small business's own IT team for its online presence.
It runs in Docker on the person's computer, in two containers. One is this repository's image, holding the web interface, OfficeBuild's MCP server and command line tools, and the browser. The other is the chosen AI provider's image. OfficeAssistant's own MCP server holds only what is not about building, the web window first.
OfficeBootstrap installs what is needed and starts both.

Public repository: https://github.com/officefloor/OfficeAssistant. Licence: Apache 2.0.

## Read first

* [docs/architecture.md](docs/architecture.md): the architecture of OfficeAssistant and every repository around it. This is the one place the architecture is described.
* [docs/ai-interface.md](docs/ai-interface.md): the interface every AI image implements.
* The decisions behind the components are in OfficeCloud's [docs/decisions.md](https://github.com/officefloor/OfficeCloud/blob/main/docs/decisions.md), locally `~/OfficeCloud/docs/decisions.md`.

## Where this fits

| Layer | Repository | Published to | Holds |
| --- | --- | --- | --- |
| Framework | `~/OfficeFloor` | Maven Central | Builds any application on its own |
| Components | `~/OfficeCloud`, `~/OfficePayment`, later others | Maven Central | Cloud capabilities, each describing its own CloudFormation, and payments |
| Tools | `~/OfficeBuild` | Maven Central | Building, the MCP servers, running applications on AWS Emulator, deploying to AWS |
| Assistant | `~/OfficeAssistant`, this repository | `ghcr.io` | The web interface and browser. Contains OfficeBuild, which provides the MCP server and command line tools |
| AI | `~/OfficeAI_Claude`, `~/OfficeAI_Gemini`, `~/OfficeAI_Antigravity`, `~/OfficeAI_Copilot` | `ghcr.io` | One image for each AI provider |
| Bootstrap | `~/OfficeBootstrap` | GitHub Releases | Installs Docker and xpra, starts the containers, shows the browser |

Each depends only on the layers above it in this table.

OfficeCloud is separate from the bootstrap and build environments. It is a framework on top of OfficeFloor for cloud capabilities and automatic infrastructure configuration. Application code stays separate from the programs that install and build it.

OfficeBootstrap never contains an AI, a build tool or a business rule. It follows its configuration, `site/configuration.json`, and starts the images. Its documentation points here.

## The two containers

The containers mount these folders from the person's computer:

* `~/.officefloor/user`, at `/home/assistant` in `officeassistant`, for OfficeAssistant's settings, sign ins and browser profile.
* `~/.officefloor/ai/<provider>/home`, at `/home/assistant` in `officeassistant-ai`, for the AI's sign in, settings and browser profile.
* `~/.officefloor/dev`, at `/work` in both containers, holding one folder for each application.

The `officeassistant` container holds this application, OfficeBuild's MCP server and command line tools, Node and pnpm with every component's MCP server, such as `officecloud-vite-mcp` for front ends, and OfficeBuild's checker of front end code, named in `OFFICEBUILD_QUALITY_WEB`, at fixed versions, Whisper for spoken prompts, Chromium and the xpra server.
OfficeBuild's MCP server also listens on 7879, on the Docker network only, for the AI container.
Only three ports are published, all on `127.0.0.1`: 7878 for the web interface, 14500 for the application's window and 14501 for the AI's browser.
The `officeassistant-ai` container holds the chosen AI provider, with its own Chromium and xpra server.

OfficeAssistant opens in the person's own browser at `http://localhost:7878`.
The application's window shows from the start, which confirms the display works, and OfficeBootstrap starts its xpra client on the host.
The AI's own browser is where the person signs in to Claude and to services the applications need. OfficeBootstrap starts its xpra client too.

## What it is made of

It is an OfficeFloor application, so it uses its own componentry.

* OfficeFloor's web server, from WoOF, serves both the front end and the API.
* The front end is React with TanStack Router and TanStack Query, in `web`, built by Vite into `target/classes/PUBLIC`.
* The API is YAML files under `src/main/resources/officefloor/rest`, one for each endpoint, naming a Java method.
* Versions come from OfficeFloor's BOM. OfficeBuild's MCP server and command line tools are dependencies of this image.
* OfficeBuild provides the MCP server, `officebuild_mcp`, and the command line tools. OfficeAssistant contains them in its image and provides the web interface, typed and voice prompts, and the AI's feedback.
* Building is OfficeBuild's, never OfficeAssistant's. OfficeAssistant's own MCP server, `WebMcp` on 7880, holds only what is not about building: the web window, with its `web.<tool>` tools. The AI container reaches both over the Docker network.
* Spoken prompts are turned into text by Whisper, from whisper.cpp, inside the container. The person's voice never leaves their computer, and no AI image is involved.
* The work happens inside the container. No AWS account is needed until the person has an application to deploy. AWS Emulator runs in the container only to prototype the person's application locally, through OfficeBuild, never for OfficeAssistant itself.
* Signing in, later, is to OfficeHQ, a central service for managing people and booking support calls. Not to anything in the image.

## The buttons

Saving, releasing and deploying are never MCP tools. They are buttons the person presses:

* **Happy with changes.** Captures the prototype on a branch. Pushes to the Git origin only if the person says so.
* **Prepare release.** Writes tests from the person's actions and requirements, rebuilds the change cleanly when prototyping caused churn, runs every test, then shows the result for the person's final review before merging to `main`.
* **Push live.** Deploys to the person's AWS account through OfficeBuild, walking them through creating an account when they do not have one.

## The people it serves

Often non technical. So:

* They see the name Office Assistant, always as two words. `OfficeAssistant` is only the repository, and names in code. The AI is told so too, in each AI image's prompt. Its logo, `web/src/OfficeFloorLogo.svg`, sits left of the name, and OfficeBootstrap keeps a copy for its setup page.
* Every step is plain and fixed, never a sequence the AI decides.
* Messages are plain words, saying what happened and what to do next.
* The interface never mentions AI. OfficeAssistant is the assistant, and it is what works, answers and asks. The chosen AI is its brain, named only in the top right menu, and where the person signs in to it.
* Every wait shows a plain message and a progress bar that keeps moving, so the person never thinks it has hung. This is a key part of the interface, not decoration.
* Nothing costs money without the person approving it first, and nothing surprises them with a bill. The one exception is the release pipeline, about a dollar a month at most, set up at the first going live with nothing asked, as asking would only hold the person up. It is shown in the running costs.
* The person signs in to each service themselves, agrees to terms themselves, and types passwords themselves, on a page the AI never sees.

## Rules

The rules of OfficeCloud apply here too: see `~/OfficeCloud/CLAUDE.md`. In particular:

* Secrets never appear in logs, error messages, `toString` output, code or repositories.
* All dependencies must be Apache 2.0 compatible. No telemetry.
* Java 17, with tabs. Match the surrounding style.
* The same writing style for documents and replies: short sentences, no dashes in prose, plain words.
* The browser profile and the user folder are the only places sign in state is kept. Never copy a token or a password into a log or a message.

## Building

* `build-local.sh` builds this repository and puts what it makes where local development takes it from, running no tests. `test-local.sh` runs its tests, against every part as built locally. OfficeBootstrap's `build-all.sh` runs them for every repository, in order, so how this repository builds and tests is decided here, in these two scripts.
* Everything builds and runs locally with nothing published: components with `mvn install` to the local Maven repository, including OfficeBuild, then the image to the local container cache, and OfficeBootstrap run locally to start it.
* `mvn package` builds the front end and back end and tests them. `-Dweb.skip` skips the front end.
* `./build-image.sh` builds the image `ghcr.io/officefloor/officeassistant:local`. `./run-image.sh` runs it. `~/OfficeBootstrap/try.sh --local` starts it through OfficeBootstrap. Both mount `~/.m2/repository`.
* CI is `.github/workflows/image.yml`. It builds and tests every push, publishing nothing to the registry. Only `.github/workflows/release.yml`, run by hand, publishes a version and `latest`. It releases the version in `VERSION`, so for a minor or major release set `VERSION` on `main` first. It publishes the images the build of that commit kept, for Intel and ARM, as they are, never building it again, so people get exactly what was tested. It tags the code itself, then moves `VERSION` to the next patch once its checks pass, with `.github/to-main.sh`, as `main` takes nothing else. Never push a `v*` tag by hand. Only releases are published to the registry: to try a change, build the image locally with `./build-image.sh`. Each build of `main` builds Intel and ARM at once, each on GitHub's runner for it, and keeps them as artifacts named with the version in `VERSION`, such as `officeassistant-0.1.1` and `officeassistant-0.1.1-arm64`, for 90 days, so OfficeBootstrap's end to end tests can use a version before it is released. Run the Image workflow by hand on `main` to build it again, skipping the tests for speed, then test it again before releasing. People get a version only when OfficeBootstrap's configuration pins it.

## Status

First version: a welcome page, with the OfficeAssistant checks and whether its settings and work folders can be written to, from `GET /api/status`.
The checks are in the settings menu behind the button in the top bar. Nothing is configurable there yet.
The welcome page shows the AI's name and picture and sign in state, from `GET /api/ai/status`, with a Sign in button while not signed in.
When signed in, the AI's picture is in the top bar. Clicking it shows the model and allows changing it, through `POST /api/ai/model`.
The button calls `POST /api/ai/signin`, which asks the AI container to start the sign in in its own browser. No AI window opens before that. OfficeAssistant never opens or proxies the sign in page, and never handles the credentials.
When the AI is signed in, the page is one panel: the AI's answers in a rolling window on the left, and the prompt on the right.
While the AI is not signed in, the AI panel shows instead, with one Sign in button.
The welcome page shows its check with a plain message and a progress bar, so the person knows it is working.
The image starts the server, then the xpra display, while OfficeAssistant opens in the person's own browser. The application's window shows from the start: a notice that the application will be shown in a window like it until there is one to try, the application once it runs, or a notice asking for it to be fixed when it can not start. A notice closes as the AI starts a build. Each time the xpra client connects, the display tells the server, through `POST /api/application/display`, so the window shows on the person's screen.
OfficeBuild's MCP server and command line tools are contained in the image. The MCP server listens on 7879 on the Docker network for the AI container. OfficeAssistant's server starts it, through `OFFICEASSISTANT_MCP_COMMAND`, in the project worked on, and starts it again when that changes. It is always started with `--without-aws`, so the AI is not offered `deploy` or `add_user`, as OfficeAssistant deploys when the person presses. Removing the application from AWS is no tool at all, so the AI is never offered it. The person removes it from the menu, with Remove from AWS under Advanced, in `AwsRemoval`, after a severe warning and typing the application's name. Its code goes too, in AWS and on this computer, as `Projects.delete` deletes the project's folder once it is removed, so the person starts again with a new project. The AI only explains a failure when asked. While prototyping it is started with `--prototyping`, so `build` runs no tests and `check` and `request` are not offered, and each change is tried quickly. A release starts it again without, offering `request` to attack the application as `signed_out` or a seed user it signs in by name, and starts the application before each try of the security stage, and again with it as the release ends, and the page then starts a new AI session for the conversation.
Each application is a project, a folder of `/work`. When the page first opens, the first project is seeded from OfficeBuild's template as `my-application`, with a progress bar, through `GET /api/projects`. Once a project has its own name, the menu at the top right lists them, marks the one worked on, and offers Start new project, through `POST /api/projects` and `POST /api/projects/active`. Each conversation with the AI names the project worked on. `Projects.rename` renames one, as when requirements gathering names it. After a release, sending a prompt starts a change with `POST /api/changes`, and the prompt is carried into the change's new conversation. While prototyping, the release button shows once the application runs. Pressing it measures the prototype's change, and warns of a large one, of the lines OfficeBootstrap gives in `OFFICEASSISTANT_RELEASE_WARN_LINES` or more, leaving out its tests, seed data, history and lock files, with Release anyway and Not yet, as `POST /api/release` answers `large_change` until sent `?large=wanted`. Otherwise it starts the release run, `Release`, through `POST /api/release`: tests on the change's branch, then the change made again cleanly on `release`, whose first commit names the change, from where it left `main`, then security, an attack on the running application covering every endpoint signed out and as each seed user's role, proven made from the requests OfficeBuild records in `.release/requests.jsonl`, with one follow up for what must still be fixed, from the severity OfficeBootstrap gives in `OFFICEASSISTANT_RELEASE_FOLLOW_UP`, each judged by OfficeAssistant from Git, the files it knows and OfficeBuild's `check`, with three tries. Each stage passed is committed with a `Release-Stage` trailer, so `Change` reads the Releasing state from Git, and a restart carries on. `GET /api/release` gives the stage, the try and the outcome, which the page shows as one progress bar, with the prompt box greyed. A stage still failing goes back to prototyping, removing the release branch and the tests stage's commit, and the page shows why. A turn ending `signed_out`, `billing`, or `busy` after waiting a minute, pauses the run with its work kept in `.release/paused.json`, and the page offers Carry on, `POST /api/release` again, and Cancel, `DELETE /api/release`, which goes back. See The release run in [docs/lifecycle.md](docs/lifecycle.md).

The person's application runs for them to try, in a window of its own on the xpra display. `Application` stops it, and closes its window, when the person sends a prompt, and starts it again once the AI's turn ends, through the `run` and `stop` tools of OfficeBuild's MCP server, so it runs as the AI and a developer run it. It also starts when a project being prototyped is opened, and stops before the MCP server moves to another project. `Change.trying` says what is tried: the change being prototyped, or after a release the last released change, so what the person does before the next change's first prompt belongs to the release. Until prompts are kept, each change's prompt is `0000`. `GET /api/application` gives `stopped`, `starting`, `running`, or `failed` with OfficeBuild's fixed reason, such as `build_failed`, and the page chooses the words, with a progress bar while it starts. `ApplicationWindow` opens Chromium with a profile of its own, trusting only the application's certificate by the hash of its public key. The first time, it opens in the middle of the person's main screen, at 70% of its width and 85% of its height, read with `xpra info`, and scaled as their desktop scales. The scale is the `devicePixelRatio` of OfficeAssistant's page in the person's own browser, which the page sends to `POST /api/display` as it opens and as it changes, and which is kept in the settings folder, as the xpra client tells the display a scale of one. Each window takes it as it opens, so zooming the page scales the windows opened after. It then reads its place and size from the display with `xwininfo` before closing it, and gives them when it opens again, less any difference it learnt, so it does not creep. AWS Emulator is installed in the image, the latest release when the image is built, with telemetry off, and OfficeBuild keeps it running between runs. See The application's window in [docs/lifecycle.md](docs/lifecycle.md).
The web window, `WebWindow`, is a second Chromium on the display, with its own profile in the settings folder, debugging on 9223, an address bar and tabs, as the person uses it too. It opens when the AI first uses it, or when the person presses Browse the web, `POST /api/web`, which brings it in front if open. Along the foot of the page, Open web site, `POST /api/application/window`, opens the application's window or brings it in front, Show messages, beside it, `GET /api/application/messages`, shows the messages such as emails the application sent, caught on this computer, only while it can send any, as in Messages in [docs/lifecycle.md](docs/lifecycle.md), and Release is on the right, in green. `WebMcp` attaches Playwright's MCP server to it and offers its tools as `web.<tool>`, without `filename`, typing or running code: a click only of a link and a key only to scroll, else `only_looking`, and AWS's sites only seen, `aws_seen_only`. Browse the web, or any page OfficeAssistant opens for the person, gives the person the window, so the AI may only take its snapshot and screenshot, else `take_over`, until the person closes it, or says they have finished, such as by answering the AI's question with its Done, when the AI calls `web.take_back`. That is refused until they have said something since having the window. A snapshot of a window the person has answers `secret_shown` while a password or payment field holds a value. `web.save_image` saves a PNG, JPEG, WebP or GIF, known by its content, into `web/public/images`, and keeps where it came from in the change's `images.json`. `OfficeAssistantMain` starts `WebMcp`, then the web server. See The web window in [docs/lifecycle.md](docs/lifecycle.md).
While prototyping, the person gives files they already use, such as a spreadsheet of their prices or their order form, with Give a file, on the right of Speak, or by dropping them on the page, each sent in parts to `POST /api/examples` with a moving bar, and listed with Remove. `ExampleFiles` keeps them in the project's `.examples`, which the project's `.git/info/exclude` names, so they never leave this computer. The page then has OfficeAssistant ask the AI to look at them, as a prompt of the change. `WebMcp` also serves `examples.list`, `examples.read`, giving a file whole with its kind, and `examples.summary`, keeping what it holds and how it changes the requirements in the change's `requirements.json` under `files`. See Example files from the person, step 17 of Building it in [docs/lifecycle.md](docs/lifecycle.md).
The person connects to their AWS account from the settings menu, with Connect to AWS, as in Connecting to AWS in [docs/lifecycle.md](docs/lifecycle.md). A person with no account makes one on AWS's sign in page. `AwsConnection` signs in as `aws login` does, in the web window, as the person's administrator, and keeps the session where `aws login` keeps it, in the settings folder's `.aws`, named by the default profile, so OfficeBuild deploys with it as with a developer's. `AwsWindow` is only for the account's root user, such as Billing at the Free plan's pause, with its own profile, debugging on 9225 so the AI sees it through `web.aws_window_<tool>`, only its snapshot and screenshot. `ConsoleWindow` is the AI's own headless console, debugging on 9224, signed in by `AwsReadOnly` with the read only role `officebuild-investigate`, which it makes the first time while the person is connected, and offered as `web.aws_console_<tool>`, only to AWS's sites. `GET /api/aws` gives the state, `POST` starts connecting and `DELETE` disconnects. Nothing longer lived than AWS's session is kept.

Going live is the release's last stage, `GOING_LIVE`, after security, as in Going live in [docs/lifecycle.md](docs/lifecycle.md). The release waits, `needs_aws`, only for the person to sign in to AWS, in the web window OfficeAssistant opens itself, then carries on by itself. The first time, the page sets the Region from the computer's time zone, asking nothing, which `POST /api/release/region` writes with OfficeBuild's `Project.setRegion` and commits with the trailer `Release-Stage: region`. Then `GoingLive` pushes `main`, then `release`, to the application's CodeCommit repository, and starts the release pipeline's run of `release`'s commit, as a push starts none. Once live, `release` is merged to `main` with the trailer `Release-Stage: going_live`, `main` is pushed, and `release` is removed, so `main` only ever holds what went live, all in OfficeAssistant's own process, never through the AI, after stopping the application. Not live, nothing is undone, as `main` never held it. Where the code is kept is committed in `pipeline.json` on `main` once the pipeline is set up. It is tried three times, and the session ending pauses it until the person connects again, then carries on by itself. Any other failed push or deploy is looked into by the AI, which writes `in_aws`, `in_change` or `hiccup` in `.release/going-live.json`: `in_aws` pauses for Try again, not counting a try, and `in_change` goes back at once. While going live the prompt box is Get Advice, `POST /api/release/advice`, answered in one conversation `ReleaseAi` keeps until going live ends, and the AI starts by itself at the Free plan and no free plan left pauses, as OfficeAssistant opens Billing in the AWS window or CloudFront in the web window. Where it is live is kept in `.release/live.json`, given by `GET /api/release/live`, with whether the first administrator is still to be added, as OfficeBuild's deploy left `administrator.password` unanswered. The page then asks for the administrator's user name and password, and `POST /api/release/administrator` adds them with OfficeBuild's `user`, never seen by the AI nor written down.
Each project is a Git repository, with `git` in the image. After seeding, the template is committed on `main`, and the first change starts on its own branch, `change/<when it started>`, with its questions in `changes/<change>/questions.json` and their guidance in a marked section of `AGENTS.md`. The questions are downloaded from `OFFICEASSISTANT_QUESTIONS`, with the last good copy kept for when offline. `Change` gives the state from Git: new, gathering, prototyping or released, in `GET /api/projects`. After each of the AI's turns, a complete `requirements.json` is committed with who gave the answers, a new project asked its name is renamed from the answer, committed on `main` too and merged into the change, so the release keeps the name, and the page starts a new conversation for building, still showing what was said. `POST /api/changes` starts a change after a release. Commits are made under the person OfficeBootstrap gives in `OFFICEASSISTANT_PERSON_LOGIN` and `OFFICEASSISTANT_PERSON_NAME`, with the email `<login>-<maker>@officefloor`, the maker being the AI's provider, or `officeassistant` for what OfficeAssistant does by itself.
`OfficeAI_Claude` implements the AI interface, with its own browser and home folder, and reaches OfficeBuild's MCP tools.
`OfficeAI_Gemini` implements the AI interface with a Google AI Studio API key, the free tier option, its own browser and home folder, and OfficeBuild's MCP tools.
OfficeBootstrap drives the containers from its configuration. The local configuration starts both AI images. It asks which to use the first time, remembers the choice, and asks again only on Set up again. The published configuration adds them when the images are published.
OfficeAssistant's sessions are wired to the AI interface, so the person can type a prompt and read the AI's answers.
The person can also speak a prompt. Speak is above Send. Speak starts recording, and Cancel shows beside Send to throw away what was said. Send ends the recording, the browser sends the sound to `POST /api/voice`, Whisper turns it into text, and `GET /api/voice` gives the text, which appears in the prompt box and is sent to the AI straight away. A typed or spoken prompt stays in the box until the AI has answered, then the box clears for the next one.
The answer area has a toggle, Read answers aloud. Off, the answers are only shown. On, the person's own browser also reads each answer and question aloud, with nothing added to the image. The browser remembers the choice. In a browser that cannot read aloud, or has no voice to read with, the toggle is greyed, and hovering over it says so.
Next: the steps in Building it, in [docs/lifecycle.md](docs/lifecycle.md), starting with step 10, the release run. Then simplifying the answer area, `OfficeAI_Antigravity` and `OfficeAI_Copilot`.

Commit directly to `main`, only when asked.
