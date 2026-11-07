#!/usr/bin/env bash
#
# Plan section 6.11's real-client hologram captures, at 1920x1080 and GUI scale 3, from a development client with
# its integrated server, filmed. The harness spawns an Endeavour and a Bastion off her bow in voidcraft:space, opens
# the Endeavour's Transporter Operations console and, with the console's own keys: the Endeavour in Physical mode from
# four angles; Technical with her six shield regions, then with her forward face collapsed by a hit off her bow; the
# Bastion chosen from the SHIPS tab with the shield-path line; the Bastion in Physical mode; and Cutaway at each of
# her decks.
#
# Copies TransporterHologramTour.java.txt into the client source tree for one run and takes it out again, as the
# other tours do. Decides each check from the client's own log (HOLOTOUR lines). README.md lists them.
#
# Usage: verification/transporter-hologram/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
#   TRANSPORTER_HOLOGRAM_TIMEOUT  seconds before the run is abandoned (default 2400)
#   TRANSPORTER_HOLOGRAM_DISPLAY  the Xvfb display (default :89)
#   TRANSPORTER_HOLOGRAM_REAL_DISPLAY=1  use this machine's own $DISPLAY (a real GPU) instead of starting Xvfb
#   TRANSPORTER_HOLOGRAM_MODS     a directory of extra mod jars (Sodium, Iris) to put in run/mods for this run
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/transporter-hologram}"
log="${out}/client.log"
timeout_seconds="${TRANSPORTER_HOLOGRAM_TIMEOUT:-2400}"
display_number="${TRANSPORTER_HOLOGRAM_DISPLAY:-:89}"
real_display="${TRANSPORTER_HOLOGRAM_REAL_DISPLAY:-0}"
extra_mods="${TRANSPORTER_HOLOGRAM_MODS:-}"
added_mods=()
here="${root}/verification/transporter-hologram"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/transporter/TransporterHologramTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/transporter-hologram.mp4" "${out}/tour.txt"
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
    for jar in "${added_mods[@]}"; do rm -f "run/mods/${jar}"; done
}
trap restore EXIT

cp "${here}/TransporterHologramTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.transporter.TransporterHologramTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/transporter-hologram run/screenshots
mkdir -p run/mods
if [ -n "${extra_mods}" ]; then
    for jar in "${extra_mods}"/*.jar; do
        [ -e "${jar}" ] || continue
        name="$(basename "${jar}")"
        [ -e "run/mods/${name}" ] && continue
        cp "${jar}" "run/mods/${name}"
        added_mods+=("${name}")
        echo "==> added ${name} for this run"
    done
fi
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:3
renderDistance:8
narrator:0
tutorialStep:none
OPTIONS

if [ "${real_display}" = "1" ]; then
    [ -n "${DISPLAY:-}" ] || { echo "FAIL: TRANSPORTER_HOLOGRAM_REAL_DISPLAY=1 needs DISPLAY set" >&2; exit 1; }
    echo "==> using this machine's display ${DISPLAY} (no Xvfb)"
else
    Xvfb "${display_number}" -screen 0 1920x1080x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
    xvfb_pid=$!
    sleep 2
    export DISPLAY="${display_number}"
fi

echo "==> launching the development client with the transporter tour installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true \
    > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "HOLOTOUR (DONE|FAILED) " "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "HOLOTOUR command /voidcraftdev space go" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1920x1080 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/transporter-hologram.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/transporter-hologram.mp4"
    fi
    sleep 2
done
sleep 4
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

grep -E "HOLOTOUR" "${log}" | sed 's/^.*HOLOTOUR/HOLOTOUR/' > "${out}/tour.txt"
for name in $(sed -n 's/^HOLOTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done

python3 - "${out}" "${finished}" <<'PY'
import os, re, sys
out, finished = sys.argv[1], sys.argv[2] == "1"
tour = open(os.path.join(out, "tour.txt")).read()
results = []

def check(name, ok, detail=""):
    results.append(ok)
    print(("ok   " if ok else "FAIL ") + name + (": " + detail if detail else ""))

check("the harness finished", finished and "HOLOTOUR DONE" in tour, "" if finished else "no DONE line")
check("an Endeavour and a Bastion were spawned and reached the client",
      "found Endeavour ship" in tour and "found Bastion ship" in tour)
opened = re.search(r"^HOLOTOUR console opened (\S+)$", tour, re.M)
check("right-clicking the console opened the Transporter Operations screen",
      bool(opened) and opened.group(1) == "TransporterConsoleScreen", opened.group(1) if opened else "no line")

def shot(name):
    return re.search(r"^HOLOTOUR shot " + re.escape(name) + r"$", tour, re.M) is not None

def drawn(name):
    audit = re.search(r"^HOLOTOUR audit " + re.escape(name) + r" lines=\d+ overlaps=(\d+) cut=\d+ waiting=(\w+)$",
                      tour, re.M)
    lines = int(re.search(r"lines=(\d+)", audit.group(0)).group(1)) if audit else 0
    return audit is not None and lines > 0 and audit.group(2) == "false", audit.group(0) if audit else "no audit line"

for name in ("physical-bow-port", "physical-stern-starboard", "physical-top", "physical-below",
             "technical-six-regions", "technical-forward-collapsed", "technical-bastion-path", "physical-bastion"):
    ok, detail = drawn(name)
    check(f"{name}: taken, with a hull drawn (not 'No hull in view yet')", shot(name) and ok, detail)
collapsed = re.search(r"^HOLOTOUR reply: .*charge=0/\d+.*$", tour, re.M)
check("a hit off her bow collapsed her forward face", collapsed is not None,
      collapsed.group(0)[:160] if collapsed else "no reply with charge=0")
chosen = re.search(r"^HOLOTOUR view technical-bastion-path stage=(\S+) target=(-?\d+)", tour, re.M)
check("the Bastion was chosen from her sensors' SHIPS row", bool(chosen) and chosen.group(2) != "0",
      chosen.group(0) if chosen else "no view line")
decks = re.search(r"^HOLOTOUR decks (\d+)$", tour, re.M)
count = int(decks.group(1)) if decks else 0
cut = re.findall(r"^HOLOTOUR shot 15-cutaway-deck-(\d+)$", tour, re.M)
labels = dict(re.findall(r"^HOLOTOUR label 15-cutaway-deck-(\d+) DECK (\d+) OF \d+.*$", tour, re.M))
wrong = [f"frame {n} shows deck {labels.get(n, '?')}" for n in cut if labels.get(n) != n]
check("Cutaway showed each of the Bastion's decks, each frame its own deck", count >= 2
      and len(cut) == min(count, 8) and not wrong, f"decks={count} frames={len(cut)} " + "; ".join(wrong))
audits = re.findall(r"^HOLOTOUR audit (\S+) lines=(\d+) overlaps=(\d+) cut=(\d+) waiting=(\w+)$", tour, re.M)
check("no line of the console's text was drawn over another, in frames whose text was read",
      bool(audits) and all(a[2] == "0" and a[1] != "0" for a in audits),
      f"{len(audits)} frames audited, {sum(1 for a in audits if a[1] == '0')} read empty")
shots = re.findall(r"^HOLOTOUR shot (\S+)", tour, re.M)
present = [s for s in shots if os.path.exists(os.path.join(out, s + ".png"))
           and os.path.getsize(os.path.join(out, s + ".png")) > 0]
check("every frame was taken and copied", len(shots) > 0 and len(present) == len(shots), f"{len(present)}/{len(shots)}")
for line in re.findall(r"^HOLOTOUR frames (.*)$", tour, re.M):
    # Recorded, not judged: under Xvfb this is software rendering.
    print("info " + line)
print(f"{sum(results)}/{len(results)} checks passed")
sys.exit(0 if all(results) else 1)
PY
