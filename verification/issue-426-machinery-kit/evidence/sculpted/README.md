# Sculpted revision runtime evidence

These captures qualify the original sculpted replacement, rather than the rejected cuboid kit.
`preserved-files.json` records each original artifact's SHA-256, byte count and preserved name.
Logs use lossless gzip compression; receipts and PNGs retain their original bytes.

| Folder | Exact capture | Scope |
|---|---|---|
| `endeavour/` | `20261011T152936Z-6b9c2e42` | 154 powered-ship photos: all 51 item/world pairs, 29 directional IDs in six facings, 21 families in actual active/offline/damaged states, and the real placed-engine burn. |
| `cosco/` | `20261011T190631Z-3161a499` | Three camera counts from the actual 41,250-component ship. The distant view has zero loaded machinery and shows sky; nearby views carry positive visibility evidence. |
| `family-gallery/` | `20261011T150301Z-68515584` | 156 appearance-fixture photos: front, quarter and held views for every registered item, Creative palette and resource reload. These do not establish powered state. |
| `windows-server/` | `20261011T153815Z-fdd31200` | Dedicated-server boot, save and normal shutdown with the documented isolated Windows Loom compatibility probe. All three Voidcraft client package prefixes are absent from the class-loading log; pins are unchanged. |
| `full-build/` | `sculpted-final-full-build.log` | Build success in 14m 1s, 8,190 tests and all baseline gates; summary aggregated from 1,284 root/subproject JUnit XML reports. |

The immutable at-run asset index is `sources/asset_pipeline_index.json`. All three model capture
receipts identify its SHA-256 `127fbe9a55d310c0b17b8af28df0bb1bb7ef40468aa8b48dcef7012ec3d58a4d`.
The copied `SculptedFamilyGallery.java.txt` matches its at-run source hash.
`MachineryKitCapture-endeavour-at-run.java.txt` exactly reproduces the Endeavour's staged source
hash. The later harness changes only the fixture's explanatory log, correcting its already
executed three-cell pitch and endpoint z=78. The older z=38/deck=469 message is retained in the
original receipt; it is not a measurement of the actual rail or authoritative component count.

The final Endeavour has 288 base / 470 fitted components. Its overview contains 455 loaded
machinery cells and 387 frustum candidates. Nineteen active families use the connected sample
rail; jammer and decoy activity uses normal authoritative Tactical commands at the EWAR rack.
The burn follows the actual received plume from placed main-engine component #89 through
34 completed main framebuffer passes. The screenshot precedes the estop command; the receipt
does not assert that the server applied estop. Frustum counts include hidden geometry and
do not measure occlusion or GPU draw calls.

The server helper's command is documented in `../../acceptance.md`; it preserves the strict
approved dependency state. The four alternating, frame-identified laptop runs are preserved under
`hardware/`; all twelve mean/p95 budgets and all 51 actual baked model caps passed. Standard Linux
CI and owner fullscreen input/merge approval remain separately required.
