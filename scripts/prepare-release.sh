#!/usr/bin/env bash
# Usage: scripts/prepare-release.sh patch|minor|major|1.2.3 [notes]
# Raises version.properties, moves the "Unreleased" notes in CHANGELOG.md under the
# new version, and prints the new version. Changes files only; commits nothing.
set -euo pipefail
cd "$(dirname "$0")/.."

bump="${1:-patch}"
extra="${2:-}"

name="$(sed -n 's/^versionName=//p' version.properties)"
code="$(sed -n 's/^versionCode=//p' version.properties)"
[[ "$name" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ && "$code" =~ ^[0-9]+$ ]] || { echo "version.properties is not valid" >&2; exit 1; }
IFS=. read -r major minor patch <<< "$name"
case "$bump" in
  major) major=$((major + 1)); minor=0; patch=0 ;;
  minor) minor=$((minor + 1)); patch=0 ;;
  patch) patch=$((patch + 1)) ;;
  [0-9]*)
    [[ "$bump" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "Not a version: $bump" >&2; exit 1; }
    [[ "$bump" != "$name" && "$(printf '%s\n' "$name" "$bump" | sort -V | tail -1)" == "$bump" ]] || { echo "$bump is not higher than $name" >&2; exit 1; }
    IFS=. read -r major minor patch <<< "$bump" ;;
  *) echo "Unknown increase: $bump" >&2; exit 1 ;;
esac
new="$major.$minor.$patch"

sed -i -e "s/^versionName=.*/versionName=$new/" -e "s/^versionCode=.*/versionCode=$((code + 1))/" version.properties

NEW="$new" EXTRA="$extra" python3 - <<'PY'
import os, re
text = open("CHANGELOG.md", encoding="utf-8").read()
new, extra = os.environ["NEW"], os.environ["EXTRA"].strip()
match = re.search(r"^## Unreleased[ \t]*\n(.*?)(?=^## |\Z)", text, re.S | re.M)
if not match:
    raise SystemExit('CHANGELOG.md has no "## Unreleased" section')
notes = "\n\n".join(part for part in (match.group(1).strip(), extra) if part) or "Small fixes and improvements."
text = text[:match.start()] + f"## Unreleased\n\n## {new}\n\n{notes}\n\n" + text[match.end():]
open("CHANGELOG.md", "w", encoding="utf-8").write(text.rstrip("\n") + "\n")
PY
echo "$new"
