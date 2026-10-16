# ADR-0128: Command seats, the seat entity, and the seated lifecycle

- **Status:** **Proposed**, 2026-10-14, for the owner to accept with the command-experience pull request.
- **Decision date:** 2026-10-14
- **Owner's direction:** the approved command-experience master plan (Revision 2), decisions D1, D8, D17 and D18.
- **Owning issue:** a new "seat entity and seated lifecycle foundation" issue, which [#432](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/432)
  gains as a prerequisite. This record does **not** complete #432 (plan R6): #432 still needs the real #427 chair
  asset, the hologram rig's crew view, owner visual sign-off and live seating on the Endeavour, Tempest and Cosco.
- **Amends:** [ADR-0079](0079-artificial-gravity-and-inertial-dampers.md) D5's scope note. D5 rejected seat entities
  as the way *walking* crew are carried. A seat for *seated* crew is a different job and is decided here.
- **Builds on:** [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md) (sessions and leases),
  [ADR-0075](0075-turbolifts.md) and ADR-0079 (ship-frame placement on arrival), and
  [ADR-0123](0123-match-sides-crew-gated-consoles-and-side-claims.md) D3 (`NOT_CREW` on every touch).

## Context

Nobody could sit in anything. The Captain's "chair" was a console block, and "seated" meant only that a player held a
console's lease while its menu was open. A solo craft (ADR-0129) and a Captain who commands from a chair both need a
player who is physically in a seat with no menu open, whose camera rides the ship, and who can always get out.

The pinned Valkyrien Skies jar was read for the mounting path: `VSGameUtilsKt.getShipMountedToData` treats any vehicle
whose position is in a ship's shipyard as mounted to that ship, so a rider gets VS's ship-frame transform and camera
without naming a VS type. `VSEntityManager` defaults unknown entities to the world handler, which moves an entity
spawned in the shipyard out into the world. Only a pairing or a name match keeps one there.

## Decision

### D1. Two chairs, one mechanism

- `voidcraft:conn_seat` binds a **CONN** station (ADR-0129) and `voidcraft:command_chair` a **CAPTAIN** station. Each
  is a real two-cell chair: the lower block holds the station and its block entity (the same
  `BridgeStationBlockEntity` a console uses, with the role the block declares), and an upper backrest block stands
  over it. Breaking either half breaks the chair. The backrest copies the seat's facing and alert level.
- The first models were interim art, drawn within today's `java_block` caps and excluded from #427 and #432
  evidence. Amendment 1 replaced them with the owner's approved design. The blocks and their behaviour were never
  placeholders.

### D2. The seat entity

`voidcraft:seat` is an invisible entity with no physics, no hitbox and no save (`disableSaving`). It is spawned at
the chair's cell when a player sits and discarded as soon as it has no passenger. `data/voidcraft/vs_entities/seat.json`
pairs it with the `valkyrienskies:shipyard` handler, so VS keeps it in the shipyard and carries its rider. The head is
clamped relative to the seat, ±115° of yaw and −60° to +70° of pitch, in the entity's own `onPassengerTurned`.

### D3. Sitting

Right-clicking either half calls `SeatService.sit`. That opens the chair's station session through the same
`PhysicalStationHost` path a console uses, with the same refusals shown on the action bar (`NOT_CREW`, occupied,
not aboard a ship). The player then mounts the seat. A chair has no menu, so its session lives exactly as long as the
seat. `SeatService` touches every seated session each tick, as consoles do, so ADR-0123 D3's crew check keeps
applying while seated.

### D4. Every way out ends the session and the lease

`SeatService` keeps a bounded registry of seated actors (no entity scan). Each tick it releases any seat whose rider
died, dismounted, changed dimension or disconnected, and any seat whose chair is gone, whose ship was deleted, or
whose ship unloaded. Each release ends the session and its lease, so no lease is left behind. A release never loads a
chunk: when the chair's chunk is not loaded (her ship unloaded or was deleted), the session is closed through the
station gateway by the player's own fixed session key, and only if that session is still at the chair's station. A
stand-up removes the rider from the seat in a `finally`, so a failure part way through cannot keep them in it. The seat
is not saved, so a player who logs out seated rejoins standing, and every seated player is stood up as the server
stops, before the player list is saved. One player sits in a chair at a time: an occupant who released control still
holds it.

### D5. Standing up is never refused

A stand-up places the player through `SeatGateway` (application layer). It tries the cell in front of the chair, then
its left, its right, behind it, and finally on top of the chair. It reads ship-local block samples through the Ship
API and carries the chosen cell through the ship's live frame. The client is then sent ADR-0075's ship-frame
placement, and gravity re-boards per ADR-0079 D3. VS's own dismount position is never used: it could put the player
at a shipyard coordinate. When no candidate is clear, the player is still put on top of the chair, even into a low
ceiling: standing is never refused for want of room.

### D6. A safe exit whatever the ship's state (plan §6.6)

- **STAND and RELEASE are seat lifecycle requests, not ship commands.** They arrive on `voidcraft:seat_command`
  (ADR-0129) and go straight to `SeatService` on the server thread, never through `StationGateway.submit`. No power,
  domain, lease, handler or ship-condition check can refuse them. Neither counts against the commands' rate limit;
  the action-bar answer to RELEASE has its own allowance of four a second.
  - **STAND** is the client's hold of the sneak key for 0.6 s.
  - **RELEASE** is a hold of Backspace for 1 s. It ends the session and its lease but leaves the player seated, so a
    crewmate or NPC can take the station.
- **Vanilla sneak-dismount is off for Voidcraft seats, server-side** (`SeatDismountMixin` on
  `Player.wantsToStopRiding`), for a rider `SeatService` counts as seated. The failsafe is server-side and needs
  nothing of Voidcraft's client: the seat service counts the held shift key itself (vanilla's input packet), and
  **40 ticks** of it stand the player up. A rider the service has no record of gets vanilla's dismount at once. The
  player can still get out if the client's seat layer, the seat channel or the holograms fail.
- **Sitting gives no shelter.** `CrewLifeSupportHook` exempts passengers only from weightless movement. Air and vacuum
  still apply to a seated player.
- **The way out is always written.** While the rig is dark, the canopy layer names the stand-up and release keys
  (ADR-0130).

### D7. What the client reuses

The seated client uses vanilla's own key mappings, because `KeyMapping` allows only one mapping per key:

| Vanilla mapping | Seated meaning |
|---|---|
| Movement keys | The stick |
| Hotbar keys | Focus modes |
| Attack and use | Fire and launch |
| Sneak | Stand up |

Seat-only mappings take only free keys. Item use, attack and hotbar scrolling are suppressed while seated
(`MinecraftSeatMixin`, `MouseHandlerSeatMixin`). Chat, Escape and the F keys never are.

## Consequences

- The same seat entity is the mechanism #336's NPC crew should sit in. Whichever lands second consumes it.
- Chase view while seated is not claimed here. VS's mounted camera is applied after `Camera.setup`, so
  `CameraGravityMixin`'s chase view does not win while mounted (plan §6.3, spike S1).
- **Tests:**
  - `SeatGatewayTest`: stand-cell order, the boxed-in fallback, and a lost ship.
  - `SeatCodecTest`: seat channel strictness.
  - `VsSeatEntityHandlerPinTest`: `data/voidcraft/vs_entities/seat.json` names Valkyrien Skies' shipyard handler under
    the seat entity's own registry name. It fails with the file removed.
  - `ConnRoleTest` and the solo scenario tests.
- **Live evidence:** `verification/command-seat/capture.sh` sits, boots the rig, cuts power and stands up in a real
  client.

## Alternatives considered

- **A "seated" state in ADR-0079's ship-frame system, with no entity.** No VS camera, a custom sitting pose, and more
  code that would duplicate what VS already does for riders.
- **Relying on VS's name heuristic (`SeatEntity`) instead of the data pairing.** The pairing is data and does not
  depend on a class name.
- **Leaving vanilla sneak-dismount on.** That puts the player at a shipyard coordinate. A client-side key filter
  cannot stop it either, because the server reads the shift packet.

## Amendment 1 (2026-10-14): the approved chair design is the shipped model

**Why.** D1 shipped interim models and kept the real chair behind the owner's art approval (plan §6.2, Phase 5). The
owner reviewed the concept sheets and the in-ship photographs (`verification/chair-concepts/`) and approved the
design. This amendment replaces the interim art with that design. The blocks, their block entities and their behaviour
do not change. Their outline and collision shapes (`SeatShapes`) are redrawn to the new silhouette, and the rig's two
lens glows (`SeatHoloRenderer.LENSES`) move to the new lens faces, so neither is buried in the model nor floats
beside it.

**A1. One source for the design.** `scripts/chair_design.py` is the approved box model: the octagonal plinth with its
emissive floor ring and swivel column, the bolstered and quilted pan, the forward-swept armrests, the tall tapered
back with its lumbar bands and wings, the winged headrest with two emitter lenses, the harness straps and the rear
spine. The Conn seat carries a flight stick on the right arm and a throttle on the left; the command chair carries a
keypad and a small screen on each arm. `verification/chair-concepts/concept_sheets.py` draws its sheets from the same
module, so the approved picture and the shipped model are one design. `./gradlew checkAssetPipeline` runs
`render-command-chairs.py --check` (task `checkCommandChairs`): it renders into a scratch folder and fails when
`art/blockbench`'s chairs are not what the design draws. It compares the sources byte for byte and the textures pixel
for pixel, and without Pillow it compares the geometry and says the textures were not compared.

**A2. Generated, not hand-edited.** `scripts/render-command-chairs.py` turns the design into the Blockbench sources
under `art/blockbench/{conn_seat,conn_seat_back,command_chair,command_chair_back}/`, which `scripts/asset_pipeline.py
export` exports as usual:

- each box becomes one unrotated `java_block` cube in model pixels, with the occupant looking north;
- a box that crosses the line between the two blocks is split there, and the face on the split is left out;
- every face another cube hides is left out by the pipeline's own occlusion proof (`asset_pipeline._hidden`), and every
  face on the cell boundary carries its cullface;
- each face's texels are taken from where it lies on its plane, two texels a model pixel. Two boxes whose faces share a
  plane and a direction (the plinth's crossed slabs) then show the same texels where they overlap and cannot flicker;
- a box that leaves the chair's two cells is an error, not clipped;
- each asset's `quad_budget` is the count that results: Conn seat 296 lower and 100 upper, command chair 303 and 100.

It also paints the 128 px atlas (brushed titanium, gunmetal with panel lines, quilted upholstery, webbing, rubber).
The emissive strips take the alert level's colour as the consoles do: cyan at levels 0 and 1, amber at 2, red at 3.
`art/command-seat/author_seats.py`, which drew the interim models, is removed.

**A3. Inside today's format, not a raised cap.** Plan D9 proposed raising the mesh format's per-half face cap to 160.
That was not needed: the chair is unrotated boxes, which the `java_block` format takes up to 512 elements and a
`quad_budget` of 512. No pipeline cap changes. The mesh format's limits (112 faces, 448 vertices) are unchanged.

Measured with `verification/block-render-audit/capture.sh` (Xvfb, software rendering, this container, 2026-10-14),
which bakes every registered block in a real client: no face of either chair bakes to the missing model or sprite.
Baked quads, interim against final:

| Chair | Interim (lower + upper) | Final (lower + upper) |
|---|---|---|
| Conn seat | 210 + 132 = 342 | 296 + 100 = 396 |
| Command chair | 197 + 147 = 344 | 303 + 100 = 403 |
| Captain's console, for scale | 56 | 56 |

A chair costs about 16% more to draw than the interim one, and there is one or two to a bridge. The audit's timed
scenes hold no chair, so it gives no frame time for one, and a software renderer's frame times would not stand for a
GPU's anyway.

**A4. What this does not do.** The animated parts of plan §6.2 (emitter pods rising, the stick and throttle tilting
with the occupant's input) need a block-entity renderer and the #431 rig. They are not in this amendment, so the
model is static. The command chair is still not fitted to the Endeavour, Strake, Tempest or Cosco; the photographs
place one with a harness. This amendment alone does not close #432, which also needs the crew view of the rig and
live seating on those three ships.
