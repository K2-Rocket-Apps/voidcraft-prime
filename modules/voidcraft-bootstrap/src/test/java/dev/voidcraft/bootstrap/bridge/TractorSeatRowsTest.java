package dev.voidcraft.bootstrap.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.firecontrol.SeatContacts;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.replication.bridge.BridgeReadoutCoordinator;
import dev.voidcraft.replication.tactical.TractorReadinessRows;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * One publish's tractor rows (Issue #276's review): a ship's emitters and open seats are read once per ship
 * per publish, however many seats aboard are sent a report, and each seat still names what its own session
 * knows.
 */
class TractorSeatRowsTest {

    private static final ShipKey SHIP = new ShipKey(7L);

    @Test
    @DisplayName("three seats aboard one ship cost one emitter read and one session scan, not three of each")
    void aShipIsReadOncePerPublish() {
        AtomicInteger emitterReads = new AtomicInteger();
        AtomicInteger sessionScans = new AtomicInteger();
        List<StationSession> sessions = List.of(session(11L, 1L), session(12L, 2L), session(13L, 3L));
        List<SessionKey> named = new ArrayList<>();
        TractorSeatRows rows = new TractorSeatRows(ship -> {
            emitterReads.incrementAndGet();
            return List.of(emitter());
        }, ship -> {
            sessionScans.incrementAndGet();
            return sessions;
        }, recording(named), TractorSeatRows.AimChoice.BORESIGHT);

        for (long seat = 1L; seat <= 3L; seat++) {
            TractorReadinessRows.Rows answer = rows.rowsOf(SHIP, observer(10L + seat, seat));
            assertEquals(1, answer.rows().size());
        }

        assertEquals(1, emitterReads.get(), "the ship's emitters were read once");
        assertEquals(1, sessionScans.get(), "the ship's sessions were scanned once");
        assertEquals(List.of(), named, "no hull is held, so no seat was asked to name one");
    }

    @Test
    @DisplayName("each seat's rows carry that seat's own aim: the answer its own press would get")
    void eachSeatCarriesItsOwnAim() {
        List<StationSession> sessions = List.of(session(11L, 1L), session(12L, 2L));
        TractorSeatRows rows = new TractorSeatRows(ship -> List.of(emitter()), ship -> sessions, SeatContacts.NONE,
                (session, ship, role) -> session.session() == 11L && role.equals(StationRoles.TACTICAL));
        assertEquals(true, rows.rowsOf(SHIP, observer(11L, 1L)).rows().get(0).aimsAtDesignation());
        assertEquals(false, rows.rowsOf(SHIP, observer(12L, 2L)).rows().get(0).aimsAtDesignation());
        assertEquals(false, rows.rowsOf(SHIP, observer(13L, 3L)).rows().get(0).aimsAtDesignation(),
                "a seat with no open session aims at nothing it could press");
    }

    @Test
    @DisplayName("a ship with no emitter answers no rows, and a fresh publish reads it again")
    void aFreshPublishReadsAgain() {
        AtomicInteger emitterReads = new AtomicInteger();
        for (int publish = 0; publish < 2; publish++) {
            TractorSeatRows rows = new TractorSeatRows(ship -> {
                emitterReads.incrementAndGet();
                return List.of();
            }, ship -> List.of(), SeatContacts.NONE, TractorSeatRows.AimChoice.BORESIGHT);
            assertSame(TractorReadinessRows.NONE, rows.rowsOf(SHIP, observer(11L, 1L)));
            assertSame(TractorReadinessRows.NONE, rows.rowsOf(SHIP, observer(12L, 2L)));
        }
        assertEquals(2, emitterReads.get(), "once per publish");
    }

    @Test
    @DisplayName("an Operations seat is told her groups, read once a ship; a Tactical seat is told none")
    void operationsIsToldTheGroups() {
        AtomicInteger groupReads = new AtomicInteger();
        List<StationSession> sessions = List.of(session(11L, 1L, StationRoles.OPERATIONS),
                session(12L, 2L, StationRoles.OPERATIONS), session(13L, 3L, StationRoles.TACTICAL));
        TractorSeatRows rows = new TractorSeatRows(ship -> List.of(emitter()), ship -> sessions, SeatContacts.NONE,
                TractorSeatRows.AimChoice.BORESIGHT, new TractorSeatRows.ShipCycles() {
                    @Override
                    public List<dev.voidcraft.model.tractor.TractorEmitterSample> samplesOf(ShipKey ship) {
                        return List.of();
                    }

                    @Override
                    public dev.voidcraft.model.tractor.TractorAutoLevel levelOf(ShipKey ship) {
                        return dev.voidcraft.model.tractor.TractorAutoLevel.AUTO_GROUP;
                    }

                    @Override
                    public List<TractorViews.Catch> catchesOf(ShipKey ship) {
                        return List.of();
                    }

                    @Override
                    public List<TractorViews.Group> groupsOf(ShipKey ship) {
                        groupReads.incrementAndGet();
                        return List.of(new TractorViews.Group(1, new ShipKey(99L),
                                dev.voidcraft.model.tractor.TractorMode.HOLD, 1_000_000.0, 400_000.0, 0));
                    }
                });
        assertEquals(1, rows.rowsOf(SHIP, observer(11L, 1L)).strip().groups().size());
        assertEquals(1000, rows.rowsOf(SHIP, observer(12L, 2L)).strip().groups().get(0).forceKilonewtons());
        assertEquals(List.of(), rows.rowsOf(SHIP, observer(13L, 3L)).strip().groups(), "Tactical has no strip");
        assertEquals(1, groupReads.get(), "the ship's groups were read once");
    }

    @Test
    @DisplayName("an Operations seat's strip ends with its own order's refusal; not another's; Tactical none")
    void eachSeatIsToldItsOwnRefusal() {
        List<StationSession> sessions = List.of(session(11L, 1L, StationRoles.OPERATIONS),
                session(12L, 2L, StationRoles.OPERATIONS), session(13L, 3L, StationRoles.TACTICAL));
        dev.voidcraft.model.tractor.TractorOrderRefusal far = new dev.voidcraft.model.tractor.TractorOrderRefusal(
                dev.voidcraft.model.tractor.TractorOrderRefusal.Reason.OUT_OF_ARC, 0, 0);
        TractorSeatRows rows = new TractorSeatRows(ship -> List.of(emitter()), ship -> sessions, SeatContacts.NONE,
                TractorSeatRows.AimChoice.BORESIGHT, new TractorSeatRows.ShipCycles() {
                    @Override
                    public List<dev.voidcraft.model.tractor.TractorEmitterSample> samplesOf(ShipKey ship) {
                        return List.of();
                    }

                    @Override
                    public dev.voidcraft.model.tractor.TractorAutoLevel levelOf(ShipKey ship) {
                        return dev.voidcraft.model.tractor.TractorAutoLevel.AUTO_GROUP;
                    }

                    @Override
                    public List<TractorViews.Catch> catchesOf(ShipKey ship) {
                        return List.of();
                    }

                    @Override
                    public Optional<dev.voidcraft.model.tractor.TractorOrderRefusal> refusalOf(ShipKey ship,
                            SessionKey seat) {
                        return seat.equals(new SessionKey(11L, 1L)) ? Optional.of(far) : Optional.empty();
                    }
                });
        assertEquals(Optional.of(far), rows.rowsOf(SHIP, observer(11L, 1L)).strip().refusal());
        assertEquals(Optional.empty(), rows.rowsOf(SHIP, observer(12L, 2L)).strip().refusal(),
                "not this seat's order");
        assertEquals(Optional.empty(), rows.rowsOf(SHIP, observer(13L, 3L)).strip().refusal(), "Tactical has no strip");
    }

    private static TractorViews.Emitter emitter() {
        return new TractorViews.Emitter(new ComponentKey(41L), new BlockCell(0, 1, 0), new ModelVector(1, 0, 0),
                ComponentOperatingState.OPERATIONAL, 1000, "standard", 1000, 0.0, false, ThermalAlarmLevel.NOMINAL,
                Optional.empty(), Optional.empty(), 40, 40, Optional.empty(), Optional.empty(), 0L);
    }

    private static StationSession session(long actor, long station) {
        return session(actor, station, StationRoles.TACTICAL);
    }

    private static StationSession session(long actor, long station, dev.voidcraft.model.station.StationRole role) {
        return new StationSession(new SessionKey(actor, 1L), new ActorKey(actor), SHIP, new StationId(station),
                role, StationAccessMode.PHYSICAL, SessionState.OPEN, 1L, 1L);
    }

    private static BridgeReadoutCoordinator.Observer observer(long actor, long station) {
        return new BridgeReadoutCoordinator.Observer(actor, new StationId(station), ObserverRelation.OWNER, false,
                false, false, false, true, false, false);
    }

    private static SeatContacts recording(List<SessionKey> named) {
        return new SeatContacts() {
            @Override
            public Sighting identify(SessionKey seat, ShipKey seatShip, ShipKey struck) {
                named.add(seat);
                return Sighting.UNIDENTIFIED;
            }

            @Override
            public Optional<Bearing> designatedBearing(SessionKey seat, ShipKey seatShip, WorldPoint muzzle,
                    WorldVector axis) {
                return Optional.empty();
            }
        };
    }
}
