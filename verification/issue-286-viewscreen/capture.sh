#!/usr/bin/env bash
#
# Photographs ADR-0078's one-click external views and lock-on overlay v2 from a real development
# client in /voidcraftdev scenario sandbox: the Endeavour's viewscreen console with every key pressed,
# its full view, the main viewscreen in the AFT and CHASE views, the Captain's Viewer page, and
# Tactical's View while a lock is made. It also logs the viewer keys' label widths in the client's own
# font (AUDIT), the main viewscreen's header against its Tactical badge (AUDIT strip), Tactical's View
# keys against its read-out (AUDIT view), and frame-time percentiles per view (frames), into audit.txt
# and frames.txt.
#
# Evidence tooling, not a gate. It copies ViewerTour.java.txt into the client source tree,
# adds its register() call to the client bootstrap, runs `./gradlew runClient` (under xvfb-run, and
# so software rendering, when there is no display), waits for the harness to report DONE, copies the
# PNGs it named into the output directory, and then puts both source files back exactly as they
# were, whatever happened. README.md says what the frames prove and what they do not.
#
# Usage: capture.sh [output-dir]
# Exit:  0 only when the harness reported DONE and every PNG it named exists and is non-empty.

set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/issue-286-viewscreen}"
log="${out}/client.log"
timeout_seconds="${VIEWER_TOUR_TIMEOUT:-2400}"
here="${root}/verification/issue-286-viewscreen"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/viewscreen/ViewerTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
# Not the first line: a JAVA_TOOL_OPTIONS in the environment prints its own line ahead of the version.
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || {
    echo "FAIL: run under Java 17, CI's toolchain (found: ${java_major:-no java}). Set JAVA_HOME." >&2
    exit 1
}

mkdir -p "${out}"
rm -f "${log}"
bootstrap_backup="$(mktemp)"
cp "${bootstrap}" "${bootstrap_backup}"
launcher_pid=""
process_group=""

restore() {
    if [ -n "${process_group}" ]; then
        kill -TERM "-${process_group}" 2>/dev/null
        sleep 5
        kill -KILL "-${process_group}" 2>/dev/null
    fi
    rm -f "${harness}"
    cp "${bootstrap_backup}" "${bootstrap}"
    rm -f "${bootstrap_backup}"
}
trap restore EXIT

cp "${here}/ViewerTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor,
    "        dev.voidcraft.adapter.fabric.client.viewscreen.ViewerTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/viewer-tour run/screenshots
mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
tutorialStep:none
pauseOnLostFocus:false
guiScale:2
renderDistance:10
narrator:0
OPTIONS

launcher=(./gradlew runClient -Dvoidcraft.tactical.layout=classic --no-daemon --console=plain -Dvoidcraft.devCommands=true)
if [ -z "${DISPLAY:-}" ] && command -v xvfb-run >/dev/null 2>&1; then
    echo "==> no DISPLAY: falling back to xvfb-run and software rendering"
    launcher=(xvfb-run -a --server-args="-screen 0 1280x720x24" "${launcher[@]}")
fi

echo "==> launching the development client with the sandbox tour harness installed"
setsid "${launcher[@]}" > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "VIEWERTOUR (DONE|FAILED)" "${log}" 2>/dev/null; do
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        echo "FAIL: the client exited before the harness finished" >&2
        tail -40 "${log}" >&2
        exit 1
    fi
    if (( SECONDS > deadline )); then
        echo "FAIL: timed out after ${timeout_seconds}s" >&2
        tail -40 "${log}" >&2
        exit 1
    fi
    sleep 5
done

if grep -q "VIEWERTOUR FAILED" "${log}"; then
    echo "FAIL: the harness reported a failure" >&2
    grep "VIEWERTOUR" "${log}" >&2
    exit 1
fi

grep -E "VIEWERTOUR" "${log}" | sed 's/^.*VIEWERTOUR/VIEWERTOUR/' > "${out}/shots.txt"
grep -E "VIEWERTOUR AUDIT" "${out}/shots.txt" > "${out}/audit.txt" || true
grep -E "VIEWERTOUR (frames|passes)" "${out}/shots.txt" > "${out}/frames.txt" || true
shots="$(grep -c "VIEWERTOUR shot " "${out}/shots.txt")"
[ "${shots}" -gt 0 ] || {
    echo "FAIL: the harness reported DONE without taking a shot" >&2
    exit 1
}

# Screenshot.grab writes asynchronously; give the last one a moment.
sleep 3
missing=0
while read -r name; do
    source_png="run/screenshots/${name}.png"
    if [ -s "${source_png}" ]; then
        cp "${source_png}" "${out}/${name}.png"
    else
        echo "FAIL: ${source_png} is missing or empty" >&2
        missing=1
    fi
done < <(sed -n 's/^VIEWERTOUR shot \([^ ]*\).*/\1/p' "${out}/shots.txt")

[ "${missing}" -eq 0 ] || exit 1
echo "ok   ${shots} screenshots in ${out}"
