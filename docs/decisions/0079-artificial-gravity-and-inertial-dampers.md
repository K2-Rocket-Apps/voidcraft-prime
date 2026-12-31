# ADR-0079: Artificial gravity and inertial dampers — the crew stands on the deck at any attitude

- **Status:** **Accepted**
- **Decision date:** 2026-09-28
- **Owning request:** the repository owner: "the thing in Star Trek that, if the ship rolls or
  turns, keeps the people upright", for the USS Cosco program. There is no separate GitHub issue
  yet.
- **Verification:**
  - `CrewGravityTest`: the fake world's real frame and block ports, a real `ComponentRegistry`, and a
    ship rolled 70°.
  - `ShipSpaceMotionTest`: the geometry at 0°, 30°, 90°, 135° and −170° of roll.
  - `CrewGravityPacketTest`.
  - `ClientAssetCompletenessTest`, `checkArchitectureSources` and `checkArchitectureBytecode`.
  - `scripts/client-smoke.sh`: every mixin applies at launch.
  - **Live, 2026-09-28** — `verification/artificial-gravity/capture.sh` (PASS, all six checks). A
    real development client stood on the Endeavour's bridge in survival while `/voidcraftdev helm`
    lifted her, rolled her both ways, pitched her, turned her, and rolled her again while the
    player walked forward. Results:
    - 39 samples with her tilted more than 8° (up to 26.9°) had the player held.
    - The player's feet stayed on the bridge deck in her frame; the worst offset was 0.000 blocks.
    - The camera's left axis stayed in her deck plane; the worst |left · ship up| was 0.0000.
    - The horizon tilted past the level deck.
    - With both generators removed by `/setblock`, the server released the player. In the same
      roll, the camera then stayed world-upright while her deck tilted away.
    - The run was filmed, and the screenshots are in `build/reports/artificial-gravity/`.
    - Limit: the dev maneuvers carry the HOVER assist, so her tilt is capped at about 20–27°. A
      90° roll has not been flown live.
  - **Re-run after the server-move fix, 2026-09-28** — `verification/artificial-gravity/capture.sh`
    passed all eight checks, including a new one. The player, held on the bridge, was `/tp`'d 5.16
    blocks across it while she coasted at 8.4 m/s. They ended up there, still held, within 1.62
    blocks, where the allowance for her motion was 2.44 blocks. Before the fix they stayed where
    they had been.
  - **Turbolift under way, 2026-09-28** — `verification/cosco-program-tour/capture.sh`. A turbolift
    ride taken at 31.4 m/s landed the held rider 0.00 m from the pad in her frame.
  - **Client review fixes, 2026-09-28** — an independent review of the client simulation found six
    defects, all now fixed:
    - **Walk speed.** Held players walked a third faster than vanilla: the ×0.91 damping had been
      put in the speed's friction cube. The fix is `ShipSpaceMotion.groundImpulse`, pinned at 4.317
      and 5.612 m/s. A new live check measures 15 ticks of walking: 3.19 blocks, against vanilla's
      2.98 and the old 3.95.
    - **Release fling.** Letting go of a player still over her deck added her velocity on top of
      Valkyrien Skies' own carrying, and flung them along the deck. The hull's velocity is now handed
      over only to a player leaving her deck.
    - **Knockback.** Knockback, a breach's blast (`setDeltaMovement` on the server) and explosions
      never reached a held player. They now enter the ship-frame simulation, through
      `handleSetEntityMotion` and `handleExplosion`.
    - **Terrain culling.** Terrain culling went stale while she turned under a still mouse. The view
      now forces a frustum update every 2° she turns.
    - **Sneaking.** A crouching player could walk off an edge. Vanilla's back-off-from-edge now runs
      in her frame.
    - **Fall limit.** The fall limit was measured from where the player boarded, so walking down
      stairs on a tall hull let them go. It now runs from the deck they last stood on.
    - **Minors:** a sleeper is not held; the jump delay resets on release; a placement named before
      a later server move is dropped; `ShipSpaceMotionTest` asserts that the camera looks where the
      entity looks.

## Context

Valkyrien Skies carries a standing player with a ship only partly:

- `EntityDragger` moves the player's position with the hull each tick and turns them with its yaw.
  It never applies the hull's pitch or roll, and gravity stays world-down.
- A player on a banking deck therefore slides across it and off. That is what ADR-0064 D6/D8
  recorded as "her pilot slid off the Helm", and what the HOVER assist caps attitude at 20° to
  prevent.
- A hard acceleration throws the crew about.
- Only a player *mounted* on a vehicle gets VS's full ship-frame camera. Voidcraft has no seat
  entity, so that never applies.

Star Trek's answer is deck plating that makes "down" the deck, plus inertial dampers that cancel
the ship's own accelerations. Voidcraft's answer has to be server-authoritative, keep VS behind the
Ship API, and cost nothing when nobody is aboard.

## Decision

**D1. A generator is a powered component.**
- The block `voidcraft:gravity_generator` authors `voidcraft:gravity/generator` through ordinary
  discovery (topic `POWER_TOPOLOGY`).
- It is a continuous attached load in `PowerAllocationSystem`, like a sensor array: 10 W for a field
  48 blocks in radius (`GravityGeneratorTypes.TUNING`).
- A point is inside the ship's field when an in-service generator of that ship, served watts in
  the last allocation, is within its radius (`ArtificialGravity.sourceAt`).
- Answering that is one pass over that ship's generators, capped at 256. Nothing is scanned or
  kept.
- Brown-out, damage and destruction all take the field away. A second generator covers for a lost
  one.

**D2. The server decides who is held.** `CrewGravityService.held` holds a player when both are true:
- their feet are in a live field;
- the player's 0.6-block collision footprint overlaps a movement collision top of that ship
  within the bounded three-cell search under those feet, along the *ship's* down.

The second condition is ADR-0006's claim-is-not-occupancy rule: a player beside the hull, inside a
generator's reach but over nothing, is not aboard. The Ship API's `collisionShape` reads the
native movement shape, separately from `BlockSample.solid`'s occupancy and sealing semantics.
Slabs, stairs and other partial blocks support only their actual shape; torches, signs and fluids
do not become floors. Server and client share `DeckSupport` and read the same native movement
shape with the empty collision context; the client reads it within its own adapter boundary.
The search visits at most sixteen cells, including adjacent columns when the body overlaps a
seam or edge. Support ends when the whole footprint leaves, rather than when its centre does.
Unreadable cells remain unknown, preserving the existing bounded hold grace; the client also
waits for every chunk touched by the footprint before simulating movement there.

The feet are found from the eye, `eyeHeight` along the ship's down, because a held player stands
along the ship's up.

`CrewGravityHook` (bootstrap) evaluates every online player every 2 server ticks, using the
existing `VsShipAdapter.shipCarrying` aboard lookup. It tells each player's own client on change
(`voidcraft:crew_gravity`: held flag plus VS ship id) and shows an action-bar message. It runs on
server ticks, ahead of ADR-0059's slow-motion gate, because players move at full speed.
- **A state is recorded only once it has gone out** (`CrewGravityLedger`). A client still joining
  has not registered the channel yet. Recording its state anyway would leave the server holding a
  player whose client never heard, with nothing left to correct it, so an unsent state is offered
  again at the next evaluation.
- **Fall distance is cleared only for a player settled on a deck**, held at this evaluation and the
  one before. A player dropping down a shaft passes the deck search's few cells within one
  evaluation, so the tick that happened to catch the fall never forgives it. Ship motion still never
  deals fall damage to anyone standing on her.
- **A turbolift arrival** where no field holds the rider releases their hold at once, rather than
  at the next evaluation. It applies the same gates as an evaluation: spectators, passengers,
  sleepers and elytra flyers are never held.

**D3. A held player moves in the ship's frame.** On the client (`CrewGravityClient`, reached from
a mixin at the head of `Player.travel`), the local player's feet, velocity and look live in
ship-local coordinates.
- **Collision.** A ship's blocks are stored unrotated in her shipyard, so the tick is ordinary
  Minecraft movement against exact axis-aligned blocks:
  - vanilla's own impulse, friction, jump, sprint-jump and slow-falling numbers;
  - creative flight;
  - ladders;
  - vanilla's 0.6-block step, run through `Entity.collideBoundingBox`.
- **Placement.** The result is carried out through the ship's live tick transform. The entity is
  placed so its eye (and so every ray it casts, and every reach the server measures) is `eyeHeight`
  along the ship's up from the feet.
- **Inertial damping.** The ship's own motion never enters the simulation, so her roll, pitch, turns
  and accelerations never reach the player. That is the damper.
- **Boarding** converts world velocity and look into the ship's frame, lifting the player out of a
  deck they were half inside.
- **Release** (field withdrawn, walked out, generator lost) hands the player back to vanilla with
  their real world velocity: their own motion plus the hull's at that point.
- **A server move re-boards.** A `ClientPacketListener` mixin at the tail of `handleMovePlayer`
  and `handleRespawn` drops the hold whenever the server places the player (`/tp`, a turbolift
  ride, a respawn), without handing any velocity back. The next tick re-boards from where the
  server put them and the facing it gave them. Without this, the carried ship-space feet put a
  held player straight back where they had been: the first viewscreen capture caught a player
  `/tp`'d to a console still standing at the last one.
- **A turbolift names the ship-frame point.** A `/tp` names a world point, and a hull under way
  carries her deck past it in the ticks the move takes to reach the client. A turbolift arrival
  therefore also carries the pad's top in her own frame (ADR-0075). `CrewGravityHook.placed` checks
  the field there with the same rule (`CrewGravityService.heldAt`) and sends it with the rider's
  state, and the client boards on that point. `voidcraft:crew_gravity` gains an optional placement:
  three doubles, validated finite, and accepted only for a held player.
- **Boarding needs a deck.** The client boards only when a block with collision lies within
  three cells under the feet along the ship's down, which is the server's own rule. Right after
  the server moves a player off the ship, its "held" word can lag a tick or two. Boarding with
  nothing under them would drop them through her shipyard until it caught up.

**D4. The camera stands on the deck.** A `Camera.setup` mixin places a held player's first-person
eye and gives the camera the local look. A `GameRenderer.renderLevel` mixin, after vanilla
publishes the inverse view rotation, then turns the view by the inverse of the ship's render
rotation and republishes it. This is the composition VS itself uses for a *mounted* player. The
horizon tilts past a level deck. The mouse turns the look within the ship's frame (an
`Entity.turn` mixin), and the entity's world yaw and pitch are kept equal to where that look points.

**D5. Why not the alternatives.**
- **Pushing the player server-side, as decompression does**, only nudges a client-simulated player
  and cannot make "down" the deck.
- **Disabling VS dragging** needs `mod.common`, which ADR-0002 forbids.
- **Mounting players on seat entities** gives VS's camera only to the seated, and moves nobody who
  walks.

The ship-space simulation needs only the VS API's client transforms (`ClientShip.getTransform`/
`getRenderTransform`, through `VsClientShipTransforms`). The server's acceptance of client-computed
positions is VS's default (`enableMovementChecks = false`), exactly as for any player on a VS deck.

## Consequences

- A crew walks, jumps, climbs stairs and fights on a deck at any attitude, and the camera shows the
  deck level. The Helm's hover assist no longer has to cap tilt for the crew's sake. That cap stays
  until the live run measures the field.
- Losing gravity is a damage consequence: a hit on a generator, or a brown-out, drops the crew back
  under world gravity, sliding on a banked deck.
- **Stated limits:**
  - Other players see a held crewmate's model world-upright, at the right deck point. Rotating
    remote models is follow-up work.
  - Mobs, items and projectiles keep world physics.
  - Fluids aboard are treated as air by the held simulation.
  - Originally the third-person camera stayed world-upright; Amendment 3 supersedes this for the local player.
  - **VS drag.** VS's own drag still runs at the end of the client tick for up to 25 ticks after
    boarding. The camera is placed from the ship-space state, so first person is smooth, but the
    third-person model could stutter in that window. Amendment 3 uses local feet for the local F5 model too.
  - A very fast roll can rubber-band, because the server evaluates membership only every other
    tick.
- **Cost.** Every online player gets one aboard lookup (`shipCarrying`) every other tick. A player
  aboard also gets at most four block samples and one pass over that ship's generators. On the
  client: one AABB collision per tick for the local player, and none of it while not held.
- A generator is an Engineering load like an array (`PowerAllocationSystem.isLoad`). It sheds in
  the NORMAL band by default, and Engineering can raise it.

## Amendment 1 (Issue #513, 2026-11-17) — the hold is judged from the feet in her frame

**What happened.** The owner was left behind by the USS Tempest at about 185 m/s, fell off the USS Cosco under
way, and, on the Endeavour, was flung out while walking her deck at about 50 m/s. `scripts/crew-speed-smoke.sh`
reproduced it on a dedicated server with a real client walking the Endeavour's bridge: at 38.8 m/s the server
released the walker with the cause `NO_DECK`, from their world position, and the client re-boarded and was released
again several times a second.

**Why.** D3 and D4's held player is simulated in her frame and placed in the world through the client's own view of
her transform. That view lags the server's by the round trip (Valkyrien Skies' client interpolation plus the network).
The server then read the world position back into her frame through its *current* transform, so it found the feet
her speed times that lag aft of where they stood. At 40 m/s and about four ticks that is eight metres, which is off
the Endeavour's bridge. D5's note that "the server's acceptance of client-computed positions is VS's default" was
true. But Valkyrien Skies' own ship-relative position packet, which would have hidden the lag, is sent only for
25 ticks after a player last *collided* with a deck. A held player never collides, because their movement is
Voidcraft's own.

**Decision.**
- **D6. The client reports its feet in her frame.** After each movement packet, a held client sends
  `voidcraft:crew_gravity_pose`: the ship's engine id and its feet in her frame. The server believes a report only
  for the ship it last told that client holds them. The report must also lie within
  `CrewGravityService.POSE_SLACK_METRES` (16 m) plus her speed at those feet over `POSE_LAG_SECONDS` (2 s) of the
  world position the client sent. Her speed at the feet counts both her linear velocity and her turn about her
  centre of mass. This adds no trust: the server already takes the client's world position as sent, because
  Valkyrien Skies turns movement checks off. A believed report, fresher than `CrewGravityHook.POSE_FRESH_TICKS`
  (10), decides the hold: D2's own rule (a live field, a deck under the feet) applied at those feet. For an existing
  hold with a trusted local anchor, a missing fresh report uses D9's bounded unavailable-frame grace, while still
  checking floor and power at that anchor. It does not synthesize movement or authorize an interaction. A player
  without such a hold is evaluated from their world position.
- **D7. The server places a held player where she has them.** Each tick, the server's copy of a held player with a
  fresh report is put where her current transform puts their feet, below the eye as the client places them. Station
  reach, compartments and occupancy therefore see the player on her deck, not a lag behind it. While Voidcraft places
  that player, Valkyrien Skies' drag of them is forgotten (`VsEntityDragging.forget`), so the two never both carry
  them. The placed position runs ahead of the one the client sends by her motion over the lag. Vanilla's movement
  handler would read the height between the two as a fall, so its fall check is skipped for a held player
  (`ServerGamePacketListenerGravityMixin`). A held player never took fall damage anyway: their fall distance was
  already cleared every tick.
- **D8. A server move names the point in her frame.** After any position packet the server sends a held player
  (`ServerGamePacketListenerGravityMixin`), their client is also told the point in her frame where they were put.
  A turbolift's arrival already did this. Without it, the client re-boarded from the world point through its lagging
  transform.
- **D9. Unknown is not empty.** `CrewGravityService` answers a `Verdict`. A frame or deck that cannot be read is
  `FRAME_UNAVAILABLE` or `DECK_UNREADABLE`, and a hold already in place is kept through ten such evaluations in a row
  (about a second, `CrewHoldDecision`). After that it is released as `UNREADABLE`. `NO_FIELD`, `NO_DECK`, a ship no
  longer active (`SHIP_GONE`), and a spectating, riding, sleeping or gliding player (`PLAYER_STATE`) release at once.
  On the client, a ship transform missing for up to ten ticks is waited out with the player held where they stand.
- **D10. Every release names its cause.** The server logs each one on `voidcraft/gravity`, at most once a second per
  player at INFO and otherwise at DEBUG, with the cause, the feet, whether they came from a report or the world
  position, the world position and her speed. The client logs its own releases (`SERVER_RELEASED`, `FELL_OFF`,
  `TRANSFORM_MISSING`, `PLAYER_STATE`). `/voidcraftdev gravity` prints the counters and each player's last release.
  `-Dvoidcraft.gravity.pose=off` ignores the reports, the grace and D8, which is the behaviour before this amendment,
  for a before-and-after run.

**Consequences.**
- Walking off her, a destroyed floor, a dead or destroyed generator, and a ship that leaves the loaded set still
  release, as before: the report's feet are judged by the same rule. A client that lies about its feet can only claim
  a deck within the lag allowance of where it already says it is.
- Cost: one 32-byte serverbound packet a tick per held player, and one frame and kinematics read when it arrives. The
  server adds one frame read per held player per tick to place them. D2's footprint support search reads at most
  sixteen cells per evaluation.
- If an operator turns Valkyrien Skies' movement checks on, D7's placement and the client's own world position differ
  by the lag. Vanilla's "moved too quickly" check then sees that difference. This is untested, and high-speed walking
  was already corrected under those checks.
- Other players still see a held crewmate through the server's position, now placed on her deck by the server's
  transform, and draw it through their own lagging view of her. Rotating and ship-relative interpolation of remote
  models remain follow-up work.
- Verification: `CrewGravityUnderWayTest` reproduces the mechanism at 50, 100, 200 and 250 m/s against the fake
  world's real frame and block ports. `CrewHoldDecisionTest` covers the grace and the causes, and
  `CrewGravityPosePacketTest` covers the wire. `scripts/crew-speed-smoke.sh` is the live run;
  [`verification/issue-513-crew-speed/`](../../verification/issue-513-crew-speed/README.md) records its results.


## Amendment 2: Ship-relative interaction, issue #734

Implemented by [PR #735](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/735).
A held first-person player's render camera and Minecraft's pick use the same interpolated eye and look.
The pick scope is thread-local and restored after nested calls. The integrated server never reads a client's
render pose. Vanilla and Valkyrien Skies retain obstruction selection, reach and authoritative use handling.

Minecraft also has a final block-use gate, `ServerPlayer.distanceToSqr(blockCentre) < 64`. The pinned VS
adapter transforms the target through the latest ship pose while a movement packet can have restored an
older player world position. `ServerPlayerHeldUseReachMixin` replaces only that distance calculation for
held crew on a managed hull. It uses the same fresh validated local feet, rejects unavailable held context,
and verifies the target record is active in the player's dimension. World targets, unmanaged hulls and
unheld players use the original engine calculation. The eight-metre server limit, pending-teleport gate,
hit-point validation, permissions, build height and game-mode use pipeline remain in place. A bytecode
contract pins this late check and its unchanged limit against Minecraft 1.20.1.

Physical stations measure their existing four-metre range using a fresh validated local player position.
`CrewInteractionPoses` starts from server-owned boarding or placement, accepts at most 0.8 metres per server
tick with a two-metre burst, and expires an interaction sample after four ticks. A held player with an invalid,
stale or different-ship sample fails closed. Teleports, correction failures and lifecycle changes invalidate
the anchor. Ordinary unheld and seated players retain the existing world-space path. Opening, renewal and
commands share this proximity port; leases and permissions are unchanged.

`DeckSupport` is the common client/server footprint predicate described in D2. A delayed pose report can
preserve an established hold for the existing ten unavailable evaluations, while a known absent floor or
unpowered field still releases immediately. This grace supplies no fresh station authorization.

Tests include `CrewGravityPickingTest` (including another thread), `CrewInteractionPosesTest`,
`VsPlayerInteractionPoseTest`, `DeckSupportTest`, `VsBlockCollisionShapesTest`, `CrewGravityLedgerTest` and
`CrewHoldDecisionTest`. Real-client evidence and limitations are in
[the moving Endeavour record](../../verification/moving-endeavour/README.md).

## Amendment 3: Local F5 presentation, issue #742 (2026-11-26)

The owner's request extends the deck-relative first-person frame to rear and front F5 and the local avatar.
This does not change D2 membership, the movement simulation, server authority or collision hitboxes.

- **Camera:** rear F5 uses the held first-person eye and a four-block rear boom. Front F5 reverses local yaw and
  pitch before composing with the ship quaternion. Both use the same local-feet interpolation and render frame
  as first person. The existing inverse-ship view transform and inverse-view publication apply to both.
- **Obstruction:** the boom is swept through the existing render-transform visual-shape camera adapter, including
  the carrying hull, other loaded ships and static world. It retracts on obstruction or initial overlap, with
  near-plane clearance. A clear segment restores the normal four-block distance.
- **Avatar:** only the local held player's main-world draw is scoped. Its model stack starts at the real render
  feet and rotates with the ship, before vanilla body yaw. Renderer-only local yaw/pitch inputs keep the head,
  armor and held items in that frame. The crouch offset rotates with the deck. Local F5 phaser muzzle presentation
  follows that same model transform; authoritative firing rays and other players are unchanged.
- **Isolation:** no entity position/rotation is temporarily or permanently rewritten. Inventory previews and
  secondary cameras keep their own paths. Helm and seated chase views retain priority and the existing mounted
  camera repair hook. The most recent server release disables presentation before the next travel tick.
- **Remaining limits:** remote avatars still draw world-upright, while the local torso follows local look directly
  instead of vanilla's world-coordinate torso lag. World-space shadows, flame and debug-hitbox drawing remain
  vanilla. Water/lava, mobs and other entities retain the original limitations.

Pure geometry and collision tests cover level, 90/180-degree roll, pitch, combined attitudes, moving/large
coordinates, front inversion, fractional feet interpolation, near-plane obstruction and held equipment points.
The actual-client observer reads the main camera, published inverse view and actual local-player model matrices,
and captures raw framebuffers. Exact executed results and limits are recorded in
[the F5 verification record](../../verification/gravity-f5/README.md); tests alone are not visual evidence.

## Amendment 4: Damper capacity, issue #682 (2026-12-12)

The deck plating's inertial damper had no capacity: while a generator held a player, damping was total. A collision
pulse (D5, #681) needs a number to compare against, so the damper gets one. It lives on the existing generator, not on
a new block: the generator already is "the deck plating and inertial dampers", and a second block family would add
surface for no behaviour the generator cannot carry.

- **Rating by class.** `DamperRatings` (model, carried by `CollisionConfig`, keys `damper.*` in
  `config/voidcraft-collision.properties`) rates each class: an acceleration it takes off its crew, m/s^2, and a pulse
  capacity, the velocity change it can absorb before it saturates, m/s. A pulse is measured as velocity change so the
  rating is independent of anybody's mass. The standard class covers standard and light; the capital rating covers
  capital, supercapital and strategic. The values are placeholders (3 g and 15 m/s standard, 4 g and 25 m/s capital).
- **Ordinary flight never leaks.** A rating below 24 m/s^2 refuses the whole configuration file. That floor is the
  hardest acceleration any hull's Helm gets in the flight tables (the Halcyon's 20.0 m/s^2 up, `docs/halcyon.md`; the
  Endeavour's full key asks 19.6, `docs/helm-console.md`; the Tempest's 14.3 forward, `docs/uss-tempest.md`) with a
  fifth to spare. `DamperCapacityTest.ordinaryFlightNeverLeaks` holds every entry of those tables against both
  classes.
- **Hardware state.** `DamperCapacity.of` scales the class rating by the fraction of its demand the P5 allocation
  served it (`GravityPowerPort.servedFraction`) and by its health fraction. An unpowered or destroyed generator has
  none, exactly as it already holds nobody; a degraded or half-fed one damps less.
- **Coverage.** The damper serving a point is the generator whose field holds it, the nearest when several do: the
  existing assignment (`ArtificialGravity.sourceAt`). Capacities do not add; the best placed one wins.
- **Saturation and recovery.** A sustained acceleration within the rating is held entirely. A pulse is a spike: it
  spends headroom whatever its peak, and what it asks beyond the headroom reaches the crew. (Scaling a pulse by the
  acceleration rating would leave every crash, whose peak over one physics step is a thousand m/s^2, all but undamped.) Served headroom returns at `damper.recovery_permille` of the pulse capacity
  a second. `DamperBook` keeps headroom per generator and recovers it lazily, from the tick it was last written, when it
  is next read: nothing runs per tick. Headroom is **not persisted**: a restart gives every damper full headroom,
  deliberately, because a pulse lasts a fraction of a second and a server down longer than a recovery would have
  refilled it anyway.
- **No free absorption.** Every absorbed m/s asks the network for `damper.transient_joules` at once. The transient is
  served in the proportion the network serves the generator's continuous load (`TransientPort.proportionalTo`); what
  is not served is not absorbed. A transient drawn from storage of its own is not built; this is the bounded stand-in,
  and a starved network still gives a starved damper.
- **Published view.** `/voidcraftdev dampers` prints, for every loaded ship and generator, the acceleration it takes
  off its crew now, its headroom against its pulse capacity, its served fraction and its health. Engineering's row is
  E3's (#685) to draw from the same `DamperBook.View`; until it does, Lumen has nothing new to read, because Lumen reads
  only what a console shows its seat (`docs/lumen.md`).
- **Authority.** Server only. Nothing here is replicated; a client cannot read another ship's damper.

Crew effects of what leaks through (D5, #681) are not part of this amendment.

## Amendment 5: Where the hold leaks, issue #681 (2026-12-12)

The decision above keeps the ship's motion out of the crew's simulation entirely. It stays true for every manoeuvre.
A collision pulse is the one exception, and `CrewJolt` is the one place it is made (D-09, answered: crew feel what
powered dampers cannot absorb).

- **Input.** The hull's measured change of velocity over one pulse at the crew member's position, on her model axes:
  the centre of mass's change plus the change of spin crossed with the lever arm, from P1 kinematics before and after
  the pulse. Never speed, never damage. A change whose peak (size over the pulse's duration) is below 30 m/s^2 is a
  manoeuvre, not a pulse, and is ignored; a hull at rest has no change.
- **Damper first.** The damper serving the position (Amendment 4) absorbs what its headroom allows; the rest is felt.
- **Posture and direction.** Seated in a command seat or console chair (ADR-0129) is restrained, at 0.35. Standing in
  a field takes the part along the deck's normal in the legs, at 0.6, and the part across the deck in full. Aboard
  with no field is weightless, at 1.5.
- **Tiers.** The scaled felt change picks one: nothing (below 0.5 m/s), a camera jolt, a stagger (from 3 m/s), a
  knockdown (from 8) or an injury (from 15), which takes 0.5 health a m/s above 15, at most 12. Placeholders, owner
  tunable; the gameplay effect never depends on a client setting.
- **Once a pulse.** `CrewPulseLedger` keys each effect by episode, pulse and player. It is not persisted: a pulse cannot
  be replayed by a restart.
- **The hold is not broken.** The effect is applied to a held player in the ship's frame: no teleport and no snap. A
  player is never moved out of the hull by this feature.
- **Behind `crewEffects`.** Nothing reaches a player unless the gate is on.
- **One damper charge a field.** `CrewEffects` charges a damper once per pulse: the first crew member its field holds
  spends its headroom, and everyone else in that field feels the same share of their own change, because a field damps
  the room, not each body in it.
- **As built.** `CrewEffectsHook` drains the episode book's crew pulses after P8, so only admitted pulses (the gate,
  the dimension and damage protection all allowing them) reach anyone. A player the field holds stands at the feet
  the hold accepted; one riding a seat on her sits; one aboard and held by nothing floats. A stagger is two seconds
  of Slowness II, a knockdown three of Slowness IV, Weakness and Nausea, and an injury a knockdown plus vanilla
  "flew into a wall" damage. Each assessment is logged on `voidcraft/collision` as `crew <ship> <player> <tier> ...`.
- **Mobs too (2026-12-22).** A crash threw the crew about and left a cow beside them standing. Every living mob the hull
  carries (`CrewedShips.mobsAboard`: Valkyrien Skies drags it on her deck, or it sits in her seat) is now assessed
  after the players by the same rules: as standing, or as seated when it rides something. The gate, the dampers, the
  tiers and the once-a-pulse ledger are the same.

## Amendment 6: Who is caught, and who is kept (2026-12-28)

- **Caught close outside.** A player the field does not hold yet is caught only within `DeckSupport.CATCH_REACH` (1
  block) of her deck, where it was 3: the owner, flying near her hull, was caught three blocks off it and asked for
  "pretty close to hull". Under her own ceiling (her blocks within three over the head: inside her, an airlock) the
  reach is 3, as before, so boarding through an airlock is unchanged.
- **Kept through a jump.** A held player who is not flying stays held over any of her deck within 16 blocks below
  (`FALL_REACH`, as before), and now also when the jump carries their feet out of the field, so long as the deck below,
  where they will land, is in it (`CrewGravityService.judge`). A held player flying away is let go past 3, as before.
- The hook's three paths (a fresh report, waiting for a report, a world position) and a placement all ask `judge` with
  whether this ship holds them and whether they are flying; the client's own boarding check is unchanged.
- Tests: `CrewGravityReachTest` (through `FakeShipWorld`) and `DeckSupportTest`, each seen to fail with the old rule.
  Not yet played.

## Amendment 7: A warp move keeps who her field holds (2026-12-28)

- **Seen live** (`bugs8.log`, the owner's "I fell off because I jumped, then she came out"): a player she held, in the
  air in a hop on her roof as the warp moved her, was let go by the placement without a word on either side, and rose
  off her at the jump's own 0.42 m a tick into weightlessness, beyond the 1-block catch of Amendment 6.
- **Why.** Every warp move (into the corridor and out of it, for all three ways she goes) runs her lifecycle fence,
  which forgets her power allocation, and her power graph is re-admitted with an empty placeholder view until P4
  publishes it again. On the tick her crew are put back aboard, and for any P5 solve of the placeholder, every gravity
  generator read unpowered only because nothing was known, and the placement judged `NO_FIELD`.
- **Power not known is not power gone.** `PowerAllocationSystem.knows` is false from a fence until a solve has read a
  view P4 computed (`PowerTopologyScheduler.computed`); `GravityPowerPort.knows` passes it on, and
  `ArtificialGravity.awaitingPower` says a field would reach a point but for it. `CrewGravityService.judge` answers
  `POWER_UNKNOWN` there, a transient unknown like an unreadable frame: a player held already is kept (the placement's
  `CrewGravityHook.keepsHold`, then `CrewHoldDecision`'s grace of ten evaluations, about a second), nobody new is
  caught by it, and power that never becomes known lets go as `UNREADABLE`. A generator that is known and unserved is
  `NO_FIELD` at once, as before.
- **Any transient unknown, for every placement.** `keepsHold` keeps a hold through every transient unknown, not only
  power: an unreadable frame or deck (`FRAME_UNAVAILABLE`, `DECK_UNREADABLE`) is graced too. That holds for every caller
  of `CrewGravityHook.placed`: a warp move, a turbolift arrival, a transporter landing, a planet crossing's crew
  placement, and `serverMoved` on every server teleport of a held player. Before, a placement over an unreadable deck
  let go at once; now it is graced for about a second, and the evaluations after it decide, as anywhere else.
- **A placement that lets go is said**: `voidcraft/gravity` logs it like any release, with the source `placement`, and
  so does a server move whose ship could not be read. A placement on another ship than the one that held them names it
  `OTHER_SHIP`, as an evaluation does. The decision is one static, `CrewGravityHook.place`, which `placed` calls and the
  tests call. What it reports is what it decided, also when their client could not be told: a failed send leaves the
  ledger as it was, and only one the field keeps has their interaction poses seeded (final review 3).
- **Power still not known after the grace is said with why** (final review 2, finding 4): `gravity released <player>
  from ship <id>: her power was still not known after 10 evaluations (P4: ...)`, naming P4's own state for her
  (`PowerTopologyScheduler.topologyState`: a job in flight, waiting to be computed, or over every tier's limit, with her
  graph's size against her tier's). A hull whose power graph P4 publishes later than about a second after the fence
  would show it there. No hull that warps is known to: the USS Tempest, the largest that could carry coils (her graph
  30,348 nodes and edges, tier L's job), is known again 1 tick after each of five fences on the production executor
  of one worker (`TempestPowerAfterFenceTest`, `capitalScenarioTest`), against a grace of 20. Only an overloaded P4
  (its one worker queued, or jobs over their wall time) could take longer, so no hard cap was added.
- **The client waits for her transform.** A placement's point in her frame (`placedAt`) reaches the client before her
  new transform does; boarding through the old one would put the player where she was. `PlacementBoarding` holds the
  player still while the placement and the transform she is drawn at disagree by more than 2 km, for at most 20 ticks,
  and then gives up with `Issue #513: a placement on ship ... waited ... ticks for her transform and was dropped`. The
  placement the client carries, and how long it has waited, is `PlacementBoarding.Pending`: a payload with a placement
  waits afresh, a server move or a release forgets it, and a boarding uses it up.
- Amendment 6's catch height is unchanged; someone flying off, or dug out with nothing of hers below, is let go.
- Tests: `WarpHopGravityTest` drives discovery, the real power topology and allocation, the field, `judge`, the hook's
  own placement (`CrewGravityHook.place`), the grace and the ledger's wire, and on the client `DeckSupport.reach` and a
  `PlacementBoarding.Pending` fed the payload the server sent, through a hop at the jump and again at the drop-out on
  her roof, her open deck and an inner deck, with 300 ms of lag. `CrewGravityPlacementTest` covers every release a
  placement names, and a server move whose ship could not be read; `PlacementBoardingTest` the client's sequences (a
  wait, a second placement, a second warp, a move, a release). The client's own `travel` (what it does on `WAIT`: zero
  the velocity and skip vanilla travel) is Minecraft code and is not driven by these. Seen to fail with each piece put
  back. Played in `bugs10` (the hop fix): the hopping player stays on her.

## Amendment 8: A held player is still in the world (2026-12-22)

A held player was simulated in her frame against her own blocks and nothing else, and vanilla's bookkeeping about them
was left reading world positions. This amendment closes both. Nothing in it runs for a player no field holds, away
from ships, or in a world without them, unless it says so.

- **What is in the way.** A held player walked through rock, other ships and boats. The client now gathers, once a
  tick, what is near their step and is not part of her: world blocks, the blocks of other loaded ships and the entities
  vanilla collides with (`CrewDeckCollision.around`; the engine answers only for the other ships,
  `ClientShipEngine.solidsOfOtherShips`). Her own blocks are still resolved by vanilla's
  `Entity.collideBoundingBox`. The rest is turned relative to her, which vanilla cannot sweep, so
  `ShipSpaceObstacles` sweeps the player's upright box against turned ones and slides along what it meets, as vanilla
  does: nothing they are already inside stops them, and a surface up to about 45 degrees is a floor. What she carries
  them into pushes them out by at most half a block a tick. With nothing near, vanilla's answer is the whole answer.
- **What her blocks do.** Soul sand, honey, slime, cobwebs, berry bushes and every other block that acts on whoever
  touches or stands on it now does (`CrewDeckEffects`). Vanilla's own methods run with the player's position put in her
  frame for the length of the call, on the client, which is where vanilla decides them for a player.
- **What they let go of.** An item dropped, a thing thrown or shot, and what they leave when they die now start with
  her speed at their feet (`ShipEngine.setHeldCrew`, `VsHeldCrew`). They had none: D7 forgets Valkyrien Skies' drag of
  a held player every tick, and that drag is what Valkyrien Skies reads to add a ship's speed to a drop.
- **Where they log out.** For the same reason a held player's saved position was a world point she had left behind.
  Their place on her deck is now saved with them and given back when they log in, if she is still in that world. It is
  the feet the server last accepted in her frame, not a world position read through her pose, which can be from another
  moment of the tick.
  If she has left for another world, they wake where they were saved. Valkyrien Skies saves the same for the players it
  carries itself, and looks the ship up in every world when they come back without asking which one she is in, so they
  stood at her place in the new world, in the world she had left: `VsHeldCrew.load` puts both back. The world to compare
  hers with is the one in the player's data, for vanilla loads everybody in the Overworld and sets their own world
  afterwards. A planet crossing still places them aboard (ADR-0170 D4), now also when the server was stopped with them
  aboard: vanilla lets the players go after the last tick, so `PlanetRuntime.stop` writes them down. Put there once,
  they were left behind by a ship that flew on, so it keeps them as "Logging in under way" does.
- **Logging in under way.** That place was a world point again by the time it was used. A client takes a second or more
  before it can be told of a field and before her deck reaches it, and she flew on: at 3 m/s a returning player slid
  aft, at 10 m/s they were left behind and fetched again, at 30 m/s they stayed behind in space. The server now keeps
  the place in her frame (`CrewReturns`): its copy flies with her, her field holds them, and once their client listens
  it is sent after her. The client keeps the place too until her transform and the blocks under it are there
  (`PlacedFeet`). The first report of their feet ends it, or 30 s without one, or 5 s of a field that does not reach
  them. A client that waits cannot move, so its wait ends after 30 s too, however often the server repeats the place:
  once in a live run a ship's deck never came to a client that had lost her, and the player hung there for good.
  Until the client has said it loaded her, Valkyrien Skies answers each of its movement packets with a move back to
  where the packet before it had the player, which is where she was a round trip earlier. The place on her was read
  from that move, so each answer slid it aft, and at 30 m/s three of them put it off the deck. A move that answers a
  movement packet now goes to where she has the player at that moment (`CrewGravityServerMoves.standing`); a command's
  move still goes where it says.
  A connection closes on a network thread, at any point of a tick, and the player can be saved a tick later. What held
  them was forgotten at the start of that tick, so now and then the place was not saved at all; it is kept until they
  are off the server's list (`LeavingCrew`). The client cleared its count of the server's moves (Issue #513) in a task
  that leaving a level can throw away, and then the server dropped every report of the next connection; the count now
  starts anew when a connection begins.
- **Which ship.** Somebody not held yet was judged by the smallest ship around them alone. A small ship without a
  generator a few blocks away therefore hid the field of the ship they stood on. Every ship around them is asked now:
  the smallest whose field holds them takes them, and one that cannot be read yet is waited for.
- **The server's copy.** Vanilla moves the server's copy of a player too and keeps the motion. A held one's copy stands
  upright in the world, so on a deck leaning 60 degrees or more it fell, at up to 2.7 blocks a tick, and the first
  point of damage sent that to their client and threw them off the ship. `HeldCrewTravel` takes the place of vanilla's
  `travel` for a held player on the server. It keeps what a blow left in her frame, lets it die away there, and asks
  the blocks they stand on and in where they really are, so magma, fire, berry bushes and wither roses hurt on a ship
  that is upside down. The damage itself is done with them at their place in the world (`ServerPlayerDeckHurtMixin`):
  the sound, the push and what they drop belong there.
  Two things vanilla does along the world's axes are undone or turned to her deck, because the next blow sent them on:
  it drops motion under 0.003 a tick, which on a ship leaning about 75 degrees kept part of an old push alive for good,
  and it gives the copy a jump when the client leaves the ground.
- **Shots under way.** Valkyrien Skies asks what a shot meets with the ships lying still, and they fly on before it
  asks again. Shot aft at 40 m/s an arrow was asked about one block of every three, and two of six went through a
  one-block wall. `VsShotPath` asks each ship about the way the shot takes over her, from where she was last asked
  about to where it will be over her next.
- **Notches.** Between a deck and a tilted rock, or between two steep faces, a fall came to nothing without counting as
  standing, so nobody could jump out. A fall that is stopped now counts as standing (`ShipSpaceFooting`).
- **Where the server has them.** Valkyrien Skies moves its ships at the end of the server's tick, after Fabric's
  end-of-tick event for players (a development game shuffles that order). Held crew were placed in that event, so until
  their client's next report the server had them a tick of flight behind her, 5 m at 100 m/s, and what they dropped or
  shot started there. `MinecraftServerShipsMovedMixin` places them once more when she has moved.
- **Hunger and travel statistics.** Vanilla measures each movement packet from the server's copy of the player, which
  has already been carried on with her, so ten seconds of sprint at 100 m/s cost several times the hunger. Aboard a
  ship, held or not, `CrewTravel` counts the step between two points of her frame. Riding statistics are unchanged.
  Neither for hunger nor for a berry bush is it a step when the server moved the player between the two points, as a
  lift does, however short the way. Vanilla has a pass over those blocks of its own, with every movement packet, and
  there the way would count when the client answers before the next tick: the server's copy now starts from where it
  was put.
- **Building into somebody.** Vanilla compares a new block's box with everyone's. A ship's block is in the shipyard and
  the people are in the world, so the two never met, and Valkyrien Skies mended that only for whoever was building.
  `VsShipObstruction` asks where the block really is, for everyone else and for mobs. Of a player aboard it asks where
  they stand in her frame, for the same reason as at logout, and of a held one along her up.
- **Limits.** The experience a held player drops on death starts without her speed. The push of a blow is worked out
  in the world's directions. A movement packet still runs vanilla's pass over the blocks around the upright copy,
  which on a turned ship can be blocks they are not in. Whom a shot hits is still asked at one moment, so on a fast
  ship it can miss somebody it passes. Pressure plates and tripwires on a turned ship were not checked.
- **Checks.** `scripts/people-aboard-smoke.py server` and `client`. `HeldCrewWiringTest` runs the bytecode of the
  mixins that carry all this against stand-ins and looks their hooks up in Minecraft, since the tests of the classes
  behind them pass with the mixins emptied.
