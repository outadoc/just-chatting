#!/usr/bin/env bash
# Stop hook: run fast project checks before handing control back.
# Each check only runs when files it cares about have changed, so turns without
# relevant changes stay fast:
#   - ktlintFormat                 any .kt/.kts change
#   - checkKotlinAbi               .kt change in shared/ or shared-ui/
#   - verifySqlDelightMigration    .sq/.sqm/.db change
#   - Konsist architecture tests   Kotlin file added or moved under a feature/ package
set -uo pipefail

input="$(cat)"
cd "${CLAUDE_PROJECT_DIR:-$(pwd)}" || exit 0

# Porcelain v1, every untracked file listed individually. For renames, keep the new path.
status="$(git status --porcelain -uall 2>/dev/null)" || exit 0
[ -z "$status" ] && exit 0

changed_paths="$(printf '%s\n' "$status" | cut -c4- | sed 's/.* -> //')"
added_or_moved_paths="$(printf '%s\n' "$status" | grep -E '^(\?\?|A.|.A|R.|.R)' | cut -c4- | sed 's/.* -> //')"

tasks=()

if printf '%s\n' "$changed_paths" | grep -qE '\.kts?$'; then
  tasks+=(ktlintFormat)
fi

if printf '%s\n' "$changed_paths" | grep -qE '^shared/.*\.kt$'; then
  tasks+=(:shared:checkKotlinAbi)
fi

if printf '%s\n' "$changed_paths" | grep -qE '^shared-ui/.*\.kt$'; then
  tasks+=(:shared-ui:checkKotlinAbi)
fi

if printf '%s\n' "$changed_paths" | grep -qE '\.(sq|sqm|db)$'; then
  tasks+=(:shared-internal:verifySqlDelightMigration)
fi

if printf '%s\n' "$added_or_moved_paths" | grep -qE '/feature/.*\.kt$'; then
  tasks+=(:konsist-checks:test)
fi

[ ${#tasks[@]} -eq 0 ] && exit 0

# --continue so one failing check doesn't hide the others.
if output="$(./gradlew --continue -q "${tasks[@]}" 2>&1)"; then
  exit 0
fi

# Drop compiler warnings so the actual failure isn't pushed out of the tail.
output="$(printf '%s\n' "$output" | grep -vE '^w: ' | grep -vE '^\s*$')"

hints="Hints: an ABI failure after an intentional public API change needs ./gradlew updateKotlinAbi (review the dump diff); ktlint violations it can't auto-fix must be fixed by hand."

# Hand failures back to Claude once (exit 2 blocks the stop); if we're already in a
# hook-triggered continuation, just warn so this can't loop.
if printf '%s' "$input" | grep -q '"stop_hook_active": *true'; then
  echo "Project checks still failing (${tasks[*]}):" >&2
  printf '%s\n' "$output" | tail -40 >&2
  exit 1
fi

echo "Project checks failed (${tasks[*]}). Please fix these before finishing:" >&2
printf '%s\n' "$output" | tail -60 >&2
echo "$hints" >&2
exit 2
