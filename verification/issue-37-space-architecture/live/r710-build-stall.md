# The R710 ship-build stall, and `sync-chunk-writes`

Live runs 5 and 7 froze the server thread for **20–38 s each time an Endeavour was built** while both
players were online; run 5's third build passed Minecraft's 60 s watchdog and crashed the server.
Pre-generating the arena (run 7) did not help. This is how the cause was found, on 2026-10-06, with the
host otherwise idle.

## Where the server thread waits

Sixty `jstack` samples, 1.5 s apart, during run 7's four-Endeavour build. In 35 of them the server
thread was inside one call chain:

```
net.minecraft.class_1937.method_8402            Level.getChunk (synchronous)
org.valkyrienskies.mod.common.assembly.ShipAssembler.moveBlocksFromTo(ShipAssembler.java:290)
org.valkyrienskies.mod.common.assembly.ShipAssembler.assembleToShipFull(ShipAssembler.java:127)
org.valkyrienskies.mod.common.assembly.ShipAssembler.assembleToShip(ShipAssembler.java:347)
```

Valkyrien Skies' assembler, driven by the `ship_assembler` item `VsTestShipFixture` uses, waits on the
server thread for the new ship's shipyard chunk — a chunk in a claim that has never existed. In 33 of
the 34 samples where the server waited there, the single chunk-IO thread (`IO-Worker`) was inside
`RegionFile.write` (`class_2861.method_21874` / `method_21870`).

## Why that is slow on this host

```
dd if=/dev/zero of=dsync.test bs=4k count=300 oflag=dsync   ->  175 kB/s   (23 ms a write)
dd if=/dev/zero of=plain.test bs=4k count=300               ->  850 MB/s
dd ... bs=1M count=2048 conv=fdatasync                      ->  29.3 MB/s  (sustained, durable)
```

With `sync-chunk-writes=true` (Minecraft's default) region files are opened for synchronous writes, so
every chunk save waits for the virtual disk. A fresh chunk at `FULL` reads its neighbourhood through
the same IO thread, and those reads queue behind the saves. With no player online there is little to
save and the build barely stalls (an Endeavour built with no player connected stalled 0 s twice).

## A/B, same churn-then-build sequence, one player online

The player is sent to a fresh area, left 25 s, sent 1 km away (so the old view unloads and saves), and
an Endeavour is built beside them. Server warnings over the following 45 s:

| `sync-chunk-writes` | round 1 | round 2 | round 3 |
|---|---|---|---|
| `true` | 3.4 s + 7.9 s behind | 23.9 s + 3.4 s | 4.8 s + 26.6 s |
| `false` | 2.4 s | none | none |

Run 8 (both players online, `false`): one Endeavour built in 2 s by the console's timestamps, with no
"can't keep up" warning (run 7: a 21.7 s stall); four in 13 s, again with none (run 7: 78 s, and both
clients timed out); six in 22 s, with one warning of 2.0 s behind.

## The decision

The owner chose `sync-chunk-writes=false` for the R710 (2026-10-06), after the trade-off was laid out:
a Minecraft crash or restart loses nothing either way, since the data is already with the kernel; a
VM, host, or power failure can lose up to ~30 s of chunk writes more than the 5-minute autosave already
risks, and rarely leaves one chunk torn (Minecraft regenerates it). The alpha's battle worlds are
match-scoped (#335), so a freeze every time a ship spawns is the worse failure. The R710 has no UPS
yet; revisit with a UPS or a battery-backed RAID write cache before a persistent world (#332, #334)
runs on it. A Proxmox `writeback` cache would not help: guest flushes are still honoured, so
`O_DSYNC` writes still wait for the disk.

Every other performance script in this repository already set `false`; `scripts/space-live-run.sh`
was the exception, and now sets it too.
