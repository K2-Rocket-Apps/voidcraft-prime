package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.atmosphere.AtmosphereShipView;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphere;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentGasRecord;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.lifesupport.Breathability;
import dev.voidcraft.model.lifesupport.CrewRespiration;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0107 D5: crew breathing draws down the compartment they are in, through the real atmosphere
 * system — the same solver, life support, and power graph {@link CompartmentAtmosphereSystemTest}
 * drives — so a twenty-minute room is twenty minutes of actual ticks, not of arithmetic.
 */
class CompartmentRespirationTest {

    private static final ShipKey SHIP = new ShipKey(107L);
    private static final AtmosphereTuning TUNING = AtmosphereTuning.defaults();
    private static final CompartmentId A = new CompartmentId(1L);
    private static final CompartmentId B = new CompartmentId(2L);
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final int CABIN = CrewRespiration.REFERENCE_VOLUME_CELLS;
    private static final int TWENTY_MINUTES = CrewRespiration.REFERENCE_ENDURANCE_TICKS;

    private ComponentRegistry registry;
    private PowerNetworkSystem powerTopology;
    private PowerAllocationSystem allocation;
    private AtmosphereTopologyStub topology;
    private CompartmentAtmosphereSystem atmosphere;
    private ShipHandle handle;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        AtmosphereTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        powerTopology = new PowerNetworkSystem(
                registry,
                new PowerTopologyScheduler(
                        PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, powerTopology, Optional.empty());
        registry.addListener(powerTopology);
        registry.addListener(allocation);
        topology = new AtmosphereTopologyStub();
        atmosphere = new CompartmentAtmosphereSystem(
                topology, registry, allocation, TUNING, Optional.empty());
        admit();
    }

    // ---------------------------------------------------------------- calibration

    @Test
    @DisplayName("one person in a sealed 36-cell room with no life support has twenty minutes")
    void onePersonCrossesTheLineAtTwentyMinutes() {
        publishCabin();
        solve();
        assertTrue(breathable(A), "the cabin starts at the nominal mix");

        int ticks = ticksUntilUnbreathable(1);
        assertEquals(TWENTY_MINUTES, ticks, 5,
                "one person should take 24,000 ticks to breathe the cabin to the line");
        assertEquals(TUNING.nominalPressurePascals(), pressure(A), 1e-6,
                "breathing swaps oxygen for inert gas, so the pressure never moved");
    }

    @Test
    @DisplayName("two people in the same room take half as long")
    void twoPeopleTakeHalfAsLong() {
        publishCabin();
        solve();
        int ticks = ticksUntilUnbreathable(2);
        assertEquals(TWENTY_MINUTES / 2, ticks, 5);
    }

    @Test
    @DisplayName("powered life support keeps an occupied room breathable for longer than its endurance")
    void poweredLifeSupportHoldsTheRoom() {
        publishCabin();
        registerPower(PowerTypes.GENERATOR, cell(1), 256);
        registerLifeSupport(cell(0));
        solve();

        double lowest = Double.MAX_VALUE;
        for (int i = 0; i < TWENTY_MINUTES + 6_000; i++) {
            atmosphere.respire(SHIP, Map.of(A, 1));
            solve();
            lowest = Math.min(lowest, oxygenPartialPressure(A));
        }
        assertTrue(lowest >= Breathability.MIN_OXYGEN_PARTIAL_PRESSURE_PASCALS,
                "the room dipped to " + lowest + " Pa of oxygen with life support running");
        assertEquals(TUNING.nominalPressurePascals() * TUNING.nominalOxygenFraction(),
                oxygenPartialPressure(A), 50.0,
                "and it is held at the nominal mix rather than slowly losing ground");
        assertEquals(TUNING.lifeSupportWatts(), status(A).lifeSupportServedWatts(),
                "a breathed-in room keeps its unit drawing real watts");
    }

    @Test
    @DisplayName("a room life support has fallen behind on recovers once its crew stops breathing it")
    void lifeSupportRestoresABreathedDownRoom() {
        publishCabin();
        solve();
        ticksUntilUnbreathable(1);
        registerPower(PowerTypes.GENERATOR, cell(1), 256);
        registerLifeSupport(cell(0));
        for (int i = 0; i < 3_000; i++) {
            solve();
        }
        assertTrue(breathable(A), "life support reacted to the oxygen breathing used");
        assertEquals(TUNING.nominalOxygenFraction(), status(A).oxygenFraction(), 1e-6);
        assertEquals(TUNING.nominalPressurePascals(), pressure(A), 1e-3);
    }

    // ---------------------------------------------------------------- what one call does

    @Test
    @DisplayName("one call converts each breather's oxygen to inert gas in their own room only")
    void oneCallConsumesPerBreatherPerRoom() {
        publishTwoSealedRooms();
        solve();
        CompartmentAtmosphere a = gas(A);
        CompartmentAtmosphere b = gas(B);

        Map<CompartmentId, Integer> breathers = new LinkedHashMap<>();
        breathers.put(A, 3);
        breathers.put(B, 0);
        double consumed = atmosphere.respire(SHIP, breathers);

        double perPerson = CrewRespiration.oxygenMolesPerTick(TUNING);
        assertEquals(3 * perPerson, consumed, 1e-12);
        assertEquals(a.oxygenMoles() - 3 * perPerson, gas(A).oxygenMoles(), 1e-12);
        assertEquals(a.inertMoles() + 3 * perPerson, gas(A).inertMoles(), 1e-12);
        assertEquals(b, gas(B), "nobody is breathing in B");
    }

    @Test
    @DisplayName("breathing marks the ship dirty for persistence, as every other gas change does")
    void breathingMarksTheShipDirty() {
        publishCabin();
        solve();
        atmosphere.markClean(SHIP);
        assertFalse(atmosphere.dirtyShips().contains(SHIP));

        atmosphere.respire(SHIP, Map.of(A, 1));
        assertTrue(atmosphere.dirtyShips().contains(SHIP));
    }

    @Test
    @DisplayName("a breathed-in room is reported changed and its apertures are woken")
    void breathingWakesTheRoom() {
        publishTwoRooms();
        solve();
        for (int i = 0; i < 50; i++) {
            solve();
        }
        assertEquals(0, atmosphere.activeConnectionPage(SHIP, 0, 8).ids().size(),
                "two rooms at the same pressure have nothing to conduct");

        atmosphere.respire(SHIP, Map.of(A, 1));
        assertEquals(1, atmosphere.activeConnectionPage(SHIP, 0, 8).ids().size(),
                "the room's aperture is back in the awake set");
        AtmosphereShipView view = solve();
        assertTrue(view.changed().containsKey(A), "and the next solve publishes its new status");
        assertEquals(CrewRespiration.oxygenMolesPerTick(TUNING),
                TUNING.nominalAtmosphere(8).oxygenMoles() - gas(A).oxygenMoles(), 1e-9);
    }

    @Test
    @DisplayName("a room cannot be breathed below zero oxygen")
    void oxygenNeverGoesNegative() {
        publishCabin();
        solve();
        atmosphere.install(SHIP, List.of(
                new CompartmentGasRecord(cell(0), CABIN, new CompartmentAtmosphere(1.0e-3, 50.0))));
        publishCabin(2L);
        solve();

        double consumed = atmosphere.respire(SHIP, Map.of(A, 1_000));
        assertEquals(1.0e-3, consumed, 1e-15, "only what was there could be breathed");
        assertEquals(0.0, gas(A).oxygenMoles());
        assertEquals(50.0 + 1.0e-3, gas(A).inertMoles(), 1e-12);

        atmosphere.markClean(SHIP);
        assertEquals(0.0, atmosphere.respire(SHIP, Map.of(A, 1_000)));
        assertEquals(0.0, gas(A).oxygenMoles());
        assertFalse(atmosphere.dirtyShips().contains(SHIP),
                "a room with no oxygen left changes nothing, so there is nothing to persist");
    }

    // ---------------------------------------------------------------- no-ops

    @Test
    @DisplayName("an unknown ship, an unknown room, or nobody breathing changes nothing")
    void unknownTargetsAndZeroBreathersAreNoOps() {
        publishCabin();
        solve();
        atmosphere.markClean(SHIP);
        CompartmentAtmosphere before = gas(A);

        assertEquals(0.0, atmosphere.respire(new ShipKey(999L), Map.of(A, 1)));
        assertEquals(0.0, atmosphere.respire(SHIP, Map.of(new CompartmentId(77L), 1)));
        assertEquals(0.0, atmosphere.respire(SHIP, Map.of(A, 0)));
        assertEquals(0.0, atmosphere.respire(SHIP, Map.of()));

        assertEquals(before, gas(A));
        assertFalse(atmosphere.dirtyShips().contains(SHIP));
    }

    @Test
    @DisplayName("a room with no gas state yet is not breathed from")
    void roomWithNoGasStateYetIsANoOp() {
        publishCabin();
        // Published but never solved: the room has no retained gas, so there is nothing to breathe
        // and no state to invent. ADR-0107 D2 already answers such a room "breathable".
        assertTrue(atmosphere.gas(SHIP, A).isEmpty());
        assertEquals(0.0, atmosphere.respire(SHIP, Map.of(A, 1)));
        assertTrue(atmosphere.gas(SHIP, A).isEmpty());
        assertFalse(atmosphere.dirtyShips().contains(SHIP));
    }

    @Test
    @DisplayName("a topology known to be behind is not breathed against")
    void dirtyTopologyIsANoOp() {
        publishCabin();
        solve();
        atmosphere.markClean(SHIP);
        CompartmentAtmosphere before = gas(A);
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 2L)
                .room(A, CABIN, cell(0))
                .dirty()
                .build());

        assertEquals(0.0, atmosphere.respire(SHIP, Map.of(A, 1)));
        assertEquals(before, gas(A));
        assertFalse(atmosphere.dirtyShips().contains(SHIP));
    }

    @Test
    @DisplayName("a negative headcount is a caller bug and is refused")
    void negativeBreathersAreRefused() {
        publishCabin();
        solve();
        assertThrows(IllegalArgumentException.class,
                () -> atmosphere.respire(SHIP, Map.of(A, -1)));
    }

    // ---------------------------------------------------------------- helpers

    /** Breathe {@code breathers} people in A every tick until it stops being breathable. */
    private int ticksUntilUnbreathable(int breathers) {
        int ticks = 0;
        while (breathable(A)) {
            atmosphere.respire(SHIP, Map.of(A, breathers));
            solve();
            ticks++;
            assertTrue(ticks < 3 * TWENTY_MINUTES, "the room never stopped being breathable");
        }
        return ticks;
    }

    private void admit() {
        ShipHandle untracked = new ShipHandle(SHIP, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(SHIP, untracked.epoch().next());
        ShipHandle active = new ShipHandle(SHIP, discovered.epoch().next());
        ShipLifecycleTransition appear = new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED,
                ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET, stamp());
        ShipLifecycleTransition activate = new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp());
        for (ShipLifecycleTransition transition : List.of(appear, activate)) {
            powerTopology.onLifecycleTransition(transition);
            allocation.onLifecycleTransition(transition);
            atmosphere.onLifecycleTransition(transition);
        }
        handle = active;
    }

    private AtmosphereShipView solve() {
        TickStamp stamp = stamp();
        powerTopology.pumpTopology();
        atmosphere.declareDemand(handle, stamp);
        allocation.solve(handle, stamp);
        return atmosphere.solve(handle, stamp).orElseThrow();
    }

    private TickStamp stamp() {
        return new TickStamp(++tick);
    }

    /** One sealed 36-cell cabin: no apertures, so only breathing and life support move its gas. */
    private void publishCabin() {
        publishCabin(1L);
    }

    private void publishCabin(long version) {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, version)
                .room(A, CABIN, cell(0))
                .build());
    }

    private void publishTwoSealedRooms() {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(A, 8, cell(0))
                .room(B, 24, cell(10))
                .link(ConnectionKind.DOOR, false, 4, A, B)
                .build());
    }

    private void publishTwoRooms() {
        topology.publish(SHIP, new AtmosphereTopologyStub.Builder(SHIP, 1L)
                .room(A, 8, cell(0))
                .room(B, 24, cell(10))
                .link(ConnectionKind.DOOR, true, 4, A, B)
                .build());
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 0, 0);
    }

    private CompartmentAtmosphere gas(CompartmentId id) {
        return atmosphere.gas(SHIP, id).orElseThrow();
    }

    private CompartmentAtmosphereStatus status(CompartmentId id) {
        return atmosphere.status(SHIP, id).orElseThrow();
    }

    private double pressure(CompartmentId id) {
        return status(id).pressurePascals();
    }

    private double oxygenPartialPressure(CompartmentId id) {
        CompartmentAtmosphereStatus status = status(id);
        return status.pressurePascals() * status.oxygenFraction();
    }

    private boolean breathable(CompartmentId id) {
        CompartmentAtmosphereStatus status = status(id);
        return Breathability.isBreathable(status.pressurePascals(), status.oxygenFraction());
    }

    private void registerPower(ComponentTypeId type, BlockCell cell, int declared) {
        registry.register(
                SHIP,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, 16, true)),
                ComponentCause.EXPLICIT_MUTATION,
                stamp()).orElseThrow();
    }

    private void registerLifeSupport(BlockCell cell) {
        registry.register(
                SHIP,
                AtmosphereTypes.LIFE_SUPPORT,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(LifeSupportExtension.ENABLED),
                ComponentCause.EXPLICIT_MUTATION,
                stamp()).orElseThrow();
    }
}
