#!/usr/bin/env bash
# Usage: scripts/release-notes.sh VERSION
# Prints the CHANGELOG.md section of one version.
set -euo pipefail
cd "$(dirname "$0")/.."
awk -v want="## $1" '$0 == want { on = 1; next } /^## / { on = 0 } on' CHANGELOG.md | sed -e '/./,$!d'
