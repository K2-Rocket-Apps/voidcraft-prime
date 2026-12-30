package dev.voidcraft.application.helm;

import dev.voidcraft.model.profile.ShipProbe;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.helm.PhysicsResultIngestor;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.helm.PhysicsIngestSummary;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Runtime-independent P1/P6 driver for Helm ingest, assist demand, and propulsion solve.
 *
 * <p>Fabric only supplies the tick at the composition boundary. This driver names no Minecraft
 * or Valkyrien Skies type. P1 drains physics results through {@link PhysicsResultIngestor} so
 * rule R6 finally consumes actuator generation; observed kinematics (every rule but R6, ADR-0167 D5) become
 * high-rate samples. Bind prefers that P1-observed view over a live adapter re-query. P6 asks Helm for an
 * {@code AccelerationRequest} and lets {@link PropulsionSystem} allocate.
 */
@CalledOn(ThreadRole.GAME)
public final class FlightTickDriver implements ShipLifecycleListener {
    private ShipProbe probe = ShipProbe.OFF;

    /** Install an optional server-thread observer for existing per-vessel batches. */
    public void profile(ShipProbe probe) {
        this.probe = java.util.Objects.requireNonNull(probe);
    }


    private final HelmSystem helm;
    private final PropulsionSystem propulsion;
    private final PhysicsResultIngestor ingest;

    /**
     * @param helm the session
     * @param propulsion the allocator
     * @param ingest the P1 rejection driver
     */
    public FlightTickDriver(HelmSystem helm, PropulsionSystem propulsion, PhysicsResultIngestor ingest) {
        this.helm = Objects.requireNonNull(helm, "helm");
        this.propulsion = Objects.requireNonNull(propulsion, "propulsion");
        this.ingest = Objects.requireNonNull(ingest, "ingest");
    }

    /**
     * Drain physics results for every active ship and record accepted kinematics.
     *
     * @param directory the active set
     * @param physics the port
     * @return combined delivered/rejected counts across every active ship
     */
    @CalledIn(TickPhase.P1_INGEST_PHYSICS_RESULTS)
    public PhysicsIngestSummary ingestPhysics(
            ShipDirectory directory, ShipPhysicsPort physics) {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(physics, "physics");
        PhysicsIngestSummary total = PhysicsIngestSummary.EMPTY;
        for (ShipHandle ship : activeInKeyOrder(directory)) {
            probe.enter(ship, TickWork.PHYSICS_INGEST);
            try {
                Optional<ShipKinematics> before = ingest.lastObserved(ship.ship());
                PhysicsIngestSummary summary = ingest.ingest(ship, directory, physics);
                // Issue #599 (ADR-0167 D5): what the body did, including results R6 set aside because her actuator set
                // changed after P6; otherwise a set that changes every tick blinds the Helm.
                Optional<ShipKinematics> after = ingest.lastObserved(ship.ship());
                if (after.isPresent() && (before.isEmpty() || before.get() != after.get())) {
                    helm.recordKinematics(after.get());
                }
                total = total.plus(summary);
            } finally {
                probe.leave();
            }
        }
        return total;
    }

    /**
     * Bind Helm and propulsion to the P1-fixed view.
     *
     * @param directory the active set
     * @param state the physics view
     */
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P3_INGEST_COMMANDS})
    public void bind(ShipDirectory directory, ShipStatePort state) {
        ShipStatePort pinned = pinned(state);
        helm.bindActiveShips(directory, pinned);
        propulsion.bindActiveShips(directory, pinned);
    }

    /**
     * The view {@link #bind} pins Helm and propulsion to: the P1-accepted kinematics where there are
     * some, the live adapter's otherwise.
     *
     * <p>Public so a second system whose force joins the same actuator frame — the tractor beam
     * (ADR-0072) — binds to exactly the answer propulsion bound to, rather than re-querying the
     * adapter and computing its half of the frame against a different tick's physics (ADR-0002 G5).
     *
     * @param state the live physics view
     * @return the pinned view
     */
    public ShipStatePort pinned(ShipStatePort state) {
        return new PinnedKinematics(java.util.Objects.requireNonNull(state, "state"), ingest);
    }

    /**
     * Compute Helm demand and allocate it.
     *
     * @param directory the active set
     * @param tick the solving tick
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public void solve(ShipDirectory directory, TickStamp tick) {
        helm.solve(directory, tick);
        propulsion.solve(directory, tick);
    }

    /**
     * Commit demand throttles and dirty authority snapshots.
     *
     * @param directory the active set
     * @param tick the committing tick
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public void commit(ShipDirectory directory, TickStamp tick) {
        propulsion.commitDemands(tick);
        helm.commitAuthority(directory, tick);
    }

    /**
     * Publish one actuator frame per active ship.
     *
     * @param physics the port
     * @param directory the active set
     * @param tick the publishing tick
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public void publish(ShipPhysicsPort physics, ShipDirectory directory, TickStamp tick) {
        propulsion.publish(physics, directory, tick);
    }

    /**
     * Quiesce ingest so further drains reject with {@code R1}.
     */
    public void beginQuiesce() {
        ingest.beginQuiesce();
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        if (transition.runsLifecycleFence()) {
            ingest.fence(transition.after().ship());
        }
    }

    private static List<ShipHandle> activeInKeyOrder(ShipDirectory directory) {
        List<ShipHandle> ships = new ArrayList<>(directory.activeShips());
        ships.sort(Comparator.comparingLong(ship -> ship.ship().value()));
        return ships;
    }

    /**
     * Prefers the P1-observed kinematics snapshot over a live adapter re-query: the newest result that passed every
     * rule but R6 (ADR-0167 D5), so a changing actuator set never freezes what the Helm and propulsion fly on.
     */
    private static final class PinnedKinematics implements ShipStatePort {
        private final ShipStatePort fallback;
        private final PhysicsResultIngestor ingest;

        private PinnedKinematics(ShipStatePort fallback, PhysicsResultIngestor ingest) {
            this.fallback = fallback;
            this.ingest = ingest;
        }

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
            return ingest.lastObserved(ship.ship())
                    .filter(kinematics -> kinematics.ship().equals(ship))
                    .map(kinematics -> ShipResult.of(kinematics.frame()))
                    .orElseGet(() -> fallback.frameOf(ship));
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
            return ingest.lastObserved(ship.ship())
                    .filter(kinematics -> kinematics.ship().equals(ship))
                    .map(ShipResult::of)
                    .orElseGet(() -> fallback.kinematicsOf(ship));
        }
    }
}
