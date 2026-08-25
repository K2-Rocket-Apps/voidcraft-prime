package dev.voidcraft.bootstrap.cascade;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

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

    /** Ticks allowed for the round to fly, detonate, and for every consequence to converge. */
    private static final int FLIGHT_TICKS = 240;

    final CascadeHarness harness;
    final List<DamagePlan> committedPlans = new ArrayList<>();
    final Set<CompartmentId> vacuumEndpointsSeen = new LinkedHashSet<>();

    private final long topologyVersionBefore;
    private final long powerVersionBefore;
    private final int portThrusterServedBefore;
    private final Optional<ComponentRecord> conduitBefore;
    private final CompartmentId deck6Port;
    private final double portPressureBefore;
    private final boolean downstreamSharedTrunkBefore;

    private boolean launched;
    private boolean decompressionSourceSeen;
    private boolean atmosphereAlertSeen;
    private boolean bulkheadDecisionSeen;
    private final Set<DamageControlTaskKind> taskKindsSeen = new LinkedHashSet<>();
    private long topologyVersionAfter;
    private long powerVersionAfter;
    private int detonationTick = -1;

    private CascadeRun(CascadeHarness harness) {
        this.harness = harness;
        harness.damage.addCommitObserver(new PlanRecorder());

        this.deck6Port = harness.compartmentAt(CascadeShip.DECK_6_PORT_SAMPLE).orElseThrow();
        this.topologyVersionBefore = harness.driver.published(harness.ship).orElseThrow().topologyVersion();
        this.powerVersionBefore = harness.power.published(harness.ship).orElseThrow().topologyVersion();
        this.portThrusterServedBefore = harness.deliveredWatts(harness.portThruster);
        this.conduitBefore = harness.powerComponentAt(CascadeShip.CRITICAL_CONDUIT_CELL);
        this.portPressureBefore = harness.pressureAt(CascadeShip.DECK_6_PORT_SAMPLE);
        this.downstreamSharedTrunkBefore = harness.networkOf(CascadeShip.DOWNSTREAM_CONDUIT_CELL)
                .equals(harness.networkOf(CascadeShip.TRUNK_TOP_CELL));
    }

    /** Builds the ship, stands the boat off its port beam, fires one torpedo, and lets it land. */
    static CascadeRun armed() {
        CascadeHarness harness = new CascadeHarness();
        harness.settle();
        harness.widenDiscoveredConduits();
        harness.installMounts();
        harness.settle();
        harness.run(4);
        harness.positionTorpedoBoat(CascadeShip.IMPACT_ARMOUR_CELL);
        harness.settle();

        CascadeRun run = new CascadeRun(harness);
        run.launched = harness.fireTorpedo(1L).isAvailable();
        run.fly();
        return run;
    }

    /** Runs the flight, sampling the causal state that only exists on the tick it happens. */
    private void fly() {
        for (int i = 0; i < FLIGHT_TICKS; i++) {
            TickStamp tick = harness.tick();
            harness.step(tick);
            if (detonationTick < 0 && !committedPlans.isEmpty()) {
                detonationTick = i;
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

    CompartmentId deck6Port() {
        return deck6Port;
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

    int portThrusterServedBefore() {
        return portThrusterServedBefore;
    }

    double portPressureBefore() {
        return portPressureBefore;
    }

    /** Whether the aft Deck 6 port run shared the trunk's network before the hit. */
    boolean downstreamSharedTrunkBefore() {
        return downstreamSharedTrunkBefore;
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

    Set<DamageControlTaskKind> taskKindsSeen() {
        return Set.copyOf(taskKindsSeen);
    }

    boolean vacuumReached(CompartmentId compartment) {
        return vacuumEndpointsSeen.contains(compartment);
    }

    ComponentKey portLifeSupport() {
        return harness.componentAt(AtmosphereTypes.LIFE_SUPPORT, CascadeShip.PORT_LIFE_SUPPORT_CELL)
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
