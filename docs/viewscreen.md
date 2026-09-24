# Main viewscreen

Issue #215 adds a physical `voidcraft:hull_camera` and `voidcraft:viewscreen`. Place a powered
camera on a ship hull, face it toward the exterior direction to show, then place adjacent screens
with the same face. A contiguous solid rectangle from 1×1 through 8×5 becomes one panel; any hole,
mixed face, ninth column, or sixth row is intentionally refused rather than partly rendered.
Right-click a panel for the full-screen view and its instrument overlay.

The server selects and persists the same-ship camera link. A panel does not accept a component key
from another ship and a client does not choose the link, discover a ship, load a chunk, or request
entities. The panel's state is therefore a useful diagnostic:

| State | Meaning | Display |
|---|---|---|
| `LIVE` | healthy selected camera with served power | current exterior target |
| `DEGRADED` | served camera below 50% health | amber scanlines and exterior target |
| `UNPOWERED` | selected camera has no served allocation | steady static with `UNPOWERED` text |
| `NO SIGNAL` | no same-ship camera, destroyed/missing/inoperative link, or invalid panel | steady static with `NO SIGNAL` text |

The camera load is 4 W. Power topology convergence is asynchronous, so a new camera can report
`UNPOWERED` for a tick after a conduit edit before the allocator publishes its next result.

## Render budget

The renderer is local presentation over the already-loaded client level. It never changes server
visibility or tracking.

| Limit | Value |
|---|---:|
| pooled exterior targets | 2 |
| target resolution | 512×288 |
| full refresh distance | ≤16 m |
| distant refresh interval | every third frame, >16–48 m |
| maximum player distance | 48 m |
| panel bound | 8×5 tiles |

`motionReduced` in `config/voidcraft-accessibility.json` replaces degraded motion with deterministic
static/noise and text. All failure states retain their text label in the full-screen overlay.

## Client evidence harness

The client harness intentionally lives beside captures rather than in the shipped mod. It is the
place to collect the required rest, translation/rotation, `NO SIGNAL`, `UNPOWERED`, `DEGRADED`,
and 0/1/2-target timing evidence. See
[`verification/issue-215-main-viewscreen/README.md`](../verification/issue-215-main-viewscreen/README.md)
for its setup, host record, measurements, and limits. It must be copied into the client source tree
only for the run and reverted afterwards.
