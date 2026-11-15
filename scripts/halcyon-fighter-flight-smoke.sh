#!/usr/bin/env bash
# ADR-0140 live evidence: dedicated server, real XTest pilot, and a second client observing the same hull.
set -euo pipefail
export PYTHONDONTWRITEBYTECODE=1
repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"
exec python3 verification/halcyon-fighter-flight/run.py "$@"
