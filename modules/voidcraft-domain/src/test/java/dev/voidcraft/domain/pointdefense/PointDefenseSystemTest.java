package dev.voidcraft.domain.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.pointdefense.InterceptOutcome;
import dev.voidcraft.model.pointdefense.PointDefenseEngagementMath;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseFaultCode;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.pointdefense.PointDefenseModeCounts;
import dev.voidcraft.model.pointdefense.PointDefenseResult;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link PointDefenseSystem}'s declare/solve/engage split and {@link
 * PointDefenseSystem#setMode}. Mirrors {@code WeaponSystemTest}'s fixture idiom (real generation,
 * real topology, real component registry, no mocks) for the tests that need real delivered power,
 * and {@code LauncherSystemTest}'s simpler unadmitted-ship idiom for the ones that do not.
 */
class PointDefenseSystemTest {

    private static final ModelVector FORWARD = new ModelVector(0, 0, 1);
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final ShipKey THREAT_OWNER = new ShipKey(999L);
    private static final PointDefenseTuning TUNING = PointDefenseTuning.defaults();

    private ComponentRegistry registry;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private ProjectileRegistry projectiles;
    private ShipStatePort shipState;
    private PointDefenseSystem pointDefense;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        PointDefenseTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        projectiles = new ProjectileRegistry();
        ShipFrame frame = new ShipFrame(OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
        shipState = new FakeShipStatePort(frame);
        pointDefense = new PointDefenseSystem(registry, allocation, projectiles, shipState);
        registry.addListener(topology);
        registry.addListener(allocation);
    }

    @Test
    @DisplayName("engage acquires a single in-range, in-arc threat and removes it on a forced HIT")
    void acquireEngagesAndRemovesOnForcedHit() {
        ShipKey ship = admit(1);
        registerGenerator(ship, 1000);
        ComponentRecord mount = registerMount(ship, cell(1), PointDefenseState.initial());
        drain(ship);
        ProjectileState threat = spawnThreat(1L, new WorldPoint(0, 0, 10));
        tickShip(ship);
        long forcedHitTick = forcedHitTick(ship.value(), mount.key().value());

        List<PointDefenseEngagementOutcome> outcomes =
                pointDefense.engage(handle(ship), new TickStamp(forcedHitTick));

        assertEquals(1, outcomes.size());
        PointDefenseEngagementOutcome outcome = outcomes.get(0);
        assertEquals(mount.key(), outcome.mount());
        assertEquals(Optional.of(threat.key()), outcome.engaged());
        assertEquals(Optional.of(InterceptOutcome.HIT), outcome.outcome());
        assertFalse(projectiles.get(threat.key()).isAvailable(), "a HIT must remove the intercepted projectile");
        PointDefenseExtension after = extensionOf(ship, mount.key());
        assertEquals(TUNING.heatPerEngagement(), after.state().heat());
        assertEquals(TUNING.cooldownTicks(), after.state().cooldownRemainingTicks());
    }

    @Test
    @DisplayName("a forced MISS still costs heat and cooldown but does not remove the projectile")
    void forcedMissStillCostsHeatAndCooldownButDoesNotRemoveProjectile() {
        ShipKey ship = admit(9);
        registerGenerator(ship, 1000);
        ComponentRecord mount = registerMount(ship, cell(1), PointDefenseState.initial());
        drain(ship);
        ProjectileState threat = spawnThreat(1L, new WorldPoint(0, 0, 10));
        tickShip(ship);
        long forcedMissTick = forcedMissTick(ship.value(), mount.key().value());

        List<PointDefenseEngagementOutcome> outcomes =
                pointDefense.engage(handle(ship), new TickStamp(forcedMissTick));

        assertEquals(1, outcomes.size());
        PointDefenseEngagementOutcome outcome = outcomes.get(0);
        assertEquals(Optional.of(threat.key()), outcome.engaged());
        assertEquals(Optional.of(InterceptOutcome.MISS), outcome.outcome());
        assertTrue(projectiles.get(threat.key()).isAvailable(), "a MISS must not remove the projectile");
        PointDefenseExtension after = extensionOf(ship, mount.key());
        assertEquals(TUNING.heatPerEngagement(), after.state().heat(),
                "a MISS is still a fired shot and must still cost heat");
        assertEquals(TUNING.cooldownTicks(), after.state().cooldownRemainingTicks(),
                "a MISS is still a fired shot and must still cost cooldown");
    }

    @Test
    @DisplayName("with more in-range threats than one mount's per-tick capacity, only one is engaged")
    void saturateEngagesOnlyOneOfManyThreats() {
        ShipKey ship = admit(2);
        registerGenerator(ship, 1000);
        ComponentRecord mount = registerMount(ship, cell(1), PointDefenseState.initial());
        drain(ship);
        spawnThreat(1L, new WorldPoint(0, 0, 10));
        spawnThreat(2L, new WorldPoint(0, 0, 15));
        spawnThreat(3L, new WorldPoint(0, 0, 20));
        tickShip(ship);

        List<PointDefenseEngagementOutcome> outcomes = pointDefense.engage(handle(ship), stamp());

        assertEquals(1, outcomes.size(), "the sole mount produces exactly one outcome");
        assertTrue(outcomes.get(0).engaged().isPresent(), "the sole mount must engage exactly one threat");
        int remaining = projectiles.size();
        assertTrue(remaining == 2 || remaining == 3,
                "at most the one engaged threat may be removed this tick, got " + remaining + " remaining");
    }

    @Test
    @DisplayName("insufficient allocated power produces no engagement and no resource cost")
    void powerStarvedProducesNoEngagementAndNoCost() {
        ShipKey ship = new ShipKey(3L);
        ShipHandle handle = new ShipHandle(ship, ShipEpoch.INITIAL);
        // Deliberately no generator and no solve() call: allocation.last(ship) stays empty, so
        // delivered power reads as zero, exactly the same as a real ship whose reactor is starved.
        ComponentRecord mount = registerMount(ship, cell(1), PointDefenseState.initial());
        ProjectileState threat = spawnThreat(1L, new WorldPoint(0, 0, 10));

        List<PointDefenseEngagementOutcome> outcomes = pointDefense.engage(handle, stamp());

        assertEquals(1, outcomes.size());
        PointDefenseEngagementOutcome outcome = outcomes.get(0);
        assertEquals(mount.key(), outcome.mount());
        assertEquals(Optional.empty(), outcome.engaged());
        assertEquals(Optional.empty(), outcome.outcome());
        PointDefenseExtension after = extensionOf(ship, mount.key());
        assertEquals(0, after.state().heat(), "a declined engagement must not cost heat");
        assertEquals(0, after.state().cooldownRemainingTicks(), "a declined engagement must not cost cooldown");
        assertTrue(projectiles.get(threat.key()).isAvailable(), "an unengaged threat must not be removed");
    }

    @Test
    @DisplayName("a threat well off the mount's forward axis is still inside its field of fire")
    void aThreatWellOffTheForwardAxisIsStillEngageable() {
        ShipKey ship = admit(13);
        registerGenerator(ship, 1000);
        ComponentRecord mount = registerMount(ship, cell(1), PointDefenseState.initial());
        drain(ship);
        // The mount's forward axis is +Z and its world position is the centre of cell (1,0,0). A
        // threat at (30, 0, 30) sits about 44 degrees off that axis: inside PointDefenseTuning's
        // shipped 75-degree field of fire, and far outside the 15-degree one that shipped before a
        // whole-branch review pointed out what a fixed 15-degree cone actually means for a mount
        // that never turns. Every other engagement case in this file places its threat at an angle
        // of exactly zero, which is why nothing caught it.
        ProjectileState offAxis = spawnThreat(1L, new WorldPoint(30, 0, 30));
        tickShip(ship);
        long forcedHitTick = forcedHitTick(ship.value(), mount.key().value());

        List<PointDefenseEngagementOutcome> outcomes =
                pointDefense.engage(handle(ship), new TickStamp(forcedHitTick));

        assertEquals(1, outcomes.size());
        assertEquals(Optional.of(offAxis.key()), outcomes.get(0).engaged(),
                "a threat 44 degrees off the axis must be engageable by a mount whose field of fire is 75");
    }

    @Test
    @DisplayName("a mount never engages a round its own ship launched, however inviting the geometry")
    void ownShipsOutgoingRoundIsNeverATarget() {
        ShipKey ship = admit(11);
        registerGenerator(ship, 1000);
        ComponentRecord mount = registerMount(ship, cell(1), PointDefenseState.initial());
        drain(ship);
        // Dead ahead, well inside range and arc — the exact geometry every engagement case above
        // uses — but launched by this ship. A launcher spawns its round at the mount's own world
        // position, on the firing ship's own hull, so without an owner filter a ship carrying both
        // a launcher and a point-defense mount shoots down its own torpedoes on the tick they leave
        // the tube.
        ProjectileState ownRound = spawnThreat(1L, new WorldPoint(0, 0, 10), ship);
        tickShip(ship);
        long forcedHitTick = forcedHitTick(ship.value(), mount.key().value());

        List<PointDefenseEngagementOutcome> outcomes =
                pointDefense.engage(handle(ship), new TickStamp(forcedHitTick));

        assertEquals(1, outcomes.size());
        assertEquals(Optional.empty(), outcomes.get(0).engaged(),
                "a mount must not select a round its own ship owns");
        assertTrue(projectiles.get(ownRound.key()).isAvailable(),
                "the ship's own outgoing round must still be live");
        PointDefenseExtension after = extensionOf(ship, mount.key());
        assertEquals(0, after.state().heat(), "refusing a friendly round must not cost heat");
    }

    @Test
    @DisplayName("a hostile round is still engaged when the ship's own rounds share the same airspace")
    void aHostileRoundIsStillEngagedAlongsideFriendlyOnes() {
        ShipKey ship = admit(12);
        registerGenerator(ship, 1000);
        ComponentRecord mount = registerMount(ship, cell(1), PointDefenseState.initial());
        drain(ship);
        // The friendly round is nearer, so a filter applied after nearest-selection rather than
        // before it would let the friendly round crowd out the real threat entirely.
        spawnThreat(1L, new WorldPoint(0, 0, 5), ship);
        ProjectileState hostile = spawnThreat(2L, new WorldPoint(0, 0, 12));
        tickShip(ship);
        long forcedHitTick = forcedHitTick(ship.value(), mount.key().value());

        List<PointDefenseEngagementOutcome> outcomes =
                pointDefense.engage(handle(ship), new TickStamp(forcedHitTick));

        assertEquals(1, outcomes.size());
        assertEquals(Optional.of(hostile.key()), outcomes.get(0).engaged(),
                "the nearest hostile round must still be selected past the ship's own nearer rounds");
        assertFalse(projectiles.get(hostile.key()).isAvailable(), "a forced HIT must remove the hostile round");
        assertTrue(projectiles.get(new ProjectileKey(1L)).isAvailable(),
                "the ship's own round must survive the engagement");
    }

    @Test
    @DisplayName("an OFF-mode mount and a destroyed mount never appear in engage's output")
    void offModeAndDestroyedMountsNeverAppearInEngageOutput() {
        ShipKey ship = new ShipKey(4L);
        ShipHandle handle = new ShipHandle(ship, ShipEpoch.INITIAL);
        ComponentRecord autoMount = registerMount(ship, cell(1), PointDefenseState.initial());
        ComponentRecord offMount = registerMount(
                ship, cell(2), new PointDefenseState(0, 0, ThermalAlarmLevel.NOMINAL, PointDefenseMode.OFF));
        ComponentRecord destroyedMount = registerMount(ship, cell(3), PointDefenseState.initial());
        registry.update(
                destroyedMount.key(), ship, destroyedMount.revision(), new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED, destroyedMount.extension(), ComponentCause.DAMAGE, stamp());
        spawnThreat(1L, new WorldPoint(0, 0, 10));

        List<PointDefenseEngagementOutcome> outcomes = pointDefense.engage(handle, stamp());

        assertEquals(1, outcomes.size(), "only the AUTO operational mount may produce an outcome");
        assertEquals(autoMount.key(), outcomes.get(0).mount());
        assertTrue(outcomes.stream().noneMatch(outcome -> outcome.mount().equals(offMount.key())));
        assertTrue(outcomes.stream().noneMatch(outcome -> outcome.mount().equals(destroyedMount.key())));
    }

    @Test
    @DisplayName("modeCounts tallies a ship's operational mounts by mode and skips destroyed ones")
    void modeCountsTalliesOperationalMountsByMode() {
        ShipKey ship = new ShipKey(41L);
        registerMount(ship, cell(1), PointDefenseState.initial());
        registerMount(ship, cell(2), PointDefenseState.initial());
        registerMount(
                ship, cell(3), new PointDefenseState(0, 0, ThermalAlarmLevel.NOMINAL, PointDefenseMode.OFF));
        registerMount(
                ship, cell(4), new PointDefenseState(0, 0, ThermalAlarmLevel.NOMINAL, PointDefenseMode.MANUAL));
        ComponentRecord destroyed = registerMount(ship, cell(5), PointDefenseState.initial());
        registry.update(
                destroyed.key(), ship, destroyed.revision(), new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED, destroyed.extension(), ComponentCause.DAMAGE, stamp());

        PointDefenseModeCounts counts = pointDefense.modeCounts(ship);

        assertEquals(new PointDefenseModeCounts(1, 2, 1), counts,
                "a destroyed mount is not a mount the crew can command, so it is not counted");
    }

    @Test
    @DisplayName("modeCounts of a ship with no mounts, or another ship's mounts, is NONE")
    void modeCountsOfAShipWithNoMountsIsNone() {
        registerMount(new ShipKey(42L), cell(1), PointDefenseState.initial());

        assertEquals(PointDefenseModeCounts.NONE, pointDefense.modeCounts(new ShipKey(43L)));
    }

    @Test
    @DisplayName("declareDemand reserves engagement power for a non-OFF mount but nothing for OFF")
    void declareDemandSkipsOffMounts() {
        ShipKey ship = admit(5);
        registerGenerator(ship, 1000);
        ComponentRecord autoMount = registerMount(ship, cell(1), PointDefenseState.initial());
        ComponentRecord offMount = registerMount(
                ship, cell(-1), new PointDefenseState(0, 0, ThermalAlarmLevel.NOMINAL, PointDefenseMode.OFF));
        drain(ship);

        pointDefense.declareDemand(handle(ship), stamp());
        topology.pumpTopology();
        Optional<PowerAllocationView> view = allocation.solve(handle(ship), stamp());

        assertTrue(view.isPresent());
        assertTrue(view.get().attached().containsKey(autoMount.key()),
                "a non-OFF mount must declare demand and appear as an attached load");
        assertFalse(view.get().attached().containsKey(offMount.key()),
                "an OFF mount must not appear as an attached load at all");
    }

    @Test
    @DisplayName("setMode refuses a CLIENT origin")
    void setModeRefusesClientOrigin() {
        ShipKey ship = new ShipKey(6L);
        ShipHandle handle = new ShipHandle(ship, ShipEpoch.INITIAL);
        ComponentRecord mount = registerMount(ship, cell(1), PointDefenseState.initial());

        PointDefenseResult<Void> result = pointDefense.setMode(
                PointDefenseCommandOrigin.CLIENT, handle, mount.key(), PointDefenseMode.OFF, stamp());

        assertFalse(result.isAvailable());
        assertEquals(PointDefenseFaultCode.MOUNT_UNKNOWN, result.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("setMode refuses an unknown mount")
    void setModeRefusesUnknownMount() {
        ShipKey ship = new ShipKey(7L);
        ShipHandle handle = new ShipHandle(ship, ShipEpoch.INITIAL);

        PointDefenseResult<Void> result = pointDefense.setMode(
                PointDefenseCommandOrigin.SERVER, handle, new ComponentKey(12345L), PointDefenseMode.OFF, stamp());

        assertFalse(result.isAvailable());
        assertEquals(PointDefenseFaultCode.MOUNT_UNKNOWN, result.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("setMode updates the mount's mode")
    void setModeUpdatesMode() {
        ShipKey ship = new ShipKey(8L);
        ShipHandle handle = new ShipHandle(ship, ShipEpoch.INITIAL);
        ComponentRecord mount = registerMount(ship, cell(1), PointDefenseState.initial());

        PointDefenseResult<Void> result = pointDefense.setMode(
                PointDefenseCommandOrigin.SERVER, handle, mount.key(), PointDefenseMode.OFF, stamp());

        assertTrue(result.isAvailable());
        assertEquals(PointDefenseMode.OFF, extensionOf(ship, mount.key()).state().mode());
    }

    /**
     * Loops candidate tick values through the real, pure {@link PointDefenseEngagementMath#resolveIntercept}
     * to find one that deterministically draws a {@link InterceptOutcome#HIT} for this ship/mount
     * pair, using the exact same seed-mixing formula {@link PointDefenseSystem} uses internally.
     * Forcing determinism this way avoids both a flaky probability-based retry loop and exposing the
     * production seed formula as public API just for this test.
     */
    @Test
    @DisplayName("a jammed ship intercepts a round its unjammed self would have stopped")
    void jammingCostsAnIntercept() {
        ShipKey ship = admit(31);
        registerGenerator(ship, 1000);
        ComponentRecord mount = registerMount(ship, cell(1), PointDefenseState.initial());
        drain(ship);
        spawnThreat(41L, new WorldPoint(0, 0, 10));
        tickShip(ship);
        long hitTick = forcedHitTick(ship.value(), mount.key().value());

        // The same ship, the same mount, the same tick and therefore the same roll: the only thing
        // that differs is that something is jamming the hull, and the roll it has to beat moves.
        pointDefense.useInterference(new dev.voidcraft.domain.ewar.InterferenceIndex() {

            @Override
            public int againstLock(dev.voidcraft.model.sensor.ObserverId observer,
                    ShipKey target, TickStamp now) {
                return 1000;
            }

            @Override
            public int againstSuite(ShipKey observerShip, TickStamp now) {
                return 1000;
            }
        });

        List<PointDefenseEngagementOutcome> outcomes =
                pointDefense.engage(handle(ship), new TickStamp(hitTick));

        assertEquals(1, outcomes.size());
        assertEquals(Optional.of(InterceptOutcome.MISS), outcomes.get(0).outcome(),
                "a totally blinded mount cannot hit what it would otherwise have hit");
    }

    @Test
    @DisplayName("a ship nobody is jamming engages exactly as it always did")
    void anUnjammedShipIsUnchanged() {
        ShipKey ship = admit(32);
        registerGenerator(ship, 1000);
        ComponentRecord mount = registerMount(ship, cell(1), PointDefenseState.initial());
        drain(ship);
        ProjectileState threat = spawnThreat(42L, new WorldPoint(0, 0, 10));
        tickShip(ship);
        long hitTick = forcedHitTick(ship.value(), mount.key().value());

        List<PointDefenseEngagementOutcome> outcomes =
                pointDefense.engage(handle(ship), new TickStamp(hitTick));

        assertEquals(Optional.of(InterceptOutcome.HIT), outcomes.get(0).outcome());
        assertFalse(projectiles.get(threat.key()).isAvailable());
    }

    @Test
    @DisplayName("a committed HIT is announced as one shot: the mount's cell, the threat in model space, HIT")
    void aCommittedHitIsAnnouncedAsOneShot() {
        // A frame whose model anchor is not its world anchor, so a target that skipped the
        // world-to-model conversion would be caught rather than pass on the identity frame every
        // other test here uses. The ship's model space sits 50 m along x from its world space.
        ShipFrame shifted = new ShipFrame(
                OVERWORLD, new ModelPoint(50, 0, 0), WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
        PointDefenseSystem system = new PointDefenseSystem(
                registry, allocation, projectiles, new FakeShipStatePort(shifted));
        RecordingFireHook hook = new RecordingFireHook();
        system.addFireHook(hook);
        ShipKey ship = admit(51);
        registerGenerator(ship, 1000);
        ComponentRecord mount = registerMount(ship, cell(1), PointDefenseState.initial());
        drain(ship);
        // The mount's cell centre is model (1.5, 0.5, 0.5) = world (-48.5, 0.5, 0.5).
        WorldPoint threatWorld = new WorldPoint(-48, 0, 10);
        spawnThreat(1L, threatWorld);
        tickShip(ship);
        long hitTick = forcedHitTick(ship.value(), mount.key().value());

        system.engage(handle(ship), new TickStamp(hitTick));

        assertEquals(1, hook.volleys.size(), "one engaging ship, one volley");
        PointDefenseVolleyEvent volley = hook.volleys.get(0);
        assertEquals(ship, volley.ship());
        assertEquals(new TickStamp(hitTick), volley.tick());
        assertEquals(1, volley.shots().size());
        PointDefenseVolleyEvent.Shot shot = volley.shots().get(0);
        assertEquals(cell(1).centreInModel(), shot.originModel());
        assertEquals(shifted.toModel(threatWorld), shot.targetModel(),
                "the target must be the threat's world position taken through the ship's frame");
        assertEquals(InterceptOutcome.HIT, shot.outcome());
    }

    @Test
    @DisplayName("a committed MISS is announced too: the array fired, and a crew watching sees it fire")
    void aCommittedMissIsAnnouncedToo() {
        RecordingFireHook hook = new RecordingFireHook();
        pointDefense.addFireHook(hook);
        ShipKey ship = admit(52);
        registerGenerator(ship, 1000);
        ComponentRecord mount = registerMount(ship, cell(1), PointDefenseState.initial());
        drain(ship);
        ProjectileState threat = spawnThreat(1L, new WorldPoint(0, 0, 10));
        tickShip(ship);
        long missTick = forcedMissTick(ship.value(), mount.key().value());

        pointDefense.engage(handle(ship), new TickStamp(missTick));

        assertEquals(1, hook.volleys.size());
        assertEquals(InterceptOutcome.MISS, hook.volleys.get(0).shots().get(0).outcome());
        assertTrue(projectiles.get(threat.key()).isAvailable(), "the announcement must not change the outcome");
    }

    @Test
    @DisplayName("two mounts engaging in one tick are one volley, in the order engage reports them")
    void twoMountsAreOneVolleyInEngageOrder() {
        RecordingFireHook hook = new RecordingFireHook();
        pointDefense.addFireHook(hook);
        ShipKey ship = admit(53);
        registerGenerator(ship, 1000);
        registerMount(ship, cell(1), PointDefenseState.initial());
        registerMount(ship, cell(-1), PointDefenseState.initial());
        drain(ship);
        spawnThreat(1L, new WorldPoint(0, 0, 10));
        spawnThreat(2L, new WorldPoint(0, 0, 15));
        tickShip(ship);

        List<PointDefenseEngagementOutcome> outcomes = pointDefense.engage(handle(ship), stamp());

        List<PointDefenseEngagementOutcome> engaged =
                outcomes.stream().filter(outcome -> outcome.engaged().isPresent()).toList();
        assertEquals(2, engaged.size(), "both mounts have power and a threat, so both engage");
        assertEquals(1, hook.volleys.size(), "one ship, one tick, one announcement however many mounts fired");
        List<PointDefenseVolleyEvent.Shot> shots = hook.volleys.get(0).shots();
        assertEquals(engaged.size(), shots.size());
        for (int i = 0; i < shots.size(); i++) {
            assertEquals(engaged.get(i).outcome().orElseThrow(), shots.get(i).outcome(),
                    "shot " + i + " must carry the outcome engage reported for the same mount");
            // The two mounts sit in different cells, so a shot that took the wrong mount's origin, or
            // the right ones in a different order, is caught here and not by the outcome alone.
            ModelPoint expectedOrigin = registry.get(engaged.get(i).mount(), ship).orElseThrow()
                    .placement().modelCentre();
            assertEquals(expectedOrigin, shots.get(i).originModel(),
                    "shot " + i + " must be fired from the cell of the mount engage reported it for");
        }
        assertTrue(!shots.get(0).originModel().equals(shots.get(1).originModel()),
                "the fixture's two mounts must be in different cells for the check above to mean anything");
    }

    @Test
    @DisplayName("a tick in which nothing engaged announces nothing")
    void aTickWithNoEngagementAnnouncesNothing() {
        RecordingFireHook hook = new RecordingFireHook();
        pointDefense.addFireHook(hook);
        ShipKey ship = new ShipKey(54L);
        // No generator: the mount finds a target but is power-starved, so it fires nothing. The
        // ship is never admitted, so its handle is built directly, as the power-starved test does.
        registerMount(ship, cell(1), PointDefenseState.initial());
        spawnThreat(1L, new WorldPoint(0, 0, 10));

        pointDefense.engage(new ShipHandle(ship, ShipEpoch.INITIAL), stamp());

        assertTrue(hook.volleys.isEmpty(), "an announcement is for something that was fired");
    }

    @Test
    @DisplayName("a ship with more mounts than the cap fires every one but announces only the cap")
    void aVolleyIsCappedButEveryMountStillFires() {
        RecordingFireHook hook = new RecordingFireHook();
        pointDefense.addFireHook(hook);
        // Totally jammed, so every shot misses: the one threat survives and every mount has
        // something to fire at, which a HIT would remove after the first.
        pointDefense.useInterference(new dev.voidcraft.domain.ewar.InterferenceIndex() {

            @Override
            public int againstLock(dev.voidcraft.model.sensor.ObserverId observer,
                    ShipKey target, TickStamp now) {
                return 1000;
            }

            @Override
            public int againstSuite(ShipKey observerShip, TickStamp now) {
                return 1000;
            }
        });
        ShipKey ship = admit(56);
        int mounts = PointDefenseVolleyEvent.MAX_SHOTS + 6;
        // A 5 x 5 x 6 checkerboard: a generator on every even cell, a mount on the first `mounts` odd
        // ones. A mount draws from a power node in a touching cell, and every face neighbour of an
        // odd cell is an even one, so every mount is fed. The block is a few metres across, so one
        // threat well ahead of it is inside every mount's range and field of fire.
        int placed = 0;
        for (int z = 0; z < 6; z++) {
            for (int y = 0; y < 5; y++) {
                for (int x = 0; x < 5; x++) {
                    BlockCell at = new BlockCell(x, y, z);
                    if ((x + y + z) % 2 == 0) {
                        registerGenerator(ship, at, 10_000);
                    } else if (placed < mounts) {
                        registerMount(ship, at, PointDefenseState.initial());
                        placed++;
                    }
                }
            }
        }
        drain(ship);
        spawnThreat(1L, new WorldPoint(2, 2, 40));
        tickShip(ship);

        List<PointDefenseEngagementOutcome> outcomes = pointDefense.engage(handle(ship), stamp());

        assertEquals(mounts, outcomes.stream().filter(outcome -> outcome.engaged().isPresent()).count(),
                "the cap is on what is announced, never on what fires");
        assertEquals(1, hook.volleys.size());
        assertEquals(PointDefenseVolleyEvent.MAX_SHOTS, hook.volleys.get(0).shots().size());
    }

    @Test
    @DisplayName("a fire hook that throws is swallowed and counted, and the engagement still commits")
    void aThrowingFireHookIsSwallowedAndCounted() {
        pointDefense.addFireHook(volley -> {
            throw new IllegalStateException("presentation failed");
        });
        ShipKey ship = admit(55);
        registerGenerator(ship, 1000);
        ComponentRecord mount = registerMount(ship, cell(1), PointDefenseState.initial());
        drain(ship);
        ProjectileState threat = spawnThreat(1L, new WorldPoint(0, 0, 10));
        tickShip(ship);
        long hitTick = forcedHitTick(ship.value(), mount.key().value());

        List<PointDefenseEngagementOutcome> outcomes =
                pointDefense.engage(handle(ship), new TickStamp(hitTick));

        assertEquals(Optional.of(InterceptOutcome.HIT), outcomes.get(0).outcome());
        assertFalse(projectiles.get(threat.key()).isAvailable(), "a failing hook must not undo the intercept");
        assertEquals(1L, pointDefense.fireHookFailures());
    }

    private static long forcedHitTick(long shipValue, long mountValue) {
        for (long tick = 1; tick < 5000; tick++) {
            long seed = seedFor(shipValue, tick, mountValue);
            if (PointDefenseEngagementMath.resolveIntercept(TUNING, LockQuality.FULL, seed) == InterceptOutcome.HIT) {
                return tick;
            }
        }
        throw new IllegalStateException(
                "no forced HIT tick found in range for ship=" + shipValue + " mount=" + mountValue);
    }

    /** The {@code MISS} counterpart of {@link #forcedHitTick}, for the resource-cost-on-MISS test. */
    private static long forcedMissTick(long shipValue, long mountValue) {
        for (long tick = 1; tick < 5000; tick++) {
            long seed = seedFor(shipValue, tick, mountValue);
            if (PointDefenseEngagementMath.resolveIntercept(TUNING, LockQuality.FULL, seed) == InterceptOutcome.MISS) {
                return tick;
            }
        }
        throw new IllegalStateException(
                "no forced MISS tick found in range for ship=" + shipValue + " mount=" + mountValue);
    }

    /**
     * Mirrors {@link PointDefenseSystem}'s private {@code deterministicSeed} formula exactly. Kept
     * in sync deliberately; if the production formula ever changes, this one must change with it.
     */
    private static long seedFor(long shipValue, long tickValue, long mountValue) {
        long seed = 0x9E3779B97F4A7C15L;
        seed = 31L * seed + shipValue;
        seed = 31L * seed + tickValue;
        seed = 31L * seed + mountValue;
        return seed;
    }

    private ShipKey admit(long key) {
        ShipKey ship = new ShipKey(key);
        ShipLifecycleTransition appear = appearTransition(ship);
        ShipLifecycleTransition activate = activateTransition(ship);
        topology.onLifecycleTransition(appear);
        topology.onLifecycleTransition(activate);
        allocation.onLifecycleTransition(appear);
        allocation.onLifecycleTransition(activate);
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

    private ComponentRecord registerGenerator(ShipKey ship, int declared) {
        return registerGenerator(ship, cell(0), declared);
    }

    private ComponentRecord registerGenerator(ShipKey ship, BlockCell at, int declared) {
        return registry.register(
                ship,
                PowerTypes.GENERATOR,
                new ComponentPlacement(at, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, declared, 16, true)),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private ComponentRecord registerMount(ShipKey ship, BlockCell cell, PointDefenseState state) {
        PointDefenseExtension extension = new PointDefenseExtension(PointDefenseTypes.MOUNT, state);
        return registry.register(
                ship,
                PointDefenseTypes.MOUNT,
                new ComponentPlacement(cell, FORWARD),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private ProjectileState spawnThreat(long keyValue, WorldPoint position) {
        return spawnThreat(keyValue, position, THREAT_OWNER);
    }

    private ProjectileState spawnThreat(long keyValue, WorldPoint position, ShipKey owner) {
        ProjectileState state = new ProjectileState(
                new ProjectileKey(keyValue),
                owner,
                new ComponentKey(900_000L + keyValue),
                ProjectileTuning.missileDefaults(),
                Optional.empty(),
                position,
                WorldVector.ZERO,
                0,
                LockQuality.NONE,
                ProjectilePhase.IN_FLIGHT,
                stamp(),
                1L);
        projectiles.spawn(OVERWORLD, state).orElseThrow();
        return state;
    }

    private PointDefenseExtension extensionOf(ShipKey ship, ComponentKey key) {
        ComponentRecord record = registry.get(key, ship).orElseThrow();
        return (PointDefenseExtension) record.extension().orElseThrow();
    }

    /** One P3 -> P4 -> P5/P6 tick for a ship, mirroring {@code WeaponSystemTest.tickShip}. */
    private void tickShip(ShipKey ship) {
        TickStamp stamp = stamp();
        ShipHandle handle = handle(ship);
        pointDefense.declareDemand(handle, stamp);
        topology.pumpTopology();
        allocation.solve(handle, stamp);
        pointDefense.solve(handle, stamp);
    }

    private void drain(ShipKey ship) {
        for (int i = 0; i < 1_000; i++) {
            PowerPublishedView view = topology.published(ship).orElse(null);
            if (view != null && !view.dirty() && !topology.dirty(ship)) {
                return;
            }
            topology.pumpTopology();
        }
        throw new IllegalStateException("topology did not settle for " + ship);
    }

    private ShipHandle handle(ShipKey ship) {
        return new ShipHandle(ship, topology.scheduler().epoch(ship));
    }

    private TickStamp stamp() {
        return new TickStamp(1L);
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 0, 0);
    }

    /** Records every announced volley, in order. */
    private static final class RecordingFireHook implements PointDefenseFireHook {

        private final List<PointDefenseVolleyEvent> volleys = new ArrayList<>();

        @Override
        public void onVolley(PointDefenseVolleyEvent event) {
            volleys.add(event);
        }
    }

    /** A single-ship {@link ShipStatePort} test double; nothing here exercises kinematics. */
    private static final class FakeShipStatePort implements ShipStatePort {

        private final ShipFrame frame;

        FakeShipStatePort(ShipFrame frame) {
            this.frame = frame;
        }

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
            return ShipResult.of(frame);
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
            throw new UnsupportedOperationException("not needed by PointDefenseSystemTest");
        }
    }
}
