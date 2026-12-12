# Collision mass feedback

On 2026-12-12 the dedicated server ran VS 2.4.11 KRUNCH_CLASSIC, Java 17.0.17, Linux x86-64.
The [table](table.md) contains each removal. [Step samples](steps.jsonl) retain the last step before the
mass changed, the first changed step and three following steps. Positions are metres, velocities m/s,
angular velocities rad/s, mass kg and linear momentum kg m/s. The reference is the first occupied cell
by X, then Z, then Y at recording start. See [ADR-0179](../../docs/decisions/0179-collision-mass-feedback.md).

Stock Strake was cut directly. A preliminary stock Endeavour run exhausted its remaining 2,335 cells
during the side cut. Both reported Endeavour runs therefore used a 10 × 20 × 25 stone load on +X, clear
of the two +Z cuts. The 5,000-block result measures this loaded configuration.

```sh
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh b8-coast-endeavour b8-contact-endeavour b8-contact-strake b8-coast-strake
python3 scripts/collision-mass-feedback-analyze.py build/reports/runtime/collision-range/feasibility-<tag>.json
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh b4-bedrock-strake-80
```

Separation requires more than 0.10 m at every tracked anchor for three consecutive physics steps.
A return within 40 ticks while the original removal is pending, reserved or consumed can spend only
the increase in closing energy. A zero-work return keeps the original deadline. A missing pose does
not prove separation. The next-bound propulsion test changes the mass from 1,000 to 600 kg and moves
the centre by 1 m. At 0.1 m/s² the demanded thrust falls from 100 to 60 N with no net torque.

The [bedrock run](bedrock.json) recorded one 6,694,382,729 J pulse. Three commits removed two
cells each and spent 120,000,000 J in total. The ship separated with the remainder pending and
nothing reserved. Its last approach speed was 78.68 m/s. The fastest subsequent sample was
37.03 m/s. The judge also checks for missing samples, refused edits and ledger mismatches.

The flight regression checks the committed solution read by PropulsionInspector for lines 2–4 of
`inspect flight`, including the tick stamp after the carve.

The [post-review repeat](bedrock-repeat.json) spent the same budget across three commits and
reached 37.02 m/s after contact. The 300-tick trace had consecutive physics steps, no dropped
records, no refused transaction and no ledger mismatch.
