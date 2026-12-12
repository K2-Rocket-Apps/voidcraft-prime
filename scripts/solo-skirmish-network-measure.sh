#!/usr/bin/env bash
# Installs temporary per-observer payload, tick-marker and slow-tick witnesses for the existing measurement.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${root}"
bootstrap="modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java"
config="modules/voidcraft-bootstrap/src/main/resources/voidcraft.mixins.json"
markers="modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/SkirmishNetworkMarkers.java"
mixin="modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/mixin/SkirmishNetworkProbeMixin.java"
source="verification/alpha-roster/solo"
lock=".gradle/solo-skirmish-network.lock"
mkdir -p .gradle
if ! mkdir "${lock}" 2>/dev/null; then
    echo "Network measurement lock exists: ${lock}; check for an active run or recovery" >&2
    exit 2
fi
if [ -e "${markers}" ] || [ -e "${mixin}" ] || grep -q SkirmishNetworkMarkers.register "${bootstrap}" \
        || grep -q SkirmishNetworkProbeMixin "${config}"; then
    echo "A network witness is already installed; refusing to overwrite it" >&2
    rmdir "${lock}"
    exit 2
fi
backup="${lock}/backup"
mkdir "${backup}"
cp "${bootstrap}" "${backup}/bootstrap"
cp "${config}" "${backup}/mixins"
installed=0
restore() {
    local status=$?
    trap - EXIT
    if [ "${installed}" = 1 ] && cmp -s "${bootstrap}" "${backup}/bootstrap.installed" \
            && cmp -s "${config}" "${backup}/mixins.installed" \
            && cmp -s "${markers}" "${source}/SkirmishNetworkMarkers.java.txt" \
            && cmp -s "${mixin}" "${source}/SkirmishNetworkProbeMixin.java.txt"; then
        cp "${backup}/bootstrap" "${bootstrap}"
        cp "${backup}/mixins" "${config}"
        rm -f "${markers}" "${mixin}"
        rm -rf "${lock}"
    else
        echo "Network witness cleanup needs manual recovery; files and backups kept in ${lock}" >&2
        status=2
    fi
    exit "${status}"
}
trap restore EXIT
trap 'exit 143' TERM
trap 'exit 130' INT
cp "${source}/SkirmishNetworkMarkers.java.txt" "${markers}"
cp "${source}/SkirmishNetworkProbeMixin.java.txt" "${mixin}"
python3 - "${bootstrap}" "${config}" <<'PY'
import json, pathlib, sys
bootstrap, config = map(pathlib.Path, sys.argv[1:])
text = bootstrap.read_text(encoding="utf-8")
needle = "public void onInitialize() {"
if text.count(needle) != 1:
    raise SystemExit("bootstrap initializer is not unique")
bootstrap.write_text(text.replace(needle, needle + "\n        SkirmishNetworkMarkers.register();", 1), encoding="utf-8")
data = json.loads(config.read_text(encoding="utf-8"))
data["mixins"].append("SkirmishNetworkProbeMixin")
config.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
PY
cp "${bootstrap}" "${backup}/bootstrap.installed"
cp "${config}" "${backup}/mixins.installed"
installed=1
bash scripts/solo-skirmish-measure.sh "$@"
