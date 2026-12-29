package dev.voidcraft.domain.firecontrol;

import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.navigation.HullBoxes;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.targeting.SubsystemAimPoint;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSelection;
import dev.voidcraft.domain.targeting.TargetSolution;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.helm.HullBox;
import dev.voidcraft.model.projectile.ProjectileAim;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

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

    /** How far a chosen aim's point reaches toward a mount: one block's half-diagonal, a cell and no more. */
    double AIM_REACH_METRES = Math.sqrt(3.0) / 2.0;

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

    /** A standing chosen aim that cannot be solved must hold fire instead of becoming an implicit blind shot. */
    default boolean requiresSolution(StationSession session, ShipHandle ship) {
        return false;
    }

    /** Additional points at the designated contact, only for a spread order. */
    default List<Target> spread(StationSession session, ShipHandle ship, TickStamp tick) {
        return List.of();
    }

    /**
     * The most other hostiles one {@code EVERY_HOSTILE} press aims at beside the designation (ADR-0093; raised by
     * ADR-0106 so a fleet's every ship is under fire at once).
     */
    int MAX_OTHER_HOSTILES = 7;

    /**
     * The other hostiles one seat's own sensors hold, beside its designation, each solved exactly as a
     * designation is: what {@code EVERY_HOSTILE} aims its leftover mounts at (ADR-0093). The seat names
     * none of them; they are the contacts its own knowledge rates hostile, nearest first.
     *
     * @param session the seat, as the pipeline resolved it
     * @param ship the seat's own ship
     * @param tick the current tick
     * @return at most {@link #MAX_OTHER_HOSTILES} targets, nearest first; none by default
     */
    default List<Target> hostiles(StationSession session, ShipHandle ship, TickStamp tick) {
        return List.of();
    }

    /**
     * The contacts one seat tracks beside its designation (ADR-0106), each solved exactly as a designation is:
     * what a {@code TRACKED} press spreads its fire over. The seat's own track list names them; one it no longer
     * holds is left out.
     *
     * @param session the seat, as the pipeline resolved it
     * @param ship the seat's own ship
     * @param tick the current tick
     * @return at most {@code TargetDesignationRegistry.MAX_TRACKS} targets, in the track list's order; none by
     *     default
     */
    default List<Target> tracked(StationSession session, ShipHandle ship, TickStamp tick) {
        return List.of();
    }

    /**
     * Whether one seat holds a fire-control lock on a ship that can guide a round onto it (ADR-0106): whether a
     * spread press may offer that ship to its tubes.
     *
     * @param session the seat
     * @param target the ship
     * @return true when the seat's lock on it guides; false by default
     */
    default boolean guiding(StationSession session, ShipKey target) {
        return false;
    }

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
        return of(observers, designations, solutions, ships, HullBoxes.NONE);
    }

    /**
     * The production resolver with hulls (ADR-0095 D7): each target also carries its believed hull box, so a
     * mount lays on the part of it nearest its bore.
     *
     * @param observers how a seated session becomes an observer
     * @param designations every seat's standing designation
     * @param solutions how a designation becomes a solution
     * @param ships each ship's current frame
     * @param hulls where each ship's hull box is
     * @return the resolver
     */
    static SeatAim of(
            ObserverDirectory observers,
            TargetDesignationRegistry designations,
            TargetSolutionService solutions,
            ShipStatePort ships,
            HullBoxes hulls) {
        return of(observers, designations, solutions, ships, hulls, Optional.empty());
    }

    /**
     * The production resolver with hulls and locks (ADR-0106): a seat's tracked contacts are solved beside its
     * designation, and a tube is offered any of them the seat's own lock guides.
     *
     * @param observers how a seated session becomes an observer
     * @param designations every seat's standing designation and track list
     * @param solutions how a designation becomes a solution
     * @param ships each ship's current frame
     * @param hulls where each ship's hull box is
     * @param locks every seat's fire-control locks, empty when none are kept
     * @return the resolver
     */
    static SeatAim of(
            ObserverDirectory observers,
            TargetDesignationRegistry designations,
            TargetSolutionService solutions,
            ShipStatePort ships,
            HullBoxes hulls,
            Optional<LockRegistry> locks) {
        Objects.requireNonNull(locks, "locks");
        Objects.requireNonNull(observers, "observers");
        Objects.requireNonNull(designations, "designations");
        Objects.requireNonNull(solutions, "solutions");
        Objects.requireNonNull(ships, "ships");
        Objects.requireNonNull(hulls, "hulls");
        return new SeatAim() {
            @Override
            public Optional<Target> designated(StationSession session, ShipHandle ship, TickStamp tick) {
                Objects.requireNonNull(session, "session");
                Objects.requireNonNull(ship, "ship");
                Objects.requireNonNull(tick, "tick");
                Optional<ObserverContext> observer = observerOn(session, ship);
                if (observer.isEmpty()) {
                    return Optional.empty();
                }
                Optional<TargetDesignation> designation = designations.of(observer.get().id());
                if (designation.isEmpty()) {
                    return Optional.empty();
                }
                return solved(observer.get(), designation.get(), ship, tick);
            }

            @Override
            public boolean requiresSolution(StationSession session, ShipHandle ship) {
                return observerOn(session, ship).flatMap(observer -> designations.of(observer.id()))
                        .filter(current -> !(current.aim() instanceof AimSpec.Centre)).isPresent();
            }

            @Override
            public List<Target> spread(StationSession session, ShipHandle ship, TickStamp tick) {
                Optional<ObserverContext> observer = observerOn(session, ship);
                Optional<TargetDesignation> current = observer.flatMap(o -> designations.of(o.id()));
                if (current.isEmpty() || !(current.get().aim() instanceof AimSpec.Salvo salvo) || !salvo.spread()) {
                    return List.of();
                }
                List<SubsystemAimPoint> entries = solutions.systemEntries(observer.get(), current.get(), tick);
                List<Target> points = new ArrayList<>();
                for (int index = 1; index < Math.min(8, entries.size()); index++) {
                    SubsystemAimPoint entry = entries.get(index);
                    if ((salvo.whole() || salvo.networkIndex() != 0) && salvo.shipPriority(entry.subsystemClass())
                            != salvo.shipPriority(entries.get(0).subsystemClass())) {
                        break;
                    }
                    TargetDesignation part = current.get().withAim(new AimSpec.Subsystem(entry.index()));
                    solved(observer.get(), part, ship, tick).filter(t -> t.guidanceAim().isPresent())
                            .ifPresent(points::add);
                }
                return List.copyOf(points);
            }

            @Override
            public List<Target> hostiles(StationSession session, ShipHandle ship, TickStamp tick) {
                Objects.requireNonNull(session, "session");
                Objects.requireNonNull(ship, "ship");
                Objects.requireNonNull(tick, "tick");
                Optional<ObserverContext> observer = observerOn(session, ship);
                ShipResult<ShipFrame> frame = ships.frameOf(ship);
                if (observer.isEmpty() || !frame.isAvailable()) {
                    return List.of();
                }
                Optional<ContactToken> designated = designations.of(observer.get().id())
                        .map(TargetDesignation::contact);
                WorldPoint here = frame.orElseThrow().worldAnchor();
                List<Target> others = new ArrayList<>(MAX_OTHER_HOSTILES);
                for (ContactToken contact : solutions.hostileContacts(observer.get(), here, MAX_OTHER_HOSTILES + 1)) {
                    if (others.size() >= MAX_OTHER_HOSTILES) {
                        break;
                    }
                    if (designated.filter(contact::equals).isPresent()) {
                        continue;
                    }
                    solved(observer.get(), new TargetDesignation(contact, OptionalInt.empty(), tick), ship, tick)
                            .ifPresent(others::add);
                }
                return List.copyOf(others);
            }

            @Override
            public List<Target> tracked(StationSession session, ShipHandle ship, TickStamp tick) {
                Objects.requireNonNull(session, "session");
                Objects.requireNonNull(ship, "ship");
                Objects.requireNonNull(tick, "tick");
                Optional<ObserverContext> observer = observerOn(session, ship);
                if (observer.isEmpty()) {
                    return List.of();
                }
                Optional<ContactToken> designated = designations.of(observer.get().id())
                        .map(TargetDesignation::contact);
                List<Target> each = new ArrayList<>();
                for (ContactToken contact : designations.tracks(observer.get().id())) {
                    if (designated.filter(contact::equals).isPresent()) {
                        continue;
                    }
                    solved(observer.get(), new TargetDesignation(contact, OptionalInt.empty(), tick), ship, tick)
                            .ifPresent(each::add);
                }
                return List.copyOf(each);
            }

            @Override
            public boolean guiding(StationSession session, ShipKey target) {
                Objects.requireNonNull(session, "session");
                Objects.requireNonNull(target, "target");
                if (locks.isEmpty()) {
                    return false;
                }
                return observers.observerFor(session)
                        .flatMap(observer -> locks.orElseThrow().of(observer.id(), target))
                        .filter(LockRecord::guiding)
                        .isPresent();
            }

            private Optional<ObserverContext> observerOn(StationSession session, ShipHandle ship) {
                if (!session.ship().equals(ship.ship())) {
                    return Optional.empty();
                }
                return observers.observerFor(session);
            }

            private Optional<Target> solved(ObserverContext observer, TargetDesignation designation, ShipHandle ship,
                    TickStamp tick) {
                TargetSelection selection = solutions.solve(observer, designation, tick);
                if (!selection.resolved()) {
                    return Optional.empty();
                }
                ShipResult<ShipFrame> frame = ships.frameOf(ship);
                if (!frame.isAvailable()) {
                    return Optional.empty();
                }
                TargetSolution solution = selection.solution().orElseThrow();
                ShipFrame own = frame.orElseThrow();
                Optional<HullBox> held = hulls.hullOf(solution.target());
                Optional<Target> chosen = held.flatMap(hull ->
                        aimed(observer, designation, solution, hull, own, tick));
                if (chosen.isPresent()) {
                    return chosen;
                }
                if (!(designation.aim() instanceof AimSpec.Centre)) {
                    return Optional.empty();
                }
                // Its box as it is, carried to where this seat believes it is: the shape and attitude a seat
                // that has solved a contact sees of it, with the estimate's own position error (ADR-0095).
                Optional<WeaponBankPlanner.Box> box = held.map(hull -> {
                    HullBox believed = hull.movedBy(solution.aimPoint().minus(hull.axes().worldAnchor()));
                    return new WeaponBankPlanner.Box(own.toModel(believed.centre()), believed.halfExtents(),
                            own.toModel(hull.axes().toWorld(new ModelVector(1, 0, 0))),
                            own.toModel(hull.axes().toWorld(new ModelVector(0, 1, 0))),
                            own.toModel(hull.axes().toWorld(new ModelVector(0, 0, 1))));
                });
                return Optional.of(new Target(own.toModel(solution.aimPoint()), solution.target(),
                        solution.contact(), solution.sizeMetres() / 2.0, box));
            }

            /**
             * A chosen aim's point (plan 3.1 to 3.4): a subsystem's cell, the nearest entry of a system, or an area's
             * face, each where this seat believes it is. Every mount is laid on that one point, so the guns concentrate
             * on what the crew chose; the hull box is left off so the planner does not move them to the nearest skin.
             * Empty for a centre aim, which keeps ADR-0095 D7's box.
             */
            private Optional<Target> aimed(ObserverContext observer, TargetDesignation designation,
                    TargetSolution solution, HullBox hull, ShipFrame own, TickStamp tick) {
                WorldVector error = solution.aimPoint().minus(hull.axes().worldAnchor());
                AimSpec aim = designation.aim();
                WorldPoint point;
                if (aim instanceof AimSpec.Area area) {
                    point = AimPoints.area(hull.movedBy(error), area.area(), own.worldAnchor());
                } else if (aim instanceof AimSpec.SystemClass
                        || (aim instanceof AimSpec.Salvo order && order.networkIndex() != 0
                        && !order.spread())) {
                    List<SubsystemAimPoint> entries = solutions.systemEntries(observer, designation, tick);
                    List<WorldPoint> where = new ArrayList<>(entries.size());
                    for (SubsystemAimPoint entry : entries) {
                        if (aim instanceof AimSpec.Salvo && entry.subsystemClass() != entries.get(0).subsystemClass()) {
                            break;
                        }
                        where.add(AimPoints.cell(hull.axes(), error, entry.cell()));
                    }
                    int nearest = AimPoints.nearest(where, own.worldAnchor());
                    if (nearest < 0) {
                        return Optional.empty();
                    }
                    point = where.get(nearest);
                } else if (solution.subsystem().isPresent()) {
                    point = AimPoints.cell(hull.axes(), error, solution.subsystem().get().cell());
                } else {
                    return Optional.empty();
                }
                // The believed anchor includes the sensor error. Subtract it before changing axes so the
                // round never stores that error as an offset, or learns the target's actual position.
                ModelVector offset = hull.axes().toModel(point.minus(solution.aimPoint()));
                ProjectileAim guidance = new ProjectileAim(offset, hull.axes().rotation());
                return Optional.of(new Target(own.toModel(point), solution.target(), solution.contact(),
                        AIM_REACH_METRES, Optional.empty(), Optional.of(guidance)));
            }
        };
    }

    /**
     * A seat's designated target.
     *
     * @param believedModel where the seat believes it is, in the firing ship's model space
     * @param ship the designated ship, server-side only, for a guided round's target
     * @param contact the seat's own token for it
     * @param reachMetres how far its hull may reach from there toward a mount: half its disclosed size
     *     (ADR-0095), so a mount is out of range only when its shot cannot reach the target's nearest skin
     * @param box the believed hull for centre shots
     * @param guidanceAim the target-local point selected by the same solution, if any
     */
    record Target(ModelPoint believedModel, ShipKey ship, ContactToken contact, double reachMetres,
            Optional<WeaponBankPlanner.Box> box, Optional<ProjectileAim> guidanceAim) {

        public Target(ModelPoint believedModel, ShipKey ship, ContactToken contact, double reachMetres,
                Optional<WeaponBankPlanner.Box> box) {
            this(believedModel, ship, contact, reachMetres, box, Optional.empty());
        }

        public Target {
            Objects.requireNonNull(believedModel, "believedModel");
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(contact, "contact");
            Objects.requireNonNull(box, "box");
            Objects.requireNonNull(guidanceAim, "guidanceAim");
            if (Double.isNaN(reachMetres) || reachMetres < 0.0) {
                throw new IllegalArgumentException("reach must not be negative, got " + reachMetres);
            }
        }

        /**
         * A target with a reach and no box.
         *
         * @param believedModel where the seat believes it is
         * @param ship the designated ship
         * @param contact the seat's own token for it
         * @param reachMetres how far its hull may reach toward a mount
         */
        public Target(ModelPoint believedModel, ShipKey ship, ContactToken contact, double reachMetres) {
            this(believedModel, ship, contact, reachMetres, Optional.empty());
        }

        /**
         * A target whose size nobody measured: every mount that bears is taken to reach it.
         *
         * @param believedModel where the seat believes it is
         * @param ship the designated ship
         * @param contact the seat's own token for it
         */
        public Target(ModelPoint believedModel, ShipKey ship, ContactToken contact) {
            this(believedModel, ship, contact, Double.POSITIVE_INFINITY);
        }

        /** @return the planner's aim at it */
        public WeaponBankPlanner.Aim aim() {
            return new WeaponBankPlanner.Aim(believedModel, reachMetres, box);
        }
    }
}
