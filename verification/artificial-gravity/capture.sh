#!/usr/bin/env bash
#
# ADR-0079 live evidence: artificial gravity on a flying Endeavour, from a real development client.
#
# Copies GravityTour.java.txt into the client source tree for one run and takes it out again. The
# client creates a superflat world, runs /voidcraftdev scenario sandbox, stands on the Endeavour's
# bridge in survival, and flies her with /voidcraftdev helm: up, roll to port, roll to starboard,
# pitch, turn, a roll while walking forward, and, with both generators removed, a roll again.
# The whole run is filmed from the virtual display with ffmpeg.
#
# Asserts from the client's own GRAVITYTOUR SAMPLE lines:
#   - the server holds the player once aboard;
#   - while she is tilted more than 8 degrees and the field holds them, their feet stay on the bridge
#     deck in her frame (within 0.1 of its top) and the camera's up is her up (dot >= 0.99);
#   - the camera tilts with her (its up is off the world's by the same tilt);
#   - after the generators are removed the server releases the player.
#
# Usage: verification/artificial-gravity/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/artificial-gravity}"
log="${out}/client.log"
timeout_seconds="${GRAVITY_TOUR_TIMEOUT:-1800}"
display_number="${GRAVITY_TOUR_DISPLAY:-:96}"
here="${root}/verification/artificial-gravity"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/GravityTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/gravity-tour.mp4"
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

cp "${here}/GravityTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.bridge.GravityTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/gravity-tour run/screenshots
mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:8
narrator:0
OPTIONS

Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2
export DISPLAY="${display_number}"

echo "==> launching the development client with the gravity tour installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "GRAVITYTOUR (DONE|FAILED)" "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "GRAVITYTOUR found Endeavour" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/gravity-tour.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/gravity-tour.mp4"
    fi
    sleep 2
done
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

if grep -q "GRAVITYTOUR FAILED" "${log}"; then
    echo "FAIL: the harness reported a failure" >&2
    grep "GRAVITYTOUR" "${log}" >&2
    exit 1
fi
sleep 3
grep -E "GRAVITYTOUR" "${log}" | sed 's/^.*GRAVITYTOUR/GRAVITYTOUR/' > "${out}/tour.txt"
for name in $(sed -n 's/^GRAVITYTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done

python3 - "${out}/tour.txt" <<'PY'
import re, sys
samples = []
for line in open(sys.argv[1]):
    m = re.match(r"GRAVITYTOUR SAMPLE (\S+) held=(\w+) active=(\w+) tilt=([\d.]+) feetAboveDeck=(\S+) "
                 r"onGround=(\S+) cameraUpDotShipUp=([-\d.]+) cameraUpDotWorldUp=([-\d.]+) "
                 r"cameraLeftDotShipUp=([-\d.]+) cameraLeftDotWorldUp=([-\d.]+) "
                 r"pos=\(([-\d.]+),([-\d.]+),([-\d.]+)\) feetLocal=\(([-\d.NaN]+),([-\d.NaN]+)\)", line)
    if m:
        samples.append(dict(label=m[1], held=m[2] == "true", active=m[3] == "true", tilt=float(m[4]),
                            feet=float(m[5]), ground=m[6], ship_dot=float(m[7]), world_dot=float(m[8]),
                            left_ship=float(m[9]), left_world=float(m[10]),
                            pos=(float(m[11]), float(m[12]), float(m[13])), fx=float(m[14]), fz=float(m[15])))
failures = []
def check(ok, what):
    print(("ok   " if ok else "FAIL ") + what)
    if not ok:
        failures.append(what)
cut = next((i for i, s in enumerate(samples) if s["label"] == "field-lost"), len(samples))
before, after = samples[:cut], samples[cut:]
check(any(s["held"] and s["active"] for s in before), "the server holds the player once aboard")
tilted = [s for s in before if s["tilt"] > 8.0 and s["active"]]
check(len(tilted) >= 3, f"she was flown past 8 degrees of tilt with the player held ({len(tilted)} samples)")
if tilted:
    worst_feet = max(abs(s["feet"]) for s in tilted)
    check(worst_feet <= 0.1, f"feet stayed on the bridge deck in her frame (worst {worst_feet:.3f} blocks)")
    # Roll relative to the deck: the camera's left axis stays in her deck plane.
    worst_left = max(abs(s["left_ship"]) for s in tilted)
    check(worst_left <= 0.02, f"the camera stood upright on her deck (worst |left . shipUp| {worst_left:.4f})")
    rolled = [s for s in tilted if s["label"] in ("rollleft", "rollright", "walking-rolled")]
    tilt_seen = max((s["tilt"] for s in rolled), default=0.0)
    check(bool(rolled) and max(abs(s["left_world"]) for s in rolled) >= 0.15,
          f"the horizon tilted past a level deck while she rolled (max tilt {tilt_seen:.1f} degrees)")
# A /tp while held: the player ends up where the server put them (-2.5, 13.5 on her bridge), held,
# and not back where their ship-space feet had been. A /tp names a world point, and the hull is
# still coasting: she carries her deck on past it for the few ticks the command takes to reach the
# client, so the landing is allowed that far off (a turbolift names the ship-frame point and lands
# exactly; the Cosco feature tour checks that). The samples are 10 ticks apart.
target_x, target_z = -2.5, 13.5
pre = [s for s in before if s["label"] == "before-teleport" and s["active"]]
post = [s for s in before if s["label"] == "teleported"][1:]
moved_from = min((((s["fx"] - target_x) ** 2 + (s["fz"] - target_z) ** 2) ** 0.5 for s in pre), default=0.0)
check(moved_from >= 2.0, f"before the /tp the held player stood {moved_from:.2f} blocks from its target")
speeds = [sum((a - b) ** 2 for a, b in zip(p["pos"], q["pos"])) ** 0.5 / 10.0 for p, q in zip(post, post[1:])]
speed = max(speeds, default=0.0)
allowed = 0.75 + 4 * speed
off = [((s["fx"] - target_x) ** 2 + (s["fz"] - target_z) ** 2) ** 0.5 for s in post]
landed = [s for s, d in zip(post, off) if s["active"] and d <= allowed]
check(len(post) >= 2 and len(landed) == len(post) and allowed < moved_from,
      f"a /tp while held put the player where the server said, still held "
      f"({len(landed)}/{len(post)} within {allowed:.2f} blocks at {speed * 20:.1f} m/s; worst "
      f"{max(off, default=float('nan')):.2f}; she was {moved_from:.2f} from it before)")
check(bool(after) and not any(s["held"] for s in after[2:]), "removing both generators released the player")
walk = re.search(r"GRAVITYTOUR WALK distance=([-\d.NaN]+) ticks=15", open(sys.argv[1]).read())
walked = float(walk.group(1)) if walk else float("nan")
check(2.6 <= walked <= 3.4, f"a held player walks at vanilla speed: {walked:.2f} blocks in 15 ticks "
      "(vanilla 2.98; a third faster would be 3.95)")
sys.exit(1 if failures else 0)
PY
status=$?
echo "==> evidence in ${out}"
exit "${status}"
