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
# The front end's MCP server comes from the Vite plugin,
# @officefloor/officecloud-vite, at the version OfficeBuild was built with,
# from the local registry, as OfficeCloud's frontend/vite-plugin/install-local.sh
# puts it there. Set OFFICEASSISTANT_NPM_REGISTRY for another registry.
# Playwright's browser, for the person's black box tests, at the version
# OfficeBuild names, as the template's tests do.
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

# Only the libraries of this build, as the image takes the folder whole
rm -rf target/lib
mvn -B -q package "$@"

# The Vite plugin, checked against the registry's integrity
REGISTRY="${OFFICEASSISTANT_NPM_REGISTRY:-http://127.0.0.1:4873/}"
VITE_VERSION="$(unzip -p target/lib/officebuild_mcp-*.jar net/officefloor/build/mcp/template.properties \
	| sed -n 's/^vitePluginVersion=//p')"
METADATA="$(curl --silent --fail "${REGISTRY%/}/@officefloor%2fofficecloud-vite")" || {
	echo "No @officefloor/officecloud-vite in $REGISTRY." >&2
	echo "Put it there with ~/OfficeCloud/frontend/vite-plugin/install-local.sh" >&2
	exit 1
}
read -r TARBALL INTEGRITY < <(node -e '
	const version = JSON.parse(process.argv[1]).versions[process.argv[2]];
	if (!version) { process.exit(1); }
	console.log(version.dist.tarball, version.dist.integrity);
' "$METADATA" "$VITE_VERSION") || {
	echo "No @officefloor/officecloud-vite@$VITE_VERSION in $REGISTRY" >&2
	exit 1
}
mkdir -p target/npm
curl --silent --fail --output target/npm/officecloud-vite.tgz "$TARBALL"
if [[ "sha512-$(openssl dgst -sha512 -binary target/npm/officecloud-vite.tgz | base64 -w 0)" != "$INTEGRITY" ]]; then
	echo "@officefloor/officecloud-vite@$VITE_VERSION does not match its integrity" >&2
	exit 1
fi
PLAYWRIGHT_VERSION="$(unzip -p target/lib/officebuild_mcp-*.jar net/officefloor/build/mcp/template.properties \
	| sed -n 's/^playwrightVersion=//p')"
# The latest AWS Emulator release, so a new one is fetched rather than kept from Docker's cache
AWS_EMULATOR_RELEASE="$(git ls-remote --tags --refs --sort=-v:refname https://github.com/aws/aws-emulator 2>/dev/null \
	| sed 's,.*refs/tags/,,' | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' | head -1 || true)"
if [[ -z "$AWS_EMULATOR_RELEASE" ]]; then
	echo "The latest AWS Emulator release is not known, so Docker's cached one may be used" >&2
	AWS_EMULATOR_RELEASE=latest
fi
"$ENGINE" build --build-arg "PLAYWRIGHT_VERSION=$PLAYWRIGHT_VERSION" \
	--build-arg "AWS_EMULATOR_RELEASE=$AWS_EMULATOR_RELEASE" --tag "$IMAGE" .

echo
echo "Built $IMAGE"
echo "Try it with OfficeBootstrap: ~/OfficeBootstrap/try.sh --local"
echo "Or run it directly: ./run-image.sh"
echo "Show its browser with: xpra attach tcp://127.0.0.1:14500"
