# Issue #426 real-client machinery capture

`MachineryKitCapture.java.txt` is a temporary Java client harness. Stage it through
`scripts/client_evidence.py` with package
`dev.voidcraft.adapter.fabric.client.machinerykit` and class
`MachineryKitCapture`; the launcher restores the client bootstrap and removes the
temporary source after the run. The harness creates a fresh superflat world named
`machinery-kit-capture`, starts `/voidcraftdev scenario sandbox ship endeavour`,
and lets the production scenario build, power, and discover the actual Endeavour.
The client must run with `-Dvoidcraft.devCommands=true`. Every photograph is
Minecraft's framebuffer, tagged `MACHINERYKIT SHOT <name>` in the log. A successful
run ends with `MACHINERYKIT DONE`; any failed assertion emits `MACHINERYKIT FAILED`.

Run the independent shot-matrix wrapper on a host display:

```text
python verification/issue-426-machinery-kit/capture.py --expect-renderer "NVIDIA GeForce RTX 4070 Laptop GPU"
python verification/issue-426-machinery-kit/capture.py --profile cosco `
  --expect-renderer "NVIDIA GeForce RTX 4070 Laptop GPU"
```

It supplies the temporary JVM flags, preserves each profile's existing world, and requires all 154
Endeavour photographs or all three Cosco photographs before reporting success. A `DONE` marker alone
cannot excuse a missing registered item, facing rack or condition-family photograph.
The staged temporary source compiles with `./gradlew.bat compileClientJava
--console=plain`; the root project owns the client source set.

Open an owner-controlled Minecraft review with:

```text
python verification/issue-426-machinery-kit/review.py --expect-renderer "NVIDIA GeForce RTX 4070 Laptop GPU"
```

The review opens in full screen without requesting the capture's fixed window
size. The startup deadline ends at `REVIEW_READY`; the client then stays open until
the owner closes it. Closing Minecraft saves the uniquely named world and
preserves owner screenshots; it does not grant merge approval.

For the owner's hands-on laptop review, this stages the same temporary harness with
`-Dvoidcraft.kit.reviewWorld=true` and
`-Dvoidcraft.kit.reviewWorldName=machinery-kit-review-<unique-token>` in a
separate client run. The launcher supplies a fresh, safe world name and retains
that world after the owner closes Minecraft. The harness builds a normal sandbox
Endeavour, places and verifies the 51 registered machinery blocks on her
ship-mounted gallery plus the powered sample rail, then moves the player to the
clear aisle on the gallery deck, returns the player to Creative mode, and shows
the normal HUD. It logs
`MACHINERYKIT REVIEW_READY world=<name> ship=<key> engineShip=<id> registered=51`
only after that handoff. The owner can walk, fly, place blocks, and use the
existing ship consoles and commands. The harness then idles without camera
movement, screenshots, `DONE`, a timeout, or an automatic quit. The review
flag leaves the 154-shot automated capture and the Cosco count profile unchanged.
For a direct manual run without a supplied name, the review world defaults to
`machinery-kit-review`; an existing world with that name is refused so review
never silently reuses or replaces the owner's prior world.

The harness reads the scenario's arena coordinates and component count from its
chat beats, takes the player to the bridge, and resolves the assembled ship through
`VsClientShipTransforms`. The model-space gallery is attached to the ship's dorsal
spine using a 403-cell hull-plate deck, a 66-cell active-sample extension,
and a normal placed conduit rail from the existing conduit at `(0,6,6)`.
Two placed capital reactors feed the rail. Those
blocks add mass, collision, and potential atmosphere topology to this evidence
world; they are not part of the published Endeavour design. The 51 registered
machinery IDs are placed in managed shipyard cells. A connected rail holds one
additional sample per machinery base, each beside a normally placed 64 W
generator. The local sources give each sample a real power path despite the
power graph's 16 W link rating; they add 21 fixture components and must be
included when reading the ship's later component totals. The harness confirms ship
ownership, the original full-cell selection and collision boxes, all baked
condition/facing variants, nonmissing sprites, and each registered item model.
It photographs all 51 world blocks with a matching server-given item in hand and
reuses a six-cell rack to photograph every directional ID in all six facings.
At each facing it compares the server-discovered ship-local gameplay axis and
cell-centre origin with the client blockstate, reversing the axis for thruster
exhaust. It also checks rotated selection and collision shapes.
For every propulsion class and facing it feeds that actual discovered axis to
the production `ThrusterPlumeGeometry` builder and checks its core root at the
forward mouth plus 0.05 m: 0.55 m from cell centre. This verifies the renderer
geometry contract without claiming an idle still photograph shows a live burn.
The server's `ShipFrame.modelAnchor()` defines the explicit conversion from the
discovered raw VS shipyard `ModelPoint` (tens of millions of metres from numeric
zero) to the ship-origin-relative `ActuatorPlumeSample` wire point. The geometry
check uses `ThrusterPlumeOrigin.snapAnchor` to put that mass anchor on the same
quarter grid as the production publication; subtracting an unsnapped mass centre
would quantize the real half-cell centre away from its physical nozzle. It
subtracts the snapped anchor before constructing the bounded sample, composes
that anchor back into the client adapter's sampled model-to-world render matrix,
and compares the rendered core root with the actual raw-model mouth after the
same world transform. It logs all three coordinates for each rack direction.
This exercises the geometry mapping; it does not claim the production plume
stream has published a burn. The separate final Helm photograph below checks
the actual received production stream using the packet's stable model anchor;
no camera-side live centre-of-mass estimate is used to decode it.
Commands never set the `condition` property. Ship/model coordinates are converted
to world camera points through the client VS adapter's render transform; the
authoritative damage command receives a tick-transform world point.

After the 153 static matrix photographs, the harness records the authoritative
server tick and uses normal `/voidcraftdev helm <ship> throttle 100` and
`... forward` commands. The latter demands +Z force. Production intentionally
publishes only a ship's 12 brightest plumes, so the shot selects an unfaded +Z
sample from that real bounded client set instead of
requiring the auxiliary rack thruster to displace a brighter Endeavour engine.
The selected sample must reconstruct to the centre of a real placed block using
the packet's stable anchor. The harness checks its active client block ID and
facing, then cross-checks the server's `PHYSICAL` component, health, type, raw
cell, exact block sample and force axis. It also requires a later committed
propulsion solution with positive forward demand and an actual positive +Z
force command for that same component key. An already-burning trim nozzle may
qualify if the forward Helm solution continues to allocate it; prior presence
alone cannot falsely exclude it. The chosen source may be one of the
original Endeavour's placed main engines or thrusters. It checks class,
intensity, full-detail range, and the shipped renderer geometry's core root
0.55 m opposite the actual force from that exact cell centre, then waits for a
later `WorldRenderEvents.END` on the player's main world pass.
That hook excludes secondary viewscreen passes through `RenderPass.secondary()`
and checks that OpenGL's draw framebuffer is Minecraft's main target. It requires
the same selected physical plume at that completed render callback and again before
capturing `154-live-placed-nozzle-burn` from Minecraft's framebuffer. This avoids
photographing the preceding frame when a packet arrives at end of client tick.
Only after the screenshot callback succeeds does it send the normal Helm
`estop` command; the send log alone does not claim server application. On a burn
failure it attempts the same cleanup command and reports that attempt separately.
The harness never injects a plume packet or writes a fake
client effect. A failed stream, geometry assertion, command or framebuffer
prevents `MACHINERYKIT DONE`.

The 21 distinct registered machinery bases are each checked in active, offline,
and damaged appearances. `active` must appear on a real installed or rail-placed
component after the server projection; `offline` is checked on
an unpowered gallery member; `damaged` must follow an internal-secondary hit
admitted under a temporary-world `actor:1` damage claim. The harness reads the
production material for each exact block ID and sends `armorClass + toughness`
energy, then checks `PenetrationMath` predicts exactly one lost block-integrity
point without destruction. That is 7 energy for registered ship-system machinery
(8 integrity, 3 toughness, 4 armor) and 5 for structural-default machinery
(6 integrity, 2 toughness, 3 armor). It records the physically discovered
component's key and health before the hit, then requires the same key, intact
backing block, and exactly one health point lost in committed server state before
photographing the replicated `damaged` property. The earlier 51-energy live hit
destroyed a standard beam mount because its system block's destroy cost is 28.
Gallery generator
and reactor samples receive a real `/voidcraftdev reactor scram` command, since
an isolated source can otherwise power itself. The EWAR stimulus
opens a normal server-origin Science station session/lease and submits
`EWAR_SET_MODE(BARRAGE)` through `StationGateway`; it does not alter a component
or blockstate directly. The capture fails if a mode, power allocation, component
discovery, damage admission, projection, or client replication does not produce
the requested condition. Check `MACHINERYKIT STATE`, `DAMAGE`, `EWAR`, and command
reply records when a photo is missing. A `DONE` line is evidence of the runtime
assertions only after the actual screenshots and renderer line are preserved.

The first live run found an expected magazine distinction: a full standard
magazine stays active while it is associated with any operational standard
launcher, even when the magazine sits off the power rail. For its offline photo,
the harness enumerates at most 16 physically discovered standard launchers on
the Endeavour, records their nonpresentation blockstate properties, temporarily
removes their blocks through ordinary `/setblock`, and waits for the production
P6 association pass and condition projection. It photographs the unassociated
magazine, then restores and verifies all launchers before damage, item, or facing
capture. No magazine extension, health, or `condition` is written directly.
Component keys can be reminted when these blocks are restored, so the inventory
counts are captured before this stimulus. A bounded 21-family preflight prints
server readiness and client conditions before the photo sequence, making other
fixture gaps visible in the same run; it does not require the magazine to be
offline until after the temporary launcher removal.

For the capital component count, run the same harness a second time with
`-Dvoidcraft.kit.coscoCountOnly=true`. It creates
`machinery-kit-capture-cosco`, builds the actual USS Cosco through the sandbox,
asks `/voidcraftdev ship list`, inspects each returned ship through
`/voidcraftdev inspect component <ship>`, and reports the maximum authoritative
`live=` count as `MACHINERYKIT COUNT Cosco live=...`. This avoids deriving a
count from the hull generator or an unfiltered, capped component listing.
The Endeavour count comes from the scenario's `components discovered` beat before
the evidence deck changes the ship; a second `inspect component` records its
actual post-fixture `live=` count. The count-only Cosco run is intentionally
separate because its million-block build has very different cost and framing.

`MACHINERYKIT COUNT` lines are **whole-ship registry inventory**, not visible
counts. At the powered Endeavour view and at two Cosco views, `MACHINERYKIT
VIEW_COUNT` freezes an immutable, at-most-100,000-cell roster of physically
discovered components on the integrated server thread. The client counts how
many of those cells hold one of the 51 machinery block IDs in a loaded chunk,
then transforms each loaded cell's eight corners from ship-local to world space
through `VsClientShipTransforms` and tests its exact world AABB against the
renderer-prepared camera frustum. `frustumCandidates` means loaded machinery
cells intersecting that photographed camera frustum. It includes geometry hidden
behind other blocks and does not count GPU draws or occlusion results. The
Cosco profile takes a nearby count shot, a close exterior machinery shot from
outside her starboard upper hull (`09-cosco-close-machinery`), and a distant shot
framed from her full ship extent (`10-cosco-whole-ship`). The first two require
nonzero loaded frustum candidates. The full-extent view may exceed the client's
12-chunk load range; its measured zero is logged with
`qualification=outside-client-load-range` rather than misreported as visible
machinery. That view remains a real screenshot of what the client drew, and the
near/close views carry the camera-view count evidence.

The hardware comparison is `verification/block-render-audit/BlockRenderAudit.java.txt`
run against the untouched baseline tree and the Issue #426 candidate with the
same GPU, window/options, and frame scenes. Its `BLOCKAUDIT` quad/atlas/frame
markers are the performance evidence; this harness supplies Issue #426's
operational and visual evidence. Until both real client runs and their logs have
been inspected, this README records a capture procedure, not a passing result.
