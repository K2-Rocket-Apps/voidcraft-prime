# ADR-0080: Valkyrien Skies' client-to-server packets are handled on the server thread

- **Status:** **Accepted**
- **Decision date:** 2026-09-28
- **Owning request:** the USS Cosco program's live runs; found while verifying ADR-0079.
- **Verification:**
  - Live, 2026-09-28: `verification/artificial-gravity/capture.sh` (PASS, 9/9) and
    `verification/cosco-program-tour/capture.sh` (PASS, 9/9) with the mixin in place. Neither log has
    a `ConcurrentModificationException` or `NullPointerException`, and the client log records the
    hand-off ("Valkyrien Skies packets are handed to the server thread").
  - `scripts/dedicated-server-smoke.sh` PASS: the mixin applies on a dedicated server.
  - `./gradlew build`.

## Context

Two integrated-server crashes came from the live runs of this program. The first report is in
`verification/cosco-program-tour/crash-2026-09-28_15.57.02-server.txt`.
- **`ConcurrentModificationException`** in `EntitySection.getEntities`, while the server thread was
  moving a player (`ServerPlayer.doTick` → `Player.travel` → `Entity.collide`).
- **`NullPointerException`** in `LivingEntity.onClimbable`, because the player's cached feet block
  state was `null` in the middle of the same move.

Both come from another thread writing the player's position. An independent review of ADR-0079's
client traced the writer, and the Valkyrien Skies sources confirm it:
- Valkyrien Skies 2.4.11 registers its one play channel, `valkyrienskies:vs_packet`, with Fabric's
  `ServerPlayNetworking.registerGlobalReceiver`. Fabric runs global receivers on the network thread.
- vs-core dispatches the packet synchronously.
- The `PacketPlayerShipMotion` handler (`VSGamePackets`) calls `player.setPos(...)` right there.
  `setPos` moves the entity between entity-section lists and clears the feet block state cache.
- `PacketEntityShipMotion` does the same for other entities.

Any player standing on a moving Valkyrien Skies deck sends that packet every tick. Voidcraft's crew
gravity keeps its players on the deck, and so exercises the path constantly. Voidcraft code does
not cause the race.

## Decision

A mixin in the Valkyrien Skies adapter (`VsPacketServerThreadMixin`, `voidcraft.mixins.json`) is
injected at the head of `ServerGamePacketListenerImpl.handleCustomPayload` with priority 900, ahead
of Fabric's own dispatch at 999. For the channel `valkyrienskies:vs_packet` only, it calls vanilla's
`PacketUtils.ensureRunningOnSameThread`:
- **On the network thread,** the packet is scheduled on the server thread and the call unwinds with
  vanilla's `RunningOnDifferentThreadException`, which the connection already swallows.
- **On the server thread,** it returns, and Fabric delivers the packet to Valkyrien Skies as before.

The packet's buffer is released once, by the packet's own `handle` after the delivery that runs to
completion; the unwound first call never reaches that release.

- No Valkyrien Skies type is named. The channel is matched by its id, and the mixin lives in the
  adapter that owns everything Valkyrien Skies (ADR-0002).
- Every other channel, and every vanilla packet, is untouched.

## Consequences

- Valkyrien Skies' ship-relative player and entity positions now land on the server thread, where
  every other write to them happens. That is at most one tick later than before, which is the same
  latency any vanilla movement packet has.
- A packet queued for a player who disconnects before the server thread runs it is dropped by
  vanilla's `isAcceptingMessages` check, and its buffer is not released. Netty's leak detector may
  report it. That is one small heap buffer per disconnect at most.
- This belongs upstream. When Valkyrien Skies handles its packets on the server thread itself, the
  mixin becomes a no-op on the server thread and can be removed.
