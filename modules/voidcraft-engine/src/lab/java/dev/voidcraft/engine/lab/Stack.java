package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.material.MaterialTable;
import java.util.List;
import java.util.Optional;

/**
 * Two ships that are set down on rock, one on the back of the other.
 *
 * @param lowest the lower one, on lab feet when her keel does not hold both
 * @param upper  the original ship on her back
 * @param riding that same hull with any supports and their mass
 * @param seat   where the upper one stands
 * @param bare   the support under the pair before fitting any feet, when there was a place to stand
 */
public record Stack(LabFeet lowest, LabHull upper, LabFeet riding, Seat seat, Optional<Seat.Load> bare) {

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
        Optional<Seat> bare = Seat.find(lower, upper, table);
        Optional<Seat.Load> load = bare.map(Seat::load);
        double onHerBack = LabKeel.onRock(upper, table).kilograms();
        if (bare.isPresent() && !bare.get().load().holds() && LabKeel.onRock(lower, table).carries(
                bare.get().load().weight() / LabKeel.GRAVITY)) {
            // Centred she would carry both. A bare stack moves the load over weak equipment.
            // Fit both sets before the drop and count the upper gear in the load on the lower feet.
            Optional<Stack> supported = LabDeck.fit(lower, upper, table, speed).flatMap(riding ->
                    LabFeet.find(lower, table, speed, LabKeel.onRock(riding.hull(), table).kilograms())
                            .flatMap(lowest -> Seat.find(lowest.hull(), riding.hull(), table)
                                    .filter(seat -> seat.x() == 0 && seat.z() == 0 && seat.load().holds())
                                    .map(seat -> new Stack(lowest, upper, riding, seat, load))));
            if (supported.isPresent()) {
                return supported;
            }
        }
        return LabFeet.standing(lower, table, speed, onHerBack).flatMap(lowest ->
                Seat.find(lowest.hull(), upper, table).map(seat ->
                        new Stack(lowest, upper, LabFeet.none(upper), seat, load)));
    }
}
