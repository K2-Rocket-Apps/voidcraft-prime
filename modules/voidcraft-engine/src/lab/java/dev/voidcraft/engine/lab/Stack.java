package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.material.MaterialTable;
import java.util.List;
import java.util.Optional;

/**
 * Two ships that are set down on rock, one on the back of the other.
 *
 * @param lowest the lower one, on lab feet when her keel does not hold both
 * @param upper  the one on her back
 * @param seat   where the upper one stands
 */
public record Stack(LabFeet lowest, LabHull upper, Seat seat) {

    /**
     * The first of these others that finds a place on a ship's back. When none does, she stands on the back of the
     * last one.
     */
    public static Stack with(LabHull she, List<LabHull> others, LabHull under, MaterialTable table, double speed) {
        Optional<LabHull> onHer = others.stream().filter(other -> Seat.find(she, other, table).isPresent())
                .findFirst();
        LabHull lower = onHer.isPresent() ? she : under;
        LabHull upper = onHer.orElse(she);
        LabFeet lowest = LabFeet.standing(lower, table, speed, LabKeel.onRock(upper, table).kilograms());
        return new Stack(lowest, upper, Seat.find(lowest.hull(), upper, table).orElseThrow(() ->
                new IllegalArgumentException(lower.name() + " has no place for " + upper.name() + " on her back")));
    }
}
