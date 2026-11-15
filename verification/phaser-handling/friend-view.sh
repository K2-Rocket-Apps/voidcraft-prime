#!/usr/bin/env bash
#
# ADR-0149 Amendment 2's two-client check: what another player sees of a player holding a phaser. A dedicated server
# and two real clients under Xvfb: PhaserShooter holds, aims, fires and walks with the rifle and the pistol by its own
# keys; PhaserFriend stands beside, in front of and behind them and photographs (and, with PHASER_FRIEND_VIDEO=1,
# films) what its own client draws. The server console choreographs both (PhaserFriendView.java.txt). Evidence
# tooling, not a gate; it shares Gradle's build outputs, so run nothing else under Gradle meanwhile.
#
# Usage: friend-view.sh [output-dir]   PHASER_FRIEND_PHASES picks "carry" (the rifle walked and sprinted),
#                                     "walkfire" (walking and firing, hip and aimed) and "views" (each side,
#                                     front and back); all by default
# Exit:  0 only when both clients joined, every shot exists, every trigger was taken, the friend's client held the
#        shooter as a remote player for every shot, and nothing reported FAIL.

set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/phaser-friend-view}"
cd "${root}"
if [ -z "${JAVA_HOME:-}" ] && [ -x /usr/lib/jvm/java-17-openjdk-amd64/bin/java ]; then
    export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
fi
export PATH="${JAVA_HOME:+${JAVA_HOME}/bin:}${PATH}"

src="verification/phaser-handling/PhaserFriendView.java.txt"
dest="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/personal/PhaserFriendView.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
backup="$(mktemp)"
cp "${bootstrap}" "${backup}"
display_shooter="${PHASER_FRIEND_DISPLAY_SHOOTER:-:86}"
display_friend="${PHASER_FRIEND_DISPLAY_FRIEND:-:85}"
world="phaser-friend"
mkdir -p "${out}" run
server_log="${out}/server.log"
log_shooter="${out}/client-shooter.log"
log_friend="${out}/client-friend.log"
: > "${server_log}"; : > "${log_shooter}"; : > "${log_friend}"
pid_file="${out}/pids.txt"
: > "${pid_file}"

cleanup() {
    while read -r pid; do
        kill -TERM "-${pid}" 2>/dev/null || kill -TERM "${pid}" 2>/dev/null || true
    done < "${pid_file}"
    sleep 3
    while read -r pid; do
        kill -KILL "-${pid}" 2>/dev/null || kill -KILL "${pid}" 2>/dev/null || true
    done < "${pid_file}"
    cp "${backup}" "${bootstrap}" && rm -f "${backup}"
    rm -f "${dest}"
}
trap cleanup EXIT

cp "${src}" "${dest}"
python3 -I - "${bootstrap}" <<'PY'
import pathlib, sys
path = pathlib.Path(sys.argv[1])
text = path.read_text()
anchor = "        ThrusterLoopClient.registerAll();\n"
if anchor not in text:
    raise SystemExit("bootstrap register anchor missing")
text = text.replace(anchor, anchor + "        dev.voidcraft.adapter.fabric.client.personal.PhaserFriendView.register();\n", 1)
path.write_text(text)
PY
./gradlew classes clientClasses --no-daemon --console=plain -q || { echo "FAIL: compile" >&2; exit 1; }

port="$(python3 -I -c 'import socket
s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()')"
printf 'eula=true\n' > run/eula.txt
cat > run/server.properties <<PROPERTIES
level-name=${world}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
gamemode=creative
difficulty=easy
view-distance=8
simulation-distance=6
max-players=4
online-mode=false
enforce-secure-profile=false
spawn-protection=0
pvp=false
server-ip=127.0.0.1
server-port=${port}
PROPERTIES
rm -rf "run/${world}"

wait_for() {
    local file="$1" pattern="$2" seconds="$3" waited=0
    while [ "${waited}" -lt "${seconds}" ]; do
        grep -qE -- "${pattern}" "${file}" && return 0
        sleep 1; waited=$((waited + 1))
    done
    echo "FAIL: timed out waiting for ${pattern} in ${file}" >&2
    return 1
}

start_client() {
    local name="$1" display="$2" log="$3" dir="run/phaser-friend-$1"
    mkdir -p "${dir}"
    rm -rf "${dir}/screenshots"
    cat > "${dir}/options.txt" <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
skipMultiplayerWarning:true
guiScale:2
renderDistance:8
narrator:0
bobView:false
tutorialStep:none
OPTIONS
    Xvfb "${display}" -screen 0 1280x720x24 -nolisten tcp > "${out}/xvfb-${name}.log" 2>&1 &
    echo "$!" >> "${pid_file}"
    sleep 2
    DISPLAY="${display}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${root}/${dir} --width 1280 --height 720 --username ${name} --quickPlayMultiplayer 127.0.0.1:${port}" \
        >> "${log}" 2>&1 < /dev/null &
    echo "$!" >> "${pid_file}"
}

phases="${PHASER_FRIEND_PHASES:-carry walkfire views}"
has_phase() { [[ " ${phases} " == *" $1 "* ]]; }
send() { echo "$1"; }
pht() { send "tellraw @a {\"text\":\"PHT $*\"}"; }
shot() { pht shot "$1"; sleep 2; }
friend_at() { send "tp PhaserFriend $1 $2 $3 $4 $5"; sleep 2.5; }
shooter_at() { send "tp PhaserShooter $1 $2 $3 $4 $5"; sleep 1.5; }

drive() {
    wait_for "${server_log}" 'For help, type' 900 || { send stop; return; }
    start_client PhaserShooter "${display_shooter}" "${log_shooter}"
    wait_for "${server_log}" 'PhaserShooter joined the game' 900 || { send stop; return; }
    start_client PhaserFriend "${display_friend}" "${log_friend}"
    wait_for "${server_log}" 'PhaserFriend joined the game' 900 || { send stop; return; }
    sleep 15
    if [ "${PHASER_FRIEND_VIDEO:-0}" = "1" ] && command -v ffmpeg > /dev/null; then
        ffmpeg -loglevel error -y -f x11grab -video_size 1280x720 -framerate 15 -i "${display_friend}" \
            -c:v libx264 -preset veryfast -crf 28 -pix_fmt yuv420p "${out}/friend-view.mp4" \
            > "${out}/ffmpeg.log" 2>&1 &
        echo "$!" > "${out}/ffmpeg.pid"
    fi
    for line in "gamerule doDaylightCycle false" "gamerule doWeatherCycle false" "gamerule doMobSpawning false" \
            "time set noon" "weather clear" "fill -8 -61 2 9 -61 30 minecraft:gray_concrete" \
            "fill -8 -60 30 9 -50 30 minecraft:bedrock" \
            "summon husk 0.5 -60 16.5 {NoAI:1b,PersistenceRequired:1b,Silent:1b,Invulnerable:1b,Rotation:[180f,0f]}" \
            "summon villager -3.5 -60 20.5 {NoAI:1b,PersistenceRequired:1b,Silent:1b,Invulnerable:1b}" \
            "item replace entity PhaserShooter hotbar.0 with voidcraft:phaser_pistol" \
            "item replace entity PhaserShooter hotbar.1 with voidcraft:phaser_rifle" \
            "gamemode creative PhaserShooter" "gamemode creative PhaserFriend"; do
        send "${line}"
    done
    sleep 3
    pht gui off
    if has_phase carry; then
        # The rifle's carry on the move: walking, then sprinting, seen from the side and from ahead.
        pht slot 1
        for view in side ahead; do
            if [ "${view}" = side ]; then friend_at -7.5 -60 6.0 -90 4; else friend_at 3.5 -60 16.0 165 6; fi
            shooter_at 0.5 -60 -2.0 0 0
            pht walk on; sleep 0.8
            shot "friend-carry-${view}-walk"
            sleep 0.6
            shooter_at 0.5 -60 -2.0 0 0
            pht sprint on; sleep 0.9
            shot "friend-carry-${view}-sprint"
            sleep 0.5
            pht sprint off; pht walk off; sleep 1.5
        done
    fi
    if has_phase walkfire; then
        # Walking and shooting, filmed from the side at a distance: at the hip, then aimed.
        friend_at -7.5 -60 6.0 -90 4
        for weapon in rifle pistol; do
            if [ "${weapon}" = rifle ]; then pht slot 1; else pht slot 0; fi
            for stance in hip aimed; do
                shooter_at 0.5 -60 -1.0 0 0
                if [ "${stance}" = aimed ]; then pht aim on; sleep 1.5; fi
                pht walk on; sleep 0.6
                shot "friend-walkfire-${weapon}-${stance}-1"
                pht fire; sleep 0.2
                shot "friend-walkfire-${weapon}-${stance}-fire"
                sleep 0.6
                pht fire; sleep 1.2
                pht walk off
                pht aim off; sleep 1.5
            done
        done
    fi
    has_phase views || { pht done; sleep 5; [ -f "${out}/ffmpeg.pid" ] && kill -INT "$(cat "${out}/ffmpeg.pid")"; \
        sleep 2; send stop; return; }
    for weapon in rifle pistol; do
        if [ "${weapon}" = rifle ]; then pht slot 1; else pht slot 0; fi
        shooter_at 0.5 -60 0.5 0 0
        friend_at -2.6 -60 0.5 -90 12
        shot "friend-right-${weapon}-ready"
        pht aim on; sleep 2
        shot "friend-right-${weapon}-aim"
        pht fire; sleep 0.25
        shot "friend-right-${weapon}-fire"
        shooter_at 0.5 -60 0.5 0 -35
        shot "friend-right-${weapon}-aim-up"
        shooter_at 0.5 -60 0.5 0 30
        shot "friend-right-${weapon}-aim-down"
        shooter_at 0.5 -60 0.5 0 0
        pht aim off; sleep 1.5
        friend_at 3.6 -60 0.5 90 12
        shot "friend-left-${weapon}-ready"
        pht aim on; sleep 2
        shot "friend-left-${weapon}-aim"
        pht aim off
        friend_at 0.5 -60 4.2 180 12
        shot "friend-front-${weapon}-ready"
        pht aim on; sleep 2
        shot "friend-front-${weapon}-aim"
        pht aim off
        friend_at 2.6 -60 -2.0 40 12
        pht aim on; sleep 2
        shot "friend-back-${weapon}-aim"
        pht aim off; sleep 1
        friend_at -5.0 -60 3.5 -90 6
        shooter_at 0.5 -60 0.0 0 0
        pht walk on; sleep 0.5
        shot "friend-${weapon}-walk"
        pht walk off; sleep 1
    done
    pht done
    sleep 5
    [ -f "${out}/ffmpeg.pid" ] && kill -INT "$(cat "${out}/ffmpeg.pid")" 2>/dev/null
    sleep 2
    send stop
}

drive | ./gradlew runServer --no-daemon --console=plain 2>&1 | tee -a "${server_log}" > /dev/null

status=0
for who in shooter friend; do
    log="${out}/client-${who}.log"
    grep -q "PHASERFRIEND DONE ${who}" "${log}" || { echo "FAIL: the ${who} did not finish" >&2; status=1; }
done
grep -q "PHASERFRIEND FAIL" "${log_shooter}" "${log_friend}" && { echo "FAIL: a harness failure" >&2; status=1; }
grep -q "trigger taken=false" "${log_shooter}" && { echo "FAIL: a trigger was not taken" >&2; status=1; }
grep -qE "InvalidInjectionException|MixinTransformerError|Mixin apply.*failed" "${log_shooter}" "${log_friend}" \
    && { echo "FAIL: a mixin did not apply" >&2; status=1; }
expected=0
names=()
if has_phase carry; then
    names+=("carry-side-walk" "carry-side-sprint" "carry-ahead-walk" "carry-ahead-sprint")
fi
for weapon in rifle pistol; do
    if has_phase walkfire; then
        for stance in hip aimed; do
            names+=("walkfire-${weapon}-${stance}-1" "walkfire-${weapon}-${stance}-fire")
        done
    fi
    has_phase views || continue
    for name in right-${weapon}-ready right-${weapon}-aim right-${weapon}-fire right-${weapon}-aim-up \
            right-${weapon}-aim-down left-${weapon}-ready left-${weapon}-aim front-${weapon}-ready \
            front-${weapon}-aim back-${weapon}-aim ${weapon}-walk; do
        names+=("${name}")
    done
done
for name in "${names[@]}"; do
    expected=$((expected + 1))
    file="run/phaser-friend-PhaserFriend/screenshots/friend-${name}.png"
    if [ -s "${file}" ]; then
        cp "${file}" "${out}/friend-${name}.png"
    else
        echo "FAIL: shot friend-${name} is missing" >&2; status=1
    fi
done
seen="$(grep -c "friend sees shooter class=RemotePlayer item=phaser_" "${log_friend}" || true)"
if [ "${seen}" -lt "${expected}" ]; then
    echo "FAIL: the friend held the shooter with a phaser for ${seen} of ${expected} shots" >&2; status=1
fi
grep -h "PHASERFRIEND" "${log_shooter}" "${log_friend}" | sed 's/^.*PHASERFRIEND/PHASERFRIEND/' > "${out}/shots.txt"
[ "${status}" -eq 0 ] && echo "ok   ${expected} friend-view shots in ${out}"
exit "${status}"
