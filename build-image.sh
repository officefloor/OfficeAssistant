#!/usr/bin/env bash
#
# Builds OfficeAssistant and its image locally, tagged :local, for trying with
# OfficeBootstrap without publishing anything.
#
#   ./build-image.sh                 Build, test, then build the image
#   ./build-image.sh -DskipTests     Maven options are passed on
#
# Components, such as OfficeFloor, come from the local Maven repository when
# built and installed locally, otherwise from Maven Central.
# Uses Docker, or Podman when Docker is not installed. Set CONTAINER_ENGINE to choose.

set -euo pipefail
cd "$(dirname "$0")"

IMAGE="ghcr.io/officefloor/officeassistant:local"

# Choose the container engine
ENGINE="${CONTAINER_ENGINE:-}"
if [[ -z "$ENGINE" ]]; then
	if command -v docker > /dev/null; then
		ENGINE=docker
	elif command -v podman > /dev/null; then
		ENGINE=podman
	else
		echo "Neither Docker nor Podman is installed." >&2
		exit 1
	fi
fi

mvn -B -q package "$@"
"$ENGINE" build --tag "$IMAGE" .

echo
echo "Built $IMAGE"
echo "Try it with OfficeBootstrap: ~/OfficeBootstrap/try.sh --local"
echo "Or run it directly: ./run-image.sh"
echo "Show its browser with: xpra attach tcp://127.0.0.1:14500"
