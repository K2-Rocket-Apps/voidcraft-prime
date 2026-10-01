#!/usr/bin/env bash
#
# Live evidence for the owner's request of 2026-10-01 (task #55): "fix helm so I can click out and it still
# goes". From a real development client on the Endeavour, the harness lifts her off, drags the Helm's throttle
# slider and clicks its power pips (task #35, ADR-0098), and flies CRUISE, GO TO and FOLLOW, closing the console
# on each and sitting back down.
# Whether she kept going is read from the server's own `inspect helm` and `inspect flight` replies.
#
# Copies HelmCourseTour.java.txt into the client source tree for one run and takes it out again, and films
# the run. See README.md.
#
# Usage: verification/helm-course/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/helm-course}"
log="${out}/client.log"
timeout_seconds="${HELM_TOUR_TIMEOUT:-1800}"
display_number="${HELM_TOUR_DISPLAY:-:94}"
here="${root}/verification/helm-course"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/HelmCourseTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/helm-course.mp4" "${out}/tour.txt"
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

cp "${here}/HelmCourseTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.bridge.HelmCourseTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/helm-course run/screenshots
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

echo "==> launching the development client with the Helm course tour installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "HELMTOUR (DONE|FAILED)" "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "HELMTOUR found Endeavour" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/helm-course.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/helm-course.mp4"
    fi
    sleep 2
done
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""
# Screenshot.grab writes asynchronously; give the last one a moment.
sleep 3
grep -a -E "HELMTOUR" "${log}" | sed -E 's/^.*(HELMTOUR)/\1/' > "${out}/tour.txt"
for name in $(sed -n 's/^HELMTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done

python3 - "${out}" "${finished}" <<'PY'
import os, re, sys
out, finished = sys.argv[1], sys.argv[2] == "1"
tour = open(os.path.join(out, "tour.txt"), errors="replace").read().splitlines()
results = []

def check(name, ok, detail=""):
    results.append(ok)
    print(("ok   " if ok else "FAIL ") + name + (": " + detail if detail else ""))

# Split the server's replies by the beat they followed.
beats, current = {}, "start"
for line in tour:
    m = re.match(r"HELMTOUR beat (\S+)", line)
    if m:
        current = m.group(1)
        beats.setdefault(current, [])
        continue
    m = re.match(r"HELMTOUR reply overlay=\w+: (.*)", line)
    if m:
        beats.setdefault(current, []).append(m.group(1))
    elif line.startswith(("HELMTOUR AUTOPILOT", "HELMTOUR THROTTLE", "HELMTOUR POWER", "HELMTOUR FLIGHTVIEW",
                          "HELMTOUR CENTRE")):
        beats.setdefault(current, []).append(line)

def replies(prefix):
    return [r for name, lines in beats.items() if name.startswith(prefix) for r in lines]

def speeds(lines):
    return [float(m.group(1)) for r in lines for m in [re.match(r"8 kinematicsOf: ([\d.]+) m/s", r)] if m]

def modes(lines):
    return [m.group(1) for r in lines for m in [re.search(r"autopilot=(\w+)(?:/(\w+))?", r)] if m]

def statuses(lines):
    return [m.group(2) for r in lines for m in [re.search(r"autopilot=(\w+)/(\w+)", r)] if m]

def power_words(lines):
    return [m.group(1) for r in lines for m in [re.search(r"power=(E\d S\d W\d)", r)] if m]

def positions(lines):
    out = []
    for r in lines:
        m = re.search(r"^9 .*?\(([-\d.]+), ([-\d.]+), ([-\d.]+)\)", r)
        if m:
            out.append(tuple(float(v) for v in m.groups()))
    return out

check("the harness finished", finished and any(l.startswith("HELMTOUR DONE") for l in tour))
check("the Endeavour was built and found", any("found Endeavour" in l for l in tour))
# The console's own slots are only readable with its menu open, so an AUTOPILOT line with a mode is a seated player.
check("the player sat at the Helm", any(re.match(r"HELMTOUR AUTOPILOT [A-Z]+ status=", l) for l in tour))

# Task #35: the slider.
throttles = [int(m.group(1)) for l in tour for m in [re.match(r"HELMTOUR THROTTLE (\d+)", l)] if m]
check("dragging the throttle slider to the middle set the lever to 50%", 500 in throttles, str(throttles))
check("one scroll over it moved it up 5%", 550 in throttles, str(throttles))

# ADR-0099: the flight view. Its key puts the panel away and the game's camera behind her; the yaw key turns her.
views = [l for l in tour if l.startswith("HELMTOUR FLIGHTVIEW")]
def view_line(beat_name):
    lines = [l for l in replies(beat_name) if l.startswith("HELMTOUR FLIGHTVIEW")]
    return lines[-1] if lines else ""
on_line = view_line("flight-on")
on_match = re.search(r"on=true detached=true cameraFromPlayer=([\d.]+)", on_line)
check("flight view: its key put the panel away and the camera behind her",
      bool(on_match) and float(on_match.group(1)) >= 20.0, on_line)
check("flight view: its key again brought the panel back and the camera home",
      "on=false detached=false" in view_line("flight-off"), view_line("flight-off"))
def headings(lines):
    return [float(m.group(1)) for r in lines for m in [re.search(r"^9 pose: .*? heading (-?[\d.]+)", r)] if m]
before, after = headings(replies("flight-yaw-before")), headings(replies("flight-yaw-after"))
turned = abs(((after[-1] - before[-1]) + 180) % 360 - 180) if before and after else 0.0
check("flight view: holding the yaw key turned her", turned >= 5.0,
      f"heading {before[-1] if before else '?'} -> {after[-1] if after else '?'} ({turned:.1f} deg)")
# Each CENTRE line is logged just before its FLIGHTVIEW line; only the frames with the view up must show her.
centres = []
for index, line in enumerate(tour[:-1]):
    m = re.match(r"HELMTOUR CENTRE notSky=([\d.]+)", line)
    if m and tour[index + 1].startswith("HELMTOUR FLIGHTVIEW on=true"):
        centres.append(float(m.group(1)))
check("flight view: she is in the middle of every flight-view frame, not empty sky",
      len(centres) >= 4 and min(centres) > 0.05, ", ".join(f"{c:.3f}" for c in centres))
check("flight view: every photograph was taken with the camera behind her",
      sum(1 for l in views if re.search(r"on=true detached=true cameraFromPlayer=([2-9]\d|\d{3,})", l)) >= 4,
      str(len(views)) + " flight-view lines")

# ADR-0098: the pips, as the console's own slot and the server's inspect flight line 1a read them.
for beat_name, wanted in (("power-engines", "E6 S3 W3"), ("power-shields", "E2 S8 W2"), ("power-balance", "E4 S4 W4")):
    lines = replies(beat_name)
    console = [l.replace("HELMTOUR POWER ", "") for l in lines if l.startswith("HELMTOUR POWER")]
    server = power_words(lines)
    check(f"{beat_name}: the pips set {wanted}", wanted in console and wanted in server,
          "console " + ", ".join(console) + " | server " + ", ".join(server))

hover = replies("hover")
check("she lifted off and held in the air", bool(speeds(hover)), "; ".join(r for r in hover if r.startswith("1a nav")))

for course, wanted in (("cruise", "CRUISE"), ("goto", "GOTO"), ("follow", "FOLLOW")):
    out_lines = replies(course + "-out-")
    out_modes = modes(out_lines)
    out_speeds = speeds(out_lines)
    kept = [r for r in out_lines if "helm course kept since" in r]
    check(f"{course}: clicking out left the course flying ({wanted})",
          bool(out_modes) and all(m == wanted for m in out_modes), ", ".join(out_modes))
    check(f"{course}: the server kept her course for the pilot who left", bool(kept), kept[0] if kept else "")
    if course != "follow":
        check(f"{course}: she kept moving while nobody was at the Helm",
              bool(out_speeds) and max(out_speeds) > 1.0, ", ".join(f"{s:.1f}" for s in out_speeds))
    back = replies(course + "-back")
    back_modes = modes(back)
    console = [r for r in back if r.startswith("HELMTOUR AUTOPILOT")]
    check(f"{course}: sitting back down handed the course back, still flying",
          bool(back_modes) and back_modes[-1] == wanted, ", ".join(back_modes) + " | " + "; ".join(console))

later = replies("follow-back-later")
check("follow: ten seconds after sitting back down she is still following, not TARGET_LOST",
      bool(statuses(later)) and modes(later)[-1] == "FOLLOW" and statuses(later)[-1] != "TARGET_LOST",
      ", ".join(f"{m}/{s}" for m, s in zip(modes(later), statuses(later))))

goto_out = replies("goto-out-")
goto_positions = positions(goto_out)
goto_status = [m.group(2) for r in goto_out for m in [re.search(r"autopilot=(\w+)/(\w+)", r)] if m]
check("goto: she closed on her waypoint or arrived while nobody was at the Helm",
      "ARRIVED" in goto_status or (len(goto_positions) >= 2 and goto_positions[0] != goto_positions[-1]),
      ", ".join(goto_status))

stop = replies("all-stop") + replies("closed-after-stop")
stop_modes = modes(stop)
check("All Stop took the controls back and turned the autopilot off",
      bool(stop_modes) and stop_modes[-1] == "OFF", ", ".join(stop_modes))
check("nothing kept her course after All Stop",
      not any("helm course kept since" in r for r in replies("closed-after-stop")))

shots = re.findall(r"^HELMTOUR shot (\S+)", "\n".join(tour), re.M)
present = [s for s in shots if os.path.exists(os.path.join(out, s + ".png"))]
check("every frame was taken and copied", bool(shots) and len(present) == len(shots), ", ".join(present))
video = os.path.join(out, "helm-course.mp4")
check("the run was filmed", os.path.exists(video) and os.path.getsize(video) > 100_000,
      str(os.path.getsize(video)) + " bytes" if os.path.exists(video) else "no video")
print(f"{sum(results)}/{len(results)} checks passed")
sys.exit(0 if all(results) else 1)
PY
