package dev.voidcraft.model.block;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * A notification that a bounded region of a ship's blocks changed.
 *
 * <p>ADR-0005 established that this has to exist. Valkyrien Skies' own connectivity graph did not
 * move when the fixture was cut in half inside its shipyard — the mass changed and the graph
 * reported the ship exactly as it had been at assembly — so decision D4.4 requires any Voidcraft
 * topology to derive from Voidcraft's own block observations rather than from
 * {@code isConnectedBySolid} or the solid-component census. This event is those observations.
 *
 * <p>It names a <b>region</b>, never a ship. A subscriber that rebuilt whole-ship state from one of
 * these would be doing exactly the per-tick whole-ship work {@code AGENTS.md} prohibits, and it
 * would do it several hundred times in two seconds during an assembly, which is the burst rate
 * ADR-0005 D4.5 measured.
 *
 * @param ship the incarnation whose structure changed
 * @param region the smallest region containing every changed cell
 * @param kind what happened to the cells
 * @param tick the tick the change was applied or committed in
 * @param plan the plan that caused it when the change came from a Voidcraft commit in phase P8,
 *     empty when it came from a world-authored edit applied in phase P2
 */
public record ShipStructureChange(
        ShipHandle ship,
        BlockRegion region,
        StructureChangeKind kind,
        TickStamp tick,
        Optional<PlanId> plan) {

    public ShipStructureChange {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(plan, "plan");
    }
}
