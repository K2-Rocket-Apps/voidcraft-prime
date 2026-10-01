#!/usr/bin/env bash
#
# Live evidence for ADR-0094's combat HUD cleanup, from a real development client with its integrated
# server, filmed at the owner's screen: 1920x1080 at GUI scale 4, in `scenario fleet ship endeavour 3`
# under fire, the player at her Tactical console with a corvette designated, then stepped back from it.
# Photographs the HUD in COMPACT, FULL and OFF, cycled with the H key, and COMPACT at GUI scale 2, and
# checks from the client log that alerts reach the server log but not the player's chat.
#
# Usage: verification/hud-cleanup/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
#   HUD_CLEANUP_TIMEOUT  seconds before the run is abandoned (default 3600)
#   HUD_CLEANUP_HEAP     the client JVM's -Xmx (default 4G)
#   HUD_CLEANUP_DISPLAY  the Xvfb display (default :97)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/hud-cleanup}"
log="${out}/client.log"
timeout_seconds="${HUD_CLEANUP_TIMEOUT:-3600}"
heap="${HUD_CLEANUP_HEAP:-4G}"
display_number="${HUD_CLEANUP_DISPLAY:-:97}"
here="${root}/verification/hud-cleanup"
vs_config="run/config/valkyrienskies/vs-core-server.toml"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/HudTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/hud-cleanup.mp4" "${out}/tour.txt"
backup_dir="$(mktemp -d)"
bootstrap_backup="$(mktemp)"
cp "${bootstrap}" "${bootstrap_backup}"
launcher_pid=""
process_group=""
xvfb_pid=""
ffmpeg_pid=""

restore() {
    [ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3
    if [ -n "${process_group}" ]; then
        kill -TERM "-${process_group}" 2>/dev/null
        sleep 5
        kill -KILL "-${process_group}" 2>/dev/null
    fi
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null
    rm -f "${harness}"
    cp "${bootstrap_backup}" "${bootstrap}"
    rm -f "${bootstrap_backup}"
    if [ -f "${backup_dir}/vs-config" ]; then
        cp "${backup_dir}/vs-config" "${vs_config}"
    elif [ -f "${backup_dir}/vs-config-absent" ]; then
        rm -f "${vs_config}"
    fi
    rm -rf "${backup_dir}"
}
trap restore EXIT

cp "${here}/HudTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.bridge.HudTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

# Valkyrien Skies sends a ship to a client only within these distances of the player; she is 523 m long
# and the cameras stand well off her.
mkdir -p "$(dirname "${vs_config}")"
if [ -f "${vs_config}" ]; then
    cp "${vs_config}" "${backup_dir}/vs-config"
    if grep -q '^shipLoadDistance' "${vs_config}"; then
        sed -i 's/^shipLoadDistance = .*/shipLoadDistance = 640.0/; s/^shipUnloadDistance = .*/shipUnloadDistance = 720.0/' \
            "${vs_config}"
    else
        printf 'shipLoadDistance = 640.0\nshipUnloadDistance = 720.0\n' >> "${vs_config}"
    fi
else
    : > "${backup_dir}/vs-config-absent"
    printf 'shipLoadDistance = 640.0\nshipUnloadDistance = 720.0\n' > "${vs_config}"
fi

rm -rf run/saves/hud-cleanup run/screenshots
mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:4
renderDistance:24
simulationDistance:8
renderClouds:"false"
narrator:0
tutorialStep:none
OPTIONS

Xvfb "${display_number}" -screen 0 1920x1080x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2
export DISPLAY="${display_number}"

echo "==> launching the development client (-Xmx${heap}) with the hud-cleanup tour installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true "-Dvoidcraft.runHeap=${heap}" > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "HUDTOUR (DONE|FAILED)" "${log}" 2>/dev/null; do
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        echo "FAIL: the client exited before the harness finished" >&2
        tail -40 "${log}" >&2
        finished=0
        break
    fi
    if (( SECONDS > deadline )); then
        echo "FAIL: timed out after ${timeout_seconds}s" >&2
        tail -40 "${log}" >&2
        finished=0
        break
    fi
    if [ "${recording}" -eq 0 ] && grep -q "HUDTOUR beat staged" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1920x1080 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/hud-cleanup.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/hud-cleanup.mp4"
    fi
    sleep 2
done
sleep 4
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

grep -a -E "HUDTOUR|\[CHAT\]|\(voidcraft-scenario\)" "${log}" \
    | sed -E 's/^.*(HUDTOUR)/\1/; s/^.*\(voidcraft\/fire-result\) //' > "${out}/tour.txt"
for name in $(sed -n 's/^HUDTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done

python3 - "${out}" "${finished}" "${log}" <<'PY'
import os, re, sys
out, finished, log = sys.argv[1], sys.argv[2] == "1", sys.argv[3]
lines = open(os.path.join(out, "tour.txt"), errors="replace").read().splitlines()
results = []

def check(name, ok, detail=""):
    results.append(ok)
    print(("ok   " if ok else "FAIL ") + name + (": " + detail if detail else ""))

check("the harness finished", finished and any("HUDTOUR DONE" in l for l in lines))
check("the fleet was staged and started", any("OPEN FIRE:" in l for l in lines))
held = [int(m.group(1)) for l in lines for m in [re.search(r"HUDTOUR CONTACTS held=(\d+) guiScale=4", l)] if m]
check("her Tactical seat held three or more contacts at GUI scale 4", bool(held) and max(held) >= 3, str(held[-1:]))
densities = [re.search(r"HUDTOUR DENSITY (\w+) guiScale=(\S+)", l).groups() for l in lines
             if re.search(r"HUDTOUR DENSITY", l)]
check("the HUD started COMPACT and H cycled it to FULL, then OFF, then COMPACT",
      [d for d, _ in densities[:4]] == ["COMPACT", "FULL", "OFF", "COMPACT"], str(densities))
check("the last two frames were at GUI scale 2", [s for _, s in densities[3:5]] == ["2.0", "2.0"], str(densities))
chat_alerts = [l for l in lines if ("[CHAT]" in l or "HUDTOUR reply overlay=false" in l) and " alert: " in l]
server_alerts = [l for l in lines if "(voidcraft-scenario)" in l and " alert: " in l]
check("alerts were raised on the server", bool(server_alerts), server_alerts[0][-80:] if server_alerts else "")
check("and none reached the player's chat", not chat_alerts, chat_alerts[0][-80:] if chat_alerts else "")
names = ["01-compact-gui4", "02-full-gui4", "03-off-gui4", "04-compact-gui2", "05-compact-under-fire-gui2"]
missing = [n for n in names if not os.path.exists(os.path.join(out, n + ".png"))]
check("every frame was taken and copied", not missing, "missing " + ", ".join(missing) if missing else "5/5")
video = os.path.join(out, "hud-cleanup.mp4")
check("the run was filmed", os.path.exists(video) and os.path.getsize(video) > 100_000,
      str(os.path.getsize(video)) + " bytes" if os.path.exists(video) else "no video")
print(f"{sum(results)}/{len(results)} checks passed")
sys.exit(0 if all(results) else 1)
PY
