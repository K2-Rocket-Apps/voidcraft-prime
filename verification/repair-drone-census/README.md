# Repair drone bay census (Stage 1, epic #777)

Block-level census of the five preset hulls for the repair drone bays, taken on `develop` at
`5eede4082577dd4cbacf569b31314e9ab3e115bb` on 2026-11-23. It is the evidence behind the
[design spec](../../docs/superpowers/specs/2026-11-23-repair-drone-system-design.md) section 7 and ADR-0172 D5.

- `census-results.json`: per-bay tallies of every compartment, door layer, launch corridor, crew passage, power tie-in
  and Bastion shaft layer/ring, plus 43 pass/fail checks (all pass).
- `tool/run.sh`: reproduces it. It compiles `tool/Census.java` against the repo's own hull blueprint sources (two
  scenario-runtime classes are replaced by census-only stubs in `tool/stubs/`, so no Minecraft is needed), dumps each
  blueprint to `out/<ship>.tsv`, then runs `tool/verify_census.py`. Needs JDK 17+ and python3 with numpy and scipy.
- `tool/dump-sha256.txt`: hashes of the dumps this result was taken from; a rerun on the same commit gives
  byte-identical dumps.

Classification: a cell is a blueprint block id, `INTERIOR_AIR` (air not connected to the outside) or `EXTERIOR_AIR`.
"Protected" means anything other than plain hull/armour/markings/lights; conduits are reported separately because
they stay and become the bays' power tie-ins.

Summary:

| Ship | Bay | Result |
|---|---|---|
| Endeavour / E2 / E3 | `E-DB1` x 4..6, y 2..4, z -14..-12, dorsal door y 5 | 23 interior air + 3 hull + 1 light strip; door 9 plain hull (E2 capital hull plate); corridor y 6..15 90/90 exterior air; deck and riser conduits present |
| Strake | `S-DB1` x 10..12 / `S-DB2` x -12..-10, y 3..5, z -28..-26, door y 6 | 27 hull plating carved each; corridors y 7..16 90/90 exterior air; crew passages and conduit tie-ins clear |
| Bastion | hall x -9..11, y 30..33, z -91..-74 + six 4 × 4 shafts | hall 1,512 interior air, empty; shafts y 34..39 plain armour layers; sky corridors y 40..51 all exterior air; rings plain armour only |
