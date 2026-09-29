# Cosco lag probe — where the frames go aboard the USS Cosco

This harness measures the client lag the owner reported on the USS Cosco (Issue #279). On a
Windows laptop the client dropped from about 300 fps to 9 when the player walked toward a bridge
console about 10 blocks away. It was worse while the ship was flying.

```
verification/cosco-lag/capture.sh [output-dir]      # JDK 17 and Xvfb; default build/reports/cosco-lag
verification/cosco-lag/jfr-summary.py lag.jfr --from <epochMs> --to <epochMs>
```

The run uses a real development client with its integrated server. For the run it copies
`CoscoLagProbe.java.txt` into the client source tree, adds one `register()` line to the client
bootstrap, and removes both on exit.

`CoscoLagProbe` reuses the mechanics of `verification/uss-cosco/CoscoTour.java.txt`: the picker, the
build wait, the briefing places and the hull lookup. It then does what the owner did:

1. It builds the Cosco from the picker.
2. It stands the player at the main bridge's turbolift, about 20 m from the Tactical console.
3. It walks to the console with the movement keys, stands there, walks back, and walks in again.
4. It flies her ahead with the player at the console.
5. It flies her astern with the player in a corridor far from either bridge.

**What it records**
- Every frame's duration, taken from the HUD pass.
- For each phase, one `FRAMES` line: frame count, fps, p50/p95/p99/max, frames over 50 ms and
  100 ms, and the integrated server's average tick time.
- A `HITCH` line, with its wall-clock time, for every frame of 100 ms or more.

`capture.sh` starts a Java Flight Recording of the client JVM (`jcmd JFR.start`, profile settings)
when the first measured phase begins. It leaves the recording as `lag.jfr`. `jfr-summary.py`
slices that recording to a phase's window and prints:
- the render thread's hottest frames;
- the Voidcraft, Valkyrien Skies and Minecraft calls the time was spent under;
- every garbage-collection pause of 20 ms or more.

## Runs

The first run was in progress when this README was written. The results and the fix they led to
will be recorded here.

## What this does not prove

- **Rendering is llvmpipe under Xvfb, on a 4-core VM.** Its frame rate is far below a GPU's, so the
  absolute fps is not the owner's. Only the Java-side cost per frame and the relative change between
  phases carry over.
- **One client on an integrated server.** Server and client share the CPU, as they do in the
  owner's single-player world.
