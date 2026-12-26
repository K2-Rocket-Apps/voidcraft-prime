#!/usr/bin/env bash
#
# Live evidence for the owner's fight, filmed from a real development client with its integrated server:
# the USS Cosco (`scenario sandbox ship cosco`) against an Endeavour (`ship spawn endeavour x y z`, north of
# her, bow on), both put on ENGAGE ALL with WEAPONS FREE rules (`engage <ship> on all`), flying ORBIT and
# firing everything at every hostile (ADR-0093) until the Endeavour is gone or fifteen minutes pass.
# Asserts from the server's own `inspect combat`, `inspect shield` and `inspect condition` replies.
#
# Usage: verification/duel/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
#   DUEL_TIMEOUT  seconds before the run is abandoned (default 3600)
#   DUEL_HEAP     the client JVM's -Xmx (default 7G)
#   DUEL_DISPLAY  the Xvfb display (default :96)
#   DUEL_COSCO_ENGAGES=0  leave the Cosco's guns cold and her Return Fire off: the uncrewed Cosco
#   DUEL_SIDE=bow the Endeavour 160 m dead ahead of the Cosco's bow; only the Cosco engages
#   DUEL_FRAMES   the most fight frames to take (default 60)
#   DUEL_SILHOUETTE_STANDOFF=off  ORBIT round the Cosco's box, as before ADR-0095 Amendment 1 (the before half)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/duel}"
log="${out}/client.log"
timeout_seconds="${DUEL_TIMEOUT:-3600}"
heap="${DUEL_HEAP:-7G}"
display_number="${DUEL_DISPLAY:-:96}"
here="${root}/verification/duel"
vs_config="run/config/valkyrienskies/vs-core-server.toml"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/DuelTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/duel.mp4" "${out}/tour.txt"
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

cp "${here}/DuelTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.bridge.DuelTour.register();\n" + anchor, 1)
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

rm -rf run/saves/duel run/screenshots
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

echo "==> launching the development client (-Xmx${heap}) with the duel tour installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true "-Dvoidcraft.runHeap=${heap}" \
    ${DUEL_SILHOUETTE_STANDOFF:+"-Dvoidcraft.helm.silhouetteStandoff=${DUEL_SILHOUETTE_STANDOFF}"} > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "DUELTOUR (DONE|FAILED)" "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "DUELTOUR beat spawn" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/duel.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/duel.mp4"
    fi
    sleep 2
done
sleep 4
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

grep -a -E "DUELTOUR|\(voidcraft-scenario\)|\(EngageAll|engage" "${log}" \
    | sed -E 's/^.*(DUELTOUR)/\1/; s/^.*\(voidcraft\/fire-result\) //' > "${out}/tour.txt"
for name in $(sed -n 's/^DUELTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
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

replies = [l.split(": ", 1)[1] for l in lines if "DUELTOUR reply overlay=false" in l and ": " in l]
text = "\n".join(replies)
check("the harness finished", finished and any("DUELTOUR DONE" in l for l in lines))
check("the USS Cosco was built", "The USS Cosco is yours" in text)
keys = re.search(r"ENDEAVOUR key=(\d+) vs=(\d+)", "\n".join(lines))
cosco = re.search(r"FIND cosco key=(\d+)", "\n".join(lines))
check("an Endeavour was spawned bow-on to her", bool(keys and cosco),
      f"Endeavour ship#{keys.group(1)}, Cosco ship#{cosco.group(1)}" if keys and cosco else "")
ek, ck = (keys.group(1), cosco.group(1)) if keys and cosco else ("?", "?")
engaged = re.findall(r"ENGAGE ALL ON under (\w+) rules ordered for ship#(\d+)", text)
cosco_engages = os.environ.get("DUEL_COSCO_ENGAGES", "1") != "0"
# DUEL_SIDE=bow: the Endeavour dead ahead of the Cosco's bow, built facing away; only the Cosco engages.
bow = os.environ.get("DUEL_SIDE", "stern") == "bow"
endeavour_engages = not bow
fighters = ([("the Endeavour", ek, ck)] if endeavour_engages else []) + ([("the Cosco", ck, ek)] if cosco_engages else [])
wanted = {ship for _, ship, _ in fighters}
check("both were put on ENGAGE ALL, weapons free" if len(fighters) == 2 else fighters[0][0] + " was put on ENGAGE ALL",
      wanted <= {s for _, s in engaged}, str(engaged))

def combat(ship):
    blocks, current = [], None
    for r in replies:
        m = re.match(r"combat ship#(\d+): (.*)", r)
        if m:
            current = [r] if m.group(1) == ship else None
            if current is not None:
                blocks.append(current)
            continue
        if current is not None and r.startswith("  "):
            current.append(r)
    return blocks

for name, ship, other in fighters:
    blocks = combat(ship)
    orbit = [b for b in blocks if any("helm: autopilot ORBIT" in l for l in b)]
    check(f"{name} flew ORBIT round her target", bool(orbit), orbit[-1][0][:120] if orbit else
          (blocks[-1][0][:120] if blocks else "no combat report"))
    targeted = [b for b in blocks if any(f"(ship#{other})" in l for l in b)]
    check(f"{name} targeted the other ship", bool(targeted))
    volleys = [int(m.group(1)) for b in blocks for l in b for m in [re.search(r"fire: (\d+) energy volleys", l)] if m]
    salvos = [int(m.group(1)) for b in blocks for l in b for m in [re.search(r"and (\d+) torpedo salvo presses", l)]
              if m]
    check(f"{name} fired her energy weapons", bool(volleys) and max(volleys) > 0, f"{max(volleys or [0])} volleys")
    check(f"{name} pressed torpedo salvos", bool(salvos) and max(salvos) > 0, f"{max(salvos or [0])} salvo presses")

def shield_hits(ship):
    hits = [int(m.group(1)) for r in replies for m in [re.search(r"(\d+) hits? taken", r)] if m and f"ship#{ship}" in r]
    return hits

def last_hits(ship):
    # `inspect shield <ship>` names the ship its last hit struck; "lastHit=none" until one does.
    return [r for r in replies if re.search(r"shield: revision=\d+ lastHit=ShieldHitResult\[ship=ship#" + ship + "@", r)]

if endeavour_engages:
    struck = last_hits(ck)
    check("the Cosco's shields took the Endeavour's hits (N1)", bool(struck),
          (struck or [r for r in replies if r.startswith("shield: revision=")] or ["no shield reply"])[-1][:160])
if cosco_engages:
    answered = last_hits(ek)
    check("the Cosco's forward fire struck the Endeavour, dead ahead of her bow" if bow
          else "the Cosco's fire struck the Endeavour's shields", bool(answered),
          (answered or ["no hit on her"])[-1][:160])
conditions = [r for r in replies if re.search(r"condition|CRITICAL|CAUTION|NOMINAL", r)]
gone = any("DUELTOUR beat endeavour-gone" in l for l in lines)
# The last reply that says so: the `after` beat's condition line is the Cosco's own.
hurt = [r for r in conditions if re.search(r"CRITICAL|CAUTION|destroyed|breach", r)]
damaged = bool(hurt)
if not cosco_engages:
    # The uncrewed Cosco (targeting plan, ADR-0095 Amendment 1): her own alerts say the Endeavour's fire reached
    # her hull, not only her shields.
    breached = [l for l in lines if re.search(r"USS Cosco alert: (HULL_BREACH|HULL_DAMAGED)", l)]
    check("the Endeavour's fire reached the Cosco's hull", bool(breached),
          (breached or ["no hull alert from the Cosco"])[0][-120:])
if cosco_engages:
    check("the Endeavour was destroyed, or at least damaged", gone or damaged,
          "gone: nothing left of her" if gone else ((hurt or conditions or ["no condition reply"])[-1][:140]))
frames = sorted(f for f in os.listdir(out) if f.endswith(".png"))
check("the fight was photographed", len(frames) >= 5, f"{len(frames)} frames")
video = os.path.join(out, "duel.mp4")
check("the fight was filmed", os.path.exists(video) and os.path.getsize(video) > 100_000,
      str(os.path.getsize(video)) + " bytes" if os.path.exists(video) else "no video")
print(f"{sum(results)}/{len(results)} checks passed")
sys.exit(0 if all(results) else 1)
PY
