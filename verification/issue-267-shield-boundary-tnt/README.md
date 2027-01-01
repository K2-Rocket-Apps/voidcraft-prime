# Issue #267 live TNT evidence

`scripts/shield-boundary-tnt-smoke.sh` copies `ShieldBoundaryObserver.java.txt` into the client
source set only for its execution. The observer connects one real development client to the
dedicated server, films the actual block-built target from above its DORSAL face, captures a
baseline and a moving external-TNT contact frame with Minecraft's own screenshot API, and logs
the real decoded `ShieldImpactClientState` ripple. The script also installs a temporary probe
(`install-render-probe.py`, which refuses to run when any of its anchors does not match exactly once) and asserts
the hit was drawn in the frames before the capture. Legacy draws a hit as its localized impact disc, counted after
its tessellator has ended. Plasma, the default, draws no disc. It lights the hit on its shell in the PLASMA skin
pass, and throws arcs and sparks only above ground, with motion and flashes allowed. So a Plasma frame counts when
its skin pass carried the watched hit: an impact begun after the capture was armed, at a shell point within 6 m of
the TNT's world column, which is on the target alone. It counts only once `PlasmaShield.draw` has returned true,
and once a frame however many parts it drew. `shield-capital-tnt-smoke.sh` installs the same probe.
Its PNG oracle checks changed, brightened pixels in the field annulus around the centered impact,
excluding the TNT flash at the centre. It first refuses a baseline that was not finished: more than 560 pixels from the
impact the two captures must look the same (`--still-beyond 560`). That was 200 until 2026-12-31; Plasma lights the
whole shell, whose lit pixels end 518 px from the centre of the 1280x720 capture. Before that it refuses a baseline
that shows only sky: at least a quarter of it must be unlike its sky (the top sampled row). The observer takes the
baseline (`capture-finished`) only on proof that the view is drawn: the line from the camera into the ship meets a block
of hers and her own section is built, every chunk within one of the camera's and the target's whose surface section is
in view is in the client's level with that section built, a quarter of the picture is unlike its sky, nothing is
queued, and all of that has held with the picture still for two seconds. "In view" is the game's own test
(`ShieldBoundaryGround.java.txt`, installed beside the observer): 1.20.1's `setupRender` culls with the frame's frustum
moved back to take in the camera's 8-block cube (`offsetToFullyIncludeCameraCube(8)`), `applyFrustum` keeps only the
sections whose cube it sees, and `compileChunks` builds only those. Until 2026-12-31 every chunk near was asked about,
and run 53026913708 waited 60 s on `ground=13/14` over a finished picture: chunk (2,2), behind the camera, lies 6.7 m
outside that frustum and is never built. A chunk the client does not have yet and the target's own chunk are always
asked about, and with no frustum yet every chunk is. The line now ends `chunksPresent=present/near outOfView=N`, and
the pixel oracle requires the chunks asked about and out of view to add up to those near. `ShieldBoundaryGroundTest`
compiles the rule and runs it on that run's camera with the game's own `Frustum`. The observer gives up after 60 s
and says `(TIMED OUT)`, and logs a `FINISHED-WAIT` line every 5 s with what is missing; the script fails on either. Until 2026-12-31 an empty queue and a still picture were
taken as finished. In run 53005145209 that passed a picture of nothing but sky: in 1.20.1 `hasRenderedAllChunks()` is
only "the compile queue is empty", and the camera had been placed the tick the join's loading screen closed, 55 m from
where the client had stood, before anything round it was queued. Until 2026-12-26 it was taken two seconds after the camera was placed. On a slow CI runner
that photographed an almost empty view: two such runs passed on the ship appearing, and one failed on it with a live
ripple in its second picture. Both captures are kept when the oracle fails. The observer, probe, and renderer edit are restored by the
script's exit trap.

The harness never sends a combat packet or writes a client effect. Two primed TNT entities are
summoned outside the visible bubble with downward motion that crosses its DORSAL shell in one
server tick. Charge accounting proves the first is submitted once at the shell; the second
collapses the face. Another TNT is spawned in the gap between the control ship's roof and its
visible bubble to prove an inside origin bypasses the charged shield while the ordinary blast
damages nearby roof stone. An inside-hull TNT provides a separate control. The production
shield-impact broadcast and renderer provide the client result.

The 2026-10-06 run on `origin/main` `eca686db` plus issue #410 passed: the first moving TNT
drained DORSAL from 96 to 32 exactly once without a hull breach, the second collapsed it,
and TNT spawned inside the bubble gap and inside the hull left the control shield untouched.
The real client capture changed 5,812 pixels in the field annulus. The live world-block smoke
also broke one glass block, left bedrock intact, and delivered both terrain impact endpoints
to its real client tracer. Results are in the local `build/reports/runtime` summaries.
