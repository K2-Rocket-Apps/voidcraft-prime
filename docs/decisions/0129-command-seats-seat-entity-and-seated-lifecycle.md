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
- The interim models (`art/command-seat/author_seats.py`, exported by `scripts/asset_pipeline.py`) are drawn within
  today's `java_block` caps. They are **interim art**, excluded from #427 and #432 evidence, and replaced by the real
  chair asset. The blocks and their behaviour are not placeholders.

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
