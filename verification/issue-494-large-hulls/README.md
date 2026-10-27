# Issue #494: invisible large-hull sections and Strake standard systems

Owning issue: [#494](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/494).
Implementing PR: [#498](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/498), targeting `develop`.
Root-cause/adapter decision: [ADR-0127](../../docs/decisions/0127-canonical-vs-active-chunk-serialization.md).
The screenshots below are unchanged PNGs from Minecraft's actual framebuffer. No generated imagery,
compositing, resource replacement, remeshing, reconnect or distance-reload workaround is used.

## Root cause and causal negative control

The pinned VS create packet reconstructs a hash set with a different iteration order. Its client
delta baseline therefore differs from the server's baseline even though membership starts equal.
Subsequent positional array patches drop two solid columns from Strake's render membership. All
10,782 blocks remain in the client's chunk data; rebuilding meshes cannot restore absent membership.

The adapter now sorts VS's existing packed active-column representation while the common mappers
are constructed, before either side creates a baseline. No dependency pin, schema, interest rule,
world block or gameplay authority changes.

The negative control uses the same final hull, witness, GPU and camera, with only the new mapper
mixin removed temporarily from generated outputs. The wrapper restores the generated config and
witness classes on exit. It reproduces exactly the two photographed missing columns:
`(-1791871,768127)` and `(-1791873,768127)`. Server/client block counts and coordinate/state hashes
still match, while active columns are **42 versus 40**. The normal run holds **42 versus 42**.

| Mapper hook disabled: reproduced defect | Mapper hook enabled: repaired hull |
|---|---|
| ![Strake missing side sections](photos/strake-unpatched-starboard-high.png) | ![Strake complete side](photos/strake-starboard-high.png) |

See [negative-control witness](logs/strake-unpatched-witness.txt),
[negative-control report](logs/negative-control-report.txt), and [Strake witness](logs/strake-witness.txt).
`HULLWITNESS FAIL` in the negative control is the expected reproduced bug; it is never accepted in a
patched run. The actual pinned codec regression also reproduces the unpatched loss in process.

## Fresh-world client matrix

Each hull is built while its real client watches. After setup, the witness binds the authoritative
server's ship ID and requires that exact ID on the client. It checks the expected full block count,
SHA-256 of every non-air block's absolute shipyard coordinate and block state, exact solid-column
membership and exact active-column membership. Every solid column must be active. Snapshots own
their sets; the server census runs on its server thread and is handed back through an atomic reference.
The scan is a one-off verification harness, never a shipped per-tick scan.

| Hull | Server/client blocks | Server/client active columns | Result |
|---|---:|---:|---|
| Strake | 10,782 / 10,782 | 42 / 42 | PASS, equal SHA-256 |
| Tempest | 243,756 / 243,756 | 176 / 176 | PASS, equal SHA-256 |
| Cosco | 1,180,291 / 1,180,291 | 530 / 530 | PASS, equal SHA-256 |
| Endeavour control | 2,410 / 2,410 | 20 / 20 | PASS, equal SHA-256 |

Capital counts include their retained 49-block assembly plate; their blueprints remain 243,707
and 1,180,242 blocks. Endeavour's 2,362-block plan retains 48 plate blocks. Strake replaces its plate.
Each hull has four inspected frames: starboard, port, bow quarter and dorsal. All show complete
hull surfaces; vanilla distance fog softens Cosco's far stern in the bow/dorsal views. Broadside
frames expose both flanks clearly. The distant terrain boundary is outside the ship's block census.

![Tempest complete flank](photos/tempest-starboard-high.png)
![Cosco complete flank](photos/cosco-starboard-high.png)
![Endeavour control](photos/endeavour-starboard-high.png)

[Matrix report](logs/client-report.txt). Per-hull witness text and compressed full client logs are
under `logs/`; all sixteen final frames and the negative-control frame are under `photos/`.

Runtime: Windows x86-64, AMD Ryzen 7 8845HS (8 cores / 16 logical processors), approximately 64 GB
RAM, Eclipse Adoptium JDK 17.0.20, real NVIDIA GeForce RTX 4070 Laptop GPU/OpenGL. Minecraft 1.20.1,
the committed Loader/API/VS pins, normal vanilla rendering, no Sodium, Iris or shader pack. Hidden
GLFW window, 1280 x 720 framebuffer, render distance 32, clouds disabled, `-Xmx8G`. VS load/unload
distances are 800/900 m so the 523 m flagship remains in range. No frame-rate improvement is claimed.

## Dedicated-server separation

[Dedicated report](logs/dedicated-report.txt) and the two compressed boot logs qualify the common
mixin on a headless server classpath with all client outputs and client-only Minecraft removed.
Each boot creates a production Strake through `ship spawn`, saves, then stops and saves all dimensions
again after shutdown begins. The oracle rejects crash reports, tick/mixin/classloading failures and
missing shutdown-save completion. Developer-spawned ships intentionally end when the server stops
(`ShipSpawnService.shutdown`); these boots do not claim persistent developer spawns.

The real client matrix uses a real client and integrated server with separate logical threads and
network codec processing. It is not a two-player remote-server or alternate-renderer qualification.
Late join, replacement receiver after unload, subsequent updates and complete removal are covered
with the actual pinned create/delta mappers and wire codec in `VsActiveChunksSerializationTest`.

## Strake fit and combat correction

The old tube at `(0,4,47)` faced its own conduit and nose. The legacy primary Launch path bypassed
the bank's own-hull check, so the old test missed the refusal players saw through TORPEDOES and
ENGAGE ALL. The tube now sits beside the bow beam at `(1,4,52)`, fed at `(1,4,51)`. Refreshing the
blueprint router's flood after routing the beam includes this new branch. She remains 10,782 blocks.
New Strake spawns receive that layout. Persistent older hulls retain their blocks and need that tube/feed
relocated, or a rebuilt developer spawn; the serializer fix applies to them without a block migration.

The standard audit exercises the production placement, discovery, resource and station systems:

| Capability | Evidence |
|---|---|
| Connected plant and breaker | `StrakeHullTest`, `StrakeReadinessIntegrationTest`, main-bus isolation test |
| Lift, hover, propulsion and steering | `StrakeSystemsIntegrationTest` actual block mass/inertia flight checks |
| Six shields | Each charged face absorbs an impact; overload collapses only the selected face |
| Bow beam and torpedo | Target shield hit; guarded salvo spends one round, cools down and reaches an armed impact |
| Three STANDARD phasers | Each discovered STANDARD bank has its full 800-unit capacitor, fires, spends charge and strikes a target |
| STANDARD tractor | Shield refusal, live capture, delivered power, equal/opposite forces, sustained PULL reduces separation, RELEASE |
| Sensors and fire control | Real target disclosure, designation and locked salvo through the crew pipeline |
| Consoles, atmosphere, gravity, airlock, point defense | Existing fit/discovery/readiness and hull integrity/pressure/access checks; shared subsystem suite |

No weaker phaser or tractor fit was discovered. These systems already existed; the new tests
verify them rather than adding duplicate equipment. Endeavour's bow beam, tube and six shields
are also STANDARD. Its two added flank phasers and tractor are LIGHT. Block count is structure
and mass, not an implicit multiplier on frontal weapon power or shield charge.

`StrakeCombatComparisonTest` builds both through the production match staging and swaps arena
sides in a fresh rig. It waits for six full positive-capacity shields, full weapon capacitors,
powered/ready tubes and full magazines; checks complete block counts and intact components; then
gives both identical WEAPONS_FREE ENGAGE ALL crews before advancing a tick. No target, hit or
damage is seeded. It requires admitted energy shots and committed shield/hull consequences on
both opponents. Poses are held at a **60 m clear bow gap**, inside both bow beams' 128 m reach.
This isolates weapons, resources, sensing, point defense and damage; it is not a flight duel or
a universal balance measurement. Unrestricted fake overworld flight was not accepted as evidence
for the production zero-gravity space arena.

Observed 120-second outcomes from the isolated executed comparison:

| Pairing | Strake paid energy shots / admitted hits | Strake blocks lost | Endeavour blocks lost | Match result |
|---|---:|---:|---:|---|
| Strake A, Endeavour B | 61 / 10 | 4 | 239 | DRAW, time limit |
| Endeavour A, Strake B | 61 / 9 | 9 | 125 | DRAW, time limit |

Both ships start with 8 torpedoes and 1,000/1,000 charge on each shield face. The trials commit
7 and 4 armed torpedo impacts in total, with zero duds. Strake continues firing; Endeavour loses
its contact after damage and its automation holds. Both still have capabilities the production
match counts as operational, so the rule correctly reports a draw rather than manufacturing a
Strake victory. [Raw comparison outcomes](logs/comparison.txt) and compressed JUnit/Gradle logs
record the full state. The tube obstruction was a real disadvantage; her larger block count had
never granted a stronger bow beam or shield. No arbitrary health, damage or grade multiplier was added.

## Commands

Executed live (each `--out` must be fresh):

```powershell
python scripts/large-hull-visibility-smoke.py --prepare --out build/reports/issue494-live-1
python scripts/large-hull-visibility-smoke.py --out build/reports/issue494-live-final
python scripts/large-hull-visibility-smoke.py --unpatched --ships strake --out build/reports/issue494-unpatched-final
python scripts/large-hull-dedicated-smoke.py --out build/reports/issue494-dedicated-final
python scripts/large-hull-visibility-smoke.py --prepare --out build/reports/issue494-integrated-live
python scripts/large-hull-visibility-smoke.py --unpatched --ships strake --out build/reports/issue494-integrated-negative
python scripts/large-hull-dedicated-smoke.py --out build/reports/issue494-integrated-dedicated
python -m py_compile scripts/large-hull-visibility-smoke.py scripts/large-hull-dedicated-smoke.py
.\gradlew.bat :test --tests '*StrakeCombatComparisonTest' --console=plain
.\gradlew.bat build capitalScenarioTest --console=plain
.\gradlew.bat checkFormat checkArchitectureSources checkArchitectureBytecode --console=plain
```

The full build plus capital suite passed in **14 m 53 s** after rebasing onto develop
`adbb45fe5a2b1b9803c7f68fb05f622f03b2dede`: 2,865 root/integration tests and 14 capital scenarios,
zero failures/errors/skips. Module suites also have zero failures (their per-module totals and
Gradle's cache decisions are recorded). This includes source/bytecode
architecture, formatting, dependency pins, lifecycle/force evidence and asset gates.
[Build result counts](logs/build-results.txt) and compressed complete Gradle output are archived.
The earlier build on `bfc6de34` also passed; the archived build output is the integrated run above.
All four live hulls, the two dedicated boots and the negative control were re-executed after this
integration. The committed photos and raw runtime logs are those integrated runs. The normal runs
pass every assertion; the negative control again holds every block but loses the exact two original
solid columns. Generated metadata, mixin config and witness classes were verified restored afterward,
and the built mod jars contain no witness class.
The final format/source/bytecode gate command also passed (1 m 14 s); its raw output is archived.

The first matrix exposed oracle gaps fixed by independent review; the strict final matrix is the
accepted evidence. Do not run Gradle concurrently with client captures: their temporary witness
occupies generated outputs. A fresh checkout can prepare and run the final matrix with `--prepare`.
Both mod peers need the fix; mixed patched/unpatched baselines are not qualified. Existing worlds
need no data migration. Dependency upgrades must requalify the narrow mapper hook and actual codec.
