# Issue #43 phase 0: one same-dimension move carries any warp hull

The warp drive (ADR-0171) moves a hull twice: into her subspace-corridor slot at ENGAGE and to her lane point at
drop-out. Both moves stay inside `voidcraft:space`. The question this spike had to answer before anything else was
built: does one fenced native move carry a large hull thousands of kilometres within one dimension, intact and
cheaply? ADR-0163's 512-block limit applies to a *cross-dimension* move, which copies the hull's chunks.

## Command

```text
python3 verification/issue-43-warp/phase0/same_dimension_move.py endeavour strake bastion
```

Run nothing else under Gradle meanwhile. For each hull, the script:

1. spawns her in `voidcraft:space` near Sol on a dedicated server with the developer flag;
2. reads her census (`inspect component`) and pose (`inspect flight`);
3. moves her with `/voidcraftdev ship jump <id> x y z`, added for this issue. It is the fenced, qualified native
   route a transfer uses, `VsShipAdapter.beginDeveloperRelocation`, here within one dimension;
4. reads her census and pose again;
5. times the native call from the adapter's own `dev relocation ... elapsedNanos` line.

## Result (2026-11-21, this container: 4 vCPU, OpenJDK 17)

| Hull | Components | Mass | Moved | Native call | Resumed | At target | Components after | Server stalls |
|---|---|---|---|---|---|---|---|---|
| Endeavour | 333 | 2,503 t | 7,071 km | 11.0 ms | yes | (5,002,000, 64, −5,000,000) exact | 333 | none |
| USS Strake | 713 | 10,978 t | 7,071 km | 0.5 ms | yes | (5,004,000, 64, −5,000,000) exact | 713 | none |
| USS Bastion (capital) | 6,415 | 205,783 t | 7,071 km | 0.5 ms | yes | (5,006,000, 64, −5,000,000) exact | 6,415 | none |

The Endeavour's 11 ms is the first call's class loading; the next two are the steady cost.

The log ends with Valkyrien Skies' "Received physics frame update for ship with ShipId ... does not exist" after
each `ship despawn`. That is the engine's own despawn noise, not the move.

## Corridor sector

The default pack's systems sit at sectors (0,0,0), (5,0,−5), (−5,0,5) and (−5,0,−5). Sector (6,0,6) has no system,
region or curated object. Its centre is at least 11,000 km from every system root, and it holds 2,500 slots 20 km
apart. The corridor is reserved there (ADR-0171 D2).

Full log: `build/reports/runtime/warp-phase0.log` (not committed).
