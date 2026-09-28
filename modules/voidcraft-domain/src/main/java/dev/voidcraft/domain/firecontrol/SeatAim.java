package dev.voidcraft.domain.firecontrol;

import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSelection;
import dev.voidcraft.domain.targeting.TargetSolution;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * Where one seat's own designation lies, in its own ship's model space: what a phaser array and a
 * bank fire aim at (Issue #272, ADR-0071).
 *
 * <p>Nothing here comes from the client. The seat is the station session the pipeline admitted the
 * command under; the designation is the one {@code TargetSelectionHandler} stored for exactly that
 * session; and the point is {@link TargetSolutionService}'s solution for it — the position the seat's
 * own sensors believe, with its knowledge's uncertainty, never the target's true position. So a seat
 * cannot aim at something it has not designated, and cannot use another seat's designation: a
 * session that holds none has nothing to aim at, whoever else on the ship has one.
 *
 * <p>The believed world point is carried into the firing ship's model space through that ship's own
 * current frame, the one named conversion between the two spaces, so a bank of mounts measures its
 * bearings ship-locally, against the forward axes discovery authored.
 */
@FunctionalInterface
@CalledOn(ThreadRole.GAME)
public interface SeatAim {

    /** A resolver for which no seat has designated anything: every mount fires blind or not at all. */
    SeatAim NONE = (session, ship, tick) -> Optional.empty();

    /**
     * One seat's designated target, as the firing ship sees it.
     *
     * @param session the seat, as the pipeline resolved it
     * @param ship the seat's own ship, whose frame the point is carried into
     * @param tick the current tick
     * @return the target, empty when the seat has designated nothing it can still solve for, or the
     *     ship has no frame this tick
     */
    Optional<Target> designated(StationSession session, ShipHandle ship, TickStamp tick);

    /**
     * The production resolver: the seat's own designation, solved from its own knowledge.
     *
     * @param observers how a seated session becomes an observer
     * @param designations every seat's standing designation
     * @param solutions how a designation becomes a solution
     * @param ships each ship's current frame
     * @return the resolver
     */
    static SeatAim of(
            ObserverDirectory observers,
            TargetDesignationRegistry designations,
            TargetSolutionService solutions,
            ShipStatePort ships) {
        Objects.requireNonNull(observers, "observers");
        Objects.requireNonNull(designations, "designations");
        Objects.requireNonNull(solutions, "solutions");
        Objects.requireNonNull(ships, "ships");
        return (session, ship, tick) -> {
            Objects.requireNonNull(session, "session");
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(tick, "tick");
            if (!session.ship().equals(ship.ship())) {
                return Optional.empty();
            }
            Optional<ObserverContext> observer = observers.observerFor(session);
            if (observer.isEmpty()) {
                return Optional.empty();
            }
            Optional<TargetDesignation> designation = designations.of(observer.get().id());
            if (designation.isEmpty()) {
                return Optional.empty();
            }
            TargetSelection selection = solutions.solve(observer.get(), designation.get(), tick);
            if (!selection.resolved()) {
                return Optional.empty();
            }
            ShipResult<ShipFrame> frame = ships.frameOf(ship);
            if (!frame.isAvailable()) {
                return Optional.empty();
            }
            TargetSolution solution = selection.solution().orElseThrow();
            return Optional.of(new Target(
                    frame.orElseThrow().toModel(solution.aimPoint()), solution.target(), solution.contact()));
        };
    }

    /**
     * A seat's designated target.
     *
     * @param believedModel where the seat believes it is, in the firing ship's model space
     * @param ship the designated ship, server-side only, for a guided round's target
     * @param contact the seat's own token for it
     */
    record Target(ModelPoint believedModel, ShipKey ship, ContactToken contact) {

        public Target {
            Objects.requireNonNull(believedModel, "believedModel");
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(contact, "contact");
        }
    }
}
