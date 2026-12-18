#!/usr/bin/env bash
set -euo pipefail

REPO_URL="${1:-https://github.com/rinkatokatog0d/mc-recorder.git}"

if [ ! -d .git ]; then
  git init -b main
fi

if git remote get-url origin >/dev/null 2>&1; then
  git remote set-url origin "$REPO_URL"
else
  git remote add origin "$REPO_URL"
fi

git fetch origin || true
git add .
git commit -m "MC-Recorder v1.1.0: audio capture, dropped-frame HUD, VAAPI fallback, config UI, instant replay buffer" || true
git push -u origin main
git tag -f v1.1.0
git push -f origin v1.1.0
echo "Pushed v1.1.0 to $REPO_URL"
