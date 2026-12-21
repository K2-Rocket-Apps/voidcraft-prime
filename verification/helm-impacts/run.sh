#!/usr/bin/env bash
# Use a disposable instrumented checkout. Supply mode, a unique run name and recorder display.
set -eu
export ASCENT_MODE="${1:?mountain, vertical or pair}" CRASH_TAG="${2:?run name}" DISPLAY="${3:-:84}"
export LAUNCH_Z="${LAUNCH_Z:--100}"
export WATCH_LENGTH="${WATCH_LENGTH:-1850}"
out="$PWD/build/helm/$CRASH_TAG"
mkdir -p "$out" run
test ! -e "run/saves/helm-crash-$CRASH_TAG"
cat >run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:8
narrator:0
tutorialStep:none
maxFps:40
OPTIONS
Xvfb "$DISPLAY" -screen 0 1280x720x24 -nolisten tcp >"$out/xvfb.log" 2>&1 &
display_pid=$!
trap 'kill "$display_pid" 2>/dev/null || true' EXIT
export LIBGL_ALWAYS_SOFTWARE=1 LP_NUM_THREADS=2 ALSOFT_DRIVERS=wave ALSOFT_CONF="$out/alsoft.conf"
printf '[wave]\nfile = %s/audio.wav\n' "$out" > "$ALSOFT_CONF"
setsid ./gradlew runClient --offline --no-daemon --console=plain --max-workers=2 -Dvoidcraft.devCommands=true -Dvoidcraft.bridgeDiagnostics=true >"$out/client.log" 2>&1 &
launcher=$!
video=''
until grep -qE 'ASCENTTOUR (DONE|FAILED)' "$out/client.log"; do
    if ! kill -0 "$launcher" 2>/dev/null; then tail -28 "$out/client.log"; exit 1; fi
    if [ -z "$video" ] && grep -q 'step stand' "$out/client.log"; then
        date +%s.%N > "$out/video-start"
        ffmpeg -loglevel error -nostdin -f x11grab -video_size 1280x720 -framerate 20 -i "$DISPLAY" -pix_fmt yuv420p -vcodec libx264 -threads 2 -preset ultrafast -crf 19 "$out/screen.mp4" &
        video=$!
    fi
    sleep 1
done
if [ -n "$video" ]; then kill -INT "$video" || true; wait "$video" || true; fi
# A completed tour still has a live integrated server. Let Minecraft flush
# the shipyard chunks and saved data before inspecting the world.
if grep -q 'ASCENTTOUR FAILED' "$out/client.log"; then
    kill -TERM -- "-$launcher" || true
    exit 1
fi
wait "$launcher" || { tail -28 "$out/client.log"; exit 1; }
test -s "run/saves/helm-crash-$CRASH_TAG/level.dat"
# The client can still finish its tour and save after the VS thread dies.
if grep -F '[Physics thread/ERROR]' "$out/client.log" | grep -qF 'VS PHYSICS THREAD CRASHED'; then
    echo "Host physics thread stopped during the flight. See $out/client.log" >&2
    exit 1
fi
grep -q "All dimensions are saved" "$out/client.log"
grep -E 'ASCENTTOUR|plate centre cell|HELMTRACE|HELMHIT|HELMSTEP|HELMNATIVE|HELMCUT|HELMCHANGE|HELMPAGE|HELMSPLIT|HELMENERGY|HELMBALANCE|HELMPAID' "$out/client.log" >"$out/trace.log"
grep 'ASCENTTOUR DONE' "$out/client.log"
