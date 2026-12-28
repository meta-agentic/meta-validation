#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Every source, build and workflow file names its licence in its first five lines.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"
missing=0
while IFS= read -r f; do
  if ! head -n 5 "$f" | grep -q 'SPDX-License-Identifier: Apache-2.0'; then
    echo "missing licence header: $f"
    missing=1
  fi
done < <(git ls-files '*.java' '*.xml' '*.yml' '*.yaml' '*.sh' '.githooks/*')
[ "$missing" -eq 0 ] && echo "every file carries its licence header"
exit "$missing"
