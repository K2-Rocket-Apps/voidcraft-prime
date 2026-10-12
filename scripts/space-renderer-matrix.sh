#!/usr/bin/env bash
#
# Issue #38 slice 4, the renderer matrix (acceptance criterion 7, section 8: "client resource reload, graphics settings,
# large coordinates, and supported renderer compatibility"), on THIS machine's real GPU display. ADR-0060 decides the
# claim: the supported renderers are vanilla, vanilla with Sodium, and vanilla with Sodium and Iris with SHADERS OFF.
# No shader pack is claimed. ADR-0109 D14 rules one more variant for what it shows and no more: Iris with one named
# shader pack (sodium-iris-pack), an OBSERVATION: what the screenshots show is described, and nothing is claimed.
#
# For each variant (vanilla, sodium, sodium-iris, sodium-iris-pack) it boots a dedicated server on a fresh world with the default pack and
# two curated asteroids at large coordinates, joins one real development client (Gradle's runClient) on the display, and:
#   - records which mods the loader holds and which GL renderer the context reports (is it the GPU);
#   - looks at the sky from the Cradle (stars, the Sun, Earth, the Cradle's glyphs), at the landmark rock's glyph from
#     230 m, at the rock realized from 15 m, at the station and at the ion current's glyph once it has been discovered,
#     each with a screenshot kept and the framebuffer hashed;
#   - records the time of every frame for 10 s in the sky and 10 s beside the realized rock;
#   - changes the graphics setting (fast, fancy), the render distance (2 and 32) and the window size, and reloads the
#     resource packs as F3+T does, with the sky showing, and shows the sky is still drawn after each;
#   - stands 300 m from an asteroid at x = 2,000,000 and at z = 2,000,000 (inside the sector envelope of 6.5 million
#     metres) and 15 m from it realized, and at x = 29,999,000 (outside it, where the server omits the sky by design).
# The mods are fetched into MATRIX_MODS (outside the repository, never added to the Gradle dependency graph, never
# committed); they are copied into a scratch game directory's mods/ for the run.
#
# What it does NOT show: a verdict. Whether each screenshot is convincing is a judgement made by looking at it, and the
# frame times are this machine's (an RTX 4070 Laptop GPU on a Wayland session): observations, not a budget.
#
# Usage: scripts/space-renderer-matrix.sh
#   MATRIX_DISPLAY   the X display of the real GPU session (default :0)
#   MATRIX_VARIANTS  which variants, in order (default "vanilla sodium sodium-iris sodium-iris-pack")
#   MATRIX_SHADER_PACK  the shader pack's file name inside MATRIX_MODS/shaderpacks, for the last variant
#                    (default ComplementaryReimagined_r5.9.3.zip, from Modrinth, outside the repository)
#   MATRIX_MODS      a directory holding the sodium-fabric-*.jar and iris-*.jar for 1.20.1 (default: the scratch directory
#                    outside the repository that the run's notes name)
#   MATRIX_EVIDENCE  1 copies eight key frames of each variant (as JPEG), the summary and each client's witness lines into
#                    verification/issue-38-space-content/pr4/matrix/
# Exit: 0 when every variant's server exited cleanly and its client reported at least 12 pixel counts, a frame time, and no failed
# step; it does not decide the look.
set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
summary_file="${report_dir}/space-renderer-matrix.txt"
evidence_dir="verification/issue-38-space-content/pr4/matrix"
run_dir="run"
display_number="${MATRIX_DISPLAY:-:0}"
variants="${MATRIX_VARIANTS:-vanilla sodium sodium-iris sodium-iris-pack}"
shader_pack="${MATRIX_SHADER_PACK:-ComplementaryReimagined_r5.9.3.zip}"
mods_source="${MATRIX_MODS:-/home/kihi2024/void/.scratch/matrix-mods}"
player="MatrixWitness"
witness_source="verification/issue-38-space-content/pr4/matrix/RendererMatrixWitness.java.txt"
witness_destination="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/RendererMatrixWitness.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

# The Cradle's three curated objects (default-pack.json); the ion current is at (150000, 128, 400), radius 96.
station_x=150700; station_y=140; station_z=150; station_r=40
rock_x=150300;    rock_y=128;    rock_z=-200;    rock_r=24

mkdir -p "${report_dir}" "${run_dir}"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${summary_file}"

# The client is started by the server boot's driver, a subshell, so its process group is recorded in the summary file,
# the one place the driver and this shell both see.
stop_client() {
    local group own
    group="$(grep -E '^CLIENT_GROUP=' "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
    own="$(ps -o pgid= -p $$ | tr -d ' ')"
    if [ -n "${group}" ] && [ "${group}" != "0" ] && [ "${group}" != "${own}" ]; then
        kill -TERM "-${group}" 2>/dev/null || true
        sleep 4
        kill -KILL "-${group}" 2>/dev/null || true
    fi
    # What was stopped is not stopped again by a later call.
    sed -i '/^CLIENT_GROUP=/d' "${summary_file}" 2>/dev/null || true
}

restore() {
    set +e
    stop_client
    # Put back only what this run put there: a harness another run installed is not this run's to remove.
    if [ "${witness_installed}" = 1 ]; then
        rm -f "${witness_destination}"
        # Only the one line this run inserted: another harness' line, or an edit made meanwhile, is left as it is.
        sed -i '/^        RendererMatrixWitness\.register();$/d' "${client_bootstrap}"
    fi
}
witness_installed=0
trap restore EXIT
trap 'exit 143' TERM

if [ -e "${witness_destination}" ] || grep -q 'Witness\.register()' "${client_bootstrap}"; then
    echo "FAIL: a witness harness (this one or another run's) is still installed in the client; restore it first" >&2
    exit 2
fi
for jar in sodium-fabric iris; do
    ls "${mods_source}"/${jar}*.jar > /dev/null 2>&1 || { echo "FAIL: no ${jar} jar in ${mods_source}" >&2; exit 2; }
done
case " ${variants} " in
    *" sodium-iris-pack "*)
        [ -f "${mods_source}/shaderpacks/${shader_pack}" ] \
            || { echo "FAIL: no shader pack ${shader_pack} in ${mods_source}/shaderpacks" >&2; exit 2; } ;;
esac
cp "${witness_source}" "${witness_destination}"
witness_installed=1
python3 -I - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path, encoding="utf-8").read()
needle = "public void onInitializeClient() {"
if text.count(needle) != 1:
    raise SystemExit("client bootstrap initializer signature was not unique")
open(path, "w", encoding="utf-8").write(text.replace(
    needle, needle + "\n        RendererMatrixWitness.register();", 1))
PY
grep -q "RendererMatrixWitness.register()" "${client_bootstrap}" || { echo "FAIL: could not install the witness" >&2; exit 2; }

free_port() {
    python3 -I - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
}

current_log=""
client_log=""
control_file=""
client_offset=0
witness_sequence=0

wait_for_line() {
    local pattern="$1" timeout_seconds="$2" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        grep -qE -- "${pattern}" "${current_log}" && return 0
        sleep 1; waited=$((waited + 1))
    done
    return 1
}
wait_for_client_line() {
    local pattern="$1" timeout_seconds="$2" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        tail -n "+$((client_offset + 1))" "${client_log}" | grep -qE -- "${pattern}" && return 0
        sleep 1; waited=$((waited + 1))
    done
    return 1
}
witness() {
    witness_sequence=$((witness_sequence + 1))
    printf '%s %s\n' "${witness_sequence}" "$*" >> "${control_file}"
    wait_for_client_line "MATRIX-WITNESS ${witness_sequence} " 120
}
tp_facing() {
    echo "execute in voidcraft:space run tp ${player} $1 $2 $3 facing $4 $5 $6"
}
beside() {
    # beside CX CY CZ R AWAY: AWAY metres from the edge of an object, on its -x side, facing its centre.
    tp_facing "$(($1 - $4 - $5)).5" "$2.5" "$3.5" "$1.5" "$2.5" "$3.5"
}

# Writes the options a variant starts with: no sound, a modest window, the HUD kept (the witness hides it).
write_client_options() {
    local dir="$1"
    mkdir -p "${dir}"
    cat > "${dir}/options.txt" <<OPTIONS
pauseOnLostFocus:false
renderDistance:12
simulationDistance:5
maxFps:260
enableVsync:false
fullscreen:false
onboardAccessibility:false
skipMultiplayerWarning:true
joinedFirstServer:true
narrator:0
tutorialStep:none
soundCategory_master:0.0
OPTIONS
}

gpu_used() {
    nvidia-smi --query-gpu=memory.used --format=csv,noheader,nounits 2>/dev/null | head -1 || echo "?"
}

drive_variant() {
    local variant="$1"
    wait_for_line 'Done \(' 420 && wait_for_line 'Voidcraft space content: types=' 60 || { echo "stop"; return 0; }
    start_client "${variant}" || { echo "stop"; return 0; }
    wait_for_client_line 'MATRIX-WITNESS JOINED' 600 || { echo "stop"; return 0; }
    echo "gamemode spectator ${player}"
    sleep 2
    printf 'GPU_MEMORY_MIB_%s_joined=%s\n' "${variant}" "$(gpu_used)" >> "${summary_file}"
    witness hidegui on || true
    witness mods "${variant}" || true
    witness gl "${variant}" || true

    # The sky from 3 km out, looking at the station: stars, Sun, Earth, the Cradle's glyphs.
    tp_facing "150000.5" "128.5" "3000.5" "${station_x}.5" "${station_y}.5" "${station_z}.5"
    sleep 15
    witness sky far-sky || true
    witness shot "${variant}-1-far-sky" || true
    witness pixels "${variant}-far-sky" || true
    witness frames "${variant}-far-sky" 10 || true
    wait_for_client_line "FRAMES ${variant}-far-sky " 30 || true

    # The landmark rock as a glyph, 230 m out (held by hysteresis only once it has been near, so this is the first look).
    beside "${rock_x}" "${rock_y}" "${rock_z}" "${rock_r}" 230
    sleep 10
    witness sky rock-glyph || true
    witness shot "${variant}-2-rock-glyph" || true

    # The rock realized, 15 m from its edge.
    beside "${rock_x}" "${rock_y}" "${rock_z}" "${rock_r}" 15
    sleep 25
    witness sky rock-near || true
    witness shot "${variant}-3-rock-near" || true
    witness pixels "${variant}-rock-near" || true
    witness frames "${variant}-rock-near" 10 || true
    wait_for_client_line "FRAMES ${variant}-rock-near " 30 || true

    # The station realized.
    beside "${station_x}" "${station_y}" "${station_z}" "${station_r}" 30
    sleep 30
    witness shot "${variant}-4-station-near" || true

    # The ion current: into the field (it is discovered), then out to see its glyph.
    echo "execute in voidcraft:space run tp ${player} 150000.5 128.5 400.5"
    sleep 6
    tp_facing "150000.5" "128.5" "700.5" "150000.5" "128.5" "400.5"
    sleep 12
    witness sky ion-glyph || true
    witness shot "${variant}-5-anomaly-glyph" || true

    # Graphics settings and the sky: fast, then fancy, then render distance 2 and 32.
    tp_facing "150000.5" "128.5" "3000.5" "${station_x}.5" "${station_y}.5" "${station_z}.5"
    sleep 10
    witness pixels "${variant}-before-options" || true
    witness option graphics-fast graphics fast || true
    sleep 6
    witness pixels "${variant}-fast" || true
    witness shot "${variant}-6-graphics-fast" || true
    witness frames "${variant}-fast" 6 || true
    wait_for_client_line "FRAMES ${variant}-fast " 30 || true
    witness option graphics-fancy graphics fancy || true
    sleep 6
    witness pixels "${variant}-fancy" || true
    witness option rd-2 renderDistance 2 || true
    sleep 8
    witness pixels "${variant}-rd2" || true
    witness shot "${variant}-7-render-distance-2" || true
    witness sky rd2 || true
    witness option rd-32 renderDistance 32 || true
    sleep 25
    witness pixels "${variant}-rd32" || true
    witness shot "${variant}-8-render-distance-32" || true
    witness frames "${variant}-rd32" 8 || true
    wait_for_client_line "FRAMES ${variant}-rd32 " 30 || true
    witness option rd-12 renderDistance 12 || true
    sleep 10

    # Resource reload (F3+T) with the sky showing.
    witness pixels "${variant}-before-reload" || true
    witness reload "${variant}" || true
    wait_for_client_line "RELOADED ${variant} " 120 || true
    sleep 8
    witness sky after-reload || true
    witness pixels "${variant}-after-reload" || true
    witness shot "${variant}-9-after-reload" || true

    # Window resize.
    witness resize small 960 540 || true
    sleep 5
    witness pixels "${variant}-960x540" || true
    witness shot "${variant}-10-resize-960x540" || true
    witness resize large 1600 900 || true
    sleep 5
    witness pixels "${variant}-1600x900" || true
    witness shot "${variant}-11-resize-1600x900" || true
    witness resize back 1280 720 || true
    sleep 3

    # Large coordinates. x = 2,000,000 and z = 2,000,000 are inside the envelope (6.5 million): an asteroid there is
    # a glyph from 300 m and a realized rock from 15 m. 29,999,000 is outside it: the server omits the sky.
    beside 2000000 128 1000 30 300
    sleep 12
    witness sky big-x-glyph || true
    witness shot "${variant}-12-x2000000-glyph" || true
    beside 2000000 128 1000 30 15
    sleep 25
    witness sky big-x-near || true
    witness shot "${variant}-13-x2000000-near" || true
    witness pixels "${variant}-x2000000-near" || true
    beside 1000 128 2000000 30 15
    sleep 25
    witness sky big-z-near || true
    witness shot "${variant}-14-z2000000-near" || true
    echo "execute in voidcraft:space run tp ${player} 29999000.5 128.5 29999000.5"
    sleep 15
    witness sky envelope-omitted || true
    witness shot "${variant}-15-x29999000" || true
    witness report "${variant}-end" || true
    printf 'GPU_MEMORY_MIB_%s_end=%s\n' "${variant}" "$(gpu_used)" >> "${summary_file}"
    echo "stop"
}

start_client() {
    local variant="$1" dir="${repository_root}/${run_dir}/matrix-${variant}"
    rm -rf "${dir}"
    write_client_options "${dir}"
    mkdir -p "${dir}/mods" "${dir}/config"
    case "${variant}" in
        vanilla) ;;
        sodium) cp "${mods_source}"/sodium-fabric*.jar "${dir}/mods/" ;;
        sodium-iris)
            cp "${mods_source}"/sodium-fabric*.jar "${mods_source}"/iris*.jar "${dir}/mods/"
            # Iris with its shaders off: nothing selects a pack.
            printf 'enableShaders=false\nshaderPack=\n' > "${dir}/config/iris.properties"
            ;;
        sodium-iris-pack)
            # Iris with one shader pack selected: an observation of what this renderer path does with the sky, not a claim.
            cp "${mods_source}"/sodium-fabric*.jar "${mods_source}"/iris*.jar "${dir}/mods/"
            mkdir -p "${dir}/shaderpacks"
            cp "${mods_source}/shaderpacks/${shader_pack}" "${dir}/shaderpacks/"
            printf 'enableShaders=true\nshaderPack=%s\n' "${shader_pack}" > "${dir}/config/iris.properties"
            ;;
        *) echo "unknown variant ${variant}" >&2; return 1 ;;
    esac
    control_file="${dir}/matrix-witness-control.txt"
    : > "${control_file}"
    client_log="${report_dir}/space-renderer-matrix-${variant}-client.log"
    : > "${client_log}"
    client_offset=0
    witness_sequence=0
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain -Dvoidcraft.runHeap=4G \
        --args="--gameDir ${dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        >> "${client_log}" 2>&1 < /dev/null &
    local client_pid=$!
    sleep 1
    printf 'CLIENT_GROUP=%s\n' "$(ps -o pgid= -p "${client_pid}" 2>/dev/null | tr -d ' ' || true)" >> "${summary_file}"
}

write_content() {
    # The default pack plus two asteroids at large coordinates (inside the 6.5 million metre sector envelope).
    mkdir -p "${run_dir}/$1/voidcraft"
    cat > "${run_dir}/$1/voidcraft/space-content.json" <<'JSON'
{"schema": 1,
 "curated": [{"id": "voidcraft:matrix_far_x", "type": "voidcraft:rock", "at": [2000000, 128, 1000], "radius_m": 30},
             {"id": "voidcraft:matrix_far_z", "type": "voidcraft:rock", "at": [1000, 128, 2000000], "radius_m": 30}]}
JSON
}

for variant in ${variants}; do
    echo "==> variant ${variant}" >&2
    world="voidcraft-matrix-${variant}"
    server_port="$(free_port)"
    rm -rf "${run_dir:?}/${world}"
    write_content "${world}"
    cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${world}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=32
simulation-distance=5
max-players=2
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES
    current_log="${report_dir}/space-renderer-matrix-${variant}-server.log"
    : > "${current_log}"
    printf 'VARIANT=%s\nGPU_MEMORY_MIB_%s_before=%s\n' "${variant}" "${variant}" "$(gpu_used)" >> "${summary_file}"
    set +e
    drive_variant "${variant}" | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 \
        | tee -a "${current_log}"
    status="${PIPESTATUS[1]}"
    set -e
    printf 'EXIT_%s=%s\n' "${variant}" "${status}" >> "${summary_file}"
    stop_client
    grep -E 'MATRIX-WITNESS' "${client_log}" | sed -E 's/^\[[0-9:]+\] \[[^]]*\](:| \([^)]*\)) ?//' \
        >> "${summary_file}" || true
    cp "${repository_root}/${run_dir}/matrix-${variant}/screenshots/"*.png "${report_dir}/" 2>/dev/null || true
done

# A variant that never got past boot, or a witness step that failed, is a failed run and not a quiet one.
matrix_failures=0
for variant in ${variants}; do
    client_output="${report_dir}/space-renderer-matrix-${variant}-client.log"
    exit_status="$(grep -E "^EXIT_${variant}=" "${summary_file}" | tail -1 | cut -d= -f2-)"
    pixel_lines="$(grep -c 'MATRIX-WITNESS PIXELS' "${client_output}" 2>/dev/null || true)"
    frame_lines="$(grep -c 'MATRIX-WITNESS FRAMES' "${client_output}" 2>/dev/null || true)"
    failed_steps="$(grep -c 'MATRIX-WITNESS [0-9]* .* -> FAILED' "${client_output}" 2>/dev/null || true)"
    if [ "${exit_status:-?}" != "0" ] || [ "${pixel_lines:-0}" -lt 12 ] || [ "${frame_lines:-0}" -lt 1 ] || [ "${failed_steps:-0}" -gt 0 ]; then
        echo "FAIL: ${variant}: server exit ${exit_status:-none}, ${pixel_lines:-0} pixel counts, ${frame_lines:-0} frame times, ${failed_steps:-0} failed steps" \
            | tee -a "${summary_file}" >&2
        matrix_failures=$((matrix_failures + 1))
    fi
done

if [ "${MATRIX_EVIDENCE:-0}" = "1" ]; then
    # Sixty full-size PNGs are 26 MiB of noise (the stars), so the repository keeps eight frames of each variant as JPEG
    # (quality 88): the sky, the rock realized, the station, the ion current, render distance 2, a rock at x = 2,000,000 and at
    # z = 2,000,000, and the sky outside the envelope. All of them stay in run/matrix-<variant>/screenshots/, and every step's framebuffer hash and lit-pixel count
    # is in the witness file.
    mkdir -p "${evidence_dir}/keyframes"
    convert_image="$(command -v magick || command -v convert || true)"
    [ -n "${convert_image}" ] || echo "WARNING: neither magick nor convert is installed: no key frames were kept" >&2
    for variant in ${variants}; do
        for shot in 1-far-sky 3-rock-near 4-station-near 5-anomaly-glyph 7-render-distance-2 13-x2000000-near 14-z2000000-near 15-x29999000; do
            png="${repository_root}/${run_dir}/matrix-${variant}/screenshots/${variant}-${shot}.png"
            [ -f "${png}" ] && [ -n "${convert_image}" ] \
                && "${convert_image}" "${png}" -quality 88 "${evidence_dir}/keyframes/${variant}-${shot}.jpg"
        done
    done
    sed -E 's/[[:space:]]+$//' "${summary_file}" > "${evidence_dir}/summary.txt"
    # Which shader pack the fourth variant used, and what Iris made of it (the pack is fetched, never committed).
    case " ${variants} " in
        *" sodium-iris-pack "*)
            {
                echo "shader pack: ${shader_pack}"
                sha512sum "${mods_source}/shaderpacks/${shader_pack}" | cut -d' ' -f1 | sed 's/^/sha512: /'
                echo "Iris's settings after the run (run/matrix-sodium-iris-pack/config/iris.properties):"
                grep -v '^#' "${repository_root}/${run_dir}/matrix-sodium-iris-pack/config/iris.properties" 2>/dev/null || true
            } > "${evidence_dir}/shaderpack.txt" ;;
    esac
    # What each client reported: the mods, the renderer, every pixel count, hash and frame time, in the order it ran.
    for variant in ${variants}; do
        grep -h 'MATRIX-WITNESS [A-Z0-9]' "${report_dir}/space-renderer-matrix-${variant}-client.log" 2>/dev/null \
            | sed -E 's/^\[[^]]*\] \[[^]]*\] \([^)]*\) //; s/[[:space:]]+$//' > "${evidence_dir}/witness-${variant}.txt" || true
    done
fi
echo "==> done; the summary is ${summary_file}" >&2
[ "${matrix_failures}" -eq 0 ]
