package dev.voidcraft.bootstrap.cascade;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import dev.voidcraft.model.atmosphere.BulkheadStatus;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.helm.ControlAuthoritySnapshot;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * One scripted end-to-end torpedo run, with the authoritative state recorded on both sides of it.
 *
 * <p>The point of recording rather than re-reading is that most of Issue #31's acceptance criteria
 * are about a <em>transition</em> — a version that advanced, a served share that fell, a
 * compartment that stopped being sealed. A test that only reads the end state cannot tell a
 * cascade from a fixture that was always broken, which is exactly the failure mode the issue's
 * non-goals call out.
 */
final class CascadeRun {

    /**
     * Ticks stepped after the shot, and therefore the length of the run's flight window.
     *
     * <p>Package-visible because a case that traces the run needs to know where the flight starts:
     * the ticks before it include the torpedo boat's own arrival, and work done for the boat is not
     * work done by the breach.
     */
    static final int FLIGHT_TICKS = 240;

    final CascadeHarness harness;
    final List<DamagePlan> committedPlans = new ArrayList<>();
    final Set<CompartmentId> vacuumEndpointsSeen = new LinkedHashSet<>();
    private final Consumer<CascadeTickProfile> tickProfileSink;

    private final long topologyVersionBefore;
    private final long powerVersionBefore;
    private final int starboardThrusterServedBefore;
    private final Optional<ComponentRecord> conduitBefore;
    private final CompartmentId deck6Starboard;
    private final double starboardPressureBefore;
    private final boolean downstreamSharedTrunkBefore;
    private final Optional<PropulsionSolution> solutionBefore;
    private final boolean bulkheadOpenBefore;
    private final Optional<ControlAuthoritySnapshot> authorityBefore;
    private final DecompressionEntityKey highSideCrew;
    private final DecompressionEntityKey lowSideCrew;
    private final DecompressionEntityKey sealedDeckCrew;
    private final double lowerThrottleSpreadBefore;

    private boolean launched;
    private boolean decompressionSourceSeen;
    private boolean atmosphereAlertSeen;
    private boolean bulkheadDecisionSeen;
    private boolean bulkheadClosedAfter;
    private boolean entityPulledTowardBreach;
    private BulkheadStatus closingStatus;
    private final Set<DamageControlTaskKind> taskKindsSeen = new LinkedHashSet<>();
    private final Set<BulkheadOutcome> bulkheadOutcomesSeen = new LinkedHashSet<>();
    private long topologyVersionAfter;
    private long powerVersionAfter;
    private int detonationTick = -1;
    private int convergedTick = -1;
    private long peakPendingCells;

    private CascadeRun(
            CascadeHarness harness,
            DecompressionEntityKey highSideCrew,
            DecompressionEntityKey lowSideCrew,
            DecompressionEntityKey sealedDeckCrew,
            Consumer<CascadeTickProfile> tickProfileSink) {
        this.harness = harness;
        this.highSideCrew = highSideCrew;
        this.lowSideCrew = lowSideCrew;
        this.sealedDeckCrew = sealedDeckCrew;
        this.tickProfileSink = tickProfileSink;
        harness.damage.addCommitObserver(new PlanRecorder());

        this.deck6Starboard = harness.compartmentAt(CascadeShip.DECK_6_STARBOARD_SAMPLE).orElseThrow();
        this.topologyVersionBefore = harness.driver.published(harness.ship).orElseThrow().topologyVersion();
        this.powerVersionBefore = harness.power.published(harness.ship).orElseThrow().topologyVersion();
        this.starboardThrusterServedBefore = harness.deliveredWatts(harness.starboardThruster);
        this.conduitBefore = harness.powerComponentAt(CascadeShip.CRITICAL_CONDUIT_CELL);
        this.starboardPressureBefore = harness.pressureAt(CascadeShip.DECK_6_STARBOARD_SAMPLE);
        this.downstreamSharedTrunkBefore = harness.networkOf(CascadeShip.DOWNSTREAM_CONDUIT_CELL)
                .equals(harness.networkOf(CascadeShip.TRUNK_TOP_CELL));
        this.solutionBefore = harness.solution();
        this.bulkheadOpenBefore = harness.door().open();
        this.authorityBefore = harness.authority();
        this.lowerThrottleSpreadBefore = Math.abs(
                harness.throttleOf(harness.lowerStarboardThruster)
                        - harness.throttleOf(harness.lowerPortThruster));
    }

    /** Builds the ship, stands the boat off its starboard beam, fires one torpedo, and lets it land. */
    static CascadeRun armed() {
        return armed(CascadeShip.IMPACT_ARMOUR_CELL, harness -> { }, null);
    }

    /**
     * Runs the canonical shot while retaining one profile for every flight tick.
     *
     * @param prepare applied after the ship has settled and before the boat is positioned
     * @param tickProfileSink receives the exact P0-to-physics-read profile for each flight tick
     * @return the completed run
     */
    static CascadeRun profiled(
            Consumer<CascadeHarness> prepare,
            Consumer<CascadeTickProfile> tickProfileSink) {
        return armed(
                CascadeShip.FRAME_ANCHOR,
                CascadeHarness.CANONICAL_SHIELDS,
                CascadeShip.IMPACT_ARMOUR_CELL,
                prepare,
                tickProfileSink);
    }

    /**
     * The same run with one deliberate change made to the ship just before the shot.
     *
     * <p>Every variant Issue #31 requires is a change to the ship or its state, not to the
     * scenario: the same launch, the same bearing, the same phase order, the same assertions
     * available. What differs is only what the torpedo finds when it arrives.
     *
     * @param aimCell the hull cell to aim at
     * @param prepare applied after the ship has settled and before the boat is positioned
     * @return the completed run
     */
    static CascadeRun armed(BlockCell aimCell, Consumer<CascadeHarness> prepare) {
        return armed(aimCell, prepare, null);
    }

    private static CascadeRun armed(
            BlockCell aimCell,
            Consumer<CascadeHarness> prepare,
            Consumer<CascadeTickProfile> tickProfileSink) {
        return armed(
                CascadeShip.FRAME_ANCHOR,
                CascadeHarness.CANONICAL_SHIELDS,
                aimCell,
                prepare,
                tickProfileSink);
    }

    /**
     * The same run against a ship anchored on a different bearing, or built to a different shield.
     *
     * @param frameAnchor the model point the frame is anchored at, which fixes the firing bearing
     * @param shieldTuning the tuning the ship's shield emitters are built to
     * @param aimCell the hull cell to aim at
     * @param prepare applied after the ship has settled and before the boat is positioned
     * @return the completed run
     */
    static CascadeRun armed(
            ModelPoint frameAnchor,
            ShieldTuning shieldTuning,
            BlockCell aimCell,
            Consumer<CascadeHarness> prepare) {
        return armed(frameAnchor, shieldTuning, aimCell, prepare, null);
    }

    /**
     * The same shot fired from off the bearing, so that only guidance can bring it home.
     *
     * <p>Issue #121's first case. The canonical run stands the boat on the exact bearing of the
     * aim cell, which means a round with no guidance at all coasts into the hull — the reason a
     * constant-quality lock could sit in this fixture and decide an outcome without the fixture
     * noticing. Displaced clear of the shield field, the round arrives only if the boat's crew
     * earned a firing solution, so the entitlement is the difference between a hit and a miss
     * rather than a number nothing reads.
     *
     * @param crewed whether the boat sails with a tactical officer aboard
     * @return the completed run
     */
    static CascadeRun offBearing(boolean crewed) {
        return armed(
                CascadeShip.FRAME_ANCHOR,
                CascadeHarness.CANONICAL_SHIELDS,
                CascadeShip.IMPACT_ARMOUR_CELL,
                harness -> { },
                null,
                true,
                crewed,
                harness -> { });
    }

    /**
     * The canonical shot against a server that does not authorise it.
     *
     * <p>Issue #121's second case. The claim file names an actor the boat is not, so the
     * configured production policy refuses the hit at admission — before any shield accounting,
     * any block mutation, or any published effect.
     *
     * @return the completed run
     */
    static CascadeRun unprotected() {
        return armed(
                CascadeShip.FRAME_ANCHOR,
                CascadeHarness.CANONICAL_SHIELDS,
                CascadeShip.IMPACT_ARMOUR_CELL,
                harness -> { },
                null,
                false,
                true,
                CascadeHarness::claimForSomebodyElse);
    }

    private static CascadeRun armed(
            ModelPoint frameAnchor,
            ShieldTuning shieldTuning,
            BlockCell aimCell,
            Consumer<CascadeHarness> prepare,
            Consumer<CascadeTickProfile> tickProfileSink) {
        return armed(frameAnchor, shieldTuning, aimCell, prepare, tickProfileSink,
                false, true, harness -> { });
    }

    private static CascadeRun armed(
            ModelPoint frameAnchor,
            ShieldTuning shieldTuning,
            BlockCell aimCell,
            Consumer<CascadeHarness> prepare,
            Consumer<CascadeTickProfile> tickProfileSink,
            boolean offBearing,
            boolean crewed,
            Consumer<CascadeHarness> beforeLaunch) {
        CascadeHarness harness = new CascadeHarness(frameAnchor, shieldTuning);
        harness.settle();
        harness.widenDiscoveredConduits();
        harness.installMounts();
        harness.settle();
        harness.run(4);
        // The bulkhead is opened and armed before the shot, through the same P3 door-command path
        // a Damage Control station uses. Left closed it would isolate the halves for free and the
        // "the bulkhead reacted" criterion would be met by a door that never moved.
        harness.armBulkhead();
        // Issue #134's stronger hull plating confines the breach to Deck 6. A crewman in that
        // pressurised room stands on the gas side of the aperture; another stands just outside
        // the starboard flank in vacuum. A third stands within the source radius on sealed Deck 5, to
        // catch a solve that pulls every nearby in-ship compartment rather than just the source.
        DecompressionEntityKey highSide = harness.stageCrewman(CascadeShip.DECK_6_STARBOARD_SAMPLE, 1L);
        DecompressionEntityKey lowSide = harness.stageCrewman(
                CascadeShip.IMPACT_ARMOUR_CELL.offset(-2, 0, 0), 2L);
        DecompressionEntityKey sealedDeck = harness.stageCrewman(CascadeShip.DECK_5_SAMPLE, 3L);
        harness.flyForward();
        harness.run(8);
        prepare.accept(harness);
        harness.settle();
        if (!crewed) {
            harness.leaveTorpedoBoatUncrewed();
        }
        harness.positionTorpedoBoat(
                aimCell, offBearing ? harness.clearOfFieldOffsetMetres(aimCell) : 0.0);
        harness.settle();
        // The crew earn the shot. Detect, solve, designate, and hold the lock through the shipped
        // path before anything is fired — an uncrewed boat gets none of it and fires anyway, which
        // is the point of the case that does.
        if (crewed) {
            harness.acquireTorpedoLock();
        }
        beforeLaunch.accept(harness);
        harness.settle();

        harness.armTorpedoTube();
        CascadeRun run = new CascadeRun(harness, highSide, lowSide, sealedDeck, tickProfileSink);
        run.launched = harness.fireTorpedo(1L).isAvailable();
        run.fly();
        return run;
    }

    /** Runs the flight, sampling the causal state that only exists on the tick it happens. */
    private void fly() {
        for (int i = 0; i < FLIGHT_TICKS; i++) {
            TickStamp tick = harness.tick();
            if (tickProfileSink == null) {
                harness.step(tick);
            } else {
                tickProfileSink.accept(harness.profileStep(tick));
            }
            if (detonationTick < 0 && !committedPlans.isEmpty()) {
                detonationTick = i;
            }
            if (detonationTick >= 0) {
                long pending = harness.atmosphere.pendingCells(harness.ship);
                peakPendingCells = Math.max(peakPendingCells, pending);
                if (convergedTick < 0 && pending == 0L && !harness.atmosphere.dirty(harness.ship)) {
                    convergedTick = i;
                }
            }
            sampleCausalState();
        }
        topologyVersionAfter = harness.driver.published(harness.ship).orElseThrow().topologyVersion();
        powerVersionAfter = harness.power.published(harness.ship).orElseThrow().topologyVersion();
    }

    /**
     * Records the per-tick outcomes that are published for one tick and then replaced.
     *
     * <p>A decompression source, a bridge alert, and a bulkhead decision all live in a view that is
     * rebuilt every tick from the current pressure gradient. Reading them only at the end of the
     * run would assert whatever happened to be true on tick 240, not what the breach caused.
     */
    private void sampleCausalState() {
        Optional<DecompressionShipView> view = harness.decompression.last(harness.ship);
        view.ifPresent(current -> {
            if (!current.sources().isEmpty()) {
                decompressionSourceSeen = true;
            }
            if (!current.bulkheads().isEmpty()) {
                bulkheadDecisionSeen = true;
            }
            current.bulkheads().forEach(status -> bulkheadOutcomesSeen.add(status.outcome()));
            current.bulkheads().stream()
                    .filter(status -> status.cell().equals(CascadeShip.BULKHEAD_CELL))
                    .filter(status -> !status.open())
                    .findFirst()
                    .ifPresent(status -> {
                        bulkheadClosedAfter = true;
                        if (closingStatus == null) {
                            closingStatus = status;
                        }
                    });
            if (!current.entityEffects().isEmpty()) {
                entityPulledTowardBreach = true;
            }
            current.tasks().forEach(task -> taskKindsSeen.add(task.kind()));
        });
        harness.alerts.view(harness.ship).alerts().stream()
                .filter(alert -> alert.source() == AlertSource.ATMOSPHERE)
                .findFirst()
                .ifPresent(alert -> atmosphereAlertSeen = true);
        harness.driver.published(harness.ship).ifPresent(published ->
                published.connections().values().stream()
                        .filter(connection -> connection.vacuum())
                        .forEach(connection -> vacuumEndpointsSeen.addAll(connection.endpoints())));
    }

    boolean launched() {
        return launched;
    }

    boolean detonated() {
        return !committedPlans.isEmpty();
    }

    int detonationTick() {
        return detonationTick;
    }

    /**
     * Ticks between the detonation and the compartment topology going quiet again.
     *
     * <p>Measured against the authoritative backlog rather than a timer: what ADR-0032's bounded
     * rebuild has to answer is how long a breach keeps producing classification work, and the
     * honest answer is "until pendingCells reaches zero and the mirror is clean".
     *
     * @return the tick count, or -1 if it never converged during the run
     */
    int convergenceTicks() {
        return convergedTick < 0 ? -1 : convergedTick - detonationTick;
    }

    /** The deepest the classification backlog got while the breach was being absorbed. */
    long peakPendingCells() {
        return peakPendingCells;
    }

    /** The committed energy ledger of the first detonation. */
    EnergyAccount energy() {
        return committedPlans.get(0).energy();
    }

    Optional<ShieldImpactEvent> impact() {
        return harness.shieldPower.lastImpact(harness.ship);
    }

    boolean solid(BlockCell cell) {
        return harness.world.blocks().sample(harness.handle(), cell).orElseThrow().solid();
    }

    CompartmentPublishedView published() {
        return harness.driver.published(harness.ship).orElseThrow();
    }

    CompartmentId deck6Starboard() {
        return deck6Starboard;
    }

    long topologyVersionBefore() {
        return topologyVersionBefore;
    }

    long topologyVersionAfter() {
        return topologyVersionAfter;
    }

    long powerVersionBefore() {
        return powerVersionBefore;
    }

    long powerVersionAfter() {
        return powerVersionAfter;
    }

    int starboardThrusterServedBefore() {
        return starboardThrusterServedBefore;
    }

    double starboardPressureBefore() {
        return starboardPressureBefore;
    }

    /** Whether the forward Deck 6 starboard run shared the trunk's network before the hit. */
    boolean downstreamSharedTrunkBefore() {
        return downstreamSharedTrunkBefore;
    }

    /** The propulsion solution the allocator produced on the tick before the shot landed. */
    PropulsionSolution solutionBefore() {
        return solutionBefore.orElseThrow();
    }

    /** What Helm reported about the ship's authority on the tick before the shot landed. */
    ControlAuthoritySnapshot authorityBefore() {
        return authorityBefore.orElseThrow();
    }

    /** How far apart the mirrored lower pair's throttles were before the hit. */
    double lowerThrottleSpreadBefore() {
        return lowerThrottleSpreadBefore;
    }

    /** Whether the armed blast door was standing open before the hit. */
    boolean bulkheadOpenBefore() {
        return bulkheadOpenBefore;
    }

    /** Whether the armed blast door was ever seen closed after the hit. */
    boolean bulkheadClosedAfter() {
        return bulkheadClosedAfter;
    }

    /** The crewman standing on the breach's high-pressure side. */
    DecompressionEntityKey highSideCrew() {
        return highSideCrew;
    }

    /** The crewman standing on its low-pressure side. */
    DecompressionEntityKey lowSideCrew() {
        return lowSideCrew;
    }

    /** The crewman on the nearby, sealed deck in a different compartment. */
    DecompressionEntityKey sealedDeckCrew() {
        return sealedDeckCrew;
    }

    /** The first published status of the blast door after it closed itself. */
    Optional<BulkheadStatus> closingStatus() {
        return Optional.ofNullable(closingStatus);
    }

    /** Whether an entity effect was applied toward the breach by the authoritative solve. */
    boolean entityPulledTowardBreach() {
        return entityPulledTowardBreach;
    }

    Optional<ComponentRecord> conduitBefore() {
        return conduitBefore;
    }

    boolean decompressionSourceSeen() {
        return decompressionSourceSeen;
    }

    boolean atmosphereAlertSeen() {
        return atmosphereAlertSeen;
    }

    boolean bulkheadDecisionSeen() {
        return bulkheadDecisionSeen;
    }

    /** Every outcome the authoritative solve published for a door during the run. */
    Set<BulkheadOutcome> bulkheadOutcomesSeen() {
        return Set.copyOf(bulkheadOutcomesSeen);
    }

    Set<DamageControlTaskKind> taskKindsSeen() {
        return Set.copyOf(taskKindsSeen);
    }

    boolean vacuumReached(CompartmentId compartment) {
        return vacuumEndpointsSeen.contains(compartment);
    }

    ComponentKey starboardLifeSupport() {
        return harness.componentAt(AtmosphereTypes.LIFE_SUPPORT, CascadeShip.STARBOARD_LIFE_SUPPORT_CELL)
                .orElseThrow();
    }

    /** Captures every plan the real engine commits, which is the causal record every stage links to. */
    private final class PlanRecorder implements DamageCommitObserver {

        @Override
        public void onDamageCommitted(DamagePlan plan, TickStamp tick) {
            if (plan.ship().ship().equals(harness.ship)) {
                committedPlans.add(plan);
            }
        }
    }
}
