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
     * The first of these others that finds a place on a ship's back. A ship that cannot stand on her own keel has a
     * place on her back only once she is on feet. When none finds one, she stands on the back of the last ship.
     */
    public static Stack with(LabHull she, List<LabHull> others, LabHull under, MaterialTable table, double speed) {
        return others.stream().filter(other -> Seat.find(she, other, table).isPresent()).findFirst()
                .flatMap(other -> of(she, other, table, speed))
                .or(() -> others.stream().flatMap(other -> of(she, other, table, speed).stream()).findFirst())
                .or(() -> of(under, she, table, speed))
                .orElseThrow(() -> new IllegalArgumentException(under.name() + " has no place for " + she.name()
                        + " on her back"));
    }

    private static Optional<Stack> of(LabHull lower, LabHull upper, MaterialTable table, double speed) {
        return LabFeet.standing(lower, table, speed, LabKeel.onRock(upper, table).kilograms()).flatMap(lowest ->
                Seat.find(lowest.hull(), upper, table).map(seat -> new Stack(lowest, upper, seat)));
    }
}
