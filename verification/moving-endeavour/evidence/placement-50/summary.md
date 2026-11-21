# Endeavour placement at 53 m/s

A Survival player aboard the moving Endeavour attempted ten gold-block placements per build using the same client harness. Each attempt had a predetermined ship-local destination. The dedicated server checked the destination and inventory after each click. Both logs also include the Minecraft client's observed block, neighboring cells and crosshair result.

| Run | Measured speed | Correct destination | Exactly one block consumed | Server found gold at a checked neighbor |
| --- | ---: | ---: | ---: | ---: |
| Baseline | 53.007 m/s | 7/10 | 10/10 | 2/10 |
| Candidate | 53.274 m/s | 10/10 | 10/10 | 0/10 |

On baseline attempts 1 and 5 (zero-based), the intended cell remained air and the server found gold one cell away in the positive Z direction. Attempt 6 also left the intended cell empty and consumed one gold block. Its final destination is unknown. All ten candidate crosshair samples matched the intended face and all ten neighboring-cell checks passed.

The before and after frames in `candidate/` show attempt 0 on the candidate, its measured 53.3 m/s overlay and the stack changing from 64 to 63 as the gold block appears. The client reported zero walking input during these ten placement observations.

Both full runs have a failed acceptance verdict. The candidate verified 10 of 13 discovered consoles. The driver lacked a gravity hold while staging console indices 9, 11 and 12, then threw `NoSuchElementException` in `MovingShipActions.prepareReleaseControl` before it could verify the generator-removal control.

Each run folder contains the original server and client logs compressed with gzip, the judge output, and the recorded checkout HEAD. The recorded harness SHA-256 values match (`1e7578457db05bfe183dc064b067a3e990dc1872054d788aa54a8faaef620cd6`). The baseline HEAD was `11c92ade3fa35ee641464fc1872931941704faa6` and the candidate HEAD was `011c87daaf52bdd33f7c98d0a5bc669db91707f6`.
