#!/usr/bin/env bash
# A disposable source mutation halves the real launch, while leaving commanded speed unchanged.
# Shares Gradle's outputs/cache: run exclusively. Judge must fail for measured contact speed, not server boot.
set -euo pipefail
repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source_commit="$(git -C "${repository_root}" rev-parse HEAD)"
copy="$(mktemp -d "${TMPDIR:-/tmp}/voidcraft-collision-gate-XXXXXX")"
trap 'rm -rf -- "${copy}"' EXIT
# processResources requires a real Git HEAD as well as the driver's provenance. Borrow objects locally,
# then overlay the working tree so uncommitted review fixes are included without sharing build outputs.
git clone --quiet --shared --no-checkout "${repository_root}" "${copy}"
git -C "${copy}" checkout --quiet --detach "${source_commit}"
tar -C "${repository_root}" --exclude=./.git --exclude=./.gradle --exclude=./build --exclude=./run \
    -cf - . | tar -C "${copy}" -xf -
python3 -I - "${copy}" <<'PY'
import pathlib, sys
path = pathlib.Path(sys.argv[1]) / 'modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/collision/CollisionRange.java'
text = path.read_text()
needle = 'direction.scaled(ram.speed())'
if text.count(needle) != 1:
    raise SystemExit('launch seam was not unique; mutation not applied')
path.write_text(text.replace(needle, 'direction.scaled(ram.speed() * 0.5)'))
PY
mkdir -p "${repository_root}/build/reports/runtime/collision-range"
log="${repository_root}/build/reports/runtime/collision-range/seeded-half-speed.log"
set +e
( cd "${copy}" && COLLISION_SOURCE_COMMIT="${source_commit}" COLLISION_REPEATS=1 scripts/collision-range-smoke.sh speed10 ) > "${log}" 2>&1
status=$?
set -e
evidence="${repository_root}/build/reports/runtime/collision-range/seeded-$(basename "${copy}")"
if [ -d "${copy}/build/reports/runtime/collision-range" ]; then
    mkdir -p "${evidence}"
    cp -a "${copy}/build/reports/runtime/collision-range/." "${evidence}/"
fi
if [ "${status}" -eq 0 ] || ! grep -qF 'FAIL measured contact speed matches command' "${log}"; then
    tail -35 "${log}" >&2
    for server_log in "${evidence}"/server-*.log; do
        [ ! -f "${server_log}" ] || tail -60 "${server_log}" >&2
    done
    echo 'FAIL collision seed: judge did not reject the halved measured contact speed' >&2
    exit 1
fi
echo 'PASS collision seed: the live judge rejected the silently halved launch speed'
