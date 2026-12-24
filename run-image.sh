#!/usr/bin/env bash
#
# Runs OfficeAssistant's image directly, as OfficeBootstrap does, without it.
#
#   ./run-image.sh           The image built locally by ./build-image.sh, with this
#                            computer's Maven repository mounted, so components built
#                            locally, such as OfficeFloor and OfficeCloud, are used,
#                            and npm packages from the local registry, such as
#                            OfficeCloud's Vite plugin, as its install-local.sh puts
#                            them there
#   ./run-image.sh latest    The newest published image, as people get it
#
# Then show the browser: xpra attach tcp://127.0.0.1:14500
# Or open http://localhost:7878 in your own browser.
# Stop it with: docker stop officeassistant

set -euo pipefail

TAG="${1:-local}"
IMAGE="ghcr.io/officefloor/officeassistant:$TAG"

ENGINE="${CONTAINER_ENGINE:-}"
if [[ -z "$ENGINE" ]]; then
	if command -v docker > /dev/null; then ENGINE=docker; else ENGINE=podman; fi
fi

# The Maven repository, in a folder of its own, so components are downloaded
# once. When developing, this computer's own, so components built with
# mvn install are used without publishing them.
if [[ "$TAG" == "local" ]]; then
	REPOSITORY="${OFFICEASSISTANT_MAVEN_REPOSITORY:-$HOME/.m2/repository}"
	mkdir -p "$REPOSITORY"
	RUN=(--volume "$REPOSITORY:/home/assistant/.m2/repository")

	# The local registry, by its name on OfficeAssistant's network, as in
	# OfficeBootstrap's local/configuration.json
	"$ENGINE" network inspect officeassistant > /dev/null 2>&1 || "$ENGINE" network create officeassistant > /dev/null
	if ! "$ENGINE" container inspect officeassistant-registry > /dev/null 2>&1; then
		echo "The local registry is not running, so front ends will not build." >&2
		echo "Start it with ~/OfficeCloud/frontend/vite-plugin/install-local.sh" >&2
	fi
	RUN+=(--network officeassistant \
		--env "pnpm_config_registry=http://officeassistant-registry:4873/" \
		--env 'pnpm_config_minimum_release_age_exclude=["@officefloor/*"]')
else
	mkdir -p "$HOME/.officefloor/m2"
	RUN=(--volume "$HOME/.officefloor/m2:/home/assistant/.m2")
fi

# Replace any OfficeAssistant already running. Its settings and work are kept,
# as they are in folders of the person's own.
# Who is running it, so each change is made under them, as OfficeBootstrap gives
LOGIN="$(id -un)"
NAME="$(getent passwd "$LOGIN" 2> /dev/null | cut -d: -f5 | cut -d, -f1 || true)"
RUN+=(--env "OFFICEASSISTANT_PERSON_LOGIN=$LOGIN" --env "OFFICEASSISTANT_PERSON_NAME=${NAME:-$LOGIN}")
# The questions: OfficeBootstrap's beside this repository, so a change to them is
# tried unpublished, else the published ones
QUESTIONS="$(cd "$(dirname "$0")/.." && pwd)/OfficeBootstrap/site/questions.json"
if [[ "$TAG" == "local" && -f "$QUESTIONS" ]]; then
	RUN+=(--volume "$QUESTIONS:/opt/officeassistant/questions.json:ro" \
		--env "OFFICEASSISTANT_QUESTIONS=/opt/officeassistant/questions.json")
else
	RUN+=(--env "OFFICEASSISTANT_QUESTIONS=https://bootstrap.officefloor.net/questions.json")
fi
# The image started, as OfficeBootstrap gives. With no configuration given,
# OfficeAssistant going wrong itself says no fix is out yet
RUN+=(--env "OFFICEASSISTANT_IMAGE=$IMAGE")
# How the release is tuned, as OfficeBootstrap's configuration gives
RUN+=(--env "OFFICEASSISTANT_RELEASE_WARN_LINES=1000" --env "OFFICEASSISTANT_RELEASE_FOLLOW_UP=high" --env "OFFICEASSISTANT_REVIEW_FIX_LINES=200")
"$ENGINE" rm --force officeassistant > /dev/null 2>&1 || true

# The user folder and the code of the person's applications
USER_HOME="$HOME/.officefloor/user"
DEV="$HOME/.officefloor/dev"
mkdir -p "$USER_HOME" "$DEV"

"$ENGINE" run --detach --name officeassistant \
	--restart unless-stopped \
	--publish 127.0.0.1:7878:7878 \
	--publish 127.0.0.1:14500:14500 \
	--volume "$USER_HOME:/home/assistant" \
	--volume "$DEV:/work" \
	"${RUN[@]}" \
	"$IMAGE" > /dev/null

echo "OfficeAssistant is starting at http://localhost:7878"
echo "Show its browser with: xpra attach tcp://127.0.0.1:14500"
echo "Stop it with: $ENGINE stop officeassistant"
