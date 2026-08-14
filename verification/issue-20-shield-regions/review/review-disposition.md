# Issue #20 review disposition

Independent review: GPT-5.6 Sol, separate context, adversarial brief
(authority, ties, frame version, live-adapter honesty, vacuous tests).
Agent id `9d185f22-c98c-4e98-9d73-f76f94786a60`.

## Blockers found and closed by execution

1. Production did not bind `frameOf` or listen for lifecycle. `ShieldSystem`
   now implements the lifecycle listener, `bindActiveFrames` runs after P2 in
   `VoidcraftBootstrap`, and fake-adapter tests fail if that path is removed.
2. The VS-style test rebuilt a `ShipFrame` by hand. It now calls
   `VsConversions.frameOf` through a `BodyTransform` proxy (a Java implementor
   of that interface is a public-signature architecture violation).
3. `ShieldHitPlan` named no ship; commit of ship A's plan onto ship B now
   refuses.
4. Load restored emitter keys without validation. Install sanitises against
   the live registry.
5. `committedThisTick` survived idle ticks. `beginTick` clears it.
6. Surface occupancy normalised one epsilon by the smallest half-extent.
   Occupancy is now metre-true per axis.

## Not treated as an acceptance failure

Two Minecraft clients and a dedicated-server projectile are Issue #49 / #25.
The required two-observer spoof test is the same projector pattern Issue #9
used; transport is not this issue's.

## Re-verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build
```
