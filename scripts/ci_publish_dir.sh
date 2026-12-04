#!/usr/bin/env bash
# Publishes the files of a directory (screenshots) to the orphan branch `ci-logs` under shots/<name>/ so the
# build sandbox can fetch them from raw.githubusercontent.com. Needs GITHUB_TOKEN and contents: write.
# Usage: scripts/ci_publish_dir.sh <name> <dir>. Never put secrets in these files.
set -euo pipefail
name="$1"; dir="$2"
tmp=$(mktemp -d)
git clone --quiet --depth 1 --branch ci-logs "https://x-access-token:${GITHUB_TOKEN}@github.com/${GITHUB_REPOSITORY}.git" "$tmp" 2>/dev/null
mkdir -p "$tmp/shots/${name}"
cp "$dir"/*.png "$tmp/shots/${name}/"
git -C "$tmp" config user.name "ci"; git -C "$tmp" config user.email "ci@users.noreply.github.com"
git -C "$tmp" add -A; git -C "$tmp" commit --quiet -m "shots ${name}" || true
git -C "$tmp" push --quiet origin ci-logs
