# Issue #426 machinery kit design

The implementing contract is [issue #426](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/426).
The owner authorized completing that issue, targeting main, with independent GPT-6.1 Sol review
before any push. Prerequisite #424 is closed. The starting main commit is
`9fb8d153a2c11156cd3d958fcf2aae317eedb671`.

Replace the registered power/reactor, shield/sensor/EWAR, weapon/launcher/point-defense, magazine,
and main/lift/maneuvering-thruster models, including their existing light and capital classes.
Use original editable Blockbench sources and deterministic exports. Source-only mount sockets and
gimbal variants are unregistered art for #440; they cannot imply moving thrust.

Use industrial segmented housings, recessed machinery, readable directional mouths, distinct
power/storage/reactor and sensing/shield shapes, restrained material accents, and visible wear.
Geometry establishes the family rather than a renamed cube texture. Choose 32 or 64 pixel textures
and declare per-model quad limits, atlas memory, and dense-frame budgets. Every boundary face needs
its matching cullface; fully hidden faces must be omitted. Preserve existing full-cell selection,
collision, mass and sealing contracts. Do not introduce noOcclusion to bypass culling.

Directional models use canonical north (-Z) facing with a centerline through (8,8,8), rotated by
the existing six-facing blockstates. Thruster facing is exhaust, with force in the opposite
direction. Keep the existing 0.55 m plume offset and cell-center authoritative weapon/launcher/PD
origins; document and verify the relationship between a recessed physical firing path and its mouth.

Most existing machinery lacks persistent operational appearance. Add only a presentation property,
`condition=active|offline|damaged`, whose default is offline. Damaged means committed integrity
below maximum and takes precedence. Active means operational with committed usable power/readiness,
not firing/thrust animation. Unknown or unavailable inputs fail offline. Preserve facing, heat,
load and breaker-open properties. Derive and reconcile appearance through bounded server-owned
work and suppress discovery/topology invalidation for property-only writes. Clients render the
replicated property and never choose it. No force, damage, power balance, or new block ID is added.

Extend #424's source contract narrowly for resolution, model variants, scalar/directional
blockstates, source-only assets, hidden-face omission and culling/budget validation. Keep strict
validation, reproducibility, and owned-export cleanup. Port the heat/load asset checks while
retiring interim artistic constraints on replaced assets.

Completion requires live photographs on a powered Endeavour, all six directional facings and
item/world models, operational/offline/damaged states, functional axis/shape/origin checks, a
baseline/candidate block-render-audit comparison on a named GPU, and Endeavour/Cosco component
counts. Record executable results and limitations; editor contact sheets are review aids.

The available workstation has an RTX 4070 Laptop GPU and Java 17. The Linux shell scripts cannot
run locally because WSL has no distribution and virtualization is disabled. A Windows-native
launcher using the same Java audit harness is being investigated without dependency changes.
Defer GPU runs until the owner finishes Fortnite, then verify the actual OpenGL renderer. Linux
dedicated-server gates use the approved runner concurrency group. These are evidence requirements,
not grounds to mark unfinished work complete.
