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
- a solid block of that ship lies within three cells under those feet, along the *ship's* down.

The second condition is ADR-0006's claim-is-not-occupancy rule: a player beside the hull, inside a
generator's reach but over nothing, is not aboard. "Solid" is the Ship API's `BlockSample.solid`,
which the Valkyrien Skies adapter reports for every block that is not air. The client's own deck
check uses the same rule, "not air", so the two never disagree about a floor torch or a sign.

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
  - The third-person camera stays world-upright.
  - **VS drag.** VS's own drag still runs at the end of the client tick for up to 25 ticks after
    boarding. The camera is placed from the ship-space state, so first person is smooth, but the
    third-person model can stutter in that window.
  - A very fast roll can rubber-band, because the server evaluates membership only every other
    tick.
- **Cost.** Every online player gets one aboard lookup (`shipCarrying`) every other tick. A player
  aboard also gets at most four block samples and one pass over that ship's generators. On the
  client: one AABB collision per tick for the local player, and none of it while not held.
- A generator is an Engineering load like an array (`PowerAllocationSystem.isLoad`). It sheds in
  the NORMAL band by default, and Engineering can raise it.
