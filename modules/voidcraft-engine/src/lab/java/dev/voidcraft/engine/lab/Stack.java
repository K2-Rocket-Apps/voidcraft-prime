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
        return others.stream().flatMap(other -> of(she, other, table, speed).stream()).findFirst()
                .or(() -> of(under, she, table, speed))
                .orElseThrow(() -> new IllegalArgumentException(under.name() + " has no place for " + she.name()
                        + " on her back"));
    }

    private static Optional<Stack> of(LabHull lower, LabHull upper, MaterialTable table, double speed) {
        Optional<Seat> bare = Seat.find(lower, upper, table);
        Optional<Seat.Load> load = bare.map(Seat::load);
        double onHerBack = LabKeel.onRock(upper, table).kilograms();
        if (load.filter(Seat.Load::holds).isEmpty()) {
            // A weak keel can need feet under both ships. Try that before choosing a smaller upper ship.
            // Count the upper gear in the load on the lower feet.
            Optional<Stack> supported = LabDeck.fit(lower, upper, table, speed).flatMap(riding -> {
                double cargo = LabKeel.onRock(riding.hull(), table).kilograms();
                return LabFeet.find(lower, table, speed, cargo)
                        .flatMap(lowest -> Seat.supported(lowest.hull(), riding.hull(), table, 0, 0)
                                .map(seat -> new Stack(lowest, upper, riding, seat, load)))
                        .map(stack -> stack.balance(lower, table, speed, cargo))
                        .filter(stack -> stack.seat.load().holds());
            });
            if (supported.isPresent()) {
                return supported;
            }
        }
        return LabFeet.standing(lower, table, speed, onHerBack).flatMap(lowest ->
                Seat.find(lowest.hull(), upper, table).filter(seat -> seat.load().holds())
                        .map(seat -> seat.forLanding(lowest.hull(), upper, table))
                        .map(seat -> new Stack(lowest, upper, LabFeet.none(upper), seat,
                                lowest.feet().isEmpty() ? Optional.of(seat.load()) : load)))
                .map(stack -> stack.balance(lower, table, speed, onHerBack));
    }

    /**
     * When all feet together could stop the pair but the feet on one side cannot, centre them on
     * both ships. Additional legs shift the centre again. Recheck the mass and the balanced force
     * after every change, asking for enough extra feet to cover the remaining shortfall.
     */
    private Stack balance(LabHull lower, MaterialTable table, double speed, double onHerBack) {
        if (lowest.feet().isEmpty()) {
            return this;
        }
        Stack best = this;
        double factor = LabKeel.SPARE * (1 + 0.5 * speed * speed / (LabFeet.GIVE * LabKeel.GRAVITY));
        while (best.seat.load().support() < best.seat.load().weight() * factor) {
            Seat.Load load = best.seat.load();
            int count = best.lowest.feet().size();
            int extra = (int) Math.ceil((factor * load.weight() - load.support()) / LabFeet.PUSH);
            int minimum = best == this && load.holds() ? count : count + extra;
            Optional<LabFeet> feet = LabFeet.find(lower, table, speed, onHerBack, Optional.of(load), minimum);
            if (feet.isEmpty()) {
                break;
            }
            Optional<Seat> place = Seat.supported(feet.get().hull(), riding.hull(), table, seat.x(), seat.z());
            if (place.isEmpty() || place.get().load().support() / place.get().load().weight()
                    <= load.support() / load.weight()) {
                break;
            }
            best = new Stack(feet.get(), upper, riding, place.get(), bare);
        }
        return best;
    }
}
