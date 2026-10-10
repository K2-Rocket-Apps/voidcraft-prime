#!/usr/bin/env bash
#
# Issue #38 slice 1, live: the data-driven space content as a real player sees it, on a real dedicated
# server with one real development client under Xvfb. Unlike scripts/space-live-run.sh, which records
# numbers, this decides: every assertion below is PASS or FAIL and the exit status says which.
#
# What it does, in order:
#   1. boots a dedicated server on a fresh flat world with -Dvoidcraft.devCommands=true, and records what
#      /voidcraftdev space objects near says is around the Cradle Field, with no client connected;
#   2. installs the temporary SpaceContentWitness harness into the client source tree (restored on exit)
#      and joins one real client as a spectator;
#   3. teleports it to places around the Cradle Field (a disc of 3 km at x = 150,000), facing a target, and,
#      at each, reads the sky the client actually holds and measures its framebuffer:
#        far     10 km out, facing the Cradle: the region is one entry, a dust cloud of angular radius
#                atan(3000 / 10000); then turned to face the Sun, whose disc and corona must add pixels;
#        rim     600 m outside the disc: the region is still one entry, and individual rocks are told too;
#        inside  at the centre: the region's entry is gone and its rocks stand in its place;
#   4. asks the server, at the inside position, which rocks it says it tells an observer there, and
#      requires the client to hold exactly those;
#   5. stops the server, starts it again on the same world with no client, and requires the same rocks, the
#      same fingerprint, the same generation and a byte-identical space-objects.dat (the file the first run left,
#      which since slice 2 holds a record for every object the client's visit made real).
#
# What it does NOT show, and says so: the clients run under Xvfb with Mesa's software rasteriser, so frame
# times from this run mean nothing for a player's hardware and are not recorded; and whether the sky is
# *convincing* is a judgement, made by looking at the three screenshots it keeps.
#
# Usage: scripts/space-content-smoke.sh
#   SPACE_CONTENT_DISPLAY   X display for the client (default :97)
#   SPACE_CONTENT_EVIDENCE  1 copies the screenshots, the summary and the extracted evidence lines into
#                           verification/issue-38-space-content/pr1/ (default 0)
# Exit: 0 only when every assertion passes.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
log_file="${report_dir}/space-content-smoke.log"
restart_log="${report_dir}/space-content-smoke-restart.log"
client_log="${report_dir}/space-content-smoke-client.log"
summary_file="${report_dir}/space-content-smoke.txt"
evidence_dir="verification/issue-38-space-content/pr1"
run_dir="run"
level_name="voidcraft-space-content"
client_dir="${run_dir}/space-content-witness"
control_file="${client_dir}/content-witness-control.txt"
player="SpaceWitness"
display_number="${SPACE_CONTENT_DISPLAY:-:97}"
witness_source="verification/issue-38-space-content/SpaceContentWitness.java.txt"
witness_destination="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/SpaceContentWitness.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

# Where the client is stood, in world metres. The Cradle Field is a 3 km disc centred at (150000, 0).
far_x="140000.5"
rim_x="146400.5"
inside_x="150000.5"
stand_y="128.5"
stand_z="0.5"

mkdir -p "${report_dir}" "${run_dir}" "${client_dir}"
rm -rf "${run_dir}/${level_name}" "${run_dir}/crash-reports" "${client_dir}/screenshots"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${client_log}"
: > "${control_file}"
: > "${log_file}"
: > "${restart_log}"
: > "${summary_file}"

backup_dir="$(mktemp -d)"

restore() {
    set +e
    local client_group="${client_group:-$(grep -E '^CLIENT_GROUP=' "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)}"
    local xvfb_pid="${xvfb_pid:-$(grep -E '^XVFB_PID=' "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)}"
    [ -n "${client_group}" ] && kill -TERM "-${client_group}" 2>/dev/null
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null
    rm -f "${witness_destination}"
    [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    rm -rf "${backup_dir}"
}
trap restore EXIT

if [ -e "${witness_destination}" ] || grep -q "SpaceContentWitness.register()" "${client_bootstrap}"; then
    echo "FAIL: a previous space-content witness harness is still installed; restore it first" >&2
    exit 2
fi
cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
cp "${witness_source}" "${witness_destination}"
python3 -I - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path, encoding="utf-8").read()
needle = "public void onInitializeClient() {"
if text.count(needle) != 1:
    raise SystemExit("client bootstrap initializer signature was not unique")
open(path, "w", encoding="utf-8").write(text.replace(
    needle, needle + "\n        SpaceContentWitness.register();", 1))
PY
grep -q "SpaceContentWitness.register()" "${client_bootstrap}" || {
    echo "FAIL: could not install the client witness harness" >&2
    exit 2
}

server_port="$(python3 -I - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
)"

cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level_name}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=4
simulation-distance=4
max-players=2
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

current_log="${log_file}"

wait_for_line() {
    local pattern="$1"
    local timeout_seconds="$2"
    local waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if grep -qE -- "${pattern}" "${current_log}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

wait_for_client_line() {
    local pattern="$1"
    local timeout_seconds="$2"
    local waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if grep -qE -- "${pattern}" "${client_log}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

start_client() {
    command -v Xvfb >/dev/null 2>&1 || {
        echo "FAIL: Xvfb is required for the live client leg" >&2
        return 1
    }
    echo "==> starting the real client on ${display_number}" >&2
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp \
        > "${report_dir}/space-content-smoke-xvfb.log" 2>&1 &
    xvfb_pid=$!
    sleep 2
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${repository_root}/${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${client_log}" 2>&1 < /dev/null &
    client_pid=$!
    sleep 1
    client_group="$(ps -o pgid= -p "${client_pid}" 2>/dev/null | tr -d ' ' || true)"
    printf 'CLIENT_GROUP=%s\nXVFB_PID=%s\n' "${client_group}" "${xvfb_pid}" >> "${summary_file}"
}

witness_sequence=0
witness() {
    witness_sequence=$((witness_sequence + 1))
    printf '%s %s\n' "${witness_sequence}" "$*" >> "${control_file}"
    wait_for_client_line "CONTENT-WITNESS ${witness_sequence} " 90
}

# Ask the console a question and bracket the answer, so it can be cut out of the log afterwards.
ask() {
    local label="$1"
    shift
    echo "say SPACE-CONTENT-BEGIN-${label}"
    echo "$*"
    echo "say SPACE-CONTENT-END-${label}"
    wait_for_line "SPACE-CONTENT-END-${label}" 60 || true
}

# Wait until the sky the client holds satisfies a Python condition over its parsed fields.
await_sky() {
    local tag="$1"
    local condition="$2"
    local timeout_seconds="$3"
    local waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        witness sky "${tag}" || true
        if python3 -I - "${client_log}" "${tag}" "${condition}" <<'PY'
import re, sys
log, tag, condition = sys.argv[1], sys.argv[2], sys.argv[3]
last = None
for line in open(log, encoding="utf-8", errors="replace"):
    match = re.search(r"CONTENT-WITNESS SKY " + re.escape(tag) + r" (.*)$", line)
    if match:
        last = match.group(1)
if last is None:
    raise SystemExit(1)
fields = dict(token.split("=", 1) for token in last.split() if "=" in token)
for key in ("revision", "received", "total", "star", "planet", "field", "asteroid", "truncated"):
    fields[key] = int(fields[key])
fields["angular"] = None if fields["cradleAngular"] == "none" else float(fields["cradleAngular"])
raise SystemExit(0 if eval(condition, {"__builtins__": {}}, {"f": fields}) else 1)
PY
        then
            return 0
        fi
        sleep 2
        waited=$((waited + 3))
    done
    return 1
}

# Stand the client at x and turn it to face a point on the same height, so each shot looks at something.
teleport() {
    echo "execute in voidcraft:space run tp ${player} $1 ${stand_y} ${stand_z} facing $2 ${stand_y} ${stand_z}"
}

drive_first_boot() {
    wait_for_line 'For help, type' 420 || { echo "stop"; return 0; }
    wait_for_line 'Voidcraft space content: types=' 60 || { echo "stop"; return 0; }

    # What the server says is around the Cradle's centre, before any client has connected.
    ask baseline "execute positioned ${inside_x} ${stand_y} ${stand_z} run voidcraftdev space objects near 4000 500"
    ask status "voidcraftdev space content status"

    start_client || { echo "stop"; return 0; }
    wait_for_client_line 'CONTENT-WITNESS JOINED' 480 || { echo "stop"; return 0; }
    echo "gamemode spectator ${player}"
    sleep 2
    witness hidegui on || true

    # Far out, first looking at the Cradle (the dust band), then turning to look at the Sun.
    teleport "${far_x}" "150000.5"
    await_sky far 'f["field"] >= 1 and f["star"] >= 1 and f["angular"] is not None' 90 || true
    sleep 3
    witness shot far || true
    witness pixels far || true
    witness report far || true
    teleport "${far_x}" "0.5"
    sleep 4
    witness shot sun || true
    witness pixels sun || true

    teleport "${rim_x}" "150000.5"
    await_sky rim 'f["angular"] is not None and f["angular"] > 0.5 and f["asteroid"] >= 1' 90 || true
    witness shot rim || true
    witness pixels rim || true

    teleport "${inside_x}" "151000.5"
    await_sky inside 'f["angular"] is None and f["asteroid"] >= 10' 90 || true
    witness shot inside || true
    witness pixels inside || true
    witness report inside || true
    sleep 2
    witness sky inside-final || true

    # The server's own account of what it tells an observer standing where the client now is.
    ask told "execute positioned ${inside_x} ${stand_y} ${stand_z} run voidcraftdev space objects near 4000 500"
    echo "stop"
}

drive_restart() {
    wait_for_line 'For help, type' 420 || { echo "stop"; return 0; }
    wait_for_line 'Voidcraft space content: types=' 60 || { echo "stop"; return 0; }
    ask baseline "execute positioned ${inside_x} ${stand_y} ${stand_z} run voidcraftdev space objects near 4000 500"
    ask status "voidcraftdev space content status"
    sha256sum "${run_dir}/${level_name}/voidcraft/space-objects.dat" > "${report_dir}/space-objects.after.sha" 2>/dev/null || true
    echo "stop"
}

echo "==> first boot: a fresh world, one real client, three places around the Cradle Field" >&2
set +e
current_log="${log_file}"
drive_first_boot | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 \
    | tee -a "${log_file}"
first_status="${PIPESTATUS[1]}"
set -e
# The file as the first run left it: since slice 2 it holds a record for every object the client's visit made real,
# and the restart must leave exactly that file alone.
sha256sum "${run_dir}/${level_name}/voidcraft/space-objects.dat" > "${report_dir}/space-objects.before.sha" 2>/dev/null || true

pkill -TERM -g "$(grep -E '^CLIENT_GROUP=' "${summary_file}" | tail -1 | cut -d= -f2-)" 2>/dev/null || true
sleep 3

echo "==> second boot: the same world, no client, to see what survives a restart" >&2
set +e
current_log="${restart_log}"
drive_restart | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 \
    | tee -a "${restart_log}"
second_status="${PIPESTATUS[1]}"
set -e

printf 'FIRST_BOOT_EXIT=%s\nSECOND_BOOT_EXIT=%s\n' "${first_status}" "${second_status}" >> "${summary_file}"

echo "==> judging the evidence" >&2
set +e
python3 -I - "${log_file}" "${restart_log}" "${client_log}" "${client_dir}" "${summary_file}" \
    "${report_dir}/space-objects.before.sha" "${report_dir}/space-objects.after.sha" \
    "${first_status}" "${second_status}" <<'PY'
import os, re, sys

first_log, second_log, client_log, client_dir, summary, before_sha, after_sha, first_exit, second_exit = sys.argv[1:10]


def read(path):
    try:
        return open(path, encoding="utf-8", errors="replace").read()
    except OSError:
        return ""


results = []


def check(description, passed, detail=""):
    results.append((passed, description, detail))
    print(("PASS " if passed else "FAIL ") + description + ((" -- " + detail) if detail else ""))


def capture(log_text, label):
    lines, inside = [], False
    for line in log_text.splitlines():
        if "SPACE-CONTENT-BEGIN-" + label in line:
            lines, inside = [], True
        elif "SPACE-CONTENT-END-" + label in line:
            inside = False
        elif inside:
            lines.append(line)
    return lines


OBJECT = re.compile(r"(voidcraft:\S+) (\w+) ([0-9.]+) m ([0-9.]+) rad lod=(\w+) (.*)$")


def objects(lines):
    found = {}
    for line in lines:
        match = OBJECT.search(line)
        if match:
            found[match.group(1)] = (match.group(2), float(match.group(3)), match.group(5), match.group(6))
    return found


def told(found):
    # The client's witness counts asteroids; the pack now also holds a station and wrecks (slice 2).
    return {key for key, value in found.items()
            if value[3].endswith("told to this observer") and value[0] == "asteroid"}


def sky(tag):
    last = None
    for line in read(client_log).splitlines():
        match = re.search(r"CONTENT-WITNESS SKY " + re.escape(tag) + r" (.*)$", line)
        if match:
            last = match.group(1)
    if last is None:
        return None
    fields = dict(token.split("=", 1) for token in last.split() if "=" in token)
    for key in ("revision", "received", "total", "star", "planet", "field", "asteroid", "truncated"):
        fields[key] = int(fields.get(key, "0"))
    fields["angular"] = None if fields.get("cradleAngular", "none") == "none" else float(fields["cradleAngular"])
    fields["asteroidKeys"] = set(k for k in fields.get("asteroidKeys", "-").split(",") if k and k != "-")
    return fields


def pixels(tag):
    for line in reversed(read(client_log).splitlines()):
        match = re.search(r"CONTENT-WITNESS PIXELS " + re.escape(tag) + r" width=(\d+) height=(\d+) bright=(\d+) "
                          r"meanLuma=([0-9.]+) grid=([0-9a-f]+)", line)
        if match:
            return {"bright": int(match.group(3)), "mean": float(match.group(4)), "grid": match.group(5)}
    return None


first, second, client = read(first_log), read(second_log), read(client_log)
CONTENT_LINE = re.compile(r"Voidcraft space content: types=(\d+) regions=(\d+) distributions=(\d+) curated=(\d+) "
                          r"addressable=(\d+) generation=(\d+) fingerprint=([0-9a-f]{16}) refused=(\d+)")

check("both server boots exited cleanly", first_exit == "0" and second_exit == "0",
      "first=" + first_exit + " second=" + second_exit)

# 1. The server boots the default pack on a real dedicated server.
boot = CONTENT_LINE.search(first)
check("the server booted the default pack with nothing refused",
      bool(boot) and boot.groups()[:4] == ("4", "9", "10", "4") and boot.group(8) == "0",
      boot.group(0) if boot else "no content line")
baseline = objects(capture(first, "baseline"))
check("with no client, the server finds the Cradle Field's rocks and the landmark",
      len(baseline) >= 50 and "voidcraft:first_rock" in baseline, str(len(baseline)) + " objects")

# 2. The client joined and the sky it holds is right at each of three places.
check("the client joined the server", "CONTENT-WITNESS JOINED" in client)
far, rim, inside = sky("far"), sky("rim"), sky("inside")
check("far: the client is in voidcraft:space and holds the Sun, a planet and the Cradle as dust",
      bool(far) and far.get("dimension") == "voidcraft:space" and far["star"] >= 1 and far["planet"] >= 1
      and far["field"] >= 1 and far["angular"] is not None,
      str(far and {k: far[k] for k in ("dimension", "star", "planet", "field", "asteroid", "angular")}))
check("far: the Cradle's angular radius is atan(3000 / 10000) = 0.2915 rad",
      bool(far) and far["angular"] is not None and abs(far["angular"] - 0.29146) < 0.005,
      str(far and far["angular"]))
check("far: no individual rock is told about from 7 km beyond the region's edge",
      bool(far) and far["asteroid"] <= 1, str(far and far["asteroid"]))
check("rim: the region is still dust (about 0.70 rad) and rocks are told individually too",
      bool(rim) and rim["angular"] is not None and abs(rim["angular"] - 0.6955) < 0.02 and rim["asteroid"] >= 1,
      str(rim and (rim["angular"], rim["asteroid"])))
check("inside: the region's dust is gone and its rocks stand in its place",
      bool(inside) and inside["angular"] is None and inside["asteroid"] >= 10,
      str(inside and (inside["angular"], inside["asteroid"])))
check("the sky was refreshed as the client moved: three skies, each with a higher count received",
      bool(far and rim and inside) and far["received"] < rim["received"] < inside["received"],
      str([x and x["received"] for x in (far, rim, inside)]))

# 3. The framebuffer shows something drawn, and three different things.
shots = [pixels(tag) for tag in ("far", "sun", "rim", "inside")]
check("each framebuffer has bright pixels: stars were drawn, not a flat violet skybox",
      all(s and s["bright"] >= 150 for s in shots), str([s and s["bright"] for s in shots]))
check("the four framebuffers differ from each other",
      all(shots) and len({s["grid"] for s in shots}) == 4, str([s and s["grid"] for s in shots]))
check("looking at the Sun adds thousands of bright pixels: its disc and corona were drawn",
      all(shots[:2]) and shots[1]["bright"] > shots[0]["bright"] + 2000,
      str([s and s["bright"] for s in shots[:2]]))
for tag in ("far", "sun", "rim", "inside"):
    path = os.path.join(client_dir, "screenshots", tag + ".png")
    check("the " + tag + " screenshot was saved", os.path.isfile(path) and os.path.getsize(path) > 5000,
          path + " " + (str(os.path.getsize(path)) if os.path.isfile(path) else "missing"))

# 4. The server and the client agree on exactly what the observer is told.
server_told = told(objects(capture(first, "told")))
final = sky("inside-final")
client_held = final["asteroidKeys"] if final else set()
check("the server's told set equals the asteroids the client holds, exactly",
      bool(server_told) and server_told == client_held,
      "server=" + str(len(server_told)) + " client=" + str(len(client_held))
      + " onlyServer=" + str(sorted(server_told - client_held)[:3]) + " onlyClient=" + str(sorted(client_held - server_told)[:3]))

# 5. Nothing the renderer did was a failure.
check("no render-thread exception on the client", 'Exception in thread "Render thread"' not in client)
check("the sky renderer never logged a failure", "The space sky failed to draw" not in client)
check("no Voidcraft class failed to load on the client",
      not re.search(r"dev[./]voidcraft.*(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError)", client))

# 6. A restart changes nothing about identity.
again = CONTENT_LINE.search(second)
check("after a restart the same content boots: same counts, generation and fingerprint",
      bool(boot and again) and boot.groups() == again.groups(),
      (boot.group(0) if boot else "?") + " | " + (again.group(0) if again else "?"))
check("after a restart every rock has the same key, distance and level of detail",
      bool(baseline) and objects(capture(second, "baseline")) == baseline,
      str(len(baseline)) + " before, " + str(len(objects(capture(second, "baseline")))) + " after")
check("after a restart space-objects.dat is byte for byte what it was",
      bool(read(before_sha).strip()) and read(before_sha).split()[0:1] == read(after_sha).split()[0:1],
      read(before_sha).strip()[:20] + " | " + read(after_sha).strip()[:20])
status_after = "\n".join(capture(second, "status"))
check("after a restart the content reports procedural placement on",
      re.search(r"space content: .*generation=2 procedural=on", status_after) is not None, status_after[:120])

failed = [r for r in results if not r[0]]
with open(summary, "a", encoding="utf-8") as out:
    out.write("\n# assertions\n")
    for passed, description, detail in results:
        out.write(("PASS " if passed else "FAIL ") + description + ((" -- " + detail) if detail else "") + "\n")
    out.write(("PASS" if not failed else "FAIL") + ": " + str(len(results) - len(failed)) + " of " + str(len(results))
              + " assertions\n")
print(("PASS" if not failed else "FAIL") + ": " + str(len(results) - len(failed)) + " of " + str(len(results)) + " assertions")
sys.exit(1 if failed else 0)
PY
judged="$?"
set -e

if [ "${SPACE_CONTENT_EVIDENCE:-0}" = "1" ]; then
    rm -rf "${evidence_dir}"
    mkdir -p "${evidence_dir}"
    cp "${summary_file}" "${evidence_dir}/summary.txt"
    for tag in far sun rim inside; do
        [ -f "${client_dir}/screenshots/${tag}.png" ] && cp "${client_dir}/screenshots/${tag}.png" "${evidence_dir}/${tag}.png"
    done
    grep -hE "CONTENT-WITNESS|Voidcraft space content|SPACE-CONTENT-|voidcraft:.* (asteroid|curated) " \
        "${client_log}" "${log_file}" "${restart_log}" > "${evidence_dir}/evidence-lines.txt" || true
    echo "==> evidence copied to ${evidence_dir}" >&2
fi

exit "${judged}"
