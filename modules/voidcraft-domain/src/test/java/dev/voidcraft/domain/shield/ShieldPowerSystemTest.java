package dev.voidcraft.domain.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldFaultCode;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldFrequencyMath;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldImpactSurface;
import dev.voidcraft.model.shield.ShieldPowerView;
import dev.voidcraft.model.shield.ShieldQuadrantStatus;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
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
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #21: per-quadrant recharge from real generation over real topology, starvation,
 * rerouting, priorities, overcharge risk, trips, collapse, recovery, damage intents, and causal
 * provenance.
 */
class ShieldPowerSystemTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private ComponentRegistry registry;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private ShieldSystem shields;
    private ShieldPowerSystem shieldPower;
    private BoundedCausalJournal journal;
    private List<ShieldFailureEvent> failures;
    private List<ShieldImpactEvent> impacts;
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
        journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        allocation = new PowerAllocationSystem(registry, topology, Optional.of(journal));
        shields = new ShieldSystem(registry, Optional.of(journal));
        failures = new ArrayList<>();
        impacts = new ArrayList<>();
        shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology, testTuning(),
                ShieldFrequencyTuning.defaults(),
                Optional.of(journal), Optional.of(recordingHook()));
        registry.addListener(topology);
        registry.addListener(allocation);
    }

    /** One emitter carries 32 nominal watt-ticks at 8 recharge watts; fast thresholds. */
    static ShieldTuning testTuning() {
        return new ShieldTuning(
                32, 8, 1500, 25, 100, 2, 1, 20, 40, 60, true,
                100, 5, 10, 60, 120, 5, 8, 4, 2, 10, 6, 8);
    }

    @Test
    @DisplayName("a quadrant recharges from real generation through its emitter's adjacency")
    void quadrantRechargesFromRealGeneration() {
        ShipKey ship = admit(1);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        ComponentRecord emitter = registerEmitter(ship, cell(1));
        associate(ship, ShieldRegion.FORWARD, emitter.key());
        drain(ship);

        ShieldQuadrantStatus first = tickShip(ship).region(ShieldRegion.FORWARD).orElseThrow();
        assertEquals(8, first.demandWatts());
        assertEquals(8, first.deliveredWatts());
        assertEquals(0, first.unmetDemandWatts());
        assertEquals(32, first.nominalCapacityWattTicks());

        for (int i = 0; i < 5; i++) {
            tickShip(ship);
        }
        ShieldRegionState settled = bankRegion(ship, ShieldRegion.FORWARD);
        assertEquals(32.0, settled.charge(), "one emitter supports 32 watt-ticks");
        assertEquals(32.0, settled.capacity());
        assertEquals(0, shieldPower.last(ship).orElseThrow()
                .region(ShieldRegion.FORWARD).orElseThrow().demandWatts(),
                "a full quadrant stops demanding");
    }

    @Test
    @DisplayName("a quadrant with no powered reachable emitter path is not granted energy")
    void isolatedEmitterReceivesNothing() {
        ShipKey ship = admit(2);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        ComponentRecord emitter = registerEmitter(ship, new BlockCell(10, 0, 0));
        associate(ship, ShieldRegion.FORWARD, emitter.key());
        drain(ship);

        ShieldQuadrantStatus status = tickShip(ship).region(ShieldRegion.FORWARD).orElseThrow();
        assertEquals(8, status.demandWatts());
        assertEquals(0, status.deliveredWatts());
        assertEquals(8, status.unmetDemandWatts());
        assertEquals(PowerShedReason.ISOLATED, status.worstShed());
        assertEquals(1.0, bankRegion(ship, ShieldRegion.FORWARD).charge(),
                "the default bank's single watt-tick is retained but nothing is granted");
    }

    @Test
    @DisplayName("conduit damage starves the quadrant and an alternate route restores recharge")
    void reroutingRestoresDelivery() {
        ShipKey ship = admit(3);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        ComponentRecord conduit = registerPower(ship, PowerTypes.CONDUIT, cell(1), 0);
        ComponentRecord emitter = registerEmitter(ship, cell(2));
        associate(ship, ShieldRegion.FORWARD, emitter.key());
        drain(ship);
        assertEquals(8, tickShip(ship).region(ShieldRegion.FORWARD).orElseThrow()
                .deliveredWatts());

        // Sever the only conduit; the emitter's quadrant starves.
        damage(ship, conduit.key(), 100);
        drain(ship);
        ShieldQuadrantStatus starved = tickShip(ship).region(ShieldRegion.FORWARD).orElseThrow();
        assertEquals(0, starved.deliveredWatts());
        assertEquals(PowerShedReason.ISOLATED, starved.worstShed());

        // An alternate route over fresh conduits restores delivery through real topology.
        registerPower(ship, PowerTypes.CONDUIT, new BlockCell(0, 1, 0), 0);
        registerPower(ship, PowerTypes.CONDUIT, new BlockCell(1, 1, 0), 0);
        registerPower(ship, PowerTypes.CONDUIT, new BlockCell(2, 1, 0), 0);
        drain(ship);
        ShieldQuadrantStatus rerouted = tickShip(ship).region(ShieldRegion.FORWARD).orElseThrow();
        assertEquals(8, rerouted.deliveredWatts(), "the alternate route must carry the demand");
    }

    @Test
    @DisplayName("allocation priority sheds the sacrificed quadrant first under starvation")
    void priorityShedsSacrificedQuadrant() {
        ShipKey ship = admit(4);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 8);
        ComponentRecord forward = registerEmitter(ship, cell(1));
        ComponentRecord aft = registerEmitter(ship, new BlockCell(0, 1, 0));
        associate(ship, ShieldRegion.FORWARD, forward.key());
        associate(ship, ShieldRegion.AFT, aft.key());
        drain(ship);
        shieldPower.setAllocationPriority(
                ShieldCommandOrigin.SERVER, handle(ship), ShieldRegion.AFT, PowerPriority.LOW)
                .orElseThrow();

        ShieldPowerView view = tickShip(ship);
        ShieldQuadrantStatus kept = view.region(ShieldRegion.FORWARD).orElseThrow();
        ShieldQuadrantStatus shed = view.region(ShieldRegion.AFT).orElseThrow();
        assertEquals(8, kept.deliveredWatts());
        assertEquals(0, shed.deliveredWatts());
        assertEquals(PowerShedReason.PRIORITY, shed.worstShed());
        assertEquals(8, shed.unmetDemandWatts());
    }

    @Test
    @DisplayName("commanded overcharge exceeds nominal capacity, accumulates stress, and trips")
    void overchargeAccumulatesRiskAndTrips() {
        ShipKey ship = admit(5);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        ComponentRecord emitter = registerEmitter(ship, cell(1));
        associate(ship, ShieldRegion.FORWARD, emitter.key());
        drain(ship);
        for (int i = 0; i < 6; i++) {
            tickShip(ship);
        }
        shieldPower.setOverchargeTarget(
                ShieldCommandOrigin.SERVER, handle(ship), ShieldRegion.FORWARD, 1500,
                Optional.empty()).orElseThrow();

        boolean sawOvercharge = false;
        boolean tripped = false;
        for (int i = 0; i < 60 && !tripped; i++) {
            tickShip(ship);
            ShieldRegionState state = bankRegion(ship, ShieldRegion.FORWARD);
            sawOvercharge |= state.overcharge() > 0;
            tripped = state.tripTicksRemaining() > 0;
        }
        assertTrue(sawOvercharge, "overcharge must exceed nominal capacity before the trip");
        assertTrue(tripped, "held overcharge stress must trip the protected quadrant");
        assertEquals(0, bankRegion(ship, ShieldRegion.FORWARD).overcharge(),
                "the trip vents the overcharge");
        assertTrue(failures.stream().anyMatch(
                event -> event.kind() == ShieldFailureEvent.Kind.TRIP));
        assertTrue(journal.details(ship).stream()
                .anyMatch(entry -> entry.kind() == CausalKind.SHIELD_POWER));
    }

    @Test
    @DisplayName("overcharge commands validate origin, limit, and quadrant state")
    void overchargeCommandValidates() {
        ShipKey ship = admit(6);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        ComponentRecord emitter = registerEmitter(ship, cell(1));
        associate(ship, ShieldRegion.FORWARD, emitter.key());
        drain(ship);
        tickShip(ship);

        assertEquals(ShieldFaultCode.UNAUTHORIZED_ORIGIN, shieldPower.setOverchargeTarget(
                ShieldCommandOrigin.CLIENT, handle(ship), ShieldRegion.FORWARD, 1500,
                Optional.empty()).fault().orElseThrow().code());
        assertEquals(ShieldFaultCode.OVERCHARGE_LIMIT, shieldPower.setOverchargeTarget(
                ShieldCommandOrigin.SERVER, handle(ship), ShieldRegion.FORWARD, 1501,
                Optional.empty()).fault().orElseThrow().code());
        assertEquals(ShieldFaultCode.QUADRANT_UNAVAILABLE, shieldPower.setOverchargeTarget(
                ShieldCommandOrigin.SERVER, handle(ship), ShieldRegion.AFT, 1500,
                Optional.empty()).fault().orElseThrow().code(),
                "an emitterless quadrant cannot be overcharged");

        shieldPower.injectHeat(handle(ship), ShieldRegion.FORWARD, 45).orElseThrow();
        tickShip(ship);
        assertTrue(bankRegion(ship, ShieldRegion.FORWARD).tripTicksRemaining() > 0);
        assertEquals(ShieldFaultCode.QUADRANT_UNAVAILABLE, shieldPower.setOverchargeTarget(
                ShieldCommandOrigin.SERVER, handle(ship), ShieldRegion.FORWARD, 1500,
                Optional.empty()).fault().orElseThrow().code(),
                "a tripped quadrant cannot be overcharged");
        assertEquals(1000, shieldPower.setOverchargeTarget(
                ShieldCommandOrigin.SERVER, handle(ship), ShieldRegion.FORWARD, 1000,
                Optional.empty()).orElseThrow(),
                "standing a quadrant down is always allowed");
    }

    @Test
    @DisplayName("frequency and reinforcement commands refuse a CLIENT origin before reading state")
    void frequencyAndReinforcementRefuseClientOrigin() {
        ShipKey ship = admit(20);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        ComponentRecord emitter = registerEmitter(ship, cell(1));
        associate(ship, ShieldRegion.FORWARD, emitter.key());
        drain(ship);
        tickShip(ship);

        assertEquals(ShieldFaultCode.UNAUTHORIZED_ORIGIN, shieldPower.setFrequencyTarget(
                ShieldCommandOrigin.CLIENT, handle(ship), ShieldRegion.FORWARD, 800)
                .fault().orElseThrow().code());
        assertEquals(ShieldFrequencyMath.toDeciGhz(ShieldRegionState.DEFAULT_FREQUENCY_GHZ),
                bankRegion(ship, ShieldRegion.FORWARD).targetFrequencyDeciGhz(),
                "a refused CLIENT command must not change the commanded target");

        assertEquals(ShieldFaultCode.UNAUTHORIZED_ORIGIN, shieldPower.setReinforcement(
                ShieldCommandOrigin.CLIENT, handle(ship), ShieldRegion.FORWARD, 400)
                .fault().orElseThrow().code());
        assertEquals(0, bankRegion(ship, ShieldRegion.FORWARD).reinforcementPermille(),
                "a refused CLIENT command must not change the commanded reinforcement");
    }

    @Test
    @DisplayName("heat past the collapse threshold collapses the quadrant and damages emitters")
    void heatCollapseDamagesEmittersAndRecovers() {
        ShipKey ship = admit(7);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        ComponentRecord emitter = registerEmitter(ship, cell(1));
        associate(ship, ShieldRegion.FORWARD, emitter.key());
        drain(ship);
        for (int i = 0; i < 5; i++) {
            tickShip(ship);
        }
        int healthBefore = registry.get(emitter.key(), ship).orElseThrow().health().current();

        shieldPower.injectHeat(handle(ship), ShieldRegion.FORWARD, 70).orElseThrow();
        tickShip(ship);
        ShieldRegionState collapsed = bankRegion(ship, ShieldRegion.FORWARD);
        assertTrue(collapsed.collapsed());
        assertEquals(0.0, collapsed.charge(), "collapse vents every stored watt-tick");
        assertEquals(healthBefore - testTuning().emitterDamagePerDamagingTick(),
                registry.get(emitter.key(), ship).orElseThrow().health().current(),
                "the damaging tick costs the emitter health");
        assertTrue(failures.stream().anyMatch(
                event -> event.kind() == ShieldFailureEvent.Kind.COLLAPSE));

        boolean recovered = false;
        for (int i = 0; i < 40 && !recovered; i++) {
            tickShip(ship);
            recovered = !bankRegion(ship, ShieldRegion.FORWARD).collapsed();
        }
        assertTrue(recovered, "the quadrant recovers once cool and elapsed");
        assertTrue(failures.stream().anyMatch(
                event -> event.kind() == ShieldFailureEvent.Kind.RECOVERY));
    }

    @Test
    @DisplayName("Issue #151: sustained heat below the trip threshold engages and later clears "
            + "overload, without ever colliding with a trip or a collapse")
    void sustainedHeatEngagesAndClearsOverload() {
        ShipKey ship = admit(10);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        ComponentRecord emitter = registerEmitter(ship, cell(1));
        associate(ship, ShieldRegion.FORWARD, emitter.key());
        drain(ship);
        for (int i = 0; i < 5; i++) {
            tickShip(ship);
        }
        assertTrue(failures.stream().noneMatch(
                event -> event.kind() == ShieldFailureEvent.Kind.OVERLOAD_ENGAGED),
                "a settled quadrant with no heat is not overloaded");

        // testTuning(): warningHeat=20, tripHeat=40, collapseHeat=60 — this heat sits above
        // warning and well below trip, so the region alarms without tripping or collapsing.
        shieldPower.injectHeat(handle(ship), ShieldRegion.FORWARD, 25).orElseThrow();
        tickShip(ship);
        assertTrue(bankRegion(ship, ShieldRegion.FORWARD).heat() >= testTuning().warningHeat());
        assertFalse(bankRegion(ship, ShieldRegion.FORWARD).collapsed());
        assertEquals(0, bankRegion(ship, ShieldRegion.FORWARD).tripTicksRemaining());
        assertTrue(failures.stream().anyMatch(
                event -> event.kind() == ShieldFailureEvent.Kind.OVERLOAD_ENGAGED));
        assertTrue(failures.stream().noneMatch(
                event -> event.kind() == ShieldFailureEvent.Kind.OVERLOAD_CLEARED),
                "not cleared on the very tick it engaged");

        boolean cleared = false;
        for (int i = 0; i < 20 && !cleared; i++) {
            tickShip(ship);
            cleared = bankRegion(ship, ShieldRegion.FORWARD).heat() < testTuning().warningHeat();
        }
        assertTrue(cleared, "the injected heat must decay back under warning without more input");
        assertTrue(failures.stream().anyMatch(
                event -> event.kind() == ShieldFailureEvent.Kind.OVERLOAD_CLEARED));
        // Only one engage and one clear: the edge fires once per crossing, not once per tick
        // the region happens to still be over or under the threshold.
        assertEquals(1, failures.stream()
                .filter(event -> event.kind() == ShieldFailureEvent.Kind.OVERLOAD_ENGAGED)
                .count());
        assertEquals(1, failures.stream()
                .filter(event -> event.kind() == ShieldFailureEvent.Kind.OVERLOAD_CLEARED)
                .count());
    }

    @Test
    @DisplayName("Issue #151: a heat spike that goes straight to collapse never engages overload "
            + "first — collapse is its own, stronger presentation")
    void collapseNeverFiresAnOverloadEngageFirst() {
        ShipKey ship = admit(11);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        ComponentRecord emitter = registerEmitter(ship, cell(1));
        associate(ship, ShieldRegion.FORWARD, emitter.key());
        drain(ship);
        for (int i = 0; i < 5; i++) {
            tickShip(ship);
        }

        shieldPower.injectHeat(handle(ship), ShieldRegion.FORWARD, 70).orElseThrow();
        tickShip(ship);
        assertTrue(bankRegion(ship, ShieldRegion.FORWARD).collapsed());
        assertTrue(failures.stream().anyMatch(
                event -> event.kind() == ShieldFailureEvent.Kind.COLLAPSE));
        assertTrue(failures.stream().noneMatch(
                event -> event.kind() == ShieldFailureEvent.Kind.OVERLOAD_ENGAGED),
                "a region that collapsed this tick reports no alarm level of its own to compare");
    }

    @Test
    @DisplayName("an unprotected stress collapse damages the relay and the commanding console")
    void stressCollapseDamagesRelayAndConsole() {
        ShieldTuning unprotected = new ShieldTuning(
                32, 8, 1500, 25, 100, 2, 1, 20, 40, 60, false,
                500, 5, 10, 60, 120, 5, 8, 4, 2, 10, 6, 8);
        ShieldPowerSystem system = new ShieldPowerSystem(
                registry, shields, allocation, topology, unprotected,
                ShieldFrequencyTuning.defaults(),
                Optional.of(journal), Optional.of(failures::add));
        ShipKey ship = admit(8);
        system.onLifecycleTransition(activateTransition(ship));
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        ComponentRecord conduit = registerPower(ship, PowerTypes.CONDUIT, cell(1), 0);
        // Two emitters share the same relay conduit: collapse damage must not stack per emitter.
        ComponentRecord emitter = registerEmitter(ship, cell(2));
        ComponentRecord sibling = registerEmitter(ship, new BlockCell(1, 1, 0));
        ComponentRecord console = registerPower(ship, PowerTypes.CONSUMER, new BlockCell(5, 0, 0), 0);
        long revision = shields.snapshot(ship).orElseThrow().revision();
        shields.setEmitters(ship, revision, ShieldRegion.FORWARD,
                List.of(emitter.key(), sibling.key())).orElseThrow();
        drain(ship);
        for (int i = 0; i < 6; i++) {
            tickShip(ship, system);
        }
        system.setOverchargeTarget(
                ShieldCommandOrigin.SERVER, handle(ship), ShieldRegion.FORWARD, 1500,
                Optional.of(new BlockCell(5, 0, 0))).orElseThrow();
        int conduitBefore = registry.get(conduit.key(), ship).orElseThrow().health().current();
        int consoleBefore = registry.get(console.key(), ship).orElseThrow().health().current();

        boolean collapsed = false;
        for (int i = 0; i < 60 && !collapsed; i++) {
            tickShip(ship, system);
            collapsed = bankRegion(ship, ShieldRegion.FORWARD).collapsed();
        }
        assertTrue(collapsed, "unprotected overcharge stress must collapse the quadrant");
        assertEquals(conduitBefore - unprotected.relayDamageOnCollapse(),
                registry.get(conduit.key(), ship).orElseThrow().health().current(),
                "the shared relay takes collapse damage exactly once, not once per emitter");
        assertEquals(consoleBefore - unprotected.consoleDamageOnCollapse(),
                registry.get(console.key(), ship).orElseThrow().health().current(),
                "the commanding console takes collapse damage");
        assertTrue(failures.stream().anyMatch(
                event -> event.kind() == ShieldFailureEvent.Kind.RELAY_DAMAGE));
        assertTrue(failures.stream().anyMatch(
                event -> event.kind() == ShieldFailureEvent.Kind.CONSOLE_DAMAGE));
    }

    @Test
    @DisplayName("damage intents are bounded by the per-tick budget")
    void damageIntentsAreBudgeted() {
        ShipKey ship = admit(9);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        List<ComponentKey> emitters = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            emitters.add(registerEmitter(ship, new BlockCell(1, i, 0)).key());
        }
        long revision = shields.snapshot(ship).orElseThrow().revision();
        shields.setEmitters(ship, revision, ShieldRegion.FORWARD, emitters).orElseThrow();
        drain(ship);
        tickShip(ship);

        shieldPower.injectHeat(handle(ship), ShieldRegion.FORWARD, 200).orElseThrow();
        tickShip(ship);
        long damaged = emitters.stream()
                .map(key -> registry.get(key, ship).orElseThrow())
                .filter(record -> record.health().current() < 100)
                .count();
        assertEquals(testTuning().damageIntentBudgetPerTick(), damaged,
                "only the budgeted number of intents commits in one tick");
    }

    @Test
    @DisplayName("losing every emitter decays the quadrant and it cannot operate")
    void emitterLossDecaysQuadrant() {
        ShipKey ship = admit(10);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        ComponentRecord emitter = registerEmitter(ship, cell(1));
        associate(ship, ShieldRegion.FORWARD, emitter.key());
        drain(ship);
        for (int i = 0; i < 6; i++) {
            tickShip(ship);
        }
        assertEquals(32.0, bankRegion(ship, ShieldRegion.FORWARD).charge());

        damage(ship, emitter.key(), 100);
        tickShip(ship);
        ShieldQuadrantStatus status = shieldPower.last(ship).orElseThrow()
                .region(ShieldRegion.FORWARD).orElseThrow();
        assertEquals(0, status.operationalEmitters());
        assertEquals(0, status.demandWatts(), "an inoperative emitter cannot demand");
        assertEquals(28.0, bankRegion(ship, ShieldRegion.FORWARD).charge(),
                "an unsupported field decays at exactly the tuned rate, not in one vent");
        assertEquals(32.0, bankRegion(ship, ShieldRegion.FORWARD).capacity(),
                "last-known capacity is retained while unsupported");
    }

    @Test
    @DisplayName("an emitter cannot be associated with two regions")
    void emitterCannotFeedTwoRegions() {
        ShipKey ship = admit(13);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        ComponentRecord emitter = registerEmitter(ship, cell(1));
        associate(ship, ShieldRegion.FORWARD, emitter.key());
        long revision = shields.snapshot(ship).orElseThrow().revision();
        assertEquals(dev.voidcraft.model.shield.ShieldFaultCode.EMITTER_INVALID,
                shields.setEmitters(ship, revision, ShieldRegion.AFT, List.of(emitter.key()))
                        .fault().orElseThrow().code(),
                "one emitter feeding two regions would double-count delivered watts");
    }

    @Test
    @DisplayName("re-associating emitters preserves the region's power stocks")
    void reassociationPreservesStocks() {
        ShipKey ship = admit(14);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        ComponentRecord first = registerEmitter(ship, cell(1));
        associate(ship, ShieldRegion.FORWARD, first.key());
        drain(ship);
        tickShip(ship);
        shieldPower.injectHeat(handle(ship), ShieldRegion.FORWARD, 15).orElseThrow();
        shieldPower.setOverchargeTarget(
                ShieldCommandOrigin.SERVER, handle(ship), ShieldRegion.FORWARD, 1500,
                Optional.empty()).orElseThrow();

        ComponentRecord second = registerEmitter(ship, new BlockCell(0, 1, 0));
        long revision = shields.snapshot(ship).orElseThrow().revision();
        shields.setEmitters(ship, revision, ShieldRegion.FORWARD,
                List.of(first.key(), second.key())).orElseThrow();
        ShieldRegionState state = bankRegion(ship, ShieldRegion.FORWARD);
        assertEquals(15, state.heat(), "association must not zero the heat stock");
        assertEquals(1500, state.overchargeTargetPermille(),
                "association must not reset the commanded ceiling");
    }

    @Test
    @DisplayName("an allocation command on an emitterless region is refused, not faked APPLIED")
    void allocationOnEmitterlessRegionRefused() {
        ShipKey ship = admit(15);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        assertEquals(dev.voidcraft.model.shield.ShieldFaultCode.QUADRANT_UNAVAILABLE,
                shieldPower.setAllocationPriority(
                        ShieldCommandOrigin.SERVER, handle(ship), ShieldRegion.FORWARD,
                        PowerPriority.LOW).fault().orElseThrow().code());
    }

    @Test
    @DisplayName("an idle full quadrant commits nothing and journals nothing new")
    void idleShipCommitsNothing() {
        ShipKey ship = admit(11);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        ComponentRecord emitter = registerEmitter(ship, cell(1));
        associate(ship, ShieldRegion.FORWARD, emitter.key());
        drain(ship);
        for (int i = 0; i < 8; i++) {
            tickShip(ship);
        }
        long revision = shields.snapshot(ship).orElseThrow().revision();
        long journalSize = journal.details(ship).size();

        for (int i = 0; i < 5; i++) {
            tickShip(ship);
        }
        assertEquals(revision, shields.snapshot(ship).orElseThrow().revision(),
                "a settled bank must not churn revisions");
        assertEquals(journalSize, journal.details(ship).size(),
                "a steady state appends nothing");
    }

    @Test
    @DisplayName("a stale epoch is refused and a lifecycle fence clears staged work")
    void epochAndFenceDiscipline() {
        ShipKey ship = admit(12);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        ComponentRecord emitter = registerEmitter(ship, cell(1));
        associate(ship, ShieldRegion.FORWARD, emitter.key());
        drain(ship);
        tickShip(ship);

        ShipHandle stale = new ShipHandle(ship, ShipEpoch.INITIAL);
        assertTrue(shieldPower.step(stale, stamp()).isEmpty());
        assertEquals(ShieldFaultCode.EPOCH_SUPERSEDED, shieldPower.setOverchargeTarget(
                ShieldCommandOrigin.SERVER, stale, ShieldRegion.FORWARD, 1500,
                Optional.empty()).fault().orElseThrow().code());
    }

    private ShieldPowerView tickShip(ShipKey ship) {
        return tickShip(ship, shieldPower);
    }

    /** One P3 → P4 → P5 → P8 tick for a ship. */
    private ShieldPowerView tickShip(ShipKey ship, ShieldPowerSystem system) {
        TickStamp stamp = stamp();
        system.declareDemand(handle(ship), stamp);
        topology.pumpTopology();
        allocation.solve(handle(ship), stamp);
        ShieldPowerView view = system.step(handle(ship), stamp).orElseThrow();
        system.commitQueued(handle(ship), stamp);
        return view;
    }

    private ShieldRegionState bankRegion(ShipKey ship, ShieldRegion region) {
        return shields.snapshot(ship).orElseThrow().region(region);
    }

    private void associate(ShipKey ship, ShieldRegion region, ComponentKey emitter) {
        long revision = shields.snapshot(ship).orElseThrow().revision();
        shields.setEmitters(ship, revision, region, List.of(emitter)).orElseThrow();
    }

    private void damage(ShipKey ship, ComponentKey key, int amount) {
        ComponentRecord record = registry.get(key, ship).orElseThrow();
        int current = Math.max(0, record.health().current() - amount);
        registry.update(
                key,
                ship,
                record.revision(),
                record.health().withCurrent(current),
                current == 0 ? ComponentOperatingState.INOPERATIVE : record.operatingState(),
                record.extension(),
                ComponentCause.DAMAGE,
                stamp()).orElseThrow();
    }

    private ShipKey admit(long key) {
        ShipKey ship = new ShipKey(key);
        ShipLifecycleTransition appear = appearTransition(ship);
        ShipLifecycleTransition activate = activateTransition(ship);
        topology.onLifecycleTransition(appear);
        topology.onLifecycleTransition(activate);
        allocation.onLifecycleTransition(appear);
        allocation.onLifecycleTransition(activate);
        shields.onLifecycleTransition(appear);
        shields.onLifecycleTransition(activate);
        shieldPower.onLifecycleTransition(appear);
        shieldPower.onLifecycleTransition(activate);
        return ship;
    }

    private ShipLifecycleTransition appearTransition(ShipKey ship) {
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        return new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp());
    }

    private ShipLifecycleTransition activateTransition(ShipKey ship) {
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        return new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp());
    }

    private ComponentRecord registerPower(
            ShipKey ship, ComponentTypeId type, BlockCell cell, int declared) {
        return registry.register(
                ship,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, 16, true)),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private ComponentRecord registerEmitter(ShipKey ship, BlockCell cell) {
        return registry.register(
                ship,
                ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private PowerPublishedView drain(ShipKey ship) {
        for (int i = 0; i < 1_000; i++) {
            PowerPublishedView view = topology.published(ship).orElse(null);
            if (view != null && !view.dirty() && !topology.dirty(ship)) {
                return view;
            }
            topology.pumpTopology();
        }
        throw new AssertionError("published view did not converge for " + ship);
    }

    @Test
    @DisplayName("a committed impact anchors presentation on the struck face at the hit point")
    void impactAnchorsOnTheStruckFace() {
        ShipKey ship = readyShipWithForwardEmitter();
        ShieldFieldGeometry geometry = shields.snapshot(ship).orElseThrow().geometry();
        ModelPoint hit = new ModelPoint(4.0, 2.0, 40.0);

        shieldPower.applyTestImpact(
                handle(ship), ShieldRegion.FORWARD, Optional.of(hit), 12, 900, stamp())
                .orElseThrow();

        assertEquals(1, impacts.size());
        ShieldImpactEvent event = impacts.get(0);
        assertEquals(ShieldRegion.FORWARD, event.region());
        ShieldSurfaceAnchor expected = ShieldImpactSurface.anchor(
                geometry, ShieldRegion.FORWARD, hit, shieldPower.feedbackTuning());
        assertEquals(expected, event.anchor(),
                "the event must carry the anchor the server computed against its own geometry");
        assertEquals(ShieldRegion.FORWARD, event.anchor().region());
    }

    @Test
    @DisplayName("a planned impact's source reaches the committed event and changes nothing else "
            + "(ADR-0063, 2026-12-28)")
    void aPlannedSourceReachesTheEventAndDecidesNothing() {
        ShipKey ship = readyShipWithForwardEmitter();
        ModelPoint hit = new ModelPoint(4.0, 2.0, 40.0);

        var plain = shieldPower.planImpact(handle(ship), ShieldRegion.FORWARD, Optional.of(hit), 12, 900)
                .orElseThrow();
        var torpedo = shieldPower.planImpact(handle(ship), ShieldRegion.FORWARD, Optional.of(hit), 12, 900,
                dev.voidcraft.model.shield.ShieldHitSource.TORPEDO).orElseThrow();
        assertEquals(dev.voidcraft.model.shield.ShieldHitSource.OTHER, plain.source());
        assertEquals(dev.voidcraft.model.shield.ShieldHitSource.TORPEDO, torpedo.source());
        assertEquals(plain.outcome(), torpedo.outcome(), "the source must not change the outcome");
        assertEquals(plain.anchor(), torpedo.anchor());

        shieldPower.commitImpact(torpedo, stamp()).orElseThrow();

        assertEquals(1, impacts.size());
        assertEquals(dev.voidcraft.model.shield.ShieldHitSource.TORPEDO, impacts.get(0).source());
        assertEquals(torpedo.outcome().absorbedEnergy(), impacts.get(0).absorbedEnergy());
        assertEquals(impacts.get(0), shieldPower.lastImpact(ship).orElseThrow());
    }

    @Test
    @DisplayName("a hit on a face with no emitter is no shield event: no collapse, no countdown, no recovery")
    void aHitOnAFaceWithNoEmitterBreaksNothing() {
        ShipKey ship = readyShipWithForwardEmitter();

        var outcome = shieldPower.applyTestImpact(handle(ship), ShieldRegion.AFT, 12, 900, stamp())
                .orElseThrow();

        assertFalse(outcome.collapsedThisImpact());
        assertEquals(1, impacts.size(), "the impact is still journalled for the server's own readers");
        assertEquals(dev.voidcraft.model.shield.ShieldImpactSeverity.NONE, impacts.get(0).severity());
        assertFalse(impacts.get(0).collapsed());
        assertFalse(bankRegion(ship, ShieldRegion.AFT).collapsed());
        assertEquals(0, bankRegion(ship, ShieldRegion.AFT).recoveryTicksRemaining());
        for (int i = 0; i < 40; i++) {
            tickShip(ship);
        }
        assertTrue(failures.stream().noneMatch(event -> event.region() == ShieldRegion.AFT),
                "no collapse or recovery edge for a face that never had a shield: " + failures);
    }

    @Test
    @DisplayName("a ship with no emitters at all: a hit on any face breaks nothing")
    void aShipWithNoEmittersBreaksNothing() {
        ShipKey ship = admit(43);
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        drain(ship);
        tickShip(ship);

        for (ShieldRegion region : ShieldRegion.values()) {
            var outcome = shieldPower.applyTestImpact(handle(ship), region, 12, 900, stamp()).orElseThrow();
            assertFalse(outcome.collapsedThisImpact(), region.toString());
            assertEquals(dev.voidcraft.model.shield.ShieldImpactSeverity.NONE, outcome.severity(), region.toString());
            assertFalse(bankRegion(ship, region).collapsed(), region.toString());
        }
        assertTrue(impacts.stream().noneMatch(ShieldImpactEvent::collapsed));
    }

    @Test
    @DisplayName("a test impact names no source")
    void aTestImpactNamesNoSource() {
        ShipKey ship = readyShipWithForwardEmitter();

        shieldPower.applyTestImpact(handle(ship), ShieldRegion.AFT, 12, 900, stamp()).orElseThrow();

        assertEquals(dev.voidcraft.model.shield.ShieldHitSource.OTHER, impacts.get(0).source());
    }

    @Test
    @DisplayName("an impact with no known point anchors at the face centre rather than inventing one")
    void impactWithoutAPointAnchorsAtTheFaceCentre() {
        ShipKey ship = readyShipWithForwardEmitter();
        ShieldFieldGeometry geometry = shields.snapshot(ship).orElseThrow().geometry();

        shieldPower.applyTestImpact(handle(ship), ShieldRegion.AFT, 12, 900, stamp()).orElseThrow();

        assertEquals(1, impacts.size());
        assertEquals(
                ShieldImpactSurface.faceCentre(
                        geometry, ShieldRegion.AFT, shieldPower.feedbackTuning()),
                impacts.get(0).anchor());
    }

    @Test
    @DisplayName("an impact point far outside the field is clamped onto the region the server "
            + "chose, with room left for a full-cap ripple (Issue #176)")
    void wildImpactPointIsClampedNotTrusted() {
        ShipKey ship = readyShipWithForwardEmitter();
        ShieldFieldGeometry geometry = shields.snapshot(ship).orElseThrow().geometry();

        shieldPower.applyTestImpact(
                handle(ship),
                ShieldRegion.FORWARD,
                Optional.of(new ModelPoint(9_000.0, -9_000.0, 9_000.0)),
                12,
                900,
                stamp()).orElseThrow();

        ShieldSurfaceAnchor anchor = impacts.get(0).anchor();
        ModelVector offset = anchor.point().minus(geometry.origin());
        assertEquals(geometry.halfExtents().z(), offset.z(), 1.0e-9,
                "the anchor stays on the FORWARD face plane");
        double expectedU = anchor.halfExtentU() - anchor.rippleRadiusCapMetres();
        double expectedV = anchor.halfExtentV() - anchor.rippleRadiusCapMetres();
        assertEquals(expectedU, Math.abs(offset.dot(anchor.tangentU())), 1.0e-9,
                "clamped to the half-extent minus the ripple cap, not the half-extent alone");
        assertEquals(expectedV, Math.abs(offset.dot(anchor.tangentV())), 1.0e-9,
                "clamped to the half-extent minus the ripple cap, not the half-extent alone");
    }

    @Test
    @DisplayName("the colour command refuses a CLIENT origin before reading state (ADR-0063 D13)")
    void colourCommandRefusesClientOrigin() {
        ShipKey ship = readyShipWithForwardEmitter();
        ShieldBankSnapshot before = shields.snapshot(ship).orElseThrow();

        assertEquals(ShieldFaultCode.UNAUTHORIZED_ORIGIN, shieldPower.setColour(
                ShieldCommandOrigin.CLIENT, handle(ship), ShieldColour.GREEN).fault().orElseThrow().code());
        assertEquals(before, shields.snapshot(ship).orElseThrow(),
                "a refused CLIENT colour changes neither the colour nor the revision");
        assertEquals(ShieldColour.BLUE, before.colour(), "a ship's shields start blue");
    }

    @Test
    @DisplayName("a SERVER colour command lands in the bank, persists with it, and survives the power tick")
    void serverColourCommandLandsInTheBank() {
        ShipKey ship = readyShipWithForwardEmitter();
        long revision = shields.snapshot(ship).orElseThrow().revision();
        shields.acknowledge(shields.snapshotDirty());

        assertEquals(ShieldColour.GREEN, shieldPower.setColour(
                ShieldCommandOrigin.SERVER, handle(ship), ShieldColour.GREEN).orElseThrow());
        ShieldBankSnapshot after = shields.snapshot(ship).orElseThrow();
        assertEquals(ShieldColour.GREEN, after.colour());
        assertEquals(revision + 1L, after.revision(), "a colour change is a bank mutation like any other");
        assertEquals(List.of(after), shields.snapshotDirty(), "so it is written with the bank");

        // The power step rewrites region state every tick and must carry the crew's colour forward.
        tickShip(ship);
        tickShip(ship);
        assertEquals(ShieldColour.GREEN, shields.snapshot(ship).orElseThrow().colour());
    }

    @Test
    @DisplayName("the colour command is refused for a ship that is not loaded or a superseded epoch")
    void colourCommandNeedsALiveIncarnation() {
        ShipKey ship = readyShipWithForwardEmitter();
        assertEquals(ShieldFaultCode.EPOCH_SUPERSEDED, shieldPower.setColour(
                ShieldCommandOrigin.SERVER, new ShipHandle(ship, ShipEpoch.INITIAL), ShieldColour.AMBER)
                .fault().orElseThrow().code());
        assertEquals(ShieldFaultCode.SHIP_NOT_LOADED, shieldPower.setColour(
                ShieldCommandOrigin.SERVER, new ShipHandle(new ShipKey(999), ShipEpoch.INITIAL),
                ShieldColour.AMBER).fault().orElseThrow().code());
        assertEquals(ShieldColour.BLUE, shields.snapshot(ship).orElseThrow().colour());
    }

    @Test
    @DisplayName("each committed impact carries the struck ship's colour at the moment it committed")
    void impactsCarryTheShipsColour() {
        ShipKey ship = readyShipWithForwardEmitter();
        shieldPower.applyTestImpact(handle(ship), ShieldRegion.FORWARD, 4, 900, stamp()).orElseThrow();
        shieldPower.setColour(ShieldCommandOrigin.SERVER, handle(ship), ShieldColour.VIOLET).orElseThrow();
        shieldPower.applyTestImpact(handle(ship), ShieldRegion.FORWARD, 4, 900, stamp()).orElseThrow();

        assertEquals(2, impacts.size());
        assertEquals(ShieldColour.BLUE, impacts.get(0).colour(), "before the crew chose, the bubble is blue");
        assertEquals(ShieldColour.VIOLET, impacts.get(1).colour());
        assertEquals(ShieldColour.VIOLET, shieldPower.lastImpact(ship).orElseThrow().colour());
    }

    private ShipKey readyShipWithForwardEmitter() {
        ShipKey ship = admit(41);
        shieldPower.onLifecycleTransition(activateTransition(ship));
        registerPower(ship, PowerTypes.GENERATOR, cell(0), 64);
        ComponentRecord emitter = registerEmitter(ship, cell(1));
        long revision = shields.snapshot(ship).orElseThrow().revision();
        shields.setEmitters(ship, revision, ShieldRegion.FORWARD, List.of(emitter.key()))
                .orElseThrow();
        drain(ship);
        tickShip(ship);
        return ship;
    }

    private ShieldFailureEffectHook recordingHook() {
        return new ShieldFailureEffectHook() {
            @Override
            public void onShieldFailure(ShieldFailureEvent event) {
                failures.add(event);
            }

            @Override
            public void onShieldImpact(ShieldImpactEvent event) {
                impacts.add(event);
            }
        };
    }

    private ShipHandle handle(ShipKey ship) {
        return new ShipHandle(ship, topology.scheduler().epoch(ship));
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 0, 0);
    }
}
