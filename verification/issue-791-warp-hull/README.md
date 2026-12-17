# Warp hull visibility

Issue [#791](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/791) tracks cases where the hull disappears after
warp while independently rendered equipment or effects stay visible.

## Reproduced cause

The dedicated server carried two real clients aboard the Endeavour to Mercury. The server and both observers held the
ship's 20 active columns and 2,436 blocks in eight populated sections. One observer reached the new position while its
client still published the hull more than 2.3 million metres from the arrival point. In another run an observer had
compiled hull meshes and eight transporter equipment draws submitted in the sampled interval, while its player camera
drew zero hull sections. The ship appeared as the pose converged.

Valkyrien Skies 2.4.11 eases the logical client ship transform 70% of the way toward the network transform per tick.
It then interpolates between the previous and current transforms for rendering. The measured error fell by a factor
of 0.3 per tick, matching the first interpolation. A warp applies a discontinuous server position, so both passes now
use the new transform for a move over 2,000 metres, the distance already used by the client drag guard. Ordinary
motion and custom providers still use the same Valkyrien Skies call path. The client adapter changes only the two
default callbacks in the pinned engine. The checks compare position vectors and do no additional mesh work.

The [LAN archive](../2026-11-23-lan-playtest/README.md) records unavailable client deck chunks after arrival. The
controlled unwatch and rewatch also showed a short mesh rebuild interval after the client held the blocks. Two clients
recovered the full census. The LAN report's exact duration and any permanent missing-block case remain unconfirmed.

## Run the regression

```bash
Xvfb :91 -screen 0 800x600x24 -nolisten tcp &
Xvfb :90 -screen 0 800x600x24 -nolisten tcp &
python3 verification/issue-791-warp-hull/run.py warp-check
```

Run with Python 3 and Pillow installed. Use two free displays or pass `--displays A B`. The harness starts one dedicated server and two development clients,
and uses their own game directories under `build/reports/warp-hull/warp-check`. It temporarily compiles the witnesses
into the development build. Run other Gradle commands after the harness finishes. Use `--skip-assets` if the Loom asset
index already exists and the installed assets are enough for the visual test.

The first two phases carry both players on real warps to Mercury and Earth. The third stalls both render threads while
the server drops and restores tracking interest. The last brings a fresh client into range beside the existing observer.
The judge checks the active columns, sections, block-state digest, camera and rendered sections against the server's
census. For an exterior view, it can also verify the textured hull in the captured framebuffer against the sky.
It reports the time to recovery and requires complete blocks in a later sample. Re-run the judge on a saved trace
with `python3 verification/issue-791-warp-hull/judge.py <report-directory>`. Each client's `screenshots` directory has
the in-game framebuffer. The equipment count records render submissions.

The pre-fix [trace](evidence/before.txt) and [Mercury arrival frame](evidence/before-arrival-WarpB.png) show the failure.
