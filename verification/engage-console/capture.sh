#!/usr/bin/env bash
#
# Live evidence for the Tactical console's ENGAGE ALL key (task #53), from a real development client on the
# Endeavour: the owner's report that the console's text flickers in and out once ENGAGE ALL is pressed, and
# that she does not fly to the target.
#
# Copies EngageTour.java.txt into the client source tree for one run and takes it out again, and films the
# run. The harness presses keys and samples what the Tactical screen drew, logging a SIG line only when that
# changes; the flips are counted here. Whether she engaged, flew and fired is read from the server's own
# `inspect combat` and `inspect flight` replies. See README.md.
#
# Usage: verification/engage-console/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/engage-console}"
log="${out}/client.log"
timeout_seconds="${ENGAGE_TOUR_TIMEOUT:-1500}"
display_number="${ENGAGE_TOUR_DISPLAY:-:93}"
here="${root}/verification/engage-console"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/EngageTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/engage-console.mp4" "${out}/tour.txt"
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

cp "${here}/EngageTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.bridge.EngageTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/engage-console run/screenshots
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

echo "==> launching the development client with the ENGAGE ALL tour installed on ${DISPLAY}"
setsid ./gradlew runClient -Dvoidcraft.tactical.layout=classic --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "ENGAGETOUR (DONE|FAILED)" "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "ENGAGETOUR found Endeavour" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/engage-console.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/engage-console.mp4"
    fi
    sleep 2
done
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

if grep -q "ENGAGETOUR FAILED" "${log}"; then
    echo "FAIL: the harness reported a failure" >&2
    grep "ENGAGETOUR" "${log}" >&2
    exit 1
fi
# Screenshot.grab writes asynchronously; give the last one a moment.
sleep 3
# The harness's own lines and the server's answers, in log order: the assertions read only this.
# -a: a client log can carry a stray control byte, and grep must not stop at it. Each prefix is
# stripped by its own anchor: one greedy alternation would cut "bank fire result" to "fire result".
grep -a -E "ENGAGETOUR|\(voidcraft/fire-result\) " "${log}" \
    | sed -E 's/^.*(ENGAGETOUR)/\1/; s/^.*\(voidcraft\/fire-result\) //' > "${out}/tour.txt"
missing=0
for name in $(sed -n 's/^ENGAGETOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    if [ -s "run/screenshots/${name}.png" ]; then
        cp "run/screenshots/${name}.png" "${out}/${name}.png"
    else
        echo "FAIL: run/screenshots/${name}.png is missing or empty" >&2
        missing=1
    fi
done

python3 - "${out}/tour.txt" "${missing}" <<'PY'
import re, sys

lines = open(sys.argv[1]).read().splitlines()
failures = []

def check(ok, what, detail=""):
    print(("ok   " if ok else "FAIL ") + what + (": " + detail if detail else ""))
    if not ok:
        failures.append(what)

# Split into beats on the harness's markers; every other line belongs to the beat before it.
beats = {}
current = "setup"
for line in lines:
    m = re.match(r"ENGAGETOUR beat (\S+)", line)
    if m:
        current = m.group(1)
        beats.setdefault(current, [])
        continue
    beats.setdefault(current, []).append(line)

def replies(beat):
    return [l.split(": ", 1)[1] for l in beats.get(beat, []) if "ENGAGETOUR reply overlay=false" in l and ": " in l]

check(any("ENGAGETOUR found Endeavour" in l for l in lines), "the Endeavour was built")
check(any(re.search(r"ENGAGETOUR LOCK #\d+ state=LOCKED", l) for l in lines), "the drone was designated and locked")
check(any("KEY voidcraft.tactical.engage_all pressed" in l for l in beats.get("engage", [])),
      "ENGAGE ALL was pressed on the panel, as a mouse presses it")

# What the screen drew: each WATCH reports how many samples it took and how many times what it drew changed.
# A flip is a change the eye sees (ENGAGE ALL's phase, the target, the read-out's line count, a mark going faint,
# the alert strip moving); a regression is a report older than the last one shown, which only a second seat's
# stream interleaved with the player's own produces.
for name, allowed in (("locked", 4), ("engaged-panel", 6), ("engaged-view", 12)):
    ends = [l for l in lines if re.search(rf"WATCH {re.escape(name)} end", l)]
    m = re.search(r"samples=(\d+) flips=(\d+) regressions=(\d+)", ends[-1]) if ends else None
    samples, flips, regressions = (int(m.group(1)), int(m.group(2)), int(m.group(3))) if m else (0, -1, -1)
    seconds = samples / 20.0
    check(m is not None and samples > 0 and flips <= allowed,
          f"the {name} screen held steady: at most {allowed} visible changes",
          f"{flips} changes in {seconds:.0f} s" if m else "no samples")
    check(m is not None and regressions == 0, f"the {name} screen showed one seat's reports only",
          f"{regressions} reports older than the last shown" if m else "no samples")
    sigs = [l for l in lines if f"SIG {name} " in l]
    for l in sigs[:6]:
        print("       " + l.split("SIG ", 1)[1][:230])
    if len(sigs) > 6:
        print(f"       ... {len(sigs) - 6} more")

# Whether she fought: the server's own `inspect combat` and `inspect flight` while engaged.
engaged = [r for b in beats for r in replies(b) if b.startswith("engaged-")]
combat = [r for r in engaged if r.startswith("combat ship#")]
check(any(": ENGAGING under" in r for r in combat), "ENGAGE ALL chose a target and engaged it",
      (combat[-1] if combat else "no combat report")[:160])
nav = [r for r in engaged if r.startswith("1a nav:")]
check(any(re.search(r"autopilot=(ORBIT|FOLLOW|APPROACH)/", r) for r in nav), "her Helm flew to the target",
      (nav[-1] if nav else "no nav line")[:160])
speeds = [float(m.group(1)) for r in engaged for m in [re.search(r"^8 kinematicsOf: ([0-9.]+) m/s", r)] if m]
check(bool(speeds) and max(speeds) > 1.0, "she moved", f"top speed {max(speeds or [0]):.1f} m/s")
fire = [r for r in engaged if r.strip().startswith("fire:")]
volleys = [int(m.group(1)) for r in fire for m in [re.search(r"fire: (\d+) energy volleys", r)] if m]
check(bool(volleys) and max(volleys) > 0, "she fired at it", f"{max(volleys or [0])} energy volleys")
# Clicked out: the player closed the console, and ENGAGE ALL fought on without them.
out_beats = [b for b in beats if b.startswith("clicked-out-")]
out = [r for b in out_beats for r in replies(b)]
out_combat = [r for r in out if r.startswith("combat ship#")]
check(bool(out_combat) and all(": ENGAGING under" in r for r in out_combat),
      "after clicking out of the console, ENGAGE ALL kept engaging", (out_combat[-1] if out_combat else "no report")[:140])
out_volleys = [int(m.group(1)) for r in out for m in [re.search(r"fire: (\d+) energy volleys", r)] if m]
check(len(out_volleys) >= 2 and out_volleys[-1] > out_volleys[0], "and kept firing",
      " -> ".join(str(v) for v in out_volleys))
out_nav = [r for r in out if r.startswith("1a nav:")]
check(bool(out_nav) and all(re.search(r"autopilot=(ORBIT|FOLLOW|APPROACH)/", r) for r in out_nav),
      "and kept flying her", (out_nav[-1] if out_nav else "no nav line")[:140])
out_speeds = [float(m.group(1)) for r in out for m in [re.search(r"^8 kinematicsOf: ([0-9.]+) m/s", r)] if m]
check(bool(out_speeds) and max(out_speeds) > 1.0, "and she moved", f"top speed {max(out_speeds or [0]):.1f} m/s")
# Came back: opening the console watched; it did not stand ENGAGE ALL down.
back = beats.get("come-back", []) + beats.get("15-watching", []) + beats.get("watching", [])
check(any("reply overlay=true" in l and "ENGAGE ALL has the controls" in l for l in back),
      "opening the console again said ENGAGE ALL has the controls")
watch_combat = [r for r in replies("watching") if r.startswith("combat ship#")]
check(bool(watch_combat) and ": ENGAGING under" in watch_combat[-1], "and it was still engaging while they watched",
      (watch_combat[-1] if watch_combat else "no report")[:140])
after = replies("disengage") + replies("inspect-off")
check(any("KEY voidcraft.tactical.disengage pressed" in l for l in beats.get("disengage", [])),
      "the same key, now DISENGAGE, was pressed")
off = [r for r in after if r.startswith("combat ship#")]
check(bool(off) and ": OFF" in off[-1] and "DISENGAGED" in " ".join(after), "and stood ENGAGE ALL down",
      (off[-1] if off else "no report")[:140])
print(f"{len(failures)} failure(s)")
sys.exit(1 if failures or sys.argv[2] != "0" else 0)
PY
