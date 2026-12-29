# OfficeAssistant

Your small business's own IT team for its online presence.

OfficeAssistant is an AI assistant that builds, runs and looks after your business's website and applications, talking with you by voice or by typing.
It builds them on [OfficeFloor](https://framework.officefloor.net) and [OfficeCloud](https://github.com/officefloor/OfficeCloud), tries them with you on your computer, and deploys them into your own AWS account.

OfficeAssistant is free and open source. You pay only for your own AI subscription and what AWS charges to run your application, often little or nothing for a small business.

You stay in charge of what matters:

* You sign in to each service yourself, such as AWS, Google and your AI.
* You approve any terms, and any cost, before it happens.
* You type any password yourself, on a page shown in OfficeAssistant's browser. The AI never sees it.
* Saving, releasing and deploying are buttons you press. The AI cannot press them.

The AI runs in a container of its own, beside OfficeAssistant. You choose the AI provider, and each provider has its own image that keeps up with its own SDK.
OfficeAssistant provides the web interface, where you type or speak and see the AI's feedback.
OfficeBuild provides the MCP server and command line tools the AI uses to build. OfficeBuild is contained in OfficeAssistant's image. OfficeAssistant's own MCP server gives the AI the web window, where it looks at websites as you watch.

Not ready yet: this first version shows your AI, lets you type or speak a prompt and read its answers, checks it can keep your settings and work, runs its browser on your screen, and contains OfficeBuild's MCP server and command line tools.
When your AI is signed in, the prompt and answer areas sit side by side. The checks are in the settings menu in the top bar.

## Why

AI is taking over much of the work junior developers once learned on, so fewer of them get the chance to gain experience.
AI also brings down what custom software costs to build.
OfficeAssistant aims to make custom software affordable for small businesses, a market that could rarely pay for it before.
A bigger market means more work where junior developers can help small businesses with their IT, and gain experience doing it.

## Getting started

Download OfficeAssistant for your computer from [OfficeBootstrap](https://github.com/officefloor/OfficeBootstrap), and run it. That is all.
It installs Docker and xpra where needed, starts OfficeAssistant and your AI, and opens OfficeAssistant in your browser.
A short xpra window confirms the display is working.

## Already know containers?

You do not need the download. OfficeAssistant is a Docker image:

```bash
mkdir -p ~/.officefloor/user ~/.officefloor/dev ~/.officefloor/m2
docker run --detach --name officeassistant \
	--restart unless-stopped \
	--publish 127.0.0.1:7878:7878 \
	--publish 127.0.0.1:14500:14500 \
	--volume ~/.officefloor/user:/home/assistant \
	--volume ~/.officefloor/dev:/work \
	--volume ~/.officefloor/m2:/home/assistant/.m2 \
	--env OFFICEASSISTANT_PERSON_LOGIN="$(id -un)" \
	--env OFFICEASSISTANT_PERSON_NAME="Your Name" \
	--env OFFICEASSISTANT_QUESTIONS=https://bootstrap.officefloor.net/questions.json \
	--env OFFICEASSISTANT_RELEASE_WARN_LINES=1000 \
	--env OFFICEASSISTANT_RELEASE_FOLLOW_UP=high \
	--env OFFICEASSISTANT_REVIEW_FIX_LINES=200 \
	ghcr.io/officefloor/officeassistant:latest
xpra attach tcp://127.0.0.1:14500
```

OfficeAssistant opens in your own browser at http://localhost:7878. The xpra client shows your application's window, which confirms the display works. Until your application is built, it says the application will be shown in a window like it. The xpra client comes from [xpra.org](https://xpra.org).

| Part | Why |
| --- | --- |
| `127.0.0.1:7878` | OfficeAssistant's web interface. Only your own computer can reach it |
| `127.0.0.1:14500` | The xpra connection for your application's window. Only your own computer can reach it |
| `OFFICEASSISTANT_PERSON_LOGIN`, `OFFICEASSISTANT_PERSON_NAME` | Who you are, so each change to your applications is made under you. The AI making it is named in each commit's email, such as `jo-claude@officefloor`, which receives no mail |
| `OFFICEASSISTANT_QUESTIONS` | The questions worked through before each change is built, downloaded so they improve without a new image |
| `OFFICEASSISTANT_RELEASE_WARN_LINES` | The lines a change may have before you are warned, as you press Release, that it is large. 1000 when not given |
| `OFFICEASSISTANT_RELEASE_FOLLOW_UP` | The least severity of a security finding that must be fixed before a release, `critical`, `high`, `medium` or `low`. `high` when not given |
| `OFFICEASSISTANT_REVIEW_FIX_LINES` | The most lines your fixes may change in all in final review, before the security check. More goes back to being tried, then released again. 200 when not given |
| `OFFICEASSISTANT_CONFIGURATION`, `OFFICEASSISTANT_CONFIGURATION_KEY`, `OFFICEASSISTANT_IMAGE` | Given by OfficeBootstrap: where its signed configuration is, the key it is signed with, and the image started. Should OfficeAssistant itself go wrong, it reads the configuration again to say whether a newer OfficeAssistant is out to mend it. Without them, it says no fix is out yet |
| `127.0.0.1:14501` | The xpra connection for the AI's own browser. Only your own computer can reach it |
| `~/.officefloor/user` | Its home folder: settings, sign ins and the browser profile |
| `~/.officefloor/dev` | The applications it builds, one folder each |
| `~/.officefloor/m2` | The Maven repository, so components are downloaded once |

Inside the container, OfficeBuild's MCP server listens on 7879, and OfficeAssistant's own, for the web window, on 7880. Both are on the Docker network only, never published, and the AI container reaches them there.

Your settings and work stay in the folders, so replacing the container with a newer image keeps them.
To update: `docker pull ghcr.io/officefloor/officeassistant:latest`, then remove the container and run the command again.

OfficeAssistant and OfficeBuild's tools see only these folders, never the rest of your computer.

## The AI

The AI runs in a second container, beside OfficeAssistant.
Each provider has its own image:

| Provider | Repository | Image |
| --- | --- | --- |
| Claude, from Anthropic | `OfficeAI_Claude` | `ghcr.io/officefloor/officeai-claude` |
| Gemini, from Google | `OfficeAI_Gemini` | `ghcr.io/officefloor/officeai-gemini` |
| Antigravity, from Google | `OfficeAI_Antigravity` | `ghcr.io/officefloor/officeai-antigravity` |
| Copilot, from GitHub | `OfficeAI_Copilot` | `ghcr.io/officefloor/officeai-copilot` |

OfficeBootstrap starts the chosen provider's image. It gives the AI the applications folder and the AI's own home folder, `~/.officefloor/ai/<provider>/home`.
The AI implements one interface, described in [docs/ai-interface.md](docs/ai-interface.md), so a new provider can be added without changing OfficeAssistant.
It builds through OfficeBuild's MCP server, which is contained in OfficeAssistant's image.

The AI has its own Chromium and xpra display, so the person signs in to the provider and to services the applications need in the AI's browser. Its profile is in the AI's home folder, so sign ins survive a new image.
The AI's browser shows at `127.0.0.1:14501`, through xpra.

OfficeAssistant shows the AI's name and picture and whether it is signed in. While it is not signed in, the page shows one Sign in button. The button starts the sign in in the AI's own browser. No AI window opens before the button is pressed. OfficeAssistant never handles the sign in page or the credentials.
The model stays out of the way. When signed in, the AI's picture sits in the top bar. Clicking it shows the model, and lets the person change it when the provider offers more than one.

`OfficeAI_Claude` is the first image. It signs in with an Anthropic API key in production. Development uses Claude account sign in, which Anthropic allows only in products it has approved.
`OfficeAI_Gemini` is the free tier option. It signs in with a Google AI Studio API key. The free tier is enough to try OfficeAssistant, and Google may use free tier content to improve its products.
OfficeBootstrap asks which AI to use the first time, remembers it, and starts only that image on later starts. Set up again asks all the choices again, so the person can switch.
The local OfficeBootstrap configuration starts both images. The published configuration adds them when the images are published.

## What is in this repository

| Path | Holds |
| --- | --- |
| `src/main/java` | The back end: an OfficeFloor application |
| `src/main/resources/officefloor/rest` | Its API, one YAML file for each endpoint, such as `api/status.GET.yml` |
| `web` | The front end: React with TanStack Router and TanStack Query, built by Vite |
| `Dockerfile` | The image, with Node, pnpm, the front end's MCP server `officecloud-vite-mcp`, OfficeBuild's checker of front end code, Whisper, Chromium and xpra in it. `build-image.sh` takes the Vite plugin, at the version OfficeBuild names, from the local registry. `mvn package` unpacks the checker from OfficeBuild into `target/quality-web` |
| `docker/officeassistant-start` | Starts the server, OfficeBuild's MCP server and the xpra display |
| `docker/officeassistant-display-connected` | Tells the server the xpra client connected, so the application's window shows |
| `docker/officeassistant-browser` | Starts Chromium at OfficeAssistant's page |
| `docker/officebuild-mcp` | Starts OfficeBuild's MCP server over HTTP for the AI, or over standard input and output for development |
| `docs/architecture.md` | The architecture of OfficeAssistant and the system around it |
| `docs/ai-interface.md` | The interface every AI image implements |
| `docs/openai.md` | The plan for OpenAI as an AI a person can choose, built in `OfficeAI_OpenAI` and not yet tried with a real account |
| `.github/workflows/image.yml` | Builds and tests every push and pull request. A build of `main` keeps its image as an artifact. See Publishing |
| `.github/workflows/release.yml` | Run by hand. Releases the image. See Publishing |
| `VERSION` | The version in development, which the next release publishes |

The front end is built into `target/classes/PUBLIC`, where OfficeFloor's web server serves it, so one server answers both.

## Building

Needs Java 17 or later, Maven 3.9, Node 22 or later, pnpm, and Docker.

Everything can be built and tried locally, with nothing published:

* Components such as OfficeFloor, OfficeCloud and OfficeBuild are installed to the local Maven repository with `mvn install` in their own folders. OfficeAssistant depends on OfficeBuild's MCP server.
* The image is built into the local container cache, tagged `:local`.
* OfficeBootstrap, run locally, starts that cached image without pulling, and mounts the local Maven repository at `/home/assistant/.m2/repository`. So the components built locally are used inside the container.

People never get that mount. Their Maven repository is `~/.officefloor/m2`, so components are downloaded from Maven Central once.

OfficeAssistant depends on OfficeBuild's MCP server and deployer. OfficeBuild and OfficeCloud are not published yet, so install them locally before building. CI does the same from their public repositories.

| Command | Does |
| --- | --- |
| `mvn package` | Builds the front end and back end, and tests them |
| `mvn package -Dweb.skip` | The same, without rebuilding the front end |
| `./build-image.sh` | Builds, then makes the image `ghcr.io/officefloor/officeassistant:local` |
| `./run-image.sh` | Runs that local image, as above, with the local Maven repository mounted |
| `~/OfficeBootstrap/try.sh --local` | Starts that local image through OfficeBootstrap, as people will, with the local Maven repository mounted |

While working on the front end, run the back end, then `pnpm dev` in `web`. Vite serves the page with instant changes, and sends `/api` to OfficeFloor on port 7878.

## Publishing

GitHub Actions builds every push and pull request.

| Event | Image tags published |
| --- | --- |
| Pull request | None. Built only |
| Push to `main` | None. The images are kept as build artifacts for 90 days, built at once on GitHub's Intel and ARM runners: `officeassistant-0.1.1` for Intel, `officeassistant-0.1.1-arm64` for ARM |
| Release job, run by hand | The images `main` kept, as they are: each as `0.1.0-amd64` and `0.1.0-arm64`, then both together as the version, such as `0.1.0`, and `latest` |
| Release job, with `VERSION` a release candidate, such as `0.2.0-rc1` | `0.2.0-rc1`, never `latest` |

The release job, `.github/workflows/release.yml`, is run from the Actions page, on `main`. It releases the version in `VERSION`. For a minor or major release, such as `0.2.0` or `1.0.0`, first set `VERSION` to it on `main`, so the image built and tested is that version. It publishes the images the build of that commit of `main` kept, as they are, never building it again, so people get exactly what OfficeBootstrap's end to end tests tested, including the AWS Emulator release fetched as it was built. It then tags the code, then moves `VERSION` to the next patch, such as `0.1.0` to `0.1.1`, once its checks pass, and starts the build of `main` that keeps that version's artifact. Never push a `v*` tag by hand.

Only releases are published to the registry. To try a change on your computer, build the image locally with `./build-image.sh`, into the local container cache.

The artifact of each build of `main` lets OfficeBootstrap's end to end tests use a version before it is released, when its configuration pins that version. Run the Image workflow by hand on `main` to build the artifact again after it expires, skipping the tests for a quick build. Built again, it must be tested again before it is released.

OfficeBootstrap pins the image version in its configuration, so everyone gets the same version.
Images are built for Intel and ARM, as Apple silicon Macs run ARM, each natively on GitHub's own runner for it. Only the Intel image is tested end to end.

## Licence

Apache 2.0. See [LICENSE.txt](LICENSE.txt).
