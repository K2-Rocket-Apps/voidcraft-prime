# Halcyon fighter flight verification

The fighter slice belongs to #437 (seat input and assists) and #308 (camera), with the design in
[ADR-0140](decisions/0140-halcyon-fighter-flight.md). #283 still owns throttle/autopilot, and #439–#441
retain the prerequisites for automatic vector-thruster allocation and committed-pose visuals.

## Reproducing the live run

With JDK 17, Xvfb, libX11 and libXtst available, run:

```sh
scripts/halcyon-fighter-flight-smoke.sh
```

Reserve the Gradle build directory for the entire run. It launches a dedicated server and two real
clients: Pilot flies the production Halcyon through its existing chair, while Witness observes the
moving hull and mounted pilot. XTest supplies physical key and mouse events; labelled `boundary-mouse`
beats additionally inject known deltas at Minecraft's normal player-turn boundary. The temporary
observer does not set ship force, velocity or pose. Its source and initializer hook are removed on exit.

The harness retains server inspections, client render observations, screenshots and a failing or passing
judgement under `build/reports/halcyon-fighter-flight/`. The judge requires actual body response as well
as admitted stick demand. The detailed coverage and environment variables are in
[`verification/halcyon-fighter-flight/README.md`](../verification/halcyon-fighter-flight/README.md).

## Review and regression checks

Independent review found and corrected two server input lifetime hazards: an already-held Take must
not discard a held input's expiry deadline, and a pending neutral followed by a refused navigation
command must not discard the stop. `SeatInputStateTest` exercises those sequences. Bridge readouts
round-trip all seven assist flags, including each of their 128 combinations.

Client review found that switching back to capital while neutral retained fighter assists. The
destination profile now emits its own neutral intent; the live mode checks inspect the authoritative
hover flag. Pure tests cover bounded mouse accumulation, sensitivity persistence, chase/orbit/zoom
geometry and rolled camera quaternion conventions. A later integration review found inherited camera
state on a direct seat transition; identity changes now reset it. Capital mode waits for all held axis
keys to be released after a profile switch, including opposing keys that cancel numerically, before
accepting a fresh press. Physical integration tests use the production
discovered components, allocator, mass and inertia, including rotation while braking.

The crew-record compatibility review added a schema 1 reader and a frozen legacy fixture instead
of only changing the format pin. Schema 2 writes all seven assist flags; v1 preserves the original
four and defaults the additions off. Crew identity files retain their independent schema version.

Integration with develop's Lumen computer exposed another lifetime hazard: an accepted computer flight
order could be cancelled ten ticks later by the old fighter deadline. Computer maneuver/autopilot
orders now clear the prior queued input and submit the same safe neutral through the chair before
the new order. Throttle and unrelated tools preserve manual input. `SeatInputStateTest` covers both
queued and already-applied input; the live protocol probe submits a fighter packet followed by
computer HOLD, waits beyond the old deadline, and checks the server still reports HOLD. This typed
tool probe uses no external language model. The mode key is F10 because Lumen already owns G.

## Scope of the evidence

Software-rendered clients establish functional behavior, not reference GPU frame-time performance.
OS event injection does not establish how a particular physical mouse feels. Larger capital hulls,
Cosco render-distance photographs and broader Captain command-palette acceptance remain open in
#308/#437. Both issues stay open. The older full combat/torpedo solo-shuttle smoke was adapted to
select capital mode with a physical F10 event and its Java harness compiled; that entire legacy
scenario has not been rerun for this slice. The fighter run checks a fresh W's capital pitch behavior.

Public VSW descriptions and release notes were researched, and official gallery images inspected.
Actual gameplay video could not be accessed; no timestamp-specific behavior or matching VSW flight
feel is claimed. Sources and the exact evidence gaps are recorded in
[`valkyrien-flight-research.md`](valkyrien-flight-research.md).
