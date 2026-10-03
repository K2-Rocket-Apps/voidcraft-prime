#!/usr/bin/env bash
#
# Live evidence for `scenario fleet ship tempest N` from a real development client with its integrated
# server, filmed: the USS Tempest is built as the sandbox builds her, N corvettes are laid on her, the
# player is put at her main bridge's Tactical console and the fleet stages; the harness photographs her
# bridge, the corvette on her bow and the fleet from above, says `scenario fleet start`, and photographs
# the same while the corvettes fire. Every server tick's time is counted by phase (setup, staged,
# firing), the server is recorded with Java Flight Recorder from the fleet command to the end, and the
# setup's time is broken down by scenario step.
#
# Copies FleetTempestTour.java.txt into the client source tree for one run and takes it out again, raises
# Valkyrien Skies' ship load distances for the run and puts the config back, and gives the client JVM
# the heap she needs. Asserts from the server's own chat replies (FLEETTOUR reply lines).
#
# Usage: verification/fleet-tempest/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
#   FLEET_TEMPEST_COUNT    corvettes, 1 to 8 (default 3)
#   FLEET_TEMPEST_RENDER   the client's render and simulation distance in chunks (default 24 and 8)
#   FLEET_TEMPEST_WHOLE_ARENA=1  keep the whole arena loaded (-Dvoidcraft.scenario.keepWholeArena), to measure
#                        the narrowing against it
#   FLEET_TEMPEST_CLAMP_OFF=1  start with -Dvoidcraft.scenario.drydockClamp=off: she is let go and left to rest freely, as
#                        before Issue #340, and the check that her box did not move is the one that is expected to fail
#   FLEET_TEMPEST_TIMEOUT  seconds before the run is abandoned (default 3000, 6000 for more than 3)
#   FLEET_TEMPEST_HEAP     the client JVM's -Xmx (default 4G; the Cosco's fleet needs 7G)
#   FLEET_TEMPEST_DISPLAY  the Xvfb display (default :99)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/fleet-tempest}"
log="${out}/client.log"
count="${FLEET_TEMPEST_COUNT:-3}"
[[ "${count}" =~ ^[1-8]$ ]] || { echo "FAIL: FLEET_TEMPEST_COUNT must be 1 to 8 (got ${count})" >&2; exit 1; }
default_timeout=3000
(( count > 3 )) && default_timeout=6000
timeout_seconds="${FLEET_TEMPEST_TIMEOUT:-${default_timeout}}"
heap="${FLEET_TEMPEST_HEAP:-4G}"
display_number="${FLEET_TEMPEST_DISPLAY:-:99}"
here="${root}/verification/fleet-tempest"
vs_config="run/config/valkyrienskies/vs-core-server.toml"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/FleetTempestTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/fleet-tempest.mp4" "${out}/tour.txt" "${out}/fleet.jfr"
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

cp "${here}/FleetTempestTour.java.txt" "${harness}"
sed -i "s|COUNT = 3; // FLEET_TEMPEST_COUNT|COUNT = ${count};|" "${harness}"
grep -q "COUNT = ${count};" "${harness}" || { echo "FAIL: could not write the corvette count into the harness" >&2; exit 1; }
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.bridge.FleetTempestTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

# Valkyrien Skies sends a ship to a client only within these distances of the player; she is 259 m
# long and the overhead camera stands well off her.
mkdir -p "$(dirname "${vs_config}")"
if [ -f "${vs_config}" ]; then
    cp "${vs_config}" "${backup_dir}/vs-config"
    if grep -q '^shipLoadDistance' "${vs_config}"; then
        sed -i 's/^shipLoadDistance = .*/shipLoadDistance = 400.0/; s/^shipUnloadDistance = .*/shipUnloadDistance = 480.0/' \
            "${vs_config}"
    else
        printf 'shipLoadDistance = 400.0\nshipUnloadDistance = 480.0\n' >> "${vs_config}"
    fi
else
    : > "${backup_dir}/vs-config-absent"
    printf 'shipLoadDistance = 400.0\nshipUnloadDistance = 480.0\n' > "${vs_config}"
fi

rm -rf run/saves/fleet-tempest run/screenshots
mkdir -p run
cat > run/options.txt <<OPTIONS
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:${FLEET_TEMPEST_RENDER:-24}
simulationDistance:${FLEET_TEMPEST_RENDER:-8}
renderClouds:"false"
narrator:0
tutorialStep:none
OPTIONS

Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2
export DISPLAY="${display_number}"

echo "==> launching the development client (-Xmx${heap}) with the Tempest fleet tour installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    "-Dvoidcraft.runHeap=${heap}" ${FLEET_TEMPEST_WHOLE_ARENA:+-Dvoidcraft.scenario.keepWholeArena=true} \
    ${FLEET_TEMPEST_CLAMP_OFF:+-Dvoidcraft.scenario.drydockClamp=off} > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
jfr=0
client_pid=""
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
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/fleet-tempest.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/fleet-tempest.mp4"
    fi
    if [ "${jfr}" -eq 0 ] && grep -q "FLEETTOUR command /voidcraftdev scenario fleet" "${log}" 2>/dev/null; then
        # The integrated server runs in the development client's JVM, found by its launch arguments.
        client_pid="$(ps -eo pid=,args= | awk -v r="${root}" 'index($0, "-Dfabric.dli.env=client") && index($0, r "/.gradle/loom-cache") {print $1; exit}')"
        if [ -n "${client_pid}" ]; then
            "${JAVA_HOME:+${JAVA_HOME}/bin/}jcmd" "${client_pid}" JFR.start name=fleet settings=profile \
                "filename=${out}/fleet.jfr" > "${out}/jfr-start.txt" 2>&1
            echo "==> Java Flight Recording started on client pid ${client_pid}"
        else
            echo "WARN: no development client JVM found for ${root}; no recording" >&2
        fi
        jfr=1
    fi
    sleep 2
done
if [ -n "${client_pid}" ]; then
    "${JAVA_HOME:+${JAVA_HOME}/bin/}jcmd" "${client_pid}" JFR.stop name=fleet "filename=${out}/fleet.jfr" \
        > "${out}/jfr-stop.txt" 2>&1
fi
sleep 4
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

grep -E "FLEETTOUR" "${log}" | sed 's/^.*FLEETTOUR/FLEETTOUR/' > "${out}/tour.txt"
grep -E "\(voidcraft-scenario\) \[FLEET ACTION\] step " "${log}" > "${out}/steps.txt"
for name in $(sed -n 's/^FLEETTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done

python3 - "${out}" "${finished}" "${count}" <<'PY'
import os, re, sys
out, finished, count = sys.argv[1], sys.argv[2] == "1", int(sys.argv[3])
tour = open(os.path.join(out, "tour.txt")).read()
replies = [l[len("FLEETTOUR reply: "):] for l in tour.splitlines() if l.startswith("FLEETTOUR reply: ")]
text = "\n".join(replies)
results = []

def check(name, ok, detail=""):
    results.append(ok)
    print(("ok   " if ok else "FAIL ") + name + (": " + detail if detail else ""))

check("the harness finished", finished and "FLEETTOUR DONE" in tour)
check("the fleet was started with the USS Tempest as the player's ship", "Your ship: USS Tempest" in text)
built = re.search(r"\[FLEET ACTION\] USS Tempest built: .*", text)
check("she was built", bool(built), built.group(0)[:160] if built else "")
check("her buses were split", "bus A and bus B run apart" in text)
stations = ("dead ahead", "off her starboard bow", "off her port beam", "off her port quarter",
            "off her starboard beam", "off her port bow", "dead astern", "off her starboard quarter")
for n, where in enumerate(stations[:count], start=1):
    check(f"corvette {n} took its station {where}", f"Corvette {n} on station {where}" in text)
plural = "corvette" if count == 1 else "corvettes"
check("the briefing names her corvettes", f"{count} {plural} stand round the USS Tempest" in text)
check("the player was put at her main bridge's Tactical console",
      "you are on her main bridge at her Tactical console" in text)
ships = re.search(r"^FLEETTOUR ships (\d+)", tour, re.M)
check(f"the client sees her and her {count} {plural}", bool(ships) and int(ships.group(1)) >= count + 1,
      ships.group(1) if ships else "no ship list")
check("the start opened fire",
      f"OPEN FIRE: {count} {plural} engage the USS Tempest" in text)
shield_lines = [l for l in replies if l.strip().startswith("USS Tempest shields:")]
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
video = os.path.join(out, "fleet-tempest.mp4")
check("the run was filmed", os.path.exists(video) and os.path.getsize(video) > 100_000,
      str(os.path.getsize(video)) + " bytes" if os.path.exists(video) else "no video")

# Where the setup's time went, by scenario step, from the server log's own stamps.
steps = []
for line in open(os.path.join(out, "steps.txt"), errors="replace"):
    m = re.match(r"\[(\d\d):(\d\d):(\d\d)\].*\[FLEET ACTION\] step ([^:]+):", line)
    if m:
        h, mi, se = (int(g) for g in m.groups()[:3])
        steps.append((h * 3600 + mi * 60 + se, m.group(4)))
if steps:
    print("--- setup by step (seconds, longest first) ---")
    spans = [(steps[i + 1][0] - steps[i][0]) % 86400 for i in range(len(steps) - 1)]
    for span, (_, name) in sorted(zip(spans, steps), reverse=True)[:12]:
        print(f"{span:6d}  {name}")
    groups = {}
    for span, (_, name) in zip(spans, steps):
        m = re.match(r"corvette-(\d+)-", name)
        key = f"corvette {m.group(1)}" if m else "the USS Tempest and the rest"
        groups[key] = groups.get(key, 0) + span
    for key, total in groups.items():
        print(f"{total:6d}  {key} (all steps)")
    print(f"{sum(spans):6d}  setup in all")
print("--- server ticks by phase ---")
for line in tour.splitlines():
    if line.startswith("FLEETTOUR TICKS") or line.startswith("FLEETTOUR PHASE"):
        print(line)
heights = re.findall(r"^FLEETTOUR SAMPLE .*phase=(\w+) .* her=\(([-\d.]+),([-\d.]+),([-\d.]+)\)\.\.\(([-\d.]+),([-\d.]+),", tour, re.M)
if heights:
    floors = [float(h[2]) for h in heights]
    print(f"--- her box's floor (y): first {floors[0]}, lowest {min(floors)}, highest {max(floors)}, last {floors[-1]} ---")
    # Issue #340: once she is built (the box grows while she streams in) nothing has pushed her, so the drydock clamps
    # hold her and the box the client draws for her does not move. A creeping hull would show here as a floor that moves.
    built = [float(h[2]) for h in heights if h[0] in ("staged", "firing")]
    check("the drydock clamps held her: her box's floor moved no more than half a metre from her briefing to the end",
          len(built) >= 2 and max(built) - min(built) <= 0.5,
          f"{len(built)} samples, floor {min(built) if built else '?'} to {max(built) if built else '?'}")
long_ticks = re.findall(r"^FLEETTOUR LONGTICK .*", tour, re.M)
print(f"--- server ticks of a second or more: {len(long_ticks)} ---")
for line in long_ticks[:20]:
    print(line)
print(f"{sum(results)}/{len(results)} checks passed")
sys.exit(0 if all(results) else 1)
PY
