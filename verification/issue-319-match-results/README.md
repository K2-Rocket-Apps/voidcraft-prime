# Match results live witness (#319)

`MatchResultsWitness.java.txt` is temporary evidence tooling, never part of the shipped mod.
`scripts/match-results-smoke.py` compiles it against Loom's existing pinned launch classpath,
installs its separate client entrypoint in **generated** development outputs, and restores those
outputs on exit. It never edits production source and never invokes Gradle. Run no Gradle process
while it is active.

Prepare the normal development outputs with `./gradlew build` and generate the Loom client
argument file with a prior `runClient` launch. Then run:

```text
python scripts/match-results-smoke.py
python scripts/match-results-smoke.py --preview-only --out build/reports/match-results-preview
```

The first command starts one real dedicated server without the developer command flag and two
distinct real clients. The server checks the developer suite is absent, starts a production
`vcmatch start 1 10`, and waits for its time-limit draw. Both clients report the decoded match UUID
and SHA-256 of their public projection, then save Minecraft's own framebuffer. The runner requires
identical public results, a corresponding server archive containing both participants, and clean
actual-font audits. It waits for the natural reset to IDLE and verifies a positive durable reset
duration with unchanged frozen statistical totals. The opaque match UUID is public; participant
UUIDs and actor keys are excluded.

The maximum-roster preview uses the production public codec and screen: four ships, 64 actor
histories, both sides, all eight roles, all five weapon families and four awards. Every damage
total is `Long.MAX_VALUE`; every other counter is `Integer.MAX_VALUE`. It captures Summary,
Ships and Crew at a 320×240 GUI and a 640×360 GUI, visits every row, checks the actual Minecraft
font rectangles and button labels for clipping/overlap, visits every selected ship and crew detail,
and captures the first detail and last AI crew rows.
Ellipsized labels have full-value tooltips. Screenshots come from `Screenshot.grab`, not a
simulated renderer or an operating-system screenshot.

Issue #490 extends the same witness with bounded illustrative victory, draw and viewer-relative
defeat fixtures, all encoded/decoded by the production public codec. These are screenshot inputs,
not fought matches, and never enter the production-delivery UUID set. Their crew/ship/side totals
are conserved; the maximum-counter fixture deliberately tests numeric bounds rather than plausible
combat. The runner also changes Minecraft's actual GUI scale to 3 (427×240 at a 1280×720 window),
audits every table/detail page, and exercises final-row keyboard selection. The original #319
captures remain historical evidence; [#490's evidence](../issue-490-results-hud/README.md) records
the redesigned screen separately.

On Windows the Java helper has no console window and the witness hides its GLFW window after
startup. `--visible` keeps the rendering windows visible. On Linux run on a real GPU display or
provide `DISPLAY` under Xvfb. Rendering still uses a real Minecraft client in either case.

Logs, JSON records, screenshots and the PASS/FAIL report are under
`build/reports/match-results-live/`. A preview alone does not establish server publication,
participant delivery, production combat credit or dedicated-server authority. A real time-limit
draw does not establish live kill/assist attribution; the production-pipeline integration tests
cover that separately. Do not describe this run as passed until its report was executed and
every required assertion passed.

Final execution on 2026-10-13 passed all 31 checks with both clients on match
`250c8ee3-e81f-4de7-b084-e11ff7817955`. The final run uses Issue #315's fixed space arena and includes
the card/table screen, all selected detail audits and a natural reset with final durable timing. See [review.md](review.md)
for the independent review findings, fixes, exact verification commands and limits of the live fixture.
