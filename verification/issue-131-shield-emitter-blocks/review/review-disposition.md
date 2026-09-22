# Issue #131 review disposition

Two independent reviews, both separate agent contexts, same model family, deliberately different
briefs (research-and-implement vs. adversarial-verify-by-execution).

## Review 1 — implementation-time, found during the session's own testing

1. A broken emitter block's component key was removed from the registry correctly, but the
   region's own emitter list still carried the now-dead key until the ship's next reload —
   invisible to a recharge tick or a hit, since both already read through a dead key, but wrong on
   `/voidcraftdev inspect shield`'s own count. `ShieldSystem#reconcileEmitterAssociations`'s
   removal scan now also drops any key that no longer exists in the registry at all, regardless of
   the origin it once had. See ADR-0047 D5. Closed and re-verified by execution
   (`ShieldEmitterPlacementIntegrationTest#destroyingAnEmitterDegradesOnlyItsOwnRegion` and
   `#placeBreakAndReplace`, both green).

## Review 2 — adversarial, separate agent context, brief: fixture-rig regression, tick ordering,
## classifier math, bounded performance, test quality, general code quality

Blockers found and closed by execution:

1. `scripts/block-built-shield-smoke.sh` was committed without its executable bit
   (`-rw-r--r--` instead of the `-rwxr-xr-x` every sibling smoke script carries, and the bare
   invocation `CONTRIBUTING.md` documents would have failed with "Permission denied"). Fixed with
   `chmod +x`.

Not treated as a defect, after independent verification:

1. The reviewer's own copy of this directory briefly lacked `block-built-shield-smoke.txt` at the
   moment it checked — a timing artifact between two agents running concurrently in the same
   session, one writing the smoke script and this one reviewing at the same time, not a gap in the
   delivered diff. The reviewer re-ran the script itself against a real dedicated server
   end to end and confirmed the underlying claim was already true before its own run: negative
   control (zero emitters, no fixture installed), four placed emitters correctly associating to
   FORWARD/AFT/PORT/STARBOARD, a broken emitter's region count dropping back to zero, and a
   resolved (non-refused) `shield hit` outcome.
2. Fixture-rig regression risk (the review's highest-priority stated concern) — traced by code
   (the `ComponentOrigin.PHYSICAL`-only gate in `onComponentEvent` and
   `reconcileEmitterAssociations`) and confirmed by forced re-runs (`--rerun-tasks`, not relying on
   Gradle's up-to-date cache) of `DevFixtureRigTest`, `DevFixtureFlightTest`,
   `DevFixtureSixAxisTest`, `CascadeFixtureTest`, `PowerFixtureTest`, and
   `ThrusterPlacementIntegrationTest` — all green.
3. Tick-phase ordering (`onComponentEvent` at P2, `ensureBank`'s reconciliation at the same P2/P6
   pass geometry refit already uses) — traced end to end against `VoidcraftBootstrap.startTick`,
   no path found where reconciliation runs against a stale geometry or gets skipped when it should
   run.
4. `ShieldClassifier.classifyLocalPoint` vs. `classify` — verified by hand that both apply
   byte-for-byte identical offset/normalise/tie-order arithmetic, and independently re-derived the
   `hullExtensionReassociatesToTheGeometryThatMoved` test's geometry by hand rather than trusting
   it.
5. Bounded performance — confirmed `reconcileEmitterAssociations` reads only a per-ship capability
   index and no-ops when nothing changed, observed empirically in the live smoke run's bank
   revision counter (one bump per real change, not per tick).
6. Test quality — all three new test files reviewed line by line; none found vacuous, including the
   oracle test, which was confirmed to read real per-region wattage/energy figures rather than
   re-deriving its own answer.

## Re-verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build
bash scripts/block-built-shield-smoke.sh
```
