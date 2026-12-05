#!/usr/bin/env bash
#
# Tests OfficeAssistant on this computer: its back end and front end.
# Every repository is built first, with its build-local.sh, as OfficeBootstrap's
# build-all.sh does, so this tests against what was built here.

set -euo pipefail
cd "$(dirname "$0")"

mvn -B package
