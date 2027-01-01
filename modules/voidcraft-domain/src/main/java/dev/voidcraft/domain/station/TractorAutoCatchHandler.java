package dev.voidcraft.domain.station;

import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorCommandResult;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * {@code tractor.auto_catch} (tractor v2, plan section 6.1): adds the seat's own contact to the ship's auto catch list
 * in a mode, or takes a listed ship off by her place on it. The contact resolves only against the seat's own
 * knowledge, so a crew lists only a ship its sensors show; listing never catches her by itself.
 */
@CalledOn(ThreadRole.GAME)
public final class TractorAutoCatchHandler implements StationCommandHandler {

    /** Resolves a seat's contact token to the ship it names, from that seat's knowledge only. */
    @FunctionalInterface
    public interface CatchTargets {

        /** Nothing resolves: for a bus with no sensors. */
        CatchTargets NONE = (observer, token, tick) -> Optional.empty();

        /**
         * @param observer the seat
         * @param token its token
         * @param tick the tick
         * @return the ship it names, when the seat knows her
         */
        Optional<ShipKey> resolve(ObserverContext observer, ContactToken token, TickStamp tick);

        /**
         * The production binding: the token's hull as the seat's own target solution names it.
         *
         * @param solutions how a designation becomes a solution
         * @return the resolver
         */
        static CatchTargets ofSolutions(dev.voidcraft.domain.targeting.TargetSolutionService solutions) {
            Objects.requireNonNull(solutions, "solutions");
            return (observer, token, tick) -> solutions.solve(observer,
                    dev.voidcraft.domain.targeting.TargetDesignation.ofHull(token, tick), tick).solution()
                    .map(dev.voidcraft.domain.targeting.TargetSolution::target);
        }
    }

    private final TractorSystem tractors;
    private final ObserverDirectory observers;
    private final CatchTargets targets;

    /**
     * @param tractors the authoritative tractor system
     * @param observers how a seated session becomes its observer
     * @param targets how its token becomes a ship
     */
    public TractorAutoCatchHandler(TractorSystem tractors, ObserverDirectory observers, CatchTargets targets) {
        this.tractors = Objects.requireNonNull(tractors, "tractors");
        this.observers = Objects.requireNonNull(observers, "observers");
        this.targets = Objects.requireNonNull(targets, "targets");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.TRACTOR_AUTO_CATCH;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.TractorAutoCatchPayload && target instanceof CommandTarget.OnShip;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        ShipKey named = ((CommandTarget.OnShip) command.envelope().target()).ship();
        return named.equals(command.session().ship()) && named.equals(command.envelope().ship().ship())
                ? Optional.empty()
                : Optional.of(unavailable(command));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload.TractorAutoCatchPayload payload =
                (CommandPayload.TractorAutoCatchPayload) command.envelope().payload();
        ShipKey ship = command.session().ship();
        Optional<ShipKey> target;
        if (payload.mode().isPresent() && payload.contactToken() == CommandPayload.TractorAutoCatchPayload.DESIGNATED) {
            // The console's key: the hull this seat's own tractor designation names, as an engage would take it.
            target = observers.observerFor(command.session()).flatMap(seat -> tractors.designatedHull(seat.id(),
                    command.envelope().ship(), command.tick()));
        } else if (payload.mode().isPresent()) {
            Optional<ObserverContext> observer = observers.observerFor(command.session());
            target = observer.flatMap(seat -> targets.resolve(seat, new ContactToken(payload.contactToken()),
                    command.tick()));
        } else {
            List<TractorViews.Catch> listed = tractors.catchesOf(ship);
            target = payload.slot() <= listed.size() ? Optional.of(listed.get(payload.slot() - 1).target())
                    : Optional.empty();
        }
        if (target.isEmpty()) {
            return Optional.of(unavailable(command));
        }
        TractorCommandResult result = tractors.setCatch(TractorCommandOrigin.SERVER, ship, target.get(),
                payload.mode());
        if (result.isApplied()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(TractorFaultTranslation.translate(result.refusal().orElseThrow()),
                command.session().ship(), command.session().station()));
    }

    private static StationFault unavailable(AdmittedCommand command) {
        // As target selection: "not yours" and "not there" read the same, so a token is no probe.
        return StationFault.of(StationFaultCode.TARGET_UNAVAILABLE, command.session().ship(),
                command.session().station());
    }
}
