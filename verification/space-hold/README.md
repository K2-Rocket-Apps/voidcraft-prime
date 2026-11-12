# Space hold: a ship in `voidcraft:space` stops where the pilot lets go

`scripts/space-hold-smoke.sh` (judge: `scripts/space-hold-judge.py`) on a dedicated server with one real
development client under Xvfb, run with `SPACE_HOLD_TEMPEST=1 SPACE_HOLD_EVIDENCE=1`. For the Endeavour, the
Strake and the Tempest, each built in `voidcraft:space` with `ship spawn`, let go by her drydock clamps and held
by the physics engine, the Helm flies Up, All Stop, Down, All Stop, and the judge reads the server's own
`inspect flight` lines.

- `summary.txt`: PASS/FAIL per assertion, the commit and the host.
- `evidence-lines.txt`: every marker, `1a nav:` line (`env=SPACE`) and `9 pose:` line the verdict was read from.
- `*-held.png`, `*-low-held.png`: the client's framebuffer at each hold, aimed at where the server said she was.

Before the fix (the same flight, live): the Endeavour rose at 7.4 m/s through every All Stop and
Down after one Up; the Tempest climbed on at 9.8 m/s. See [`docs/helm-console.md`](../../docs/helm-console.md)
("Flying in space").

It does not show that a seated pilot's keys reach the Helm (the server grant replaces a console's lease), and
Mesa's software rasteriser records no frame time.
