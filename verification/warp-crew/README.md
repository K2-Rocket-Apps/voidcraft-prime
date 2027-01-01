# The crew stay aboard after warp (ADR-0171 Amendment 3)

`verification/warp-crew/capture.sh` runs a dedicated server with one real development client under Xvfb (display
`:81`). The client's player stands in survival on the Endeavour's bridge for two warps:

- Sol to Alpha Centauri, with the crewed ship delivered at rest.
- Back toward Sol, ordered ABORT mid-transit (an emergency drop-out).

After each drop-out, the server records the player's position (`data get entity`) and the hull's (`inspect flight`
line 9) at 1, 5 and 15 s. `judge.py` decides PASS or FAIL per assertion. Run nothing else under Gradle meanwhile.

## Reproducing the crossing checks

Run `python3 -I verification/warp-crew/test_judge.py` first. Its synthetic logs include a different return ship, a
missing move and a player who moves across the bridge but stays the same distance from the anchor. The real check
uses `python3 -I verification/warp-crew/judge.py SERVER_LOG CLIENT_LOG`. The flight must use the same hull for both
jumps, enter the corridor and return to the lane on each, and deliver the crewed ship with zero velocity. During
each stationary interval the judge compares the player offset in all three axes at 5 and 15 seconds against the
1-second offset. The existing 30 m aboard and 3 m drift limits apply.

The fixture starts about 40 km from Sol. It disables environmental hazards on its local server so that heat and
radiation do not destroy the Helm before the crossing. This run makes no claim about exposure to Sol.
The older captures below predate the stronger judge.

## Regression coverage on the current drive

| Failure | Evidence to rerun |
| --- | --- |
| A planet move and warp both claim the ship, the departure world changes, or the charged hull gains mass | `WarpAndCrossingTest`, `WarpMachineTest` |
| A rolled ship picks the wrong player, a seat overlaps another ship or a boat is counted twice | `ShipCrewCarrierTest`, `WarpCrewReturnTest` |
| A later teleport, death or planet placement loses to a stale deck return, or login uses the wrong world | `WarpRejoinTest`, `WarpPutOffWiringTest`, `HeldCrewWiringTest` |
| Departure is cancelled with a reservation outstanding, or an in-flight roster is lost during recovery | `WarpMachineTest`, `WarpArrivalsTest`, `WarpRejoinTest` |
| The opening misses a moving destination or formation, or the bow is not aligned | `WarpHeadingTest`, `WarpTurnTest`, `WarpTurnAnswerTest` |
| A late or repeated fleet sighting plays another flash or extends a sound | `WarpDepartureTest`, `WarpCuesTest`, `WarpTrackTest`, `WarpSightingsTest`, `WarpEarsTest` |
| The sky stays stale, camera shake is applied too early or the orbit panel covers alerts | `ViewscreenPassSchedulerTest`, `ViewShakeHookTest`, `WarpStripPlaceTest` |

## Dedicated server and client on 2026-12-31

On Windows the local launcher used the same witness and commands with Windows process management. At
`a03896f0f` one survival player stayed 7.5 m from the ship anchor at 1, 5 and 15 seconds in each location.
Both the Alpha Centauri arrival and the aborted return measured 0.00 m drift at the precision of the log. Each of
the four moves recorded one rider and zero velocity. This checks the stationary bridge on a real client. Fleet
timing and reconnect coverage in the table above come from automated tests.

## Runs on 2026-11-22

1. **Hull delivered at rest, nothing else changed.** The drop-out passed (7.4 m from her anchor throughout). The
   arrival failed: at +1 s the player was 85 km back along the lane, and came right by itself by +5 s.
2. **Server watch added.** The arrival failed badly: the player was flung 12,000 km to the world border. The watch
   never fired, because its first-try timestamp overflowed. This run found the client cause (Amendment 3): the
   held player's tick step was kept as velocity when her client transform jumped.
3. **Client step cap and the watch's overflow fixed** (`results/`). All passed. The watch put the player back once,
   on the way into the corridor (`WARP-REPLACE ... 7890896 m ... put back aboard (1/5)`). At 1, 5 and 15 s after
   both the arrival and the drop-out, the player stood 7.4 m from her anchor and did not move against her.
