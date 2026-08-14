#!/usr/bin/env bash
#
# Issue #11 three-backend matrix.
#
# Runs the force/torque scenario once per supported physics backend and leaves
# committed evidence under evidence/. The root build re-judges that tree with
# checkForceEvidence; this script only produces the artefacts.
#
# Usage:
#   scripts/run-force-matrix.sh
#
# Exit: 0 when every backend scenario completed. A checker rejection is a
#       separate step and is not this script's job.

set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"

: "${JAVA_HOME:?Set JAVA_HOME to an installed JDK 17 before running this script.}"

status=0
for backend in KRUNCH_CLASSIC KRUNCH_PHYSX KRUNCH_JOLT; do
    echo "==> ${backend}"
    if ! "${script_dir}/run-force-experiment.sh" --backend "${backend}"; then
        echo "FAIL: ${backend} did not complete" >&2
        status=1
    fi
done
exit "${status}"
