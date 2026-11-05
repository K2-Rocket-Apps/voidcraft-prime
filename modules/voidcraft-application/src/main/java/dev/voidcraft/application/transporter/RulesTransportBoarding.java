package dev.voidcraft.application.transporter;

import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.transporter.TransportBoarding;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.transporter.TransporterRules;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Who may board whom, by the server's rules and the match sides (ADR-0152 Amendment 9, plan section 11.1, D-12).
 * During a match the match rule applies, else the general one: OFF never, ON any ship that is not friendly,
 * OPPOSING_SIDES only a ship of another side. A room is known to boarders when it is exposed: open to space through a
 * breach, by the published compartment topology (plan section 10.4, rule 2); the other rules of 10.4 (a side's own
 * visits, a deep scan with a transporter lock) are not built yet, so every other room of a hostile ship stays unknown.
 */
public final class RulesTransportBoarding implements TransportBoarding {

    private final Supplier<TransporterRules> rules;
    private final MatchSides sides;
    private final BooleanSupplier matchLive;
    private final Function<ShipKey, Optional<CompartmentPublishedView>> topology;

    /**
     * @param rules the server's rules
     * @param sides the match sides
     * @param matchLive whether a match is LIVE now
     * @param topology each ship's published compartment topology
     */
    public RulesTransportBoarding(Supplier<TransporterRules> rules, MatchSides sides, BooleanSupplier matchLive,
            Function<ShipKey, Optional<CompartmentPublishedView>> topology) {
        this.rules = Objects.requireNonNull(rules, "rules");
        this.sides = Objects.requireNonNull(sides, "sides");
        this.matchLive = Objects.requireNonNull(matchLive, "matchLive");
        this.topology = Objects.requireNonNull(topology, "topology");
    }

    @Override
    public boolean allows(ShipKey from, ShipKey to) {
        TransporterRules current = rules.get();
        TransporterRules.Boarding policy = matchLive.getAsBoolean() ? current.matchBoarding() : current.boarding();
        return switch (policy) {
            case OFF -> false;
            case ON -> true;
            case OPPOSING_SIDES -> {
                var fromSide = sides.sideOf(from);
                var toSide = sides.sideOf(to);
                yield fromSide.isPresent() && toSide.isPresent() && !fromSide.equals(toSide);
            }
        };
    }

    @Override
    public boolean disclosed(ShipKey from, ShipKey to, BlockCell floor) {
        Optional<CompartmentPublishedView> view = topology.apply(to);
        if (view.isEmpty()) {
            return false;
        }
        Optional<CompartmentId> room = view.get().lookup()
                .compartmentAt(new BlockCell(floor.x(), floor.y() + 1, floor.z()));
        if (room.isEmpty()) {
            return false;
        }
        CompartmentAggregates aggregates = view.get().compartments().get(room.get());
        return aggregates != null && aggregates.breached();
    }
}
