# Seven physical bridge monitors, isolated candidate

This candidate starts from `4538b895` and changes the seven existing physical station blocks:
Helm, Engineering, Tactical, Science, Captain, Damage Control, and Viewscreen console. Each has
one thin upright authored monitor with four alert appearances, a read-only public role readout,
and a bounded client projection of its actual owning hull. The menus retain controls. The
public 13-word snapshot contains no seat-scoped contact, target, keypad, or repair details.

The candidate includes the shared, bounded static-mesh loader/exporter required by these seven
models. `art/bridge-kit/author_bridge.py` can author only the seven station sources. It adds no
machinery, chair, trim, viewport, wall viewscreen, hull camera, or decorative model change, and no
propulsion or combat packet change. The station blocks keep their existing hit and collision
shape, with an empty occlusion shape for their inset visual shell and light blocking at 15.

The integrated-tree screenshots and logs in `evidence/integrated-source-preview/` are historical
owner-preview evidence. That checkout also contained earlier unrelated work. The isolated
candidate needs its own verification and client capture; the live harness and `review.py` in this
directory serve that purpose.

Lightweight checks run while preparing this branch:

```text
python art/bridge-kit/author_bridge.py --destination <temporary-directory> --all
python scripts/asset_pipeline.py export
python scripts/asset_pipeline.py verify
python -m unittest discover -s scripts -p test_mesh_geometry.py -v
python -m unittest discover -s verification/issue-424-asset-pipeline -p test_*.py -v
python -m unittest discover -s verification/bridge-screens-only -p test_*.py -v
```

The author check reproduced all seven committed source directories byte for byte; the export
and verify each reported 133 owned files. The test groups reported 15 mesh, 40 pipeline, and
2 screen-specific passing tests. Java compilation, full build, dedicated-server and live-client
checks are pending at this documentation point. Do not treat source-tree photographs as a fresh
isolated run.
