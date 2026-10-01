#!/usr/bin/env bash
#
# Live evidence for /voidcraftdev ship spawn from a real development client with its integrated
# server, filmed: scenario sandbox (the Endeavour and its drone) is started and left running; an
# Endeavour and a target drone are spawned beside it with ship spawn; ship spawned, scenario status and
# ship list are read; the four ships are photographed; ship despawn takes the spawned Endeavour away;
# and status is read again.
#
# Copies SpawnTour.java.txt into the client source tree for one run and takes it out again, as the
# other tours do. Asserts from the server's own chat replies, which the harness logs as
# SPAWNTOUR reply lines. README.md lists every check.
#
# Usage: verification/ship-spawn/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
#   SHIP_SPAWN_TIMEOUT  seconds before the run is abandoned (default 1800)
#   SHIP_SPAWN_DISPLAY  the Xvfb display (default :97)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/ship-spawn}"
log="${out}/client.log"
timeout_seconds="${SHIP_SPAWN_TIMEOUT:-1800}"
display_number="${SHIP_SPAWN_DISPLAY:-:97}"
here="${root}/verification/ship-spawn"
vs_config="run/config/valkyrienskies/vs-core-server.toml"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/SpawnTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/ship-spawn.mp4" "${out}/tour.txt"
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

cp "${here}/SpawnTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.bridge.SpawnTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

# Valkyrien Skies sends a ship to a client only within this distance of the player (128 m by default);
# the overview stands back far enough to see all four ships.
mkdir -p "$(dirname "${vs_config}")"
if [ -f "${vs_config}" ]; then
    cp "${vs_config}" "${backup_dir}/vs-config"
    if grep -q '^shipLoadDistance' "${vs_config}"; then
        sed -i 's/^shipLoadDistance = .*/shipLoadDistance = 320.0/; s/^shipUnloadDistance = .*/shipUnloadDistance = 360.0/' \
            "${vs_config}"
    else
        printf 'shipLoadDistance = 320.0\nshipUnloadDistance = 360.0\n' >> "${vs_config}"
    fi
else
    : > "${backup_dir}/vs-config-absent"
    printf 'shipLoadDistance = 320.0\nshipUnloadDistance = 360.0\n' > "${vs_config}"
fi

rm -rf run/saves/ship-spawn run/screenshots
mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:10
narrator:0
tutorialStep:none
OPTIONS

Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2
export DISPLAY="${display_number}"

echo "==> launching the development client with the ship spawn tour installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "SPAWNTOUR (DONE|FAILED) " "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "SPAWNTOUR command /voidcraftdev scenario sandbox" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/ship-spawn.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/ship-spawn.mp4"
    fi
    sleep 2
done
sleep 4
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

grep -E "SPAWNTOUR" "${log}" | sed 's/^.*SPAWNTOUR/SPAWNTOUR/' > "${out}/tour.txt"
for name in $(sed -n 's/^SPAWNTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done

python3 - "${out}" "${finished}" <<'PY'
import os, re, sys
out, finished = sys.argv[1], sys.argv[2] == "1"
tour = open(os.path.join(out, "tour.txt")).read()
replies = [l[len("SPAWNTOUR reply: "):] for l in tour.splitlines() if l.startswith("SPAWNTOUR reply: ")]
text = "\n".join(replies)
results = []

def check(name, ok, detail=""):
    results.append(ok)
    print(("ok   " if ok else "FAIL ") + name + (": " + detail if detail else ""))

check("the harness finished", finished and "SPAWNTOUR DONE" in tour, "" if finished else "no DONE line")
sandbox = re.search(r"\[SANDBOX\] Endeavour is yours", text)
check("scenario sandbox built her Endeavour and handed it over", bool(sandbox))
spawned = re.search(r"\[SPAWN\] Endeavour spawned as ship#(\d+) at cell\((-?\d+), (-?\d+), (-?\d+)\): (\d+) components", text)
check("ship spawn endeavour built an Endeavour while the scenario ran", bool(spawned),
      spawned.group(0) if spawned else "no spawn beat")
drone = re.search(r"\[SPAWN\] Target Drone spawned as ship#(\d+) at cell\((-?\d+), (-?\d+), (-?\d+)\)", text)
check("ship spawn drone built a drone", bool(drone), drone.group(0) if drone else "no spawn beat")
if spawned:
    check("the spawned Endeavour has her components discovered", int(spawned.group(5)) >= 100, spawned.group(5))
listing = [l for l in replies if re.match(r"^\d+  (Endeavour|Target Drone)  ship#\d+  ", l)]
before = [l for l in listing if l.startswith("1  ")]
check("ship spawned listed the Endeavour as built", any("built" in l for l in before), "; ".join(listing))
check("ship spawned listed the drone as built", any(l.startswith("2  Target Drone") and "built" in l for l in listing))
statuses = [l for l in replies if l.startswith("Scenario SANDBOX")]
check("scenario status read twice, RUNNING both times", len(statuses) >= 2 and all(": RUNNING" in l for l in statuses),
      "; ".join(statuses))
ships_lines = [l for l in replies if l.startswith("Ships: ")]
spawned_ids = {g.group(1) for g in [spawned, drone] if g}
scenario_ids = [set(re.findall(r"ship#(\d+)", l)) for l in ships_lines]
check("the scenario's ships are its own two, both times, and not the spawned ones", len(ships_lines) >= 2
      and all(len(ids) == 2 and not ids & spawned_ids for ids in scenario_ids)
      and len({frozenset(ids) for ids in scenario_ids}) == 1, "; ".join(ships_lines))
despawn = [l for l in replies if "spawned ship 1 (Endeavour) despawned; everything its build held was given back" in l]
check("ship despawn 1 took the Endeavour away and gave back what it held", bool(despawn))
after = replies[replies.index(despawn[0]) + 1:] if despawn else []
after_listing = [l for l in after if re.match(r"^\d+  (Endeavour|Target Drone)  ship#\d+  ", l)]
check("afterwards only the drone is listed", len(after_listing) == 1 and after_listing[0].startswith("2  Target Drone"),
      "; ".join(after_listing))
shots = re.findall(r"^SPAWNTOUR shot (\S+)", tour, re.M)
present = [s for s in shots if os.path.exists(os.path.join(out, s + ".png")) and os.path.getsize(os.path.join(out, s + ".png")) > 0]
check("four frames were taken and copied", len(shots) == 4 and len(present) == 4, ", ".join(present))
video = os.path.join(out, "ship-spawn.mp4")
check("the run was filmed", os.path.exists(video) and os.path.getsize(video) > 100_000,
      str(os.path.getsize(video)) + " bytes" if os.path.exists(video) else "no video")
print(f"{sum(results)}/{len(results)} checks passed")
sys.exit(0 if all(results) else 1)
PY
