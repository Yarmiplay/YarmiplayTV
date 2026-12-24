#!/usr/bin/env bash
# Re-runs a job of a workflow run that GitHub never gave a runner. Such a job ends as cancelled after 15 minutes, with
# no runner, no steps and the note "The job was not acquired by Runner of type hosted", and fails the run. A run with a
# job that really failed, or that someone cancelled, is left alone, and so is one that a newer run of its branch has
# replaced: re-running it would cancel the newer one (cancel-in-progress).
#
#   scripts/rerun-unstarted-job.sh <run id>
#
# Needs GH_TOKEN (actions: write, checks: read) and GITHUB_REPOSITORY. MAX_ATTEMPTS counts the first run (default 3).
# WAIT_MINUTES waits before it looks (default 0). DRY_RUN=1 only says what it would do.
set -euo pipefail

run_id=$1
repo="repos/$GITHUB_REPOSITORY"
max=${MAX_ATTEMPTS:-3}

if [ "${WAIT_MINUTES:-0}" -gt 0 ]; then echo "Waiting $WAIT_MINUTES minutes first"; sleep "$((WAIT_MINUTES * 60))"; fi

run=$(gh api "$repo/actions/runs/$run_id" \
  --jq '[.conclusion // "none", .run_attempt, .run_number, .workflow_id, .event, .head_branch] | @tsv')
IFS=$'\t' read -r conclusion attempt number workflow event branch <<< "$run"

# A run whose only job got no runner can end as cancelled rather than failed.
case "$conclusion" in failure|cancelled) ;; *) echo "Run $run_id: $conclusion, nothing to do"; exit 0 ;; esac

never_acquired() {
  gh api "$repo/check-runs/$1/annotations" --jq '.[].message' | grep -q "not acquired by Runner"
}

unstarted=
while IFS=$'\t' read -r id candidate name; do
  [ -n "$id" ] || continue
  if [ "$candidate" != true ] || ! never_acquired "$id"; then
    echo "Run $run_id: \"$name\" failed or was cancelled, leaving the run alone"; exit 0
  fi
  unstarted=${unstarted:-$id$'\t'$name}
done < <(gh api --paginate "$repo/actions/runs/$run_id/jobs?per_page=100" --jq '.jobs[]
  | select(.conclusion != "success" and .conclusion != "skipped")
  | [.id, (.conclusion == "cancelled" and (.runner_id // 0) == 0 and (.steps | length) == 0), .name] | @tsv')

if [ -z "$unstarted" ]; then echo "Run $run_id has no unstarted job"; exit 0; fi
if [ "$attempt" -ge "$max" ]; then
  echo "::warning::Run $run_id still has a job without a runner after $attempt attempts"; exit 0
fi

newer=$(gh api -X GET "$repo/actions/workflows/$workflow/runs" -f branch="$branch" -f event="$event" -f per_page=20 \
  --jq "[.workflow_runs[] | select(.run_number > $number)] | length")
if [ "$newer" -gt 0 ]; then echo "Run $run_id was replaced by a newer run of $branch"; exit 0; fi

# One job at a time: a run that is going again refuses another re-run. Any other is picked up when it ends.
IFS=$'\t' read -r job name <<< "$unstarted"
echo "Re-running \"$name\" (job $job) of run $run_id: no runner took it on attempt $attempt of $max"
if [ -n "${DRY_RUN:-}" ]; then exit 0; fi
gh api -X POST "$repo/actions/jobs/$job/rerun" --silent
