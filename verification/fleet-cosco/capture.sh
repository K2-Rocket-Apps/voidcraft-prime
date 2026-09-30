#!/usr/bin/env bash
#
# Live evidence for `scenario fleet ship cosco 3` from a real development client with its integrated
# server, filmed: the USS Cosco is built as the sandbox builds her, three corvettes are laid on her, the
# player is put at her main bridge's Tactical console and the fleet stages; the harness photographs her
# bridge, the corvette on her bow and the fleet from above, says `scenario fleet start`, and photographs
# the same while the corvettes fire.
#
# Copies FleetCoscoTour.java.txt into the client source tree for one run and takes it out again, raises
# Valkyrien Skies' ship load distances for the run and puts the config back, and gives the client JVM
# the heap she needs. Asserts from the server's own chat replies (FLEETTOUR reply lines).
#
# Usage: verification/fleet-cosco/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
#   FLEET_COSCO_TIMEOUT  seconds before the run is abandoned (default 3000)
#   FLEET_COSCO_HEAP     the client JVM's -Xmx (default 7G)
#   FLEET_COSCO_DISPLAY  the Xvfb display (default :98)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/fleet-cosco}"
log="${out}/client.log"
timeout_seconds="${FLEET_COSCO_TIMEOUT:-3000}"
heap="${FLEET_COSCO_HEAP:-7G}"
display_number="${FLEET_COSCO_DISPLAY:-:98}"
here="${root}/verification/fleet-cosco"
vs_config="run/config/valkyrienskies/vs-core-server.toml"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/FleetCoscoTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/fleet-cosco.mp4" "${out}/tour.txt"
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

cp "${here}/FleetCoscoTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.bridge.FleetCoscoTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

# Valkyrien Skies sends a ship to a client only within these distances of the player; she is 523 m
# long and the overhead camera stands well off her.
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

rm -rf run/saves/fleet-cosco run/screenshots
mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:24
simulationDistance:8
renderClouds:"false"
narrator:0
tutorialStep:none
OPTIONS

Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2
export DISPLAY="${display_number}"

echo "==> launching the development client (-Xmx${heap}) with the Cosco fleet tour installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    "-Dvoidcraft.runHeap=${heap}" > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "FLEETTOUR (DONE|FAILED)" "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "FLEETTOUR command /voidcraftdev scenario fleet" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/fleet-cosco.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/fleet-cosco.mp4"
    fi
    sleep 2
done
sleep 4
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

grep -E "FLEETTOUR" "${log}" | sed 's/^.*FLEETTOUR/FLEETTOUR/' > "${out}/tour.txt"
for name in $(sed -n 's/^FLEETTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done

python3 - "${out}" "${finished}" <<'PY'
import os, re, sys
out, finished = sys.argv[1], sys.argv[2] == "1"
tour = open(os.path.join(out, "tour.txt")).read()
replies = [l[len("FLEETTOUR reply: "):] for l in tour.splitlines() if l.startswith("FLEETTOUR reply: ")]
text = "\n".join(replies)
results = []

def check(name, ok, detail=""):
    results.append(ok)
    print(("ok   " if ok else "FAIL ") + name + (": " + detail if detail else ""))

check("the harness finished", finished and "FLEETTOUR DONE" in tour)
check("the fleet was started with the USS Cosco as the player's ship", "Your ship: USS Cosco" in text)
built = re.search(r"\[FLEET ACTION\] USS Cosco built: .*", text)
check("she was built", bool(built), built.group(0)[:160] if built else "")
check("her buses were split", "bus A and bus B run apart" in text)
for n, where in ((1, "dead ahead"), (2, "off her starboard bow"), (3, "off her port beam")):
    check(f"corvette {n} took its station {where}", f"Corvette {n} on station {where}" in text)
check("the briefing names her corvettes", "3 corvettes stand round the USS Cosco" in text)
check("the player was put at her main bridge's Tactical console",
      "you are on her main bridge at her Tactical console" in text)
ships = re.search(r"^FLEETTOUR ships (\d+)", tour, re.M)
check("the client sees her and her three corvettes", bool(ships) and int(ships.group(1)) >= 4,
      ships.group(1) if ships else "no ship list")
check("nothing fired while staged, then the start opened fire", "OPEN FIRE: 3 corvettes engage the USS Cosco" in text)
shield_lines = [l for l in replies if l.strip().startswith("USS Cosco shields:")]
def below_full(line):
    return any(int(p) < 100 for p in re.findall(r"\((\d+)%\)", line))
check("before the start her shields were full", bool(shield_lines) and not below_full(shield_lines[0]),
      shield_lines[0].strip() if shield_lines else "no status")
# A capital emitter recharges between two status reads, so the tally of hits is what shows them.
hits = [int(h) for l in shield_lines[1:] for h in re.findall(r"(\d+) hits taken", l)]
check("under fire her shields took hits", bool(hits) and max(hits) > 0,
      shield_lines[-1].strip() if shield_lines else "")
states = [l for l in replies if l.startswith("State: ")]
check("the fleet reported ACTIVE after the start", any("ACTIVE" in l for l in states), "; ".join(states))
shots = re.findall(r"^FLEETTOUR shot (\S+)", tour, re.M)
present = [s for s in shots if os.path.exists(os.path.join(out, s + ".png"))
           and os.path.getsize(os.path.join(out, s + ".png")) > 0]
check("six frames were taken and copied", len(shots) == 6 and len(present) == 6, ", ".join(present))
video = os.path.join(out, "fleet-cosco.mp4")
check("the run was filmed", os.path.exists(video) and os.path.getsize(video) > 100_000,
      str(os.path.getsize(video)) + " bytes" if os.path.exists(video) else "no video")
print(f"{sum(results)}/{len(results)} checks passed")
sys.exit(0 if all(results) else 1)
PY
