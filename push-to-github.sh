#!/usr/bin/env bash
set -euo pipefail

REPO_URL="${1:-https://github.com/rinkatokatog0d/mc-recorder.git}"

if [ ! -d .git ]; then
  git init -b main
fi

git add .
git commit -m "Optimize MC-Recorder v1.0.2 (ring buffer + FFmpeg tuning)" || true

if git remote get-url origin >/dev/null 2>&1; then
  git remote set-url origin "$REPO_URL"
else
  git remote add origin "$REPO_URL"
fi

git push -u origin main
echo "Pushed successfully to $REPO_URL"
