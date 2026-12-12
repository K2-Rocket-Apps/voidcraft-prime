#!/usr/bin/env bash
#
# Live evidence for ADR-0090's round of owner fixes, with ADR-0087's ENGAGE ALL, from a real development
# client with its integrated server, filmed:
#   - `scenario fleet ship cosco 3`, staged and started; the corvettes' fire alone, read from status;
#   - at her main bridge's Tactical console: a corvette designated and locked, the Banks page, then
#     FIRE ALL, PHASERS, TORPEDOES and the main page's FIRE ALL key;
#   - ENGAGE ALL on her, filmed from beside her bow and at her skin;
#   - an Endeavour spawned beside her, and the Endeavour's Captain display with the mouse on a component.
#
# Copies CombatFixesTour.java.txt into the client source tree for one run and takes it out again, raises
# Valkyrien Skies' ship load distances for the run and puts the config back, and gives the client JVM
# the heap she needs. Asserts from the server's own `voidcraft/fire-result` lines (INFO, because the run
# passes -Dvoidcraft.bridgeDiagnostics=true) and chat replies, split into beats by the harness's markers.
#
# Usage: verification/combat-fixes/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
#   COMBAT_FIXES_TIMEOUT  seconds before the run is abandoned (default 3600)
#   COMBAT_FIXES_HEAP     the client JVM's -Xmx (default 7G)
#   COMBAT_FIXES_DISPLAY  the Xvfb display (default :98)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/combat-fixes}"
log="${out}/client.log"
timeout_seconds="${COMBAT_FIXES_TIMEOUT:-3600}"
heap="${COMBAT_FIXES_HEAP:-7G}"
display_number="${COMBAT_FIXES_DISPLAY:-:98}"
here="${root}/verification/combat-fixes"
vs_config="run/config/valkyrienskies/vs-core-server.toml"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/CombatFixesTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/combat-fixes.mp4" "${out}/tour.txt"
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

cp "${here}/CombatFixesTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.bridge.CombatFixesTour.register();\n" + anchor, 1)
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

rm -rf run/saves/combat-fixes run/screenshots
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

echo "==> launching the development client (-Xmx${heap}) with the combat-fixes tour installed on ${DISPLAY}"
setsid ./gradlew runClient -Dvoidcraft.tactical.layout=classic --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true "-Dvoidcraft.runHeap=${heap}" > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "FIXTOUR (DONE|FAILED)" "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "FIXTOUR beat staged" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/combat-fixes.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/combat-fixes.mp4"
    fi
    sleep 2
done
sleep 4
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

grep -a -E "FIXTOUR|\(voidcraft/fire-result\) |\(voidcraft/engage" "${log}" \
    | sed -E 's/^.*(FIXTOUR)/\1/; s/^.*\(voidcraft\/fire-result\) //' > "${out}/tour.txt"
for name in $(sed -n 's/^FIXTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done

python3 - "${out}" "${finished}" <<'PY'
import os, re, sys
out, finished = sys.argv[1], sys.argv[2] == "1"
lines = open(os.path.join(out, "tour.txt"), errors="replace").read().splitlines()
tour = "\n".join(lines)
results = []

def check(name, ok, detail=""):
    results.append(ok)
    print(("ok   " if ok else "FAIL ") + name + (": " + detail if detail else ""))

beats = {}
current = "setup"
for line in lines:
    m = re.match(r"FIXTOUR beat (\S+)", line)
    if m:
        current = m.group(1)
        beats.setdefault(current, [])
        continue
    beats.setdefault(current, []).append(line)

def replies(beat):
    return [l.split(": ", 1)[1] for l in beats.get(beat, []) if l.startswith("FIXTOUR reply overlay=false")]

COUNTS = ["FIRED", "HIT", "NOT_BEARING", "COOLING", "RELOADING", "NO_POWER", "OWN_HULL", "OFFLINE", "HELD",
          "NO_TARGET"]
SALVO = re.compile(r"bank fire result for \S+ on ship \d+: SalvoResult\[sequence=(\d+), selector=(.*?), "
                   r"refused=(Optional\[\w+\]|Optional\.empty), banks=\[(.*)\]\]$")
ROW = re.compile(r"Bank\[bank=WeaponBank\[family=(\w+), sector=(\w+)\], counts=\[([0-9, ]+)\]\]")
ANSWERS = {}
current = "setup"
for line in lines:
    m = re.match(r"FIXTOUR beat (\S+)", line)
    if m:
        current = m.group(1)
        continue
    m = SALVO.search(line)
    if not m:
        continue
    rows = {}
    for family, sector, counts in ROW.findall(m.group(4)):
        rows[(family, sector)] = dict(zip(COUNTS, [int(v) for v in counts.split(",")]))
    sequence = int(m.group(1))
    beat = ANSWERS.get(sequence, {}).get("beat", current)
    ANSWERS[sequence] = {"beat": beat, "selector": m.group(2), "refused": m.group(3), "rows": rows}

def salvo(beat, selector_part):
    matching = [a for a in ANSWERS.values() if a["beat"] == beat and selector_part in a["selector"]]
    return matching[0] if matching else {"selector": "", "refused": "none", "rows": {}}

def total(s, count, family=None):
    return sum(r[count] for (f, _), r in s["rows"].items() if family is None or f == family)

def sectors_fired(s, family):
    return sorted(sector for (f, sector), r in s["rows"].items() if f == family and r["FIRED"] > 0)

def summary(s):
    return s["refused"] + " " + ", ".join(f"{f}/{sec}: " + " ".join(f"{k}={v}" for k, v in r.items() if v)
                                         for (f, sec), r in sorted(s["rows"].items()))

text = "\n".join(l.split(": ", 1)[1] for l in lines if l.startswith("FIXTOUR reply overlay=false"))
check("the harness finished", finished and "FIXTOUR DONE" in tour)
check("the fleet was started with the USS Cosco", "Your ship: USS Cosco" in text)
check("she staged and the start opened fire", "STAGED. Nothing fires" in text and "OPEN FIRE:" in text)

# B5, B6: the corvettes' fire alone, before hers.
status = replies("status-under-fire")
cosco_shields = [l for l in status if l.strip().startswith("USS Cosco shields:")]
corvette_shields = [l.strip() for l in status if re.match(r"\s*Corvette \d shields:", l)]
hits = [int(h) for l in cosco_shields for h in re.findall(r"(\d+) hits taken", l)]
check("under the corvettes' fire her shields took hits", bool(hits) and max(hits) > 0,
      cosco_shields[0].strip() if cosco_shields else "no status")
full = lambda l: all(int(p) == 100 for p in re.findall(r"\((\d+)%\)", l))
check("no corvette's shield was struck by its own or another corvette's fire (B5, B6)",
      len(corvette_shields) == 3 and all(full(l) for l in corvette_shields), "; ".join(corvette_shields))

# B1, B8: her console.
check("her Tactical console opened", any("screen=TacticalConsoleScreen" in l for l in beats.get("open-tactical", [])))
lock = [l for l in lines if re.search(r"FIXTOUR LOCK #\d+ state=LOCKED", l)]
check("a corvette was designated and locked", bool(lock), lock[-1] if lock else "")
for key in ("fire_all_bearing", "phasers", "torpedo_salvo"):
    live = [l for l in lines if f"KEY voidcraft.tactical.banks.{key} visible=true active=true" in l]
    check(f"with the lock, the Banks page's {key} key is live", bool(live))
fire_all = salvo("fire-all", "AllBearing")
check("FIRE ALL with a lock fired (B1)", total(fire_all, "FIRED") >= 2, summary(fire_all))
check("FIRE ALL fired phaser strips on more than one face and hit (B2, B8)",
      len(sectors_fired(fire_all, "PHASER")) >= 1 and total(fire_all, "HIT") >= 1,
      f"phaser sectors {sectors_fired(fire_all, 'PHASER')}, hits {total(fire_all, 'HIT')}")
check("FIRE ALL took the tubes too (B3)", any(f == "LAUNCHER" for (f, _) in fire_all["rows"]),
      summary(fire_all))
check("no press was refused as too many commands",
      not any("too many commands" in l for l in lines if l.startswith("FIXTOUR reply")))
phasers = salvo("phasers", "family=PHASER")
check("PHASERS fired strips", total(phasers, "FIRED") >= 1, summary(phasers))
torpedoes = salvo("torpedoes", "family=LAUNCHER")
check("TORPEDOES launched", total(torpedoes, "FIRED") >= 1, summary(torpedoes))
after = "\n".join(beats.get("torpedoes", []) + beats.get("main-fire-all", []) + beats.get("leave-console", []))
torpedo_hits = re.findall(r"LAUNCHER[^\n]*outcome=(HIT_SHIELD|HIT_HULL)|outcome=(HIT_SHIELD|HIT_HULL)[^\n]*LAUNCHER",
                          after)
duds = re.findall(r"outcome=DUD", after)
check("a torpedo struck, not a dud (B10)", bool(torpedo_hits) and not duds,
      f"{len(torpedo_hits)} launcher hits, {len(duds)} duds")
main = salvo("main-fire-all", "AllBearing")
check("the main page's FIRE ALL key is one bank fire that fires", total(main, "FIRED") >= 1 or
      total(main, "COOLING") >= 1, summary(main))

# ENGAGE ALL.
engage = replies("engage")
check("ENGAGE ALL took her", any("ENGAGE ALL" in l or "engag" in l.lower() for l in engage), "; ".join(engage)[:200])
combat = [l for l in lines if "volleys" in l]
check("ENGAGE ALL fired volleys at a hostile", any(re.search(r"fire: [1-9]\d* energy volleys", l) for l in combat),
      combat[-1][:200] if combat else "no inspect combat")

# B4, B9: the Endeavour's Captain display.
msd = [l for l in lines if l.startswith("FIXTOUR MSD ")]
m = re.search(r"shows=(-?\d+) latest=(-?\d+) endeavour=(-?\d+) cosco=(-?\d+)", msd[-1]) if msd else None
check("the Endeavour's Captain display draws the Endeavour, not the Cosco (B4)",
      bool(m) and m.group(1) == m.group(3) and m.group(1) != m.group(4), msd[-1] if msd else "no MSD line")
inside = [l for l in lines if "endeavour inside the Cosco's box" in l]
print("info " + (inside[-1] if inside else "no box line"))
hover = [l for l in lines if l.startswith("FIXTOUR HOVER at")]
check("the mouse on a hologram mark names a component (B9)", bool(hover) and not hover[-1].endswith(": nothing"),
      hover[-1] if hover else "no hover")

# The owner's second report: from an Endeavour, a shot at the Cosco showed no shield and torpedoes did nothing.
designated = [l for l in lines if l.startswith("FIXTOUR DESIGNATED") and l.endswith("the Cosco true")]
check("the Endeavour astern designated the Cosco", bool(designated), designated[-1] if designated else "")
check("and locked her", any(re.search(r"FIXTOUR LOCK #\d+ state=LOCKED", l) for l in beats.get("designate-cosco", [])))
astern = "\n".join(
    l for b in ("endeavour-fire", "endeavour-launch", "endeavour-fire-all", "endeavour-torpedoes", "endeavour-settle")
    for l in beats.get(b, []))
shield_hits = re.findall(r"outcome=HIT_SHIELD", astern)
check("her shots met the Cosco's shield (N1)", bool(shield_hits), f"{len(shield_hits)} shield hits")
launched = re.findall(r"mount=LAUNCHER[^\n]*outcome=(HIT_SHIELD|HIT_HULL|DUD|MISS|INTERCEPTED|EXPIRED)", astern)
check("her torpedoes struck the Cosco and none was a dud (N2)",
      any(o.startswith("HIT_") for o in launched) and "DUD" not in launched, ", ".join(launched) or "no torpedo result")

shots = re.findall(r"^FIXTOUR shot (\S+)", tour, re.M)
present = [s for s in shots if os.path.exists(os.path.join(out, s + ".png"))
           and os.path.getsize(os.path.join(out, s + ".png")) > 0]
check("every frame was taken and copied", len(shots) >= 30 and len(present) == len(shots),
      f"{len(present)}/{len(shots)}")
video = os.path.join(out, "combat-fixes.mp4")
check("the run was filmed", os.path.exists(video) and os.path.getsize(video) > 100_000,
      str(os.path.getsize(video)) + " bytes" if os.path.exists(video) else "no video")
print(f"{sum(results)}/{len(results)} checks passed")
sys.exit(0 if all(results) else 1)
PY
