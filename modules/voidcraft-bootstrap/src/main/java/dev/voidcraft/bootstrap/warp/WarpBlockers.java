package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * ADR-0171's named holds on a warp: what has a ship in hand that would be left behind or moved twice.
 *
 * @param linked whether a tractor beam joins her to another hull
 * @param transporting whether a transport of hers is under way
 * @param cloaked whether she is cloaked (the owner's ruling, 2026-11-22: a cloaked ship cannot go to warp)
 * @param crossing whether a planet crossing has begun for her (ADR-0170)
 */
public record WarpBlockers(Predicate<ShipKey> linked, Predicate<ShipKey> transporting, Predicate<ShipKey> cloaked,
        Predicate<ShipKey> crossing) implements Function<ShipKey, List<String>> {

    public WarpBlockers {
        Objects.requireNonNull(linked, "linked");
        Objects.requireNonNull(transporting, "transporting");
        Objects.requireNonNull(cloaked, "cloaked");
        Objects.requireNonNull(crossing, "crossing");
    }

    @Override
    public List<String> apply(ShipKey ship) {
        List<String> blockers = new ArrayList<>();
        if (linked.test(ship)) {
            blockers.add("tractor link");
        }
        if (transporting.test(ship)) {
            blockers.add("transport in flight");
        }
        if (cloaked.test(ship)) {
            blockers.add("cloak engaged");
        }
        if (crossing.test(ship)) {
            blockers.add("planet crossing");
        }
        return blockers;
    }
}
