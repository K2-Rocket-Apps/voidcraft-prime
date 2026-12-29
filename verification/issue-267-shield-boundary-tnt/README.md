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
excluding the TNT flash at the centre. The observer, probe, and renderer edit are restored by the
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
