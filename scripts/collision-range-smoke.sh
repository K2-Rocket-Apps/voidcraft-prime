#!/usr/bin/env bash
# Issue #659. Exclusive Gradle outputs: run no other Gradle work alongside this script.
# Usage: scripts/collision-range-smoke.sh [drop rest miss speed5 speed10 speed30 speed100 commands]
# COLLISION_REPEATS=3 (default); COLLISION_CLIENT=1 adds a real Xvfb camera on a free display >=101.
# A protocol-only player activates VS physics in all runs; it produces no evidence or judgments.
set -euo pipefail
repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"
echo 'Collision range owns the Gradle build outputs; run nothing else under Gradle until it exits.'
exec python3 -u scripts/collision-range-drive.py "$@"
