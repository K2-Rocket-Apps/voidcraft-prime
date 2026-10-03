# Issue #340: where a capital hull rests on her drydock

Evidence for [`docs/uss-tempest.md`](../../docs/uss-tempest.md) ("Her rest pose on her drydock") and
[ADR-0106](../../docs/decisions/0106-capital-hull-profiles-and-the-uss-tempest.md) D9 as amended. Every file is
the output of `scripts/capital-rest-pose.sh` on a real headless dedicated server (a fresh boot and a fresh superflat
world per run, the one build command `voidcraftdev scenario sandbox ship <id> 0 -60 0`, the server's own
`inspect flight` read every four seconds), on this VM (4 CPUs, 15 GB, JDK 17, shared with other work, so a server that
falls behind is part of what is measured). The script prints the tolerance it used; every file says so in its header.

| File | What it is |
|---|---|
| `tempest-free-before.txt` | The Tempest **let go** on #337's code (PR #339 head `b4de350`), before this issue: four batches, eight runs, all outside the tolerance. The first version of the script (drift limit 0.5 m, no `held` or `rose` columns). |
| `tempest-free-poses.txt` | The pose series behind the first batch: a level call, a forty-second slide, then nothing. |
| `clearance-experiments.txt` | Which pylon clearance lets a held Tempest rise: twelve single runs, the experimental hooks that varied the pylons not being in the tree. |
| `tempest-held.txt` | The held Tempest on the code as it is: two batches of six and two under four busy processes, each shown as the script printed it and re-read by the final summarizer, with the samples of the four inconclusive runs. |
| `cosco.txt` | The Cosco, six runs, let go and waited for as before: rest 16.6 to 19.3 s, level, `up` 223 to 228 m. |
| `tempest-free.txt` | The control: the Tempest let go (`CAPITAL_REST_CLAMP=off`) on the final code, three runs, exit 1 by design. |

## What each says it does *not* prove

- A run is a boot. A dedicated server on this VM has fallen behind the clock in some runs (Valkyrien Skies'
  "Too many game frames in the game frame queue" warning, counted in the `lag` column). The poses and the static flag it
  reports then lag the server by tens of seconds: four of the fourteen held runs had a first sample that was an older
  frame (up to 28.7 m from where she stands) and caught up. The script first read those as drifts and exited 1; it now
  marks them INCONCLUSIVE (exit 3), a change made after seeing them and kept visible: `tempest-held.txt` has both
  readings. Nothing was filtered out of the files for lag.
- N consecutive runs inside a tolerance bounds how often a failure can happen (six clean runs cannot rule out a failure
  one run in eight with any confidence; they would show it about half the time). What makes the held Tempest's pose
  trustworthy is the mechanism, a rigid body's static flag, which `DrydockClampTest` and the capital integration
  tests hold; the runs show the mechanism working on a real engine.
- The free release is measured on the code before the clamps. `CAPITAL_REST_CLAMP=off scripts/capital-rest-pose.sh tempest`
  reproduces it on the code as it is.
- A client's integrated server is not a dedicated server. `verification/uss-tempest/` and
  `verification/fleet-tempest/` are the client runs.

## Run it

```
scripts/capital-rest-pose.sh tempest            # six boots, 120 s window each, then `up` for 12 s
scripts/capital-rest-pose.sh cosco 6            # -Xmx6G by default
CAPITAL_REST_CLAMP=off scripts/capital-rest-pose.sh tempest 3   # the free release: expected to fail
CAPITAL_OUT=/absolute/path CAPITAL_GRADLE_OPTS=--offline scripts/capital-rest-pose.sh tempest 1
```

Every option is documented at the top of the script. Wrap it in the shared machine's lock if other work is running.
