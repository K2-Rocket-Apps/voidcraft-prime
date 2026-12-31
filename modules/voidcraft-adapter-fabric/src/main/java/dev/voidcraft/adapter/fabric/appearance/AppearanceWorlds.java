package dev.voidcraft.adapter.fabric.appearance;

import dev.voidcraft.contract.appearance.AppearanceEdit;
import dev.voidcraft.model.appearance.AppearanceSelection;
import dev.voidcraft.model.hull.ShipBand;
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

    private long next;

    private record Visit(DimensionKey world, long number) {
    }

    record Click(PlacedBlock block, Visit visit) {
    }

    long enter(UUID player, DimensionKey world) {
        // Only the server thread assigns numbers. A reconnect cannot reuse an earlier visit.
        next = Math.incrementExact(next);
        visits.put(player, new Visit(world, next));
        return next;
    }

    void leave(UUID player) {
        visits.remove(player);
    }

    void clear() {
        visits.clear();
    }

    Optional<Click> capture(UUID player, AppearanceEdit edit) {
        Visit visit = visits.get(player);
        if (visit == null || visit.number() != edit.visit()) {
            return Optional.empty();
        }
        var anchor = edit.request().selection().anchor();
        return Optional.of(new Click(PlacedBlock.host(visit.world(), anchor), visit));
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
