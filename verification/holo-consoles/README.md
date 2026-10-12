# Holographic consoles and `ship spawn` in space: live check

```
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 verification/holo-consoles/capture.sh [out-dir]
```

`capture.sh` runs a real development client with its integrated server on an Xvfb display (`:93` by
default, `HOLO_TOUR_DISPLAY`), films it with ffmpeg, and copies `HoloTour.java.txt` into the client source
tree for the run and takes it out again, as the other tours do. The harness does only what a player does:

1. Creates a world and types `/voidcraftdev space go`.
2. Types `/voidcraftdev ship spawn endeavour` in `voidcraft:space` and waits for the server's
   `[SPAWN] Endeavour spawned as ship#N` reply.
3. Photographs her from three points outside (spectator, GUI hidden).
4. Stands at each bridge console, right-clicks it with `MultiPlayerGameMode.useItemOn`, photographs it, puts
   the pointer over its first key that can be pressed and photographs it again, and presses one key where the
   tour names one (Tactical's green shields, Engineering's Target −, Science's Active).
5. Cuts two holes in her hull with `/fill ... air` and opens Damage Control, Engineering and the Captain's
   display again.
6. Opens the Helm, presses Forward, photographs her under way, and presses All Stop.

Chat is cleared before each frame so it does not cover the console.

## Checks (`capture.sh` prints PASS/FAIL for each)

| Check | From |
|---|---|
| The harness finished | its `HOLOTOUR DONE` line |
| The player was in `voidcraft:space` when `ship spawn` was typed | `HOLOTOUR in voidcraft:space at ...` |
| `ship spawn endeavour` built an Endeavour in space | the server's `[SPAWN] Endeavour spawned as ship#N at cell(...): K components` |
| The client found her beside the player | `found Endeavour ship` |
| Each console opened as its own screen (ten opens) | `HOLOTOUR <shot> opened <Screen> console=true` |
| Every frame named was taken and copied | the PNGs |
| The run was filmed | `holo-consoles.mp4` over 100 kB |

## What it does not prove

- It judges nothing about how the consoles look; a person reads the frames and the video.
- It renders with Mesa's software rasteriser under Xvfb, so it records no frame time.
- The hover frames move the system pointer with `glfwSetCursorPos`; a frame where Minecraft had not yet seen
  the move shows the key unlit.

## Runs

**2026-10-12, Xvfb + Mesa llvmpipe, 1280×720 at GUI scale 2: 16/16 both times.** In
[`runs/2026-10-12/`](runs/2026-10-12/):

- `before/`: the consoles as they were. This run was taken with only the `ship spawn` fix applied, so it is also
  the first live proof that `ship spawn endeavour` builds her in `voidcraft:space` (ship#1 at cell(150000, 129, 2940),
  288 components). Without that fix the survey refuses every site with "has no ground under it".
- `after/`: the holographic consoles, on the branch's final commit, with `checks.txt` (the script's PASS lines),
  `tour.txt` (every `HOLOTOUR` line) and `holo-consoles.mp4` (the whole run, scaled to 960 px).
  - The two `/fill` cuts took out her warp-core room, so the breached frames show the ship at CRITICAL,
    58 pieces of equipment offline and power at 0 %.
  - They opened no breach the atmosphere tracks: Damage Control reads no tasks and no breaches.
