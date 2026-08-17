package dev.voidcraft.replication.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.shield.ShieldImpactProjection;
import dev.voidcraft.contract.shield.ShieldPowerProjection;
import dev.voidcraft.contract.shield.ShieldQuadrantPowerProjection;
import dev.voidcraft.contract.shield.ShieldShipProjection;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldImpactSurface;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #21: shield power detail is role-scoped, leak-free, and delta-coalescible.
 */
class ShieldPowerReplicationTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private ComponentRegistry registry;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private ShieldSystem shields;
    private ShieldPowerSystem shieldPower;
    private final ShieldPowerProjector projector = new ShieldPowerProjector();
    private ShipKey ship;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        registry = new ComponentRegistry(catalog);
        topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(
                        PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, topology);
        shields = new ShieldSystem(registry);
        shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology,
                new ShieldTuning(32, 8, 1500, 25, 100, 2, 1, 20, 40, 60, true,
                        100, 5, 10, 60, 120, 5, 8, 4, 2, 10, 6, 8),
                ShieldFrequencyTuning.defaults(),
                Optional.empty(), Optional.empty());
        registry.addListener(topology);
        registry.addListener(allocation);
        ship = admit();
        registry.register(
                ship, PowerTypes.GENERATOR, new ComponentPlacement(new BlockCell(0, 0, 0), UP),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, 64, 16, true)),
                ComponentCause.FIXTURE, stamp()).orElseThrow();
        ComponentRecord emitter = registry.register(
                ship, ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(new BlockCell(1, 0, 0), UP),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.empty(), ComponentCause.FIXTURE, stamp()).orElseThrow();
        long revision = shields.snapshot(ship).orElseThrow().revision();
        shields.setEmitters(ship, revision, ShieldRegion.FORWARD, List.of(emitter.key()))
                .orElseThrow();
        for (int i = 0; i < 1_000 && (topology.published(ship).isEmpty()
                || topology.published(ship).orElseThrow().dirty()
                || topology.dirty(ship)); i++) {
            topology.pumpTopology();
        }
        tickShields();
    }

    @Test
    @DisplayName("a SHIELDS-permitted observer receives per-quadrant rows; others receive omitted")
    void roleScopedRows() {
        ShieldPowerProjection permitted = projector.project(shieldPower, ship, true);
        assertTrue(permitted.present());
        assertEquals(6, permitted.regions().size());
        ShieldQuadrantPowerProjection forward = permitted.regions().stream()
                .filter(row -> row.region() == ShieldRegion.FORWARD)
                .findFirst().orElseThrow();
        assertEquals(1, forward.operationalEmitters());
        assertEquals(8, forward.demandWatts());
        assertEquals(8, forward.deliveredWatts());

        ShieldPowerProjection denied = projector.project(shieldPower, ship, false);
        assertFalse(denied.present());
        assertTrue(denied.regions().isEmpty());
    }

    @Test
    @DisplayName("an unknown ship projects omitted rather than empty rows")
    void unknownShipIsOmitted() {
        assertFalse(projector.project(shieldPower, new ShipKey(99L), true).present());
    }

    @Test
    @DisplayName("a matching acknowledged revision coalesces the delta to no rows")
    void deltaCoalescesOnRevision() {
        ShieldPowerProjection first = projector.project(shieldPower, ship, true, -1L);
        assertTrue(first.present());
        assertFalse(first.regions().isEmpty());
        ShieldPowerProjection unchanged = projector.project(
                shieldPower, ship, true, first.revision());
        assertTrue(unchanged.present());
        assertTrue(unchanged.regions().isEmpty(), "an acknowledged revision carries no rows");

        tickShields();
        ShieldPowerProjection changed = projector.project(
                shieldPower, ship, true, first.revision());
        assertFalse(changed.regions().isEmpty(), "a recharge tick moves the revision");
    }

    @Test
    @DisplayName("rows carry gauges and flags, never emitter keys or cells")
    void rowsCarryNoIdentifiers() {
        ShieldPowerProjection projection = projector.project(shieldPower, ship, true);
        for (ShieldQuadrantPowerProjection row : projection.regions()) {
            assertTrue(row.chargePermille() >= 0 && row.chargePermille() <= 2_000);
            assertTrue(row.heatPermille() >= 0 && row.heatPermille() <= 2_000);
        }
        // The wire shape itself must be unable to carry an internal identifier, not merely
        // happen not to: no component of either record may be a key, cell, or spatial type.
        for (var component : ShieldQuadrantPowerProjection.class.getRecordComponents()) {
            String type = component.getType().getName();
            assertFalse(type.contains("ComponentKey") || type.contains("space"),
                    "projection row leaks an internal identifier type: " + type);
        }
        for (var component : ShieldPowerProjection.class.getRecordComponents()) {
            String type = component.getType().getName();
            assertFalse(type.contains("ComponentKey") || type.contains("space"),
                    "projection leaks an internal identifier type: " + type);
        }
    }

    @Test
    @DisplayName("a permitted observer's rows carry this ship's own frequency commands")
    void rowsCarryOwnFrequencyCommands() {
        ShipHandle handle = new ShipHandle(ship, topology.scheduler().epoch(ship));
        shieldPower.setFrequencyTarget(
                ShieldCommandOrigin.SERVER, handle, ShieldRegion.FORWARD, 700).orElseThrow();
        shieldPower.setReinforcement(
                ShieldCommandOrigin.SERVER, handle, ShieldRegion.FORWARD, 250).orElseThrow();
        tickShields();
        ShieldPowerProjection projection = projector.project(shieldPower, ship, true);
        ShieldQuadrantPowerProjection forward = projection.regions().stream()
                .filter(row -> row.region() == ShieldRegion.FORWARD)
                .findFirst().orElseThrow();
        assertEquals(700, forward.targetFrequencyDeciGhz());
        assertEquals(700, forward.frequencyDeciGhz(), "zero default amplitude locks to target");
        assertEquals(250, forward.reinforcementPermille());
    }

    @Test
    @DisplayName("no projection record can carry an attacker's frequency or exact impact energy")
    void projectionsCannotLeakAttackerFrequency() {
        for (var component : ShieldQuadrantPowerProjection.class.getRecordComponents()) {
            assertFalse(component.getName().toLowerCase(java.util.Locale.ROOT).contains("attacker"),
                    "quadrant projection must not name an attacker field: " + component.getName());
        }
        for (var component : ShieldImpactProjection.class.getRecordComponents()) {
            String name = component.getName().toLowerCase(java.util.Locale.ROOT);
            assertFalse(name.contains("attacker") || name.contains("energy")
                    || name.contains("bypasspermille") || name.contains("charge"),
                    "impact projection must carry only the region, where on it the hit landed, "
                            + "how it reads, and a sequence: " + component.getName());
        }
    }

    @Test
    @DisplayName("the impact projection names where on the region the hit landed, in ship space")
    void impactProjectionCarriesTheShipLocalAnchor() {
        ShipHandle handle = new ShipHandle(ship, topology.scheduler().epoch(ship));
        var outcome = shieldPower.applyTestImpact(
                handle,
                ShieldRegion.FORWARD,
                Optional.of(new ModelPoint(3.0, 1.5, 40.0)),
                40,
                500,
                stamp());
        assertTrue(outcome.isAvailable());

        ShieldImpactProjection projected = new ShieldProjector()
                .project(shields, shieldPower, ship, ObserverRelation.OWNER)
                .lastImpact()
                .orElseThrow();
        ShieldSurfaceAnchor expected = ShieldImpactSurface.anchor(
                shields.snapshot(ship).orElseThrow().geometry(),
                ShieldRegion.FORWARD,
                new ModelPoint(3.0, 1.5, 40.0),
                shieldPower.feedbackTuning());
        assertEquals(expected.point(), projected.localImpact(),
                "presentation must receive the server's own clamped anchor, not a raw hit point");
        assertEquals(expected.rippleRadiusCapMetres(), projected.rippleRadiusCapMetres());
        assertTrue(projected.rippleRadiusCapMetres()
                        < Math.min(expected.halfExtentU(), expected.halfExtentV()),
                "the replicated cap can never describe a ship-enclosing field");
    }

    @Test
    @DisplayName("an impact projection stays a bounded, fixed-size row whatever the ship's size")
    void impactProjectionIsFixedSize() {
        // Six primitive-or-enum components and one ModelPoint: no list, no map, no per-block or
        // per-emitter term, so one impact costs the same on a shuttle and on a mega-ship.
        var components = ShieldImpactProjection.class.getRecordComponents();
        assertEquals(6, components.length,
                "an added component is a replication cost change and must be a reviewed one");
        for (var component : components) {
            Class<?> type = component.getType();
            assertTrue(type.isPrimitive() || type.isEnum() || type == ModelPoint.class,
                    component.getName() + " is " + type.getName()
                            + "; an impact row must not carry an unbounded structure");
        }
    }

    @Test
    @DisplayName("an owner sees the last committed impact's region and severity; an opponent sees none")
    void impactProjectionIsEntitledAndBounded() {
        ShipHandle handle = new ShipHandle(ship, topology.scheduler().epoch(ship));
        shieldPower.applyTestImpact(handle, ShieldRegion.FORWARD, 40, 500, stamp()).orElseThrow();

        ShieldProjector projector = new ShieldProjector();
        ShieldShipProjection owner = projector.project(shields, shieldPower, ship, ObserverRelation.OWNER);
        assertTrue(owner.lastImpact().isPresent());
        assertEquals(ShieldRegion.FORWARD, owner.lastImpact().orElseThrow().region());
        assertTrue(owner.lastImpact().orElseThrow().sequence() > 0);

        ShieldShipProjection opponent = projector.project(
                shields, shieldPower, ship, ObserverRelation.UNAUTHORIZED);
        assertTrue(opponent.lastImpact().isEmpty());
        assertTrue(opponent.regions().isEmpty());
    }

    private void tickShields() {
        TickStamp now = stamp();
        ShipHandle handle = new ShipHandle(ship, topology.scheduler().epoch(ship));
        shieldPower.declareDemand(handle, now);
        topology.pumpTopology();
        allocation.solve(handle, now);
        shieldPower.step(handle, now);
        shieldPower.commitQueued(handle, now);
    }

    private ShipKey admit() {
        ShipKey key = new ShipKey(1L);
        ShipHandle untracked = new ShipHandle(key, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(key, untracked.epoch().next());
        ShipHandle active = new ShipHandle(key, discovered.epoch().next());
        ShipLifecycleTransition appear = new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp());
        ShipLifecycleTransition activate = new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp());
        topology.onLifecycleTransition(appear);
        topology.onLifecycleTransition(activate);
        allocation.onLifecycleTransition(appear);
        allocation.onLifecycleTransition(activate);
        shields.onLifecycleTransition(appear);
        shields.onLifecycleTransition(activate);
        shieldPower.onLifecycleTransition(appear);
        shieldPower.onLifecycleTransition(activate);
        return key;
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }
}
