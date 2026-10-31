# Appearance tool: real-client acceptance

`capture.sh` runs the development client with its integrated server and copies `AppearanceTour.java.txt` into the
client source tree for one run (it is removed again on exit; a killed run leaves it behind, and the script refuses to
start until it is removed by hand, together with its `AppearanceTour.register()` line in `VoidcraftClientBootstrap`).

The harness acts only as a player does: `MultiPlayerGameMode.useItemOn` for a right-click, `startDestroyBlock` for a
left-click, `useItem` for a right-click in the air, the sneak key binding, and the panel's own widgets pressed at their
own positions. It reads each outcome from both sides: the integrated server's chunk records and blocks, read on the
server thread, and the client's records, preview and what the chunk mesher is told to draw.

```bash
verification/appearance-tool/capture.sh
```

`APPEARANCE_TOUR_KEEP=1` copies the frames as JPEG into `captures/`. Software rendering under Xvfb, so no frame time is
recorded; the server tick times during the bulk sweep are the integrated server's.

## What it checks

1. Off hand: right-clicking a stone block with gold in the off hand records gold over stone on the server, tells the
   client, leaves the block stone on both sides with a full-cube collision shape, and the mesher draws gold.
2. Sneak + right-click restores it on both sides.
3. The panel: right-click opens it; search, pick lapis, Box mode (2 each way), Preview on shows 25 previewed blocks
   with nothing asked of the server; Apply closes the panel, clears the preview, and the server records exactly the
   25 wall blocks inside the box.
4. Corners: left-click marks A, sneak + left-click marks B, neither breaks a block; right-click in the air opens the
   panel on the box; Apply restyles all 45 wall blocks diamond.
5. Block changes: `/setblock` to dirt drops the record; `/setblock` to air keeps it and placing stone back shows
   diamond again; a player breaking a block drops its record and a block placed there again is plain.
6. A ship: `/voidcraftdev ship spawn drone`, a block of hers restyled from the off hand (recorded in her shipyard
   chunk, her block unchanged), then a 5x5x5 box on her from the panel; `/vs teleport` turns and moves her and every
   record is still there and drawn.
7. Save and quit, reopen: the wall's records and the ship's come back from the save and the client is sent them.
8. Bulk: a 40 x 20 x 40 block of stone (32,000 blocks) restyled from two corners; every block is recorded, and the
   slowest integrated-server tick while the sweep ran is logged and must stay under 50 ms.
9. Restore from the corners leaves no record in the wall.

The judge then counts colour in the middle of each frame (gold, lapis, diamond, planks) so the world, not the held items
or the panels, decides the frame checks.

## Last run

Not yet recorded.
