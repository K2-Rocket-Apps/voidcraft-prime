#!/usr/bin/env bash
# Six actual Halcyons, one normal pilot and a real remote witness, using the shared live-flight infrastructure.
set -euo pipefail
export FIGHTER_FLIGHT_COMPARISON="${FIGHTER_FLIGHT_COMPARISON:-1}"
export FIGHTER_FLIGHT_OUT="${FIGHTER_FLIGHT_OUT:-build/reports/halcyon-flight-comparison}"
repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
exec "${repository_root}/scripts/halcyon-fighter-flight-smoke.sh" "$@"
