package dev.voidcraft.replication.systems;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.bridge.EngineeringStationProjection;
import dev.voidcraft.contract.bridge.ReactorNodeProjection;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.power.ReactorShipProjection;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsReactorRow;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerBlockRatings;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorProfile;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.replication.bridge.EngineeringStationProjector;
import dev.voidcraft.replication.power.ReactorProjector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Every place Engineering's reactor telemetry is projected reads the same authoritative status, so a
 * light, standard or capital core reads the same heat and coolant percentage on every path — the
 * station detail, the ship-wide summary, and the Captain's systems display.
 *
 * <p>Before this, each of those divided by {@code tuning.profileFor(declaredCapacity)}, a lookup that
 * ignores the generator's class: a capital core read 200% heat and 100% coolant when it was at about
 * 105% and 99%. Each expected figure here is computed from the profile the reactor's own class selects
 * and the heat and coolant the simulation actually holds, never copied from a projector.
 */
class ReactorTelemetryPathwaysTest {

    private static final ReactorTuning TUNING = ReactorTuning.defaults();
    private static final int STEP = ShipSystemsProjection.DISPLAY_STEP_PERMILLE;

    private final ShipSystemsFixture fixture = new ShipSystemsFixture();
    private final EngineeringStationProjector engineering = new EngineeringStationProjector();
    private final ReactorProjector summary = new ReactorProjector();
    private final ShipSystemsProjector systems = new ShipSystemsProjector();

    // ------------------------------------------------------------------ class-aware percentages

    @Test
    @DisplayName("light, standard and capital cores read the same heat and coolant on every projection path")
    void everyPathReadsTheReactorsOwnProfile() {
        long key = 1;
        for (ComponentGrade grade : ComponentGrade.values()) {
            int declared = PowerBlockRatings.reactorCoreWatts(grade);
            ShipKey ship = fixture.admit(key++);
            ComponentRecord reactor = fixture.registerGraded(
                    ship, PowerTypes.GENERATOR, grade, new BlockCell(0, 0, 0), declared);
            fixture.registerGraded(ship, PowerTypes.CONSUMER, ComponentGrade.STANDARD, new BlockCell(1, 0, 0),
                    declared);
            fixture.solvePower(ship);
            // Sever cooling so heat is stored and the percentages are not all zero.
            fixture.reactors.injectCoolingDamage(handle(ship), reactor.key(), 1_000).orElseThrow();
            for (int i = 0; i < 4; i++) {
                fixture.tickPower(ship);
            }

            ReactorStatus status = status(ship, reactor);
            ReactorProfile own = TUNING.profileFor(declared, grade);
            assertTrue(status.state().heat() > 0, grade + " must have stored heat for this to prove anything");
            int expectedHeat = (int) Math.min(2_000L, (long) status.state().heat() * 1_000 / own.damageHeat());
            int expectedCoolant = (int) Math.min(1_000L, (long) status.state().coolant() * 1_000 / own.coolantMax());

            ReactorNodeProjection station = engineering.project(fixture.reactors, ship, true).reactors().get(0);
            assertEquals(expectedHeat, station.heatPermille(), grade + " station heat");
            assertEquals(expectedCoolant, station.coolantPermille(), grade + " station coolant");

            ReactorShipProjection ship_ = summary.project(fixture.reactors, ship, ObserverRelation.OWNER);
            assertEquals(Math.min(1_000, expectedHeat), ship_.hottestHeatPermille(), grade + " summary heat");
            assertEquals(expectedCoolant, ship_.lowestCoolantPermille(), grade + " summary coolant");

            SystemsReactorRow row = systems.project(fixture.sources(), ship, fixture.clock()).reactors().get(0);
            assertEquals(displayStep(expectedHeat), row.heatPermille(), grade + " systems display heat");
        }
    }

    @Test
    @DisplayName("a capital core at half its own damage heat reads 50%, where the capacity-only lookup read over 100%")
    void capitalCoreHalfwayReadsHalf() {
        ShipKey ship = fixture.admit(10);
        int declared = PowerBlockRatings.reactorCoreWatts(ComponentGrade.CAPITAL);
        ComponentRecord reactor = fixture.registerGraded(
                ship, PowerTypes.GENERATOR, ComponentGrade.CAPITAL, new BlockCell(0, 0, 0), declared);
        fixture.registerGraded(ship, PowerTypes.CONSUMER, ComponentGrade.STANDARD, new BlockCell(1, 0, 0), declared);
        fixture.solvePower(ship);
        fixture.reactors.injectCoolingDamage(handle(ship), reactor.key(), 1_000).orElseThrow();
        ReactorProfile own = TUNING.capitalCore();
        // Run until stored heat first passes half the damage threshold, then read every path.
        int ticks = 0;
        while (status(ship, reactor) == null || status(ship, reactor).state().heat() < own.damageHeat() / 2) {
            fixture.tickPower(ship);
            assertTrue(++ticks < 40, "stored heat never reached half the damage threshold");
        }
        ReactorStatus status = status(ship, reactor);
        int heat = status.state().heat();
        int own1000 = (int) ((long) heat * 1_000 / own.damageHeat());
        int old1000 = (int) ((long) heat * 1_000 / TUNING.profileFor(declared).damageHeat());
        assertTrue(old1000 > own1000, "the old lookup over-read this core: " + old1000 + " vs " + own1000);

        assertEquals(own1000, engineering.project(fixture.reactors, ship, true).reactors().get(0).heatPermille());
        assertTrue(own1000 >= 500 && own1000 < 1_000, "the core is between half and full: " + own1000);
    }

    // ------------------------------------------------------------------ the added telemetry

    @Test
    @DisplayName("the station projection shows a producing light core at zero stored heat; the status holds why")
    void stationProjectionCarriesTheBalance() {
        ShipKey ship = fixture.admit(20);
        int declared = PowerBlockRatings.reactorCoreWatts(ComponentGrade.LIGHT);
        ComponentRecord reactor = fixture.registerGraded(
                ship, PowerTypes.GENERATOR, ComponentGrade.LIGHT, new BlockCell(0, 0, 0), declared);
        fixture.registerGraded(ship, PowerTypes.CONSUMER, ComponentGrade.STANDARD, new BlockCell(1, 0, 0), declared);
        for (int i = 0; i < 10; i++) {
            fixture.tickPower(ship);
        }
        ReactorStatus status = status(ship, reactor);
        ReactorNodeProjection node = engineering.project(fixture.reactors, ship, true).reactors().get(0);

        assertEquals(declared, node.utilizedWatts());
        assertEquals(status.state().ceilingWatts(), node.ceilingWatts());
        assertEquals(0, node.heatPermille(), "stored heat is zero");
        assertEquals(1_000, node.coolantPermille());
        // The reason it is zero lives on the authoritative status every console figure derives from.
        assertTrue(status.heatIn() > 0, "while the reactor is plainly making heat");
        assertEquals(status.heatIn(), status.heatRemoved());
        assertTrue(status.coolingHeadroom() > 0);
    }

    @Test
    @DisplayName("a surge of load lifts utilised watts above the idle draw and never above the ceiling")
    void loadChangesTheDisplayedUtilization() {
        ShipKey ship = fixture.admit(21);
        ComponentRecord reactor = fixture.registerGraded(
                ship, PowerTypes.GENERATOR, ComponentGrade.LIGHT, new BlockCell(0, 0, 0), 384);
        ComponentRecord load = fixture.registerGraded(
                ship, PowerTypes.CONSUMER, ComponentGrade.STANDARD, new BlockCell(1, 0, 0), 100);
        for (int i = 0; i < 30; i++) {
            fixture.tickPower(ship);
        }
        ReactorNodeProjection idle = engineering.project(fixture.reactors, ship, true).reactors().get(0);
        int idleHeat = status(ship, reactor).heatIn();
        assertEquals(100, idle.utilizedWatts());
        assertTrue(idle.ceilingWatts() > idle.utilizedWatts(), "the ceiling is available output, not the draw");

        // What a weapon charge, a shield recharge or an engine burn reserves on the allocator.
        fixture.allocation.reserveTransient(handle(ship), load.key(), 20).orElseThrow();
        fixture.tickPower(ship);
        ReactorNodeProjection surge = engineering.project(fixture.reactors, ship, true).reactors().get(0);
        assertEquals(120, surge.utilizedWatts());
        assertTrue(status(ship, reactor).heatIn() > idleHeat, "the surge is made into heat too");
        assertTrue(surge.utilizedWatts() <= idle.ceilingWatts());
        assertEquals(PowerNodeId.ofComponent(reactor.key()), surge.node());
    }

    // ------------------------------------------------------------------ scoping and absence

    @Test
    @DisplayName("without POWER permission, or as a stranger, no reactor figure is projected on any path")
    void nothingIsProjectedToTheUnentitled() {
        ShipKey ship = fixture.admit(30);
        fixture.registerGraded(ship, PowerTypes.GENERATOR, ComponentGrade.LIGHT, new BlockCell(0, 0, 0), 384);
        fixture.registerGraded(ship, PowerTypes.CONSUMER, ComponentGrade.STANDARD, new BlockCell(1, 0, 0), 100);
        fixture.tickPower(ship);

        assertEquals(EngineeringStationProjection.omitted(), engineering.project(fixture.reactors, ship, false));
        assertEquals(ReactorShipProjection.omitted(),
                summary.project(fixture.reactors, ship, ObserverRelation.UNAUTHORIZED));
        assertTrue(engineering.project(fixture.reactors, ship, true).present());
    }

    @Test
    @DisplayName("a ship the thermal system has never stepped, or has dropped, projects nothing rather than zeroes")
    void missingAndStaleDataIsOmittedNotZeroed() {
        ShipKey ship = fixture.admit(31);
        fixture.registerGraded(ship, PowerTypes.GENERATOR, ComponentGrade.LIGHT, new BlockCell(0, 0, 0), 384);
        assertEquals(EngineeringStationProjection.omitted(), engineering.project(fixture.reactors, ship, true),
                "never stepped");
        assertEquals(ReactorShipProjection.omitted(), summary.project(fixture.reactors, ship, ObserverRelation.OWNER));

        fixture.tickPower(ship);
        assertTrue(engineering.project(fixture.reactors, ship, true).present());

        fixture.reactors.uninstall(ship);
        assertEquals(EngineeringStationProjection.omitted(), engineering.project(fixture.reactors, ship, true),
                "dropped");
        assertEquals(ReactorShipProjection.omitted(), summary.project(fixture.reactors, ship, ObserverRelation.OWNER));
    }

    @Test
    @DisplayName("a hull with no reactor projects an empty reactor list and zero coolant, not another ship's")
    void aHullWithoutAReactorProjectsNoReactors() {
        ShipKey bare = fixture.admit(32);
        fixture.registerGraded(bare, PowerTypes.CONSUMER, ComponentGrade.STANDARD, new BlockCell(0, 0, 0), 8);
        ShipKey powered = fixture.admit(33);
        fixture.registerGraded(powered, PowerTypes.GENERATOR, ComponentGrade.CAPITAL, new BlockCell(0, 0, 0), 4_096);
        fixture.registerGraded(powered, PowerTypes.CONSUMER, ComponentGrade.STANDARD, new BlockCell(1, 0, 0), 4_096);
        fixture.tickPower(bare);
        fixture.tickPower(powered);

        EngineeringStationProjection noReactor = engineering.project(fixture.reactors, bare, true);
        assertTrue(noReactor.reactors().isEmpty());
        ReactorShipProjection bareSummary = summary.project(fixture.reactors, bare, ObserverRelation.OWNER);
        assertEquals(0, bareSummary.reactorCount());
        assertEquals(0, bareSummary.lowestCoolantPermille());

        EngineeringStationProjection other = engineering.project(fixture.reactors, powered, true);
        assertEquals(1, other.reactors().size());
        assertEquals(4_096, other.reactors().get(0).utilizedWatts());
        assertFalse(noReactor.equals(other));
    }

    @Test
    @DisplayName("two reactors under unequal load project their own, different, figures")
    void twoReactorsProjectDistinctFigures() {
        ShipKey ship = fixture.admit(34);
        fixture.registerGraded(ship, PowerTypes.GENERATOR, ComponentGrade.LIGHT, new BlockCell(0, 0, 0), 384);
        fixture.registerGraded(ship, PowerTypes.GENERATOR, ComponentGrade.LIGHT, new BlockCell(1, 0, 0), 384);
        fixture.registerGraded(ship, PowerTypes.CONSUMER, ComponentGrade.STANDARD, new BlockCell(2, 0, 0), 500);
        for (int i = 0; i < 40; i++) {
            fixture.tickPower(ship);
        }
        var rows = engineering.project(fixture.reactors, ship, true).reactors();
        assertEquals(2, rows.size());
        ReactorNodeProjection first = rows.get(0);
        ReactorNodeProjection second = rows.get(1);
        assertEquals(500, first.utilizedWatts() + second.utilizedWatts());
        assertTrue(first.utilizedWatts() > second.utilizedWatts());
        assertTrue(first.ceilingWatts() > second.ceilingWatts());
        var view = fixture.reactors.last(ship).orElseThrow().reactors();
        ReactorStatus a = view.get(first.node());
        ReactorStatus b = view.get(second.node());
        assertTrue(a.heatIn() > b.heatIn(), "the busier reactor makes more heat");
        assertTrue(a.coolingHeadroom() < b.coolingHeadroom());
    }

    // ------------------------------------------------------------------ helpers

    private ReactorStatus status(ShipKey ship, ComponentRecord reactor) {
        return fixture.reactors.last(ship)
                .map(view -> view.reactors().get(PowerNodeId.ofComponent(reactor.key())))
                .orElse(null);
    }

    private ShipHandle handle(ShipKey ship) {
        return new ShipHandle(ship, fixture.power.scheduler().epoch(ship));
    }

    /** What {@code ShipSystemsProjector} draws a heat permille as: the nearest display step, at least one. */
    private static int displayStep(int permille) {
        if (permille <= 0) {
            return 0;
        }
        long nearest = Math.round((double) permille / STEP) * STEP;
        return (int) Math.min(ShipSystemsProjection.MAXIMUM_HEAT_PERMILLE, Math.max(STEP, nearest));
    }
}
