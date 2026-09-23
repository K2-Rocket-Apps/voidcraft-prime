# Issue #126 — repair blocks and items, as a real client draws them

Screenshots of the four Issue #33 repair blocks placed in a world, of each repair item's
selected-slot name, and of the two creative tabs those registrations join. This is the manual
item in the issue: place each block and confirm the rendered result. The models, textures, and
`en_us.json` entries are the shipped assets under `modules/voidcraft-client`.

| File | What it is |
|---|---|
| [`world-hull_plating.png`](world-hull_plating.png) | hull plating placed, GUI hidden |
| [`world-power_conduit.png`](world-power_conduit.png) | power conduit placed, GUI hidden |
| [`world-coolant_conduit.png`](world-coolant_conduit.png) | coolant conduit placed, GUI hidden |
| [`world-emergency_cable.png`](world-emergency_cable.png) | emergency cable placed, GUI hidden |
| [`world-all-four.png`](world-all-four.png) | the same four blocks in one frame |
| `name-<id>.png` | that id in the selected hotbar slot, translated name above the bar |
| [`creative-redstone.png`](creative-redstone.png) | the redstone creative tab, window starting on hull plating |
| [`creative-tools.png`](creative-tools.png) | the tools creative tab, window starting on the hull sealer |
| [`shots.txt`](shots.txt) | the harness log: placement, resolved label, missing-model flag, sprite name |
| [`capture.sh`](capture.sh) | takes all of the above |
| [`RepairAssetPreview.java.txt`](RepairAssetPreview.java.txt) | the temporary harness `capture.sh` installs and removes |

## How these were taken

`capture.sh` copies `RepairAssetPreview` into the client source set, registers it from
`VoidcraftClientBootstrap`, and deletes both edits when the client exits. The harness creates a
superflat creative world, places the four blocks with `/setblock`, and asks Minecraft for each
screenshot with `Screenshot.grab`. A shot is logged only from that write's callback.

Before each world shot and each name shot the harness reads the baked model. `DONE` is not logged
if the model is the missing model, if its particle sprite is `missingno`, if the hover name is
still the raw translation key, or if a creative-tab window does not start on its repair row.
`scrollTo(1)` is not used: that aligns the bottom of a shared tab and leaves the cursor on a
later block. `capture.sh` also fails if the client logged
`Missing textures in model voidcraft:`.

Host: the development client under Xvfb when `DISPLAY` is unset, software rendering, Minecraft
1.20.1, Java 17. No shader pack and no extra resource pack.

## What this does not prove

These frames are one machine's framebuffer. They say nothing about a real GPU, and they do not
exercise dedicated-server classloading. Server boot without these assets is `scripts/dedicated-server-smoke.sh`.
The asset gate, including the seeded missing blockstate and the seeded missing item texture, is
`scripts/gate-failure-experiments.sh`.
