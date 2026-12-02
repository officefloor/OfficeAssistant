# OfficeAssistant

Your small business's own IT team for its online presence.

OfficeAssistant is an AI assistant that builds, runs and looks after your business's website and applications, talking with you by voice or by typing.
It builds them on [OfficeFloor](https://officefloor.net) and [OfficeCloud](https://github.com/officefloor/OfficeCloud), tries them with you on your computer, and deploys them into your own AWS account, where a small application costs nothing.

You stay in charge of what matters:

* You sign in to each service yourself, such as AWS, Google and your AI.
* You approve any terms, and any cost, before it happens.
* You type any password yourself, on a page shown in OfficeAssistant's browser. The AI never sees it.
* Saving, releasing and deploying are buttons you press. The AI cannot press them.

The AI runs in a container of its own, beside OfficeAssistant. You choose the AI provider, and each provider has its own image that keeps up with its own SDK.
OfficeAssistant provides the web interface, where you type or speak and see the AI's feedback.
OfficeBuild provides the MCP server and command line tools the AI uses to build. OfficeBuild is contained in OfficeAssistant's image, and OfficeAssistant has no MCP server of its own.

Not ready yet: this first version shows a welcome page, checks it can keep your settings and work, runs its browser on your screen, and contains OfficeBuild's MCP server and command line tools.

## Getting started

Download OfficeAssistant for your computer from [OfficeBootstrap](https://github.com/officefloor/OfficeBootstrap), and run it. That is all.
It installs Docker and xpra where needed, starts OfficeAssistant and your AI, and opens OfficeAssistant in your browser.
A short xpra window confirms the display is working.

## Already know containers?

You do not need the download. OfficeAssistant is a Docker image:

```bash
mkdir -p ~/.officefloor/user ~/.officefloor/dev
docker run --detach --name officeassistant \
	--restart unless-stopped \
	--publish 127.0.0.1:7878:7878 \
	--publish 127.0.0.1:14500:14500 \
	--volume ~/.officefloor/user:/home/assistant \
	--volume ~/.officefloor/dev:/work \
	ghcr.io/officefloor/officeassistant:latest
xpra attach tcp://127.0.0.1:14500
```

OfficeAssistant opens in your own browser at http://localhost:7878. The xpra window shows a short testing window, which confirms the display works before the AI's browsers are added. The xpra client comes from [xpra.org](https://xpra.org).

| Part | Why |
| --- | --- |
| `127.0.0.1:7878` | OfficeAssistant's web interface. Only your own computer can reach it |
| `127.0.0.1:14500` | The xpra connection for the testing window and, later, the AI's browsers. Only your own computer can reach it |
| `~/.officefloor/user` | Its home folder: settings, sign ins and the browser profile |
| `~/.officefloor/dev` | The applications it builds, one folder each |

Your settings and work stay in the folders, so replacing the container with a newer image keeps them.
To update: `docker pull ghcr.io/officefloor/officeassistant:latest`, then remove the container and run the command again.

OfficeAssistant and OfficeBuild's tools see only these folders, never the rest of your computer.

## The AI

The AI runs in a second container, beside OfficeAssistant.
Each provider has its own image:

| Provider | Repository | Image |
| --- | --- | --- |
| Claude, from Anthropic | `OfficeAI_Claude` | `ghcr.io/officefloor/officeai-claude` |
| Antigravity, from Google | `OfficeAI_Antigravity` | `ghcr.io/officefloor/officeai-antigravity` |
| Copilot, from GitHub | `OfficeAI_Copilot` | `ghcr.io/officefloor/officeai-copilot` |

OfficeBootstrap starts the chosen provider's image and gives it the same two folders.
The AI implements one interface, described in [docs/ai-interface.md](docs/ai-interface.md), so a new provider can be added without changing OfficeAssistant.
It builds through OfficeBuild's MCP server, which is contained in OfficeAssistant's image.

The AI images come next. Until then OfficeBootstrap starts only OfficeAssistant.

## What is in this repository

| Path | Holds |
| --- | --- |
| `src/main/java` | The back end: an OfficeFloor application |
| `src/main/resources/officefloor/rest` | Its API, one YAML file for each endpoint, such as `api/status.GET.yml` |
| `web` | The front end: React with TanStack Router and TanStack Query, built by Vite |
| `Dockerfile` | The image, with Chromium and xpra in it |
| `docker/officeassistant-start` | Starts the server, then Chromium on the xpra display |
| `docker/officeassistant-browser` | Starts Chromium at OfficeAssistant's page |
| `docker/officebuild-mcp` | Starts OfficeBuild's MCP server over standard input and output, for development |
| `docs/architecture.md` | The architecture of OfficeAssistant and the system around it |
| `docs/ai-interface.md` | The interface every AI image implements |
| `.github/workflows/image.yml` | Builds, tests and publishes the image |

The front end is built into `target/classes/PUBLIC`, where OfficeFloor's web server serves it, so one server answers both.

## Building

Needs Java 17 or later, Maven 3.9, Node 22 or later, and Docker.

Everything can be built and tried locally, with nothing published:

* Components such as OfficeFloor, OfficeCloud and OfficeBuild are installed to the local Maven repository with `mvn install` in their own folders. OfficeAssistant depends on OfficeBuild's MCP server.
* The image is built into the local container cache, tagged `:local`.
* OfficeBootstrap, run locally, starts that cached image without pulling, and mounts the local Maven repository at `/home/assistant/.m2/repository`. So the components built locally are used inside the container.

People never get that mount. Their Maven repository is in the home folder, so components are downloaded from Maven Central once.

OfficeAssistant depends on OfficeBuild's MCP server and deployer. OfficeBuild and OfficeCloud are not published yet, so install them locally before building. CI does the same from their public repositories.

| Command | Does |
| --- | --- |
| `mvn package` | Builds the front end and back end, and tests them |
| `mvn package -Dweb.skip` | The same, without rebuilding the front end |
| `./build-image.sh` | Builds, then makes the image `ghcr.io/officefloor/officeassistant:local` |
| `./run-image.sh` | Runs that local image, as above, with the local Maven repository mounted |
| `~/OfficeBootstrap/try.sh --local` | Starts that local image through OfficeBootstrap, as people will, with the local Maven repository mounted |

While working on the front end, run the back end, then `npm run dev` in `web`. Vite serves the page with instant changes, and sends `/api` to OfficeFloor on port 7878.

## Publishing

GitHub Actions builds every push and pull request.

| Event | Image tags published |
| --- | --- |
| Pull request | None. Built only |
| Push to `main` | `edge`, and the commit, such as `sha-1a2b3c4` |
| Tag `v0.1.0` | `0.1.0` and `latest` |
| Tag `v0.1.0-rc1` | `0.1.0-rc1`, never `latest` |

OfficeBootstrap pins the image version in its configuration, so everyone gets the same version.
Images are built for Intel and ARM, as Apple silicon Macs run ARM.

## Licence

Apache 2.0. See [LICENSE.txt](LICENSE.txt).
