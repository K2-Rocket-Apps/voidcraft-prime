# The crew stay aboard after warp (ADR-0171 Amendment 3)

`verification/warp-crew/capture.sh` runs a dedicated server with one real development client under Xvfb (display
`:81`). The client's player stands in survival on the Endeavour's bridge for two warps:

- Sol to Alpha Centauri, arriving at the default 120 m/s.
- Back toward Sol, ordered ABORT mid-transit (an emergency drop-out).

After each drop-out, the server records the player's position (`data get entity`) and the hull's (`inspect flight`
line 9) at 1, 5 and 15 s. `judge.py` decides PASS or FAIL per assertion. Run nothing else under Gradle meanwhile.

## Runs on 2026-11-22

1. **Hull delivered at rest, nothing else changed.** The drop-out passed (7.4 m from her anchor throughout). The
   arrival failed: at +1 s the player was 85 km back along the lane, and came right by itself by +5 s.
2. **Server watch added.** The arrival failed badly: the player was flung 12,000 km to the world border. The watch
   never fired, because its first-try timestamp overflowed. This run found the client cause (Amendment 3): the
   held player's tick step was kept as velocity when her client transform jumped.
3. **Client step cap and the watch's overflow fixed** (`results/`). All passed. The watch put the player back once,
   on the way into the corridor (`WARP-REPLACE ... 7890896 m ... put back aboard (1/5)`). At 1, 5 and 15 s after
   both the arrival and the drop-out, the player stood 7.4 m from her anchor and did not move against her.
