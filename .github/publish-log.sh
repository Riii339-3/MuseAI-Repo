#!/usr/bin/env bash
# Publishes the CI log of a job back to the branch it was built from.
#
# The Actions log archive is not always reachable from the tooling that inspects the repository, so
# every job writes its extracted log to .ci/<name>.log and pushes it. The commit message contains
# [skip ci] so the push does not trigger another workflow run.
#
# Usage: publish-log.sh <name>
set -uo pipefail

name="${1:-ci}"
branch="${GITHUB_REF_NAME:-}"
log=".ci/${name}.log"

if [ -z "$branch" ]; then
  echo "no branch in GITHUB_REF_NAME, skipping log publish"
  exit 0
fi
if [ ! -f "$log" ]; then
  echo "no log file $log, skipping"
  exit 0
fi

# keep the file small
if [ "$(wc -c < "$log")" -gt 200000 ]; then
  tail -c 200000 "$log" > "$log.tmp" && mv "$log.tmp" "$log"
fi

# The repository is reset to the published state below, which would restore the *old* tracked log,
# so keep the fresh one outside the working tree first.
scratch="$(mktemp -d)"
cp "$log" "$scratch/published.log" || exit 0

git config user.name "github-actions[bot]"
git config user.email "github-actions[bot]@users.noreply.github.com"

for attempt in 1 2 3 4 5; do
  git fetch --quiet origin "$branch" || true
  git reset --hard --quiet "origin/$branch" || true
  mkdir -p .ci
  cp "$scratch/published.log" "$log"
  git add -f "$log"
  if git diff --cached --quiet; then
    echo "log unchanged"
    exit 0
  fi
  git commit --quiet -m "ci: ${name} log [skip ci]" || exit 0
  if git push --quiet origin "HEAD:${branch}"; then
    echo "published $log"
    exit 0
  fi
  echo "push failed, retrying ($attempt)"
  sleep $((RANDOM % 6 + 2))
done

echo "could not publish $log"
exit 0
