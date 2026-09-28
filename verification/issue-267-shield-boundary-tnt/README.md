# Issue #267 live TNT evidence

`scripts/shield-boundary-tnt-smoke.sh` copies `ShieldBoundaryObserver.java.txt` into the client
source set only for its execution. The observer connects one real development client to the
dedicated server, films the actual block-built target from above its DORSAL face, captures a
baseline and an external-TNT frame with Minecraft's own screenshot API, and logs the real decoded
`ShieldImpactClientState` ripple. The script also installs a temporary probe immediately after
the shield renderer's tessellator completion and asserts it emitted a localized impact-disc draw
while the DORSAL ripple was live.
Its PNG oracle checks changed, brightened pixels in the field annulus around the centered impact,
excluding the TNT flash at the centre. The observer, probe, and renderer edit are restored by the
script's exit trap.

The harness never sends a combat packet or writes a client effect. TNT is summoned on the dedicated
server; the existing production shield-impact broadcast and renderer provide the client result.
