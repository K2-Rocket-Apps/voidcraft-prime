# Issue #153 — what a real client draws when a guided round is in flight

Screenshots of the real `ProjectileRenderer`, drawn by a real development client against synthetic
but real-store launch and trajectory data. This is the "Manual" item in the issue's Verification
section, and the first of the two things
[PR #180](https://github.com/CrazyMan28/voidcraft-prime/pull/180) deliberately left the issue open
for. Read the limits below before treating any of it as more than it is.

| File | What it is |
|---|---|
| [`01-torpedo-near.png`](01-torpedo-near.png) | a torpedo, full detail, 10m, night sky behind |
| [`02-torpedo-far.png`](02-torpedo-far.png) | the same torpedo past its 96m glow-only threshold, 110m out |
| [`03-missile-near.png`](03-missile-near.png) | a missile, full detail, 10m, night sky behind |
| [`04-missile-far.png`](04-missile-far.png) | the same missile past its 64m glow-only threshold, 80m out |
| [`05-both-near-contrast.png`](05-both-near-contrast.png) | a torpedo and a missile in one frame at close range — the "distinguishable" criterion |
| [`06-both-far-glow-only.png`](06-both-far-glow-only.png) | both families at 110m, both past their own glow-only threshold, still distinguishable by glow colour |
| [`07-culled-beyond-radius.png`](07-culled-beyond-radius.png) | 210m, past the 192m interest radius: no round is drawn, and the ground/horizon prove the camera is looking at a real scene |
| [`08-impact-1-before-impact.png`](08-impact-1-before-impact.png) / [`08-impact-2-after-impact.png`](08-impact-2-after-impact.png) | a torpedo, then gone the tick after its impact event |
| [`09-miss-1-before-miss.png`](09-miss-1-before-miss.png) / [`09-miss-2-after-miss.png`](09-miss-2-after-miss.png) | a missile, then gone the tick after its miss event |
| [`10-intercept-1-before-intercept.png`](10-intercept-1-before-intercept.png) / [`10-intercept-2-after-intercept.png`](10-intercept-2-after-intercept.png) | a torpedo, then gone the tick after its intercept event |
| [`shots.txt`](shots.txt) | the harness's own log: every shot, the measured range, the level of detail it selected, and, for the terminal-event pairs, whether the round's track survived |
| [`capture.sh`](capture.sh) | takes all of the above |
| [`ProjectilePreview.java.txt`](ProjectilePreview.java.txt) | the temporary harness `capture.sh` needs, kept as `.txt` so no build tool picks it up |

## How these were taken

`ProjectilePreview` runs entirely from the client tick. Unlike Issue #149's `BeamPreview`, it needs
no Valkyrien Skies fixture ship: `ProjectileTracks` is world-space only, so the harness poses the
spectating camera directly in world coordinates. For each scripted shot it calls
`ProjectileClientState.acceptEvent` and `ProjectileClientState.acceptSnapshot` — the exact methods
`ProjectileClientNetworking` calls after decoding a real `voidcraft:projectile_event` /
`voidcraft:projectile_snapshot` packet — and then asks Minecraft for a screenshot of the frame the
real `ProjectileRenderer` drew.

Everything that decides what the pixels look like is the shipped code: `ProjectileClientState` and
`ProjectileTracks`, `MunitionVisualStyle`'s per-family table, `ProjectileBodyDetail`'s range
decision, `ProjectileBodyGeometry`, and `ProjectileRenderer`'s additive pass.

**The launch and snapshot are the one synthetic part.** This build has no live-fire developer
command, so the harness supplies the origin, velocity, and munition kind a real packet pair would
have carried. The wire path itself is covered by `ProjectileEventPacketTest`,
`ProjectileSnapshotPacketTest`, and `ProjectileBroadcastHookTest`; what these screenshots show is
what the client does with a committed launch and trajectory once it has one.

Host: PLACEHOLDER_HOST, Xvfb `PLACEHOLDER_RESOLUTION` software rendering (llvmpipe), Fabric Loom
`runClient`, Minecraft 1.20.1, Java 17, GUI hidden, no shader mod and no resource pack.

## What was proved

PLACEHOLDER — filled in from `shots.txt` once the capture has run.

## One criterion resolved by the repository owner, not by this harness

Criterion 4 reads "A torpedo and a point-defense round are visually distinguishable." As PR #180's
body states, this is unsatisfiable as literally written: `MunitionKind` has exactly two members,
`TORPEDO` and `MISSILE`, and per ADR-0036 Decision 3 point defense never spawns, tracks, or
broadcasts an interceptor round at all — there is no PD round to draw and never was. The repository
owner confirmed, in closing Issue #153, that the criterion is satisfied by the distinction that
actually exists: the `MunitionKind` families a launcher fires are visually distinguishable, shown
here in `05-both-near-contrast.png` and `06-both-far-glow-only.png`. This is not this harness
reinterpreting the criterion; it is recording a decision made on the issue.

## What was not proved

- **One host, one software rasterizer.** These were taken under Xvfb with llvmpipe on a headless
  container, not a real GPU driver, exactly as `scripts/client-smoke.sh` says of every client run on
  this host. They say nothing about a real GPU, a shader mod (out of scope), or frame rate under
  load — a screenshot has no frame rate.
- **The launch and snapshot events are synthetic**, as above, in exactly the sense Issue #149's
  fire events were: nobody has watched a server-resolved launch from a real launcher draw on a real
  client, because no developer command can fire one.
- **The interpolation between snapshots is not exercised here.** Each shot pushes one snapshot and
  screenshots shortly after; `ProjectileTracksTest` is what pins the interpolation, extrapolation,
  correction, and hold policy Issue #152 built, against no client at all. What these frames show is
  what `ProjectileRenderer` draws for a pose that store produces, not the smoothness of the curve
  between two arrivals.
- **The intercept screenshots do not isolate Issue #156's kill flash.** `ProjectileClientState`
  fires `InterceptFlashEffects` for an `INTERCEPT` event as well as forgetting the track, because
  that is the shipped behaviour; if the flash is visible in `10-intercept-2-after-intercept.png` it
  is that separate, already-shipped system, not something this issue built.
- The world is superflat and open sky; there is no hull, no greebling, and no other ship or player
  for a round to be seen against.

## Reproducing it

The harness is deliberately not part of the mod. To take the captures:

1. Copy `ProjectilePreview.java.txt` to
   `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/projectile/ProjectilePreview.java`.
2. In `VoidcraftClientBootstrap.onInitializeClient`, after the `ProjectileRenderer.registerAll()`
   call, add
   `dev.voidcraft.adapter.fabric.client.projectile.ProjectilePreview.register();`.
3. Under a Java 17 toolchain: `verification/issue-153-projectile-vfx/capture.sh`. Output goes to
   `build/reports/projectile-vfx/` unless a directory is given. It needs a display and nothing
   else — no ImageMagick, no ffmpeg, and no `-Dvoidcraft.devCommands=true`, because the harness
   asks Minecraft for its own screenshots and needs no developer command. On a headless host it
   falls back to `xvfb-run`, which means software rendering.
4. **Revert steps 1 and 2.** They must never be committed.
