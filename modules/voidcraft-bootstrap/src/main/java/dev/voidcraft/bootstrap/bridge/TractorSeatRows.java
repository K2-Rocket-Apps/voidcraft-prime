package dev.voidcraft.bootstrap.bridge;

import dev.voidcraft.domain.firecontrol.SeatContacts;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.contract.tactical.TractorShipReadiness;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorOrderRefusal;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorTuning;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.replication.bridge.BridgeReadoutCoordinator;
import dev.voidcraft.replication.tactical.TractorReadinessRows;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * One publish's tractor rows for the Tactical readiness report (Issue #276, #289): each seat's ship's first
 * emitters, each held hull named as that seat's own session knows it.
 *
 * <p>Built afresh for every publish, and read once per ship within it. The emitters and the open seats of a
 * ship are the same for every seat aboard, so asking the tractor system for the one and scanning the ship's
 * sessions for the other once per seat — as the first cut did — did the same work once per seat per
 * publish. Only the naming of a held hull is the seat's own.
 */
final class TractorSeatRows {

    private final Function<ShipKey, List<TractorViews.Emitter>> emitters;
    private final Function<ShipKey, List<StationSession>> sessions;
    private final SeatContacts contacts;
    private final AimChoice aim;
    private final ShipCycles cycles;
    private final Map<ShipKey, List<TractorViews.Emitter>> emittersByShip = new HashMap<>();
    private final Map<ShipKey, Map<BlockCell, TractorEmitterSample>> samplesByShip = new HashMap<>();
    private final Map<ShipKey, List<TractorViews.Group>> groupsByShip = new HashMap<>();
    private final Map<ShipKey, Map<Seat, StationSession>> seatsByShip = new HashMap<>();

    /**
     * @param emitters a ship's emitters, as the tractor system reports them
     * @param sessions a ship's station sessions
     * @param contacts each seat's own contact identity for a ship
     * @param aim whether a seat's engage keys would aim at its designation: the choice the key's press makes
     */
    TractorSeatRows(Function<ShipKey, List<TractorViews.Emitter>> emitters,
            Function<ShipKey, List<StationSession>> sessions, SeatContacts contacts, AimChoice aim) {
        this(emitters, sessions, contacts, aim, ShipCycles.NONE);
    }

    /**
     * @param emitters a ship's emitters, as the tractor system reports them
     * @param sessions a ship's station sessions
     * @param contacts each seat's own contact identity for a ship
     * @param aim whether a seat's engage keys would aim at its designation: the choice the key's press makes
     * @param cycles each ship's emitter cycles, level and catch list this publish (tractor v2)
     */
    TractorSeatRows(Function<ShipKey, List<TractorViews.Emitter>> emitters,
            Function<ShipKey, List<StationSession>> sessions, SeatContacts contacts, AimChoice aim,
            ShipCycles cycles) {
        this.emitters = Objects.requireNonNull(emitters, "emitters");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.contacts = Objects.requireNonNull(contacts, "contacts");
        this.aim = Objects.requireNonNull(aim, "aim");
        this.cycles = Objects.requireNonNull(cycles, "cycles");
    }

    /**
     * One seat's rows. Called only for a pair the readiness interval gate admitted.
     *
     * @param ship the seat's ship
     * @param observer the seat
     * @return its rows, or none when the ship has no emitter
     */
    TractorReadinessRows.Rows rowsOf(ShipKey ship, BridgeReadoutCoordinator.Observer observer) {
        List<TractorViews.Emitter> aboard = emittersByShip.computeIfAbsent(ship, emitters);
        if (aboard.isEmpty()) {
            return TractorReadinessRows.NONE;
        }
        StationSession seat = seatsByShip.computeIfAbsent(ship, this::openSeats)
                .get(new Seat(observer.id(), observer.station()));
        Function<ShipKey, SeatContacts.Sighting> identify = held -> seat == null
                ? SeatContacts.Sighting.UNIDENTIFIED
                : contacts.identify(seat.key(), ship, held);
        boolean operations = seat != null && seat.role().equals(StationRoles.OPERATIONS);
        // Only Operations runs the group, its level and its catch list, and only its page draws each row's cycle;
        // Tactical is shown its two rows as version 5 showed them, so its armament channel is not one byte longer
        // (TacticalBandwidthBudgetTest holds it at ADR-0003's per-channel share). The picture reads every emitter's
        // cycle from its own samples, not from here.
        if (!operations) {
            return TractorReadinessRows.of(aboard, identify,
                    seat != null && aim.atDesignation(seat.key(), ship, seat.role()),
                    TacticalReadinessProjection.MAXIMUM_TACTICAL_TRACTORS, cell -> Optional.empty(),
                    TractorShipReadiness.NONE);
        }
        Map<BlockCell, TractorEmitterSample> samples = samplesByShip.computeIfAbsent(ship, this::samplesOf);
        TractorShipReadiness strip = TractorReadinessRows.stripOf(cycles.levelOf(ship), cycles.catchesOf(ship),
                groupsByShip.computeIfAbsent(ship, cycles::groupsOf), identify)
                .withRefusal(cycles.refusalOf(ship, seat.key()));
        return TractorReadinessRows.of(aboard, identify, aim.atDesignation(seat.key(), ship, seat.role()),
                TacticalReadinessProjection.MAXIMUM_TRACTORS, cell -> Optional.ofNullable(samples.get(cell)), strip);
    }

    /**
     * What tractor v2 adds to a ship's rows: each emitter's cycle sample, her automatic level and her auto catch
     * list. Read once per ship per publish.
     */
    interface ShipCycles {

        /** No cycles: every row reads cold, and the strip is empty at the default level. */
        ShipCycles NONE = new ShipCycles() {
            @Override
            public List<TractorEmitterSample> samplesOf(ShipKey ship) {
                return List.of();
            }

            @Override
            public TractorAutoLevel levelOf(ShipKey ship) {
                return TractorTuning.DEFAULT_AUTO_LEVEL;
            }

            @Override
            public List<TractorViews.Catch> catchesOf(ShipKey ship) {
                return List.of();
            }
        };

        /**
         * @param ship the ship
         * @return every emitter's sample, in key order
         */
        List<TractorEmitterSample> samplesOf(ShipKey ship);

        /**
         * @param ship the ship
         * @return her automatic level
         */
        TractorAutoLevel levelOf(ShipKey ship);

        /**
         * @param ship the ship
         * @return her auto catch list, in list order
         */
        List<TractorViews.Catch> catchesOf(ShipKey ship);

        /**
         * @param ship the ship
         * @return her groups, by number (readiness v7's group rows); none by default
         */
        default List<TractorViews.Group> groupsOf(ShipKey ship) {
            return List.of();
        }

        /**
         * @param ship the seat's ship
         * @param seat the seat
         * @return why the seat's newest order at its designation was refused, while that is told (readiness v8)
         */
        default Optional<TractorOrderRefusal> refusalOf(ShipKey ship, SessionKey seat) {
            return Optional.empty();
        }
    }

    private Map<BlockCell, TractorEmitterSample> samplesOf(ShipKey ship) {
        Map<BlockCell, TractorEmitterSample> byCell = new HashMap<>();
        for (TractorEmitterSample sample : cycles.samplesOf(ship)) {
            byCell.put(sample.cell(), sample);
        }
        return byCell;
    }

    /**
     * Whether an engage key pressed at one seat now would aim at the seat's designation: the same question
     * {@code TractorPresets} asks for the press, so the page and the press never disagree.
     */
    @FunctionalInterface
    interface AimChoice {

        /** Nobody aims at a designation. */
        AimChoice BORESIGHT = (session, ship, role) -> false;

        /**
         * @param session the seat
         * @param ship the seat's ship
         * @param role the seat's role
         * @return true when the press would aim at the seat's designation
         */
        boolean atDesignation(SessionKey session, ShipKey ship, StationRole role);
    }

    private Map<Seat, StationSession> openSeats(ShipKey ship) {
        Map<Seat, StationSession> open = new HashMap<>();
        for (StationSession session : sessions.apply(ship)) {
            if (session.state() == SessionState.OPEN) {
                open.putIfAbsent(new Seat(session.actor().value(), session.station()), session);
            }
        }
        return open;
    }

    private record Seat(long actor, StationId station) {
    }
}
