#!/usr/bin/env bash
#
# Live evidence for the Conn seat and its hologram rig (ADR-0124 to ADR-0126), from a real development client
# with its integrated server, filmed. The harness types /voidcraftdev scenario solo, photographs the Halcyon,
# walks into her cockpit, right-clicks her Conn seat, photographs the rig's boot and the lit rig ahead, left,
# right and down, changes focus, designates and fires from the seat's keys, waits for the drone's fire, cuts
# her reactors out, and holds Shift to stand up.
#
# Copies SeatTour.java.txt into the client source tree for one run and takes it out again, as the other
# tours do. Decides each check from the client's own log (SEATTOUR lines) and from the frames. README.md
# lists them.
#
# Usage: verification/command-seat/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg, python3 with Pillow)
#   SEAT_TOUR_TIMEOUT  seconds before the run is abandoned (default 1800)
#   SEAT_TOUR_DISPLAY  the Xvfb display (default :92)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/command-seat}"
log="${out}/client.log"
timeout_seconds="${SEAT_TOUR_TIMEOUT:-1800}"
display_number="${SEAT_TOUR_DISPLAY:-:92}"
here="${root}/verification/command-seat"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/seat/SeatTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/command-seat.mp4" "${out}/tour.txt"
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
}
trap restore EXIT

cp "${here}/SeatTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.seat.SeatTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/seat-tour run/screenshots
mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:8
narrator:0
tutorialStep:none
OPTIONS

Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2
export DISPLAY="${display_number}"

echo "==> launching the development client with the seat tour installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true -Dvoidcraft.bridgeDiagnostics=true \
    > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "SEATTOUR (DONE|FAILED) " "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "SEATTOUR found the Halcyon" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/command-seat.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/command-seat.mp4"
    fi
    sleep 2
done
sleep 4
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

grep -E "SEATTOUR" "${log}" | sed 's/^.*SEATTOUR/SEATTOUR/' > "${out}/tour.txt"
for name in $(sed -n 's/^SEATTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done

python3 - "${out}" "${finished}" <<'PY'
import os, re, sys
from PIL import Image
out, finished = sys.argv[1], sys.argv[2] == "1"
tour = open(os.path.join(out, "tour.txt")).read()
results = []

def check(name, ok, detail=""):
    results.append(ok)
    print(("ok   " if ok else "FAIL ") + name + (": " + detail if detail else ""))

def glow(name):
    """Pixels of hologram light in a frame: bright, blue-green and much bluer than red."""
    path = os.path.join(out, name + ".png")
    if not os.path.exists(path):
        return -1
    image = Image.open(path).convert("RGB")
    count = 0
    for r, g, b in image.getdata():
        if b > 170 and g > 150 and b - r > 60:
            count += 1
    return count

check("the harness finished", finished and "SEATTOUR DONE" in tour, "" if finished else "no DONE line")
check("scenario solo built the Halcyon and the client found her", "SEATTOUR found the Halcyon" in tour)
seated = re.search(r"SEATTOUR seated=(\w+) vehicle=(\S+) yaw=(\S+) seatYaw=(\S+)", tour)
check("right-clicking the Conn seat sat the player on a Voidcraft seat",
      bool(seated) and seated.group(1) == "true" and "seat" in seated.group(2), seated.group(0) if seated else "")
check("sitting turned the pilot to face over the chair's front", bool(seated)
      and abs(((float(seated.group(3)) - float(seated.group(4)) + 180) % 360) - 180) < 1.0,
      seated.group(0) if seated else "")
lit = re.search(r"SEATTOUR seated=true lit=(\w+) status=(\w+)", tour)
check("the server sent the seat's status and the rig lit", bool(lit) and lit.group(1) == "true"
      and lit.group(2) == "true", lit.group(0) if lit else "")
before = glow("03-the-conn-seat")
ahead = glow("08-lit-ahead")
check("the lit rig adds hologram light to the view", before >= 0 and ahead > before + 2000,
      f"{before} -> {ahead} glowing pixels")
boot = [glow(n) for n in ("04-boot-a", "05-boot-b", "06-boot-c", "07-boot-d")]
check("the boot brightens as it runs", boot[0] >= 0 and boot[-1] > boot[0], str(boot))
for name in ("09-left-glass", "10-right-glass", "11-dash-globe"):
    value = glow(name)
    check(name + " shows hologram light", value > before + 500, f"{value} vs {before} before sitting")
flown = re.search(r"SEATTOUR flight moved=([0-9.]+) metres", tour)
check("holding W at the seat flew her on the seat channel", bool(flown) and float(flown.group(1)) > 1.0,
      flown.group(0) if flown else "")
released = re.search(r"SEATTOUR released lease=(\w+) seated=(\w+)", tour)
check("holding Backspace released control and left the player seated",
      bool(released) and released.group(1) == "false" and released.group(2) == "true",
      released.group(0) if released else "")
retaken = re.search(r"SEATTOUR retaken lease=(\w+)", tour)
check("a tap of Backspace took control back", bool(retaken) and retaken.group(1) == "true",
      retaken.group(0) if retaken else "")
check("the drone opened fire once the Conn was held", "the drone opens fire" in tour)
designation = re.search(r"SEATTOUR designation held=(\w+)", tour)
check("the seat's own keys designated a contact", bool(designation) and designation.group(1) == "true",
      designation.group(0) if designation else "")
fired = re.search(r"SEATTOUR fire result (.+)", tour)
salvo = re.search(r"salvo fired=(\d+)", fired.group(1)) if fired else None
check("the seat's fire key fired her bank, answered on the fire-result channel",
      bool(salvo) and int(salvo.group(1)) > 0, fired.group(0) if fired else "")
stood = re.search(r"SEATTOUR stood after holding Shift (\d+) ticks", tour)
check("holding Shift stood the player up within a second, with the ship blacked out",
      bool(stood) and int(stood.group(1)) <= 20, stood.group(0) if stood else "never stood")
after = re.search(r"SEATTOUR after stand: seated=(\w+)", tour)
check("the player is no longer seated", bool(after) and after.group(1) == "false")
gone = re.search(r"SEATTOUR rig visible=(\w+) lit=(\w+)", tour)
check("the rig shut down after standing", bool(gone) and gone.group(1) == "false", gone.group(0) if gone else "")
shots = re.findall(r"^SEATTOUR shot (\S+)", tour, re.M)
present = [s for s in shots if os.path.exists(os.path.join(out, s + ".png"))]
check("every frame was taken and copied", len(shots) > 0 and len(present) == len(shots), f"{len(present)}/{len(shots)}")
video = os.path.join(out, "command-seat.mp4")
check("the run was filmed", os.path.exists(video) and os.path.getsize(video) > 100_000,
      str(os.path.getsize(video)) + " bytes" if os.path.exists(video) else "no video")
print(f"{sum(results)}/{len(results)} checks passed")
sys.exit(0 if all(results) else 1)
PY
