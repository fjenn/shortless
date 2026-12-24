#!/bin/sh
# Copies the committed source to the public repo fjenn/shortless as one commit, without our own notes and history.
# Installed apps read core/assets/Rules.json(.sig) from there, so this is also how a rule fix ships.
#   tools/publish-source.sh "What changed"
set -eu
cd "$(dirname "$0")/.."
[ -z "$(git status --porcelain)" ] || { echo "Commit first"; exit 1; }
PUB="$PWD/build/public"; REPO=https://github.com/fjenn/shortless.git
[ -d "$PUB/.git" ] || git clone -q "$REPO" "$PUB"
git -C "$PUB" pull -q --ff-only 2>/dev/null || true
find "$PUB" -mindepth 1 -maxdepth 1 ! -name .git -exec rm -rf {} +
git archive HEAD | tar -x -C "$PUB"
(cd "$PUB" && rm -rf docs/release docs/STATUS.md docs/PLAN.md docs/SPEC.md docs/GAPS.md && git add -A && git checkout -q -B main &&
  git -c user.name=fjenn -c user.email=196382970+fjenn@users.noreply.github.com commit -q -m "$1" && git log --oneline -1 && git show --stat --format= | tail -1)
echo "Ready in $PUB. Push: git -C build/public push origin main"
