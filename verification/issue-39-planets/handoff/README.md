# Issue #39 client handoff qualification

This is a disposable qualification experiment for task 1 of the
[approved plan](../../../docs/superpowers/plans/2026-10-15-planet-transitions.md).
It is **not the completed planet prototype**. Production code is unchanged. The recovery coordinator,
six-face charts, equipped ship, crew inventory, observer phases, fault matrix and final measurements
remain later tasks. Do not treat a passing preliminary run as acceptance of Issue #39.

## Run

Use JDK 17, Python 3 with Pillow, the repository's pinned dependencies, and a desktop OpenGL session.
Run from the repository root with no concurrent Gradle or other generated-witness work:

```powershell
python3 -m unittest discover -s verification/issue-39-planets/handoff -p 'test_*.py'
python3 scripts/planet-handoff-probe.py --prepare
python3 scripts/planet-handoff-probe.py --control
python3 scripts/planet-handoff-probe.py --run
python3 scripts/planet-handoff-judge.py --evidence build/planet-handoff-probe/<run>
```

`--control` deliberately runs the unmodified native transfer presentation. The uninterrupted-flight
judge is expected to reject its loading screens and gaps. `--run` adds a temporary read-only geometry
scene and condition-based ownership acknowledgements. Every run creates its own dedicated server,
two real clients, fresh worlds and loopback port. Both GLFW windows are hidden. No normal save is used.

The launcher compiles the archived Java witnesses into generated outputs, temporarily adds their
entrypoints/mixins to generated metadata, and restores those outputs in `finally`. Evidence includes
the actual source compiled for that run, process logs, JSONL observations, every captured framebuffer,
and SHA-256 hashes. Fresh worlds and complete captures remain under ignored `build/planet-handoff-probe`.
Never launch Gradle while these temporary classes are installed.

## What the experiment observes

The rig is a real 7-by-7 VS plate plus a chest holding 13 diamonds. A small, transient physics listener
drives it sideways and keeps it near the test altitude. This is a physics capability fixture, not a
Voidcraft propulsion implementation. Two spectator clients look at the moving hull from nearby while
continually changing their view angle. Their ordinary game rotation is measured on the server in
addition to a sequenced heartbeat; heartbeat acknowledgement alone is not proof that game input works.

The prepared scene contains geometry read from actual hull and destination blocks. Hull geometry stays
in local coordinates and receives live authoritative transforms. It is rendered from the current camera,
not captured as a still image. It has no collision, inventory or simulation authority. At most 2,048 cells
are admitted; the experiment has 1,139. A 65-second lifetime refuses an indefinitely retained preview.
Prepare messages carry the request, ship, epoch and source/destination dimensions. Each crossing injects
wrong-source, wrong-epoch, wrong-ship and stale-request messages, which must leave the valid scene intact.
The later production protocol must enforce the full approved byte/fragment budgets and pose routing.

The judge compares the expected projected terrain footprint with its actual framebuffer colours,
allowing the hull to occlude it. It requires at least 85% terrain coverage and 30% of the projected hull
bounding rectangle. Dark colours are compared by channel ratios: the existing space sunlight pass can
shade the native hull to RGB 24/8/34 and terrain to 12/26/5. Whole-screen purple pixels alone can come
from the sky and are insufficient. Synthetic tests seed frozen images, frozen hull motion, partial terrain,
missing clients, native ownership errors, missing input and missing cleanup checks; they are not evidence.

## Pinned hooks and observed ordering

All integration is confined to disposable witnesses, against Minecraft 1.20.1, Fabric API 0.92.6,
Valkyrien Skies 2.4.11 and the repository's locked core jar.

1. The server reads and sends an immutable geometry snapshot before the native engine operation.
2. Each client's play receiver schedules installation on its client thread and acknowledges preparation.
3. The server runs the native `/vs teleport` operation only after both preparations are acknowledged.
4. The client observes `ShipObjectClientWorld.removeShip` and its loaded-ship collection; passengers are
   moved only after both source representations have disappeared. A fixed five-tick pause is not readiness.
   Source chunk watchers must also drain. The experiment replays an actual `PacketShipRemove` after both
   clients acknowledge absence and waits for both replay observations before moving the crew.
   A narrowly scoped injection treats that already-absent removal as idempotent only while the matching
   handoff is active, a prior native removal was observed, the current native world matches, and the client
   is in the admitted source or destination dimension. A present hull is never protected from removal.
5. Vanilla resets the client level. A temporary `Minecraft.setScreen` injection suppresses only
   `ProgressScreen` and `ReceivingLevelScreen`, and only while live prepared geometry is active.
   Suppression by itself is not the presentation mechanism.
6. Destination data is checked separately from rendering. The witness requests at most one native
   asynchronous terrain-section build per client tick, nine total, then calls `LevelRenderer.needsUpdate`
   once and waits for the expected terrain sections to enter the visible list. The native control showed
   that loaded block data could otherwise remain uncompiled; compilation alone left only one column visible.
7. `GameRenderer.render`'s tail records every rendered frame, including nested loading-screen frames.
   The prepared scene hands back to native rendering only after native readiness. The judge requires actual
   native source and destination frames and rejects engine create/removal exceptions.
8. The temporary reload hook releases geometry before resource reload; the Fabric disconnect event releases
   it on connection teardown. Resize is exercised with a live preview at 800-by-450 pixels.

The private renderer reflection and the native-world removal mixin are qualification hooks, not approved
production APIs. Task 8 must replace them with narrowly scoped, tested integration in the proper adapters.

## Containment

After a clean run the launcher hashes every saved world file, writes a synthetic unresolved-ownership
marker in that disposable server directory, and starts the dedicated server with developer commands off.
The Fabric `preLaunch` hook refuses startup before Minecraft world loading. The launcher checks the
specific refusal and requires every world-file hash to remain unchanged. `guard.json` records the result.
This qualifies an early whole-world refusal hook. It does not implement a journal or prove selective
containment; later tasks must connect real unresolved durable records to this boundary.

## Current evidence status

- `control-1792179991`: native loading/terrain gaps rejected; all processes exited normally; boot refusal
  preserved 64 world files.
- `preview-1792180434`: all nine terrain meshes existed, but only one column entered the visible list.
- `preview-1792180527`: visibility refresh restored the full plane, but native removal exceptions remained.
- `preview-1792180745`: projected silhouette checks passed; removal exceptions mean the transfer is rejected.
- `preview-1792180893`: stationary-hull round trip passed the stronger image/log judge and boot refusal;
  both clients observed one actual native removal per crossing. This is preliminary static-fixture evidence.
- `preview-1792198747`: moving hull, exact 50-block destination/zero-source census, cargo 13/0,
  image coverage, active resize/reload/disconnect and boot refusal passed. Native removal is invoked
  twice per crossing and client; the second invocation finds no hull and prints an engine exception.
  Source chunk-watcher drainage did not fix it. This run is rejected.
- `preview-1792295546` and `preview-1792295722`: both moving crossings and lifecycle checks passed.
  Tracing the pinned `Et.i()` post-tick and then all `Fu.sendToClient` calls saw one native removal per
  client/crossing. Neither reproduced the earlier duplicate; they do not prove its original trigger fixed.
- `preview-1792295915`: deterministic replay of the old removal reproduced the same native exception in
  both clients in both directions, with the absent-hull guard disabled. Retained in
  [`evidence/duplicate-control-2026-10-17`](evidence/duplicate-control-2026-10-17/).
- `preview-1792296045`: client B disconnected during login; no crossing ran. Rejected as setup failure.
- **`preview-1792296199`: task 1 qualification passed** with the scoped absent-hull guard enabled.
  Both actual native removals still ran; all four injected duplicates were recorded while the old hull
  was absent; exact hull/cargo counts, moving presentation, real game input, tagged refusals, lifecycle
  checks and the early boot refusal passed. All three processes exited zero; 64 world files were preserved.
  The whole-frame projected terrain minimum was 90.87%, hull bounding-rectangle minimum 48.46%.
  Native calls took 459.45 and 365.76 ms. Across both clients/crossings, source-native frame intervals
  had a maximum of 83.11 ms; the handoff-inclusive maximum was 192.33 ms. These include capture overhead.
  [`summary.json`](evidence/moving-replay-2026-10-17/summary.json) derives the per-client distributions.

The passing archive retains every frame observation/hash and measured pixel coverage, process logs,
boot-guard hashes, source fingerprints and eight selected PNGs. The complete captures remain in the
ignored local run directory. Re-run the probe to produce a full directory for the image judge; the sparse
archive intentionally cannot pass that judge by itself. The coloured proxy, lighting changes and temporary
HUD replacement qualify moving geometry continuity only. Production rendering and the equipped ship/crew
acceptance remain later tasks; Issue #39 is not complete.

Verification used `python3 -m unittest discover -s verification/issue-39-planets/handoff -p 'test_*.py'`
(36 cases), `python3 scripts/planet-handoff-probe.py --run` (the run named above), the image judge it invokes,
`python3 verification/issue-39-planets/handoff/analyze.py --evidence <run>`, and
`gradlew.bat checkFormat --no-watch-fs --console=plain`. The no-watch flag avoids a Windows native
filesystem-enumeration stall observed while regenerating resources; no dependency lock was changed.

Timing includes the cost of synchronous framebuffer capture and PNG writing, with two clients sharing one
machine and a 30 FPS cap. Report frame intervals alongside source-native control intervals. These are
instrumented observations, not a performance improvement claim or the final Issue #39 benchmark.
