package dev.voidcraft.adapter.fabric.appearance;

import dev.voidcraft.model.appearance.AppearanceSelection;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.PlacedBlock;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The current appearance protocol only addresses blocks stored in a host world. Publish the
 * world on the server thread so the network thread can address a request without reading a level.
 */
final class AppearanceWorlds {

    private final Map<UUID, Visit> visits = new ConcurrentHashMap<>();

    private record Visit(DimensionKey world) {
    }

    record Click(PlacedBlock block, Visit visit) {
    }

    void enter(UUID player, DimensionKey world) {
        visits.put(player, new Visit(world));
    }

    void leave(UUID player) {
        visits.remove(player);
    }

    void clear() {
        visits.clear();
    }

    Optional<Click> capture(UUID player, BlockCell anchor) {
        Visit visit = visits.get(player);
        return visit == null ? Optional.empty() : Optional.of(new Click(PlacedBlock.host(visit.world(), anchor), visit));
    }

    boolean current(UUID player, Click click) {
        // Even a round trip back to the same world must invalidate an older queued command.
        return visits.get(player) == click.visit();
    }

    /** Refuse a private hull address before reading any host chunks, including a box that just clips the band. */
    static boolean supports(AppearanceSelection box) {
        int low = ShipBand.ORIGIN_XZ - ShipBand.HALF;
        int high = ShipBand.ORIGIN_XZ + ShipBand.HALF;
        return box.maxY() < ShipBand.MIN_Y || box.minY() >= ShipBand.MIN_Y + ShipBand.HEIGHT
                || box.maxX() < low || box.minX() >= high || box.maxZ() < low || box.minZ() >= high;
    }
}
