#!/usr/bin/env bash
#
# Builds the measurement server for Issue #415 (a taller voidcraft:space) WITHOUT leaving any trace in
# the source tree: it copies H415Probe.java.txt in, patches one line into VoidcraftBootstrap.onInitialize
# to register it, runs :remapJar, copies the jar beside the pinned Fabric API and Valkyrien Skies jars
# into build/h415/server/, and restores the two files (even on failure). `git status` is clean after.
#
# The probe is inert unless the JVM has -Dh415.probe=true, so this jar boots exactly like the mod does.
#
# H415_DIMENSION_TYPE="<min_y> <height>" additionally patches data/voidcraft/dimension_type/space.json for the
# build (restored afterwards) and writes to build/h415/server-jar-<min_y>-<height>/: the production path for the
# change, a type shipped in the jar rather than a world datapack, so a run can show the two behave alike.
#
# Usage: verification/issue-415-taller-space/build-probe-server.sh     (JDK 17: JAVA_HOME must be set)
# Output: build/h415/server/{mods/,fabric-server-launch.jar}, build/h415/PROBE_JAR.sha256
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "${root}"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 17 installation}"

probe_source="verification/issue-415-taller-space/H415Probe.java.txt"
probe_destination="modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric/H415Probe.java"
bootstrap="modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java"
dist="build/server-dist"

[ -e "${probe_destination}" ] && { echo "FAIL: ${probe_destination} already exists; restore first" >&2; exit 2; }
grep -q 'H415Probe' "${bootstrap}" && { echo "FAIL: the bootstrap is already patched; restore first" >&2; exit 2; }
[ -d "${dist}/mods" ] || { echo "FAIL: run scripts/package-dedicated-server.sh first (it provides the launcher and pinned mods)" >&2; exit 2; }

dimension_type="modules/voidcraft-bootstrap/src/main/resources/data/voidcraft/dimension_type/space.json"
backup="$(mktemp)"
type_backup="$(mktemp)"
cp "${bootstrap}" "${backup}"
cp "${dimension_type}" "${type_backup}"
restore() {
    set +e
    rm -f "${probe_destination}"
    cp "${backup}" "${bootstrap}"
    cp "${type_backup}" "${dimension_type}"
    rm -f "${backup}" "${type_backup}"
}
trap restore EXIT

cp "${probe_source}" "${probe_destination}"
python3 -I - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path, encoding="utf-8").read()
needle = "public void onInitialize() {"
if text.count(needle) != 1:
    raise SystemExit("onInitialize signature was not unique")
open(path, "w", encoding="utf-8").write(text.replace(
    needle, needle + "\n        dev.voidcraft.adapter.fabric.H415Probe.register();", 1))
PY

out="build/h415/server"
if [ -n "${H415_DIMENSION_TYPE:-}" ]; then
    read -r type_min_y type_height <<< "${H415_DIMENSION_TYPE}"
    python3 -I - "${dimension_type}" "${type_min_y}" "${type_height}" <<'PY'
import json, sys
path, min_y, height = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
data = json.load(open(path))
data["min_y"], data["height"], data["logical_height"] = min_y, height, height
json.dump(data, open(path, "w"), indent=2)
PY
    out="build/h415/server-jar-${type_min_y}-${type_height}"
fi

./gradlew remapJar --no-daemon --console=plain -q

rm -rf "${out}"
mkdir -p "${out}/mods"
cp "${dist}/fabric-server-launch.jar" "${out}/"
for jar in "${dist}"/mods/fabric-api-*.jar "${dist}"/mods/valkyrienskies-*.jar; do
    cp "${jar}" "${out}/mods/"
done
cp build/libs/voidcraft-prime-0.1.0.jar "${out}/mods/"
sha256sum "${out}"/mods/*.jar > "${out}/JARS.sha256"
listing="$(unzip -l "${out}/mods/voidcraft-prime-0.1.0.jar")"
case "${listing}" in
    *H415Probe.class*) ;;
    *) echo "FAIL: probe not in jar" >&2; exit 1 ;;
esac
echo "built ${out}"
