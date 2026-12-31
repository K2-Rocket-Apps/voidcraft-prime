package dev.voidcraft.replication.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.TractorCatchReadiness;
import dev.voidcraft.contract.tactical.TractorCycleReadiness;
import dev.voidcraft.contract.tactical.TractorEmitterReadiness;
import dev.voidcraft.contract.tactical.TractorShipReadiness;
import dev.voidcraft.domain.firecontrol.SeatContacts;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorCatchState;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.replication.bridge.BridgeReadoutCoordinator;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #276 (tractor T4): Tactical has two rows and Operations can report twelve (tractor v2), each in slot
 * order and quantised to what the console shows. A held hull is identified only by the seat's own
 * sighting; the coordinator gives every weapons seat its own rows and a seat without {@code WEAPONS} none.
 */
class TractorReadinessRowsTest {

    private static final ShipKey OWN = new ShipKey(7L);
    private static final ShipKey HELD = new ShipKey(8L);

    private static TractorViews.Emitter emitter(long key, Optional<TractorViews.Link> link, int demand, int served,
            ThermalAlarmLevel alarm, Optional<TractorMode> pending, Optional<TractorFaultCode> fault) {
        return new TractorViews.Emitter(new ComponentKey(key), new BlockCell(0, 1, 3), new ModelVector(0, 0, 1),
                ComponentOperatingState.OPERATIONAL, 1000, "standard", 557, 12.0, false, alarm, pending,
                pending.map(mode -> TractorAim.BORESIGHT), demand, served, link, fault, fault.isPresent() ? 90L : 0L);
    }

    private static TractorViews.Link link(TractorMode mode, double beam, double strain) {
        return new TractorViews.Link(3L, HELD, new BlockCell(0, 3, 0), mode, 40.0, beam, strain, 20.0, 1_500_000.0,
                WorldVector.ZERO, WorldVector.ZERO, Wrench.ZERO, Wrench.ZERO, 12L, Optional.empty());
    }

    private static SeatContacts.Sighting designated(long token) {
        return new SeatContacts.Sighting(FireTargetRelation.DESIGNATED, Optional.of(new ContactToken(token)));
    }

    @Test
    @DisplayName("a held hull comes out only as the seat's sighting: its own token, or UNKNOWN (no contact)")
    void theHeldHullIsTheSeatsSighting() {
        TractorViews.Emitter pulling = emitter(40L, Optional.of(link(TractorMode.PULL, 41.6, 5.3)), 200, 120,
                ThermalAlarmLevel.WARNING, Optional.empty(), Optional.empty());
        List<ShipKey> asked = new ArrayList<>();
        TractorReadinessRows.Rows known = TractorReadinessRows.of(List.of(pulling), ship -> {
            asked.add(ship);
            return designated(7L);
        });
        assertEquals(List.of(HELD), asked, "the held hull, and only it, is looked up in the seat's knowledge");
        assertEquals(List.of(new TractorEmitterReadiness(1, ComponentGrade.STANDARD, true, false,
                Optional.of(TractorMode.PULL), 560, PowerFeed.SHORT, ThermalAlarmLevel.WARNING,
                FireTargetRelation.DESIGNATED, Optional.of(new ContactToken(7L)), 42, 300, Optional.empty())),
                known.rows());
        assertEquals(0, known.omitted());

        TractorEmitterReadiness unknown = TractorReadinessRows.of(List.of(pulling),
                ship -> SeatContacts.Sighting.UNIDENTIFIED).rows().get(0);
        assertEquals(FireTargetRelation.UNIDENTIFIED, unknown.relation());
        assertEquals(Optional.empty(), unknown.contact());
        TractorEmitterReadiness none = TractorReadinessRows.of(List.of(pulling),
                ship -> new SeatContacts.Sighting(FireTargetRelation.NONE, Optional.empty())).rows().get(0);
        assertEquals(FireTargetRelation.UNIDENTIFIED, none.relation(), "a held hull is never read as no hull");
    }

    @Test
    @DisplayName("an idle emitter reads its power, its last fault and a pending engage; nothing is asked of the seat")
    void anIdleEmitter() {
        TractorViews.Emitter idle = emitter(40L, Optional.empty(), 0, 0, ThermalAlarmLevel.NOMINAL,
                Optional.of(TractorMode.HOLD), Optional.of(TractorFaultCode.NO_LOCK));
        TractorEmitterReadiness row = TractorReadinessRows.of(List.of(idle), ship -> {
            throw new AssertionError("an emitter holding nothing names no hull");
        }).rows().get(0);
        assertTrue(row.engaging());
        assertEquals(Optional.empty(), row.linkMode());
        assertEquals(FireTargetRelation.NONE, row.relation());
        assertEquals(PowerFeed.IDLE, row.power());
        assertEquals(Optional.of(TractorFaultCode.NO_LOCK), row.lastFault());
        assertEquals(PowerFeed.UNFED, TractorReadinessRows.powerOf(200, 0));
        assertEquals(PowerFeed.FED, TractorReadinessRows.powerOf(200, 200));
        assertEquals(ComponentGrade.CAPITAL, TractorReadinessRows.gradeOf("capital"));
    }

    @Test
    @DisplayName("the first two emitters in slot order ride; the rest are counted, and so are those holding a hull")
    void theFirstTwoRideAndTheRestAreCounted() {
        List<TractorViews.Emitter> emitters = new ArrayList<>();
        for (long key = 40L; key < 45L; key++) {
            // T4 (key 43) holds a hull; nobody is asked who.
            Optional<TractorViews.Link> link = key == 43L ? Optional.of(link(TractorMode.HOLD, 20.0, 0.0))
                    : Optional.empty();
            emitters.add(emitter(key, link, 0, 0, ThermalAlarmLevel.NOMINAL, Optional.empty(), Optional.empty()));
        }
        TractorReadinessRows.Rows rows = TractorReadinessRows.of(emitters, ship -> {
            throw new AssertionError("an omitted beam's hull is counted, never named");
        });
        assertEquals(TacticalReadinessProjection.MAXIMUM_TACTICAL_TRACTORS, rows.rows().size());
        assertEquals(List.of(1, 2), rows.rows().stream().map(TractorEmitterReadiness::slot).toList());
        assertEquals(3, rows.omitted());
        assertEquals(1, rows.omittedHolding(), "the tow on T4 still reaches the page's cue");
        assertEquals(0, TractorReadinessRows.NONE.omitted());
        assertEquals(0, TractorReadinessRows.NONE.omittedHolding());
    }

    @Test
    @DisplayName("tractor v2: each row carries its own emitter's cycle, found by cell; one with none reads cold")
    void eachRowCarriesItsCycle() {
        TractorViews.Emitter first = emitter(60L, Optional.empty(), 0, 0, ThermalAlarmLevel.NOMINAL,
                Optional.empty(), Optional.empty());
        TractorViews.Emitter second = new TractorViews.Emitter(new ComponentKey(61L), new BlockCell(4, 1, 3),
                new ModelVector(0, 0, 1), ComponentOperatingState.OPERATIONAL, 1000, "standard", 557, 12.0, false,
                ThermalAlarmLevel.NOMINAL, Optional.empty(), Optional.empty(), 0, 0, Optional.empty(),
                Optional.empty(), 0L);
        TractorEmitterSample charging = new TractorEmitterSample(first.cell(), 2, TractorEmitterPhase.CHARGING, 24,
                6, TractorMode.HOLD, 3, TractorEmitterSample.LEAD | TractorEmitterSample.QUICK, 0, 410);
        TractorReadinessRows.Rows rows = TractorReadinessRows.of(List.of(first, second),
                ship -> SeatContacts.Sighting.UNIDENTIFIED, false, TacticalReadinessProjection.MAXIMUM_TRACTORS,
                cell -> cell.equals(first.cell()) ? Optional.of(charging) : Optional.empty(),
                TractorShipReadiness.NONE);
        assertEquals(new TractorCycleReadiness(TractorEmitterPhase.CHARGING, 25,
                TractorEmitterSample.LEAD | TractorEmitterSample.QUICK, 3, 410), rows.rows().get(0).cycle());
        assertEquals(TractorCycleReadiness.COLD, rows.rows().get(1).cycle(), "no sample: at rest and cold");
        assertEquals(TractorShipReadiness.NONE, rows.strip());
    }

    @Test
    @DisplayName("tractor v2: the strip names a listed ship only as the seat knows her, slots in list order")
    void theStripNamesListedShipsAsTheSeatKnowsThem() {
        ShipKey known = new ShipKey(30L);
        ShipKey unknown = new ShipKey(31L);
        ContactToken token = new ContactToken(0x5151L);
        TractorShipReadiness strip = TractorReadinessRows.stripOf(TractorAutoLevel.AUTO_CATCH, List.of(
                new TractorViews.Catch(known, TractorMode.TOW, TractorCatchState.HELD, Optional.empty()),
                new TractorViews.Catch(unknown, TractorMode.HOLD, TractorCatchState.REFUSED,
                        Optional.of(TractorFaultCode.TARGET_SHIELDED))),
                ship -> ship.equals(known)
                        ? new SeatContacts.Sighting(FireTargetRelation.DESIGNATED, Optional.of(token))
                        : SeatContacts.Sighting.UNIDENTIFIED);
        assertEquals(TractorAutoLevel.AUTO_CATCH, strip.level());
        assertEquals(List.of(
                new TractorCatchReadiness(1, TractorMode.TOW, TractorCatchState.HELD,
                        FireTargetRelation.DESIGNATED, Optional.of(token), Optional.empty()),
                new TractorCatchReadiness(2, TractorMode.HOLD, TractorCatchState.REFUSED,
                        FireTargetRelation.UNIDENTIFIED, Optional.empty(),
                        Optional.of(TractorFaultCode.TARGET_SHIELDED))),
                strip.catches(), "a ship the seat holds no contact on is never named");
    }

    @Test
    @DisplayName("readiness v7: a group's row names its hull as the seat knows her, in kN, with its sync")
    void theGroupRowsNameTheirHullsAsTheSeatKnowsThem() {
        ShipKey known = new ShipKey(30L);
        ShipKey unknown = new ShipKey(31L);
        ContactToken token = new ContactToken(0x5151L);
        TractorShipReadiness strip = TractorReadinessRows.stripOf(TractorAutoLevel.AUTO_GROUP, List.of(), List.of(
                new TractorViews.Group(3, known, TractorMode.TOW, 2_900_400.0, 2_500_000.0, 8),
                new TractorViews.Group(4, unknown, TractorMode.DOCK, 0.0, 90_000.0, 600)),
                ship -> ship.equals(known)
                        ? new SeatContacts.Sighting(FireTargetRelation.DESIGNATED, Optional.of(token))
                        : SeatContacts.Sighting.UNIDENTIFIED);
        assertEquals(List.of(
                new dev.voidcraft.contract.tactical.TractorGroupReadiness(3, FireTargetRelation.DESIGNATED,
                        Optional.of(token), 2_900, 2_500, 8),
                new dev.voidcraft.contract.tactical.TractorGroupReadiness(4, FireTargetRelation.UNIDENTIFIED,
                        Optional.empty(), 0, 90, dev.voidcraft.contract.tactical.TractorGroupReadiness
                                .MAXIMUM_SYNC_TICKS)),
                strip.groups(), "a hull the seat holds no contact on is never named; a long sync saturates");
        assertEquals(TractorAutoLevel.AUTO_GROUP, strip.level());
        assertEquals(List.of(), strip.catches());
    }

    @Test
    void operationsCanReadTwelveEmittersWhileTacticalKeepsTwo() {
        List<TractorViews.Emitter> emitters = new ArrayList<>();
        for (long key = 40L; key < 54L; key++) {
            Optional<TractorViews.Link> held = key == 53L
                    ? Optional.of(link(TractorMode.HOLD, 20.0, 0.0)) : Optional.empty();
            emitters.add(emitter(key, held, 0, 0, ThermalAlarmLevel.NOMINAL,
                    Optional.empty(), Optional.empty()));
        }
        TractorReadinessRows.Rows operations = TractorReadinessRows.of(emitters,
                ship -> { throw new AssertionError("only the unreported T14 holds anything"); }, false,
                TacticalReadinessProjection.MAXIMUM_TRACTORS);
        assertEquals(12, operations.rows().size());
        assertEquals(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12),
                operations.rows().stream().map(TractorEmitterReadiness::slot).toList());
        assertEquals(2, operations.omitted());
        assertEquals(1, operations.omittedHolding());
        TractorReadinessRows.Rows tactical = TractorReadinessRows.of(emitters,
                ship -> { throw new AssertionError("only the unreported T14 holds anything"); });
        assertEquals(TacticalReadinessProjection.MAXIMUM_TACTICAL_TRACTORS, tactical.rows().size());
        assertEquals(12, tactical.omitted());
        assertEquals(1, tactical.omittedHolding());
    }

    @Test
    @DisplayName("each weapons seat gets its own rows, the same beam named by each seat's own sighting")
    void eachSeatGetsItsOwnRows() {
        TacticalArmamentFixture fixture = new TacticalArmamentFixture();
        TacticalReadinessCoordinator coordinator = new TacticalReadinessCoordinator();
        TractorViews.Emitter holding = emitter(40L, Optional.of(link(TractorMode.HOLD, 30.0, 0.0)), 100, 100,
                ThermalAlarmLevel.NOMINAL, Optional.empty(), Optional.empty());
        long gunner = 201L;
        long other = 202L;
        long helm = 203L;
        Map<Long, SeatContacts.Sighting> sightings = Map.of(gunner, designated(7L),
                other, new SeatContacts.Sighting(FireTargetRelation.OTHER_CONTACT, Optional.of(new ContactToken(4L))));
        TacticalReadinessCoordinator.SeatTractors tractors = (ship, observer) -> TractorReadinessRows.of(
                List.of(holding), held -> sightings.getOrDefault(observer.id(), SeatContacts.Sighting.UNIDENTIFIED));
        List<TacticalReadinessProjection> sent = new ArrayList<>();
        List<Long> to = new ArrayList<>();
        Function<ShipKey, Optional<PowerAllocationView>> allocation = ship -> Optional.empty();
        int published = coordinator.publish(fixture.components, allocation,
                Map.of(OWN, List.of(observer(gunner, true), observer(other, true), observer(helm, false))),
                new TickStamp(100L), new TacticalReadinessCoordinator.Sink() {
                    @Override
                    public boolean send(long observerId, ShipKey ship, TacticalReadinessProjection report) {
                        to.add(observerId);
                        sent.add(report);
                        return true;
                    }

                    @Override
                    public boolean clear(long observerId, ShipKey ship) {
                        return true;
                    }
                }, id -> false, TacticalReadinessCoordinator.SeatTargets.NONE, tractors);
        assertEquals(2, published);
        assertEquals(List.of(gunner, other), to, "the Helm seat holds no WEAPONS and is sent nothing");
        assertEquals(Optional.of(new ContactToken(7L)), sent.get(0).tractors().get(0).contact());
        assertEquals(FireTargetRelation.DESIGNATED, sent.get(0).tractors().get(0).relation());
        assertEquals(Optional.of(new ContactToken(4L)), sent.get(1).tractors().get(0).contact());
        assertEquals(FireTargetRelation.OTHER_CONTACT, sent.get(1).tractors().get(0).relation());
        assertFalse(sent.get(0).equals(sent.get(1)), "one beam, two seats, two answers");
    }

    private static BridgeReadoutCoordinator.Observer observer(long id, boolean weaponsPermitted) {
        return new BridgeReadoutCoordinator.Observer(
                id, new StationId(id), ObserverRelation.OWNER,
                !weaponsPermitted, false, false, true, weaponsPermitted, false, false);
    }
}
