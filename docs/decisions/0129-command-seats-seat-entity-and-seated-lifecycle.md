# ADR-0129: Command seats, the seat entity, and the seated lifecycle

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
console's lease while its menu was open. A solo craft (ADR-0130) and a Captain who commands from a chair both need a
player who is physically in a seat with no menu open, whose camera rides the ship, and who can always get out.

The pinned Valkyrien Skies jar was read for the mounting path: `VSGameUtilsKt.getShipMountedToData` treats any vehicle
whose position is in a ship's shipyard as mounted to that ship, so a rider gets VS's ship-frame transform and camera
without naming a VS type. `VSEntityManager` defaults unknown entities to the world handler, which moves an entity
spawned in the shipyard out into the world. Only a pairing or a name match keeps one there.

## Decision

### D1. Two chairs, one mechanism

- `voidcraft:conn_seat` binds a **CONN** station (ADR-0130) and `voidcraft:command_chair` a **CAPTAIN** station. Each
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
  (ADR-0130) and go straight to `SeatService` on the server thread, never through `StationGateway.submit`. No power,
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
  (ADR-0131).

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
- Chase view while seated was not claimed here: VS's mounted camera is applied after `Camera.setup`, so
  `CameraGravityMixin`'s chase view does not win while mounted (plan §6.3, spike S1). Amendment 2 adds it.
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

## Amendment 2 (2026-10-14): a seated chase view

**Status:** Proposed, with the pull request that builds it.

**Review.** An independent review (mixin ordering, render state, lifecycle) confirmed the ordering from MixinExtras'
and VS's own sources and found the render state correct. It found:

- **1 blocker, fixed:** the live check printed FAIL without failing the run.
- **2 should-fixes, fixed:**
  - the HUD followed the request, not the camera;
  - the turning check showed neither a turn nor the camera behind her.
- **Nits:** the Helm flight view under a rider and the javadoc are fixed. The rebuilt stack and the lead-mark drift
  are recorded below.

**Why.** Plan §6.3 gives a seated pilot the Helm's chase camera on V. Spike S1 found Valkyrien Skies' mounted camera
wins: VS wraps `LevelRenderer.prepareCullFrustum` in `GameRenderer.renderLevel`, and inside that wrapper it sets the
camera up again in the ship's frame and turns the view by the ship's rotation. That runs after `Camera.setup`, so
`CameraGravityMixin`'s chase pose was lost for anyone riding a seat. The plan named two ways out:
(a) a wrap on the same call, if it is clean, or (b) the chase view on the hologram glass.

**C1. Option (a): an inner wrap on the same call.** It also covers the Helm's flight view, should a rider ever open
it, since the mount would win over that the same way.

- `GameRendererSeatChaseMixin` wraps the same `prepareCullFrustum` call at mixin priority 900, below VS's default
  of 1000. A lower priority is applied first, so it runs innermost: VS's wrapper calls it after mounting the camera.
- With the chase view on, it puts the chase pose back on the camera (detached, at the chase camera's position and
  angles, through `CameraAccessor`).
- It then rebuilds the view rotation vanilla builds from the camera's angles, from scratch, on this frame's own
  stack, and republishes the inverse view rotation the sky and particles read.
- It culls from the chase camera's position.
- With the view off it passes the call through untouched, so a seated pilot's camera is VS's mounted one, as before.
- It names no VS type: it wraps a vanilla call.

**C2. The key and its state.**

- **The key** is the Helm flight view's own key (`key.voidcraft.helm.flight_view`, V by default). The seat's input
  layer reads it while seated with no screen open (`HelmFlightView.consumeToggle`), and throws presses made while
  standing away, as it does every seat key.
- **Standing up** turns the view off, so the next sit starts in the seat.
- **The pose** is the Helm flight view's own (`HelmFlightView.chaseOfShipCarrying`): behind and above the ship
  carrying the player, by her length.
- **Client only.** Nothing is sent, and flight, fire and every other seat key work as before.

**C3. What the view shows.**

- **As in third person:**
  - the seat's screen HUD gives way (`SeatHoloRenderer.cockpitHud` is false);
  - the rig stands round the chair;
  - the hand and crosshair are hidden (`HelmFlightView.chasing`);
  - the gravity view turn is skipped.
- The conformal marks are drawn from this camera's pose, like every frame's.

**Not done:**

- No chase view of a ship the player is not riding.
- No orbit or zoom of the chase camera.
- **Ordering assumption:** the wrap relies on VS keeping its wrapper at the default priority (its
  `valkyrienskies-common.mixins.json` sets none). MixinExtras applies wrappers on one call in ascending priority, the
  later outermost. If the order ever changed, VS would mount the camera again after this wrap, and the live check below
  would fail: the camera would sit at the seat, not detached.
- **The view stack is rebuilt from scratch.** Anything a third mod put on the view stack before this call (a camera
  roll mod, or a wrapper below priority 900) is discarded while the chase view is on.
- **Lead marks under pitch or roll.** The chase camera follows her heading only. Its observer velocity (`CameraViewPose`)
  is the ship's velocity at the camera's point, so lead and aberration marks drift a little while she pitches or
  rolls in the chase view.
- **What is drawn follows this frame's camera.** The screen HUD and the rig follow `HelmFlightView.chasing()`, which is
  true only when the camera really is the chase camera. A chase view asked for while her transform is not rendered yet
  keeps the seat's camera and its HUD.

**Live check.** `verification/command-cockpit/capture.sh` presses V while seated in the Halcyon, and fails the run on
any of these. It asserts from the client's own camera that:

- the camera stands more than 8 m from the chair (in world space), detached, while the pilot stays seated and the
  screen HUD has given way;
- the camera's line to the chair is within 15 degrees of her bow, so it is behind her;
- she turns on the Helm's yaw key (her heading changes by more than 5 degrees), and the camera stays behind her through
  the turn;
- a second V brings it back to the seat (within 2.5 m of the chair, not detached) and the screen HUD.

It photographs `22c-chase-view` and `22d-chase-turning`.
