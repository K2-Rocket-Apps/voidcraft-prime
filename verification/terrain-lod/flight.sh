#!/usr/bin/env bash
# Installs the repository's ascent harness with a fixed seed, altitude and observation window.
# Run from an isolated development checkout with no other Gradle tasks using its output.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd "${here}/../.." && pwd)"
out="$(realpath -m "${1:?usage: flight.sh OUTPUT_DIRECTORY VANILLA_CHUNKS LOD_CHUNKS}")"
vanilla="${2:?vanilla view distance}"
lod="${3:?LOD distance (0 for baseline)}"
mkdir -p "${out}"
cd "${root}"
client_src=modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client
bootstrap="${client_src}/VoidcraftClientBootstrap.java"
fixture="${client_src}/bridge/PlanetAscentTour.java"
probe="${client_src}/bridge/TerrainFlightProbe.java"
chase="${client_src}/bridge/HelmFlightView.java"
native_source="${client_src}/terrain/LocalTerrainSource.java"
[[ ! -e "${fixture}" && ! -e "${probe}" ]] || exit 1
cp "${bootstrap}" "${out}/bootstrap-backup"
cp "${chase}" "${out}/chase-backup"
mkdir -p run/config
if [[ -f run/screenshots/terrain-flight-final.png ]]; then
    mv run/screenshots/terrain-flight-final.png "${out}/previous-frame.png"
fi
for file in options.txt config/voidcraft-graphics.json; do
    [[ ! -f "run/${file}" ]] || cp "run/${file}" "${out}/${file##*/}.backup"
done
shopt -s nullglob
for shot in run/screenshots/terrain-check-*.png; do
    mv "${shot}" "${out}/previous-${shot##*/}"
done
run_pid=
video_pid=
profile_started=0

client_pid() {
    ps -eo pid=,ppid=,args= | awk -v launcher="${run_pid}" '
        { parent[$1] = $2 }
        $3 ~ /java$/ && / net\.fabricmc\.devlaunchinjector\.Main( |$)/ { candidate[$1] = 1 }
        END {
            for (id in candidate) {
                p = id
                for (i = 0; i < 8 && p > 1; i++) {
                    if (p == launcher) {
                        print id
                        exit
                    }
                    p = parent[p] + 0
                }
            }
        }'
}

cleanup() {
    if [[ -n "${video_pid}" ]]; then kill -INT "${video_pid}" 2>/dev/null || true; fi
    if [[ -n "${run_pid}" ]]; then
        local pid
        pid="$(client_pid)"
        if [[ -n "${pid}" ]]; then kill -TERM "${pid}" 2>/dev/null || true; fi
        kill -TERM -- "-${run_pid}" 2>/dev/null || true
    fi
    cp "${out}/bootstrap-backup" "${bootstrap}"
    cp "${out}/chase-backup" "${chase}"
    if [[ -f "${out}/native-source-backup" ]]; then
        mv "${out}/native-source-backup" "${native_source}"
    fi
    rm -f "${out}/bootstrap-backup" "${out}/chase-backup" "${fixture}" "${probe}"
    for file in options.txt config/voidcraft-graphics.json; do
        if [[ -f "${out}/${file##*/}.backup" ]]; then
            mv "${out}/${file##*/}.backup" "run/${file}"
        else
            rm -f "run/${file}"
        fi
    done
}
trap cleanup EXIT
if [[ -d run/saves/terrain-lod-flight ]]; then
    echo "Move the previous terrain-lod-flight save out of run/saves before retrying." >&2
    exit 1
fi
if [[ -n "${TERRAIN_RESTART_FROM:-}" ]]; then
    [[ -f "${TERRAIN_RESTART_FROM}/.voidcraft-terrain-fixture" ]] || {
        echo "TERRAIN_RESTART_FROM must point to a save produced by this harness." >&2
        exit 1
    }
    mkdir -p run/saves
    cp -a "${TERRAIN_RESTART_FROM}" run/saves/terrain-lod-flight
    export TERRAIN_REOPEN=1
    copied_cache=run/saves/terrain-lod-flight/voidcraft/terrain-lod
    if [[ "${TERRAIN_RESET_CACHE:-0}" == 1 || -n "${TERRAIN_RESTART_CACHE_FROM:-}" ]]; then
        if [[ -d "${copied_cache}" ]]; then mv "${copied_cache}" "${out}/replaced-cache"; fi
    fi
    if [[ -n "${TERRAIN_RESTART_CACHE_FROM:-}" ]]; then
        [[ -f "${TERRAIN_RESTART_CACHE_FROM}/.voidcraft-terrain-fixture" ]]
        mkdir -p "$(dirname "${copied_cache}")"
        cp -a "${TERRAIN_RESTART_CACHE_FROM}/voidcraft/terrain-lod" "${copied_cache}"
    fi
fi
python3 "${here}/prepare-fixture.py" "${here}/../planet-ascent-helm/PlanetAscentTour.java.txt" "${fixture}"
cp "${here}/TerrainFlightProbe.java.txt" "${probe}"
if [[ "${TERRAIN_EDIT:-0}" == 1 || "${TERRAIN_VERIFY_SAVED_EDIT:-0}" == 1 ]]; then
    cp "${native_source}" "${out}/native-source-backup"
    python3 - "${native_source}" "${TERRAIN_EDIT:-0}" <<'PYCODE'
from pathlib import Path
import sys
path = Path(sys.argv[1])
source = path.read_text()
expected = "edited" if sys.argv[2] == "1" else "!edited"
probe = """            if (!terrainEvidence && EXPECTED && actual.top() == 107
                    && actual.blockId().equals("minecraft:snow_block") && x >= 64 && x <= 95 && z >= 48 && z <= 79) {
                terrainEvidence = true;
                org.slf4j.LoggerFactory.getLogger("voidcraft/terrain-evidence")
                        .info("TERRAIN EDIT sample source={} x={} z={} height={} block={}",
                                edited ? "live" : "saved", x, z, actual.top(), actual.blockId());
            }
""".replace("EXPECTED", expected)
anchor = "        if (actual != null) {\n"
assert source.count(anchor) == 1
source = source.replace(anchor, anchor + probe)
path.write_text(source.replace("    private boolean readsLive;", "    private boolean readsLive;\n"
    + "    private boolean terrainEvidence;"))
PYCODE
fi
python3 - "${bootstrap}" "${chase}" <<'PY'
from pathlib import Path
import sys
path = Path(sys.argv[1])
source = path.read_text()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source
path.write_text(source.replace(anchor,
    "        dev.voidcraft.adapter.fabric.client.bridge.PlanetAscentTour.register();\n" + anchor, 1))
path = Path(sys.argv[2])
source = path.read_text()
anchor = """        return Optional.of(ChaseCamera.behind(centre.x, centre.y, centre.z,
                forward.x, forward.y, forward.z, length, distance));"""
assert source.count(anchor) == 1
path.write_text(source.replace(anchor, """        return Optional.of(TerrainFlightProbe.lookDown(
                ChaseCamera.behind(centre.x, centre.y, centre.z, forward.x, forward.y, forward.z, length, distance),
                centre));"""))
PY
cat > run/options.txt <<OPTIONS
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:${vanilla}
simulationDistance:5
enableVsync:false
maxFps:260
tutorialStep:none
OPTIONS
python3 - "${lod}" "${TERRAIN_TARGET_FPS:-0}" <<'PY'
import json
from pathlib import Path
import sys
Path("run/config/voidcraft-graphics.json").write_text(json.dumps({
    "schemaVersion": 1, "selected": "custom", "lastNamed": "medium",
    "profile": {"viewscreenWidth": 1280, "viewscreenHeight": 720,
                "motes": True, "sunlight": True, "workSharePercent": 7},
    "terrainLod": {"chunks": int(sys.argv[1]), "gpuMiB": 32, "uploadsPerFrame": 2,
                   "pendingMeshes": 16, "drawsPerFrame": 640, "targetFps": int(sys.argv[2])},
}))
PY
export ASCENT_MODE=view
export ALSOFT_DRIVERS="${ALSOFT_DRIVERS:-null}"
export LIBGL_ALWAYS_SOFTWARE="${LIBGL_ALWAYS_SOFTWARE:-1}"
setsid "${TERRAIN_GRADLE:-./gradlew}" runClient --console=plain -Dvoidcraft.devCommands=true ${TERRAIN_GRADLE_FLAGS:-} \
    > "${out}/client.log" 2>&1 &
run_pid=$!
deadline=$((SECONDS + ${TERRAIN_TIMEOUT:-600}))
while ! rg -q 'ASCENTTOUR DONE terrain flight' "${out}/client.log"; do
    if ! kill -0 "${run_pid}" 2>/dev/null || (( SECONDS >= deadline )); then
        tail -60 "${out}/client.log" >&2
        exit 1
    fi
    if [[ "${TERRAIN_PROFILE:-0}" == 1 && "${profile_started}" == 0 ]] \
        && rg -q 'ASCENTTOUR step stand' "${out}/client.log"; then
        java_pid="$(client_pid)"
        if [[ -n "${java_pid}" ]]; then
            "${JAVA_HOME:?set JAVA_HOME for JFR}/bin/jcmd" "${java_pid}" JFR.start \
                settings=profile dumponexit=true filename="${out}/flight.jfr" > "${out}/jfr.log" 2>&1 || true
        fi
        profile_started=1
    fi
    if [[ "${TERRAIN_VIDEO:-0}" == 1 && -z "${video_pid}" ]] && rg -q 'TERRAIN FLIGHT START' "${out}/client.log"; then
        ffmpeg -nostdin -loglevel warning -f x11grab -thread_queue_size 128 -framerate 24 -video_size 960x540 \
            -i "${DISPLAY}" -c:v libx264 -threads 1 -preset ultrafast -pix_fmt yuv420p "${out}/endeavour.mp4" \
            > "${out}/capture.log" 2>&1 &
        video_pid=$!
    fi
    sleep 0.4
done
if [[ -n "${video_pid}" ]]; then
    kill -INT "${video_pid}" 2>/dev/null || true
    wait "${video_pid}" || true
    video_pid=
fi
finish_deadline=$((SECONDS + 120))
while kill -0 "${run_pid}" 2>/dev/null; do
    if (( SECONDS >= finish_deadline )); then
        tail -60 "${out}/client.log" >&2
        exit 1
    fi
    sleep 0.5
done
wait "${run_pid}"
run_pid=
rg 'TERRAIN (FLIGHT|CHECK)|ASCENTTOUR WATCH' "${out}/client.log" > "${out}/flight.txt"
if [[ -s run/screenshots/terrain-flight-final.png ]]; then
    cp run/screenshots/terrain-flight-final.png "${out}/"
fi
mv run/saves/terrain-lod-flight "${out}/save"
touch "${out}/save/.voidcraft-terrain-fixture"
rg 'Terrain cache' "${out}/client.log" > "${out}/cache.txt" || true
if [[ "${TERRAIN_EDIT:-0}" == 1 ]]; then
    rg -q 'Successfully filled' "${out}/client.log"
    rg -q 'TERRAIN EDIT sample source=live .*height=107 block=minecraft:snow_block' "${out}/client.log"
fi
if [[ "${TERRAIN_VERIFY_SAVED_EDIT:-0}" == 1 ]]; then
    rg -q 'TERRAIN EDIT sample source=saved .*height=107 block=minecraft:snow_block' "${out}/client.log"
fi
if [[ "${TERRAIN_REOPEN:-0}" == 1 && "${lod}" != 0 && "${TERRAIN_RESET_CACHE:-0}" != 1 ]]; then
    rg -q 'Terrain cache hits=[1-9][0-9]*' "${out}/cache.txt"
fi
if [[ "${TERRAIN_ROUTE:-0}" == 1 ]]; then
    rg -q 'TERRAIN FLIGHT STATIONARY' "${out}/flight.txt"
    for leg in forward reverse descend; do
        rg -q "TERRAIN FLIGHT LEG ${leg}" "${out}/flight.txt"
    done
fi
if [[ "${TERRAIN_STRESS:-0}" == 1 ]]; then
    python3 - "${out}/flight.txt" <<'PY'
import re
import sys
from pathlib import Path

trace = Path(sys.argv[1]).read_text()
result = re.search(r"TERRAIN FLIGHT RESULT (.*)", trace)
descend = re.search(r"TERRAIN FLIGHT LEG descend y=([-0-9.]+)", trace)
impulses = set(re.findall(r"TERRAIN FLIGHT IMPULSE east=(-?\d+) up=(-?\d+)", trace))
stats = dict(re.findall(r"(\w+)=([^ ]+)", result[1])) if result else {}
if (not stats or not descend or not {("135", "0"), ("-135", "0"), ("0", "-60")} <= impulses
        or min(int(stats["eastSamples"]), int(stats["westSamples"])) < 3
        or min(float(stats["eastTravel"]), float(stats["westTravel"])) < 320
        or float(stats["downTravel"]) < 240 or float(stats["descentSpeed"]) < 10
        or min(float(stats["cameraEast"]), float(stats["cameraWest"])) < 160
        or float(descend[1]) - float(stats["endY"]) < 160):
    raise SystemExit("The client did not observe two sustained high-speed legs and an actual descent")
PY
fi
if [[ "${TERRAIN_LIFECYCLE:-0}" == 1 ]]; then
    rg -q 'TERRAIN CHECK teleport x=' "${out}/flight.txt"
    rg -q 'TERRAIN CHECK nether terrainReleased=true' "${out}/flight.txt"
    rg -q 'TERRAIN CHECK overworld terrainRestored=true' "${out}/flight.txt"
fi
if [[ "${TERRAIN_VIDEO:-0}" == 1 ]]; then
    test -s "${out}/endeavour.mp4"
    for label in blindness reloaded disabled reenabled; do
        cp "run/screenshots/terrain-check-${label}.png" "${out}/"
    done
    rg -q 'TERRAIN CHECK blindness active=true' "${out}/client.log"
    rg -q 'TERRAIN CHECK reload successful=true' "${out}/client.log"
    rg -q 'TERRAIN CHECK reenabled=true vanillaView=true simulation=true' "${out}/client.log"
fi
cat "${out}/flight.txt"
