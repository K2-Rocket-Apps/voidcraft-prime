package dev.voidcraft.domain.space;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.model.fault.ShipApiContractViolation;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFault;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.SpaceTransition;
import dev.voidcraft.model.space.TransitionId;
import dev.voidcraft.model.space.TransitionStage;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The three-stage transaction that moves a hull between sectors (ADR-0025 D7).
 *
 * <p>Prepare reserves the destination. Commit performs the relocation and records the hull's new
 * sector. Settle releases the reservation. Each stage is idempotent on its own outcome, so a
 * caller that retries after an interruption cannot double-move a hull or double-release a
 * reservation, and {@link #recover} resolves whatever a crash left behind: prepared rolls back
 * because nothing moved, committed settles because something did.
 *
 * <p><b>Nothing is atomic across the engine, and the design says so.</b> The relocation itself is
 * one call into {@link ShipRelocationPort}; the server can die on either side of it. What the
 * stages buy is that every one of those moments has exactly one correct resolution, decided by a
 * persisted record rather than by inspecting a hull.
 *
 * <p><b>Thread ownership.</b> Server game thread. Stages are called from the authoritative tick,
 * and {@link ShipRelocationPort} is required to be synchronous for the same reason.
 */
public final class SpaceTransitionPipeline {

    private static final Set<CausalConsumer> STAGE_CONSUMERS =
            Set.of(CausalConsumer.DIAGNOSTIC);
    private static final Set<CausalConsumer> REFUSAL_CONSUMERS =
            Set.of(CausalConsumer.DIAGNOSTIC, CausalConsumer.ALERT);

    private final SectorLayout layout;
    private final SectorActivity activity;
    private final ShipRelocationPort relocation;
    private final BoundedCausalJournal journal;

    private final Map<TransitionId, SpaceTransition> transitions = new LinkedHashMap<>();

    /**
     * The transitions that have not reached a terminal stage, in creation order.
     *
     * <p>Keyed by {@link TransitionId} rather than by {@link ShipKey}, and a review is why. A
     * ship-keyed index silently drops a second unsettled transition for the same hull: the
     * overwritten record becomes unreachable from {@link #recover} and {@link #unsettled}, so its
     * reservation is never released and the next save omits a transition that is still live in
     * memory. A persisted file can carry that shape — {@code SpaceCodec} has no way to know it is
     * wrong — so the index has to survive it rather than assume it away.
     */
    private final Set<TransitionId> unsettled = new LinkedHashSet<>();
    private long nextId = 1L;

    /**
     * A pipeline over one activity record.
     *
     * @param layout the sector lattice
     * @param activity the sector residency record
     * @param relocation the engine call that moves a hull
     * @param journal the causal journal every stage writes to
     */
    public SpaceTransitionPipeline(
            SectorLayout layout,
            SectorActivity activity,
            ShipRelocationPort relocation,
            BoundedCausalJournal journal) {
        this.layout = Objects.requireNonNull(layout, "layout");
        this.activity = Objects.requireNonNull(activity, "activity");
        this.relocation = Objects.requireNonNull(relocation, "relocation");
        this.journal = Objects.requireNonNull(journal, "journal");
    }

    /**
     * Reserve a destination for a hull.
     *
     * @param ship the hull
     * @param arrival the world point it should end up at
     * @param tick the current tick
     * @return the prepared transition, or the reason there is not one
     */
    public SpaceResult<SpaceTransition> prepare(
            ShipKey ship, WorldPoint arrival, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(arrival, "arrival");
        Objects.requireNonNull(tick, "tick");

        Optional<SectorIndex> from = activity.sectorOf(ship);
        if (from.isEmpty()) {
            return refuse(ship, null, null, tick,
                    SpaceFault.of(SpaceFaultCode.SHIP_NOT_LOADED, ship.toString()));
        }
        SpaceResult<SectorIndex> destination = layout.sectorOf(arrival);
        if (!destination.isAvailable()) {
            return refuse(ship, from.get(), null, tick, destination.fault().orElseThrow());
        }
        SectorIndex to = destination.orElseThrow();
        if (to.equals(from.get())) {
            return refuse(ship, from.get(), to, tick,
                    SpaceFault.of(SpaceFaultCode.SAME_SECTOR, to.toString()));
        }
        Optional<SpaceTransition> inFlight = unsettledFor(ship);
        if (inFlight.isPresent()) {
            return refuse(ship, from.get(), to, tick, SpaceFault.of(
                    SpaceFaultCode.TRANSITION_IN_PROGRESS, inFlight.get().id().toString()));
        }
        SpaceResult<Integer> reserved = activity.reserve(to);
        if (!reserved.isAvailable()) {
            return refuse(ship, from.get(), to, tick, reserved.fault().orElseThrow());
        }

        TransitionId id = new TransitionId(nextId++);
        SpaceTransition transition = new SpaceTransition(
                id, ship, from.get(), to, arrival, TransitionStage.PREPARED, tick);
        transitions.put(id, transition);
        unsettled.add(id);
        record(transition, CausalSeverity.INFO, tick);
        return SpaceResult.of(transition);
    }

    /**
     * Perform the relocation.
     *
     * <p>Idempotent: committing an already-committed transition returns it unchanged and does not
     * call the port a second time.
     *
     * @param id the transition
     * @param tick the current tick
     * @return the committed transition, or the reason it did not commit
     */
    public SpaceResult<SpaceTransition> commit(TransitionId id, TickStamp tick) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(tick, "tick");
        SpaceTransition transition = transitions.get(id);
        if (transition == null) {
            return SpaceResult.unavailable(SpaceFaultCode.TRANSITION_UNKNOWN, id.toString());
        }
        if (transition.stage() == TransitionStage.COMMITTED) {
            return SpaceResult.of(transition);
        }
        if (transition.stage() != TransitionStage.PREPARED) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.TRANSITION_STAGE_INVALID, id + " is " + transition.stage());
        }
        // The hull can be destroyed, unloaded, or superseded between prepare and commit. Without
        // this, commit would relocate it and put it back into the activity record — resurrecting a
        // hull the record had already let go, and pinning its destination sector active forever.
        // A review found that; the transition stays PREPARED so rollback or recovery frees the
        // reservation.
        if (activity.sectorOf(transition.ship()).isEmpty()) {
            SpaceFault gone = SpaceFault.of(
                    SpaceFaultCode.SHIP_NOT_LOADED, transition.ship().toString());
            refuseExisting(transition, gone, tick);
            return SpaceResult.unavailable(gone);
        }

        SpaceResult<WorldPoint> moved =
                relocation.relocate(transition.ship(), transition.to(), transition.arrival());
        if (!moved.isAvailable()) {
            // The hull did not move, so the transition stays prepared and the caller may retry or
            // roll back. Journalling the refusal here is what makes "the engine cannot do this"
            // visible in the same place every other cause is.
            refuseExisting(transition, moved.fault().orElseThrow(), tick);
            return SpaceResult.unavailable(moved.fault().orElseThrow());
        }
        WorldPoint landed = moved.orElseThrow();
        SpaceResult<SectorIndex> landedSector = layout.sectorOf(landed);
        if (!landedSector.isAvailable() || !landedSector.orElseThrow().equals(transition.to())) {
            // A port that reports success has moved the hull. If it did not put it where it said
            // it would, no fault code describes the situation honestly — the record and the world
            // now disagree and no caller can fix that. ADR-0006 D9's rule applies: a broken
            // precondition is thrown, not returned.
            throw new ShipApiContractViolation(
                    "relocation reported success for " + transition.id() + " but landed at "
                            + landed + ", which is not in " + transition.to());
        }

        // placeShip cannot refuse here: the landing point was just proved to be inside the
        // destination sector, and that is the only thing placeShip checks.
        activity.placeShip(transition.ship(), landed, tick);
        SpaceTransition committed = transition.advancedTo(TransitionStage.COMMITTED, tick);
        transitions.put(id, committed);
        record(committed, CausalSeverity.INFO, tick);
        return SpaceResult.of(committed);
    }

    /**
     * Release the destination reservation and close the transaction.
     *
     * <p>Idempotent: settling an already-settled transition returns it unchanged.
     *
     * <p>The reservation is held from prepare all the way to here rather than being dropped at
     * commit. Between those two stages the destination therefore counts the hull twice, once as a
     * reservation and once as an arrival. That over-counts capacity for a tick or two, which is
     * the safe direction: the alternative is a window in which a second transition could reserve
     * the place this one is in the middle of using.
     *
     * @param id the transition
     * @param tick the current tick
     * @return the settled transition, or the reason it did not settle
     */
    public SpaceResult<SpaceTransition> settle(TransitionId id, TickStamp tick) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(tick, "tick");
        SpaceTransition transition = transitions.get(id);
        if (transition == null) {
            return SpaceResult.unavailable(SpaceFaultCode.TRANSITION_UNKNOWN, id.toString());
        }
        if (transition.stage() == TransitionStage.SETTLED) {
            return SpaceResult.of(transition);
        }
        if (transition.stage() != TransitionStage.COMMITTED) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.TRANSITION_STAGE_INVALID, id + " is " + transition.stage());
        }
        activity.releaseReservation(transition.to(), tick);
        SpaceTransition settled = transition.advancedTo(TransitionStage.SETTLED, tick);
        transitions.put(id, settled);
        unsettled.remove(id);
        record(settled, CausalSeverity.INFO, tick);
        return SpaceResult.of(settled);
    }

    /**
     * Abandon a prepared transition and release its reservation.
     *
     * <p>Idempotent: rolling back an already-rolled-back transition returns it unchanged. A
     * committed transition cannot be rolled back; see {@link TransitionStage#COMMITTED}.
     *
     * @param id the transition
     * @param tick the current tick
     * @return the rolled-back transition, or the reason it did not roll back
     */
    public SpaceResult<SpaceTransition> rollback(TransitionId id, TickStamp tick) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(tick, "tick");
        SpaceTransition transition = transitions.get(id);
        if (transition == null) {
            return SpaceResult.unavailable(SpaceFaultCode.TRANSITION_UNKNOWN, id.toString());
        }
        if (transition.stage() == TransitionStage.ROLLED_BACK) {
            return SpaceResult.of(transition);
        }
        if (transition.stage() != TransitionStage.PREPARED) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.TRANSITION_STAGE_INVALID, id + " is " + transition.stage());
        }
        activity.releaseReservation(transition.to(), tick);
        SpaceTransition rolledBack = transition.advancedTo(TransitionStage.ROLLED_BACK, tick);
        transitions.put(id, rolledBack);
        unsettled.remove(id);
        record(rolledBack, CausalSeverity.WARNING, tick);
        return SpaceResult.of(rolledBack);
    }

    /**
     * Resolve everything a restart, a disconnect, or a crash left in flight.
     *
     * @param tick the current tick
     * @return which transitions rolled back and which settled
     */
    public TransitionRecoveryReport recover(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        List<TransitionId> rolledBack = new ArrayList<>();
        List<TransitionId> settled = new ArrayList<>();
        for (TransitionId id : List.copyOf(unsettled)) {
            SpaceTransition transition = transitions.get(id);
            if (transition == null) {
                unsettled.remove(id);
                continue;
            }
            switch (transition.stage()) {
                case PREPARED -> {
                    if (rollback(id, tick).isAvailable()) {
                        rolledBack.add(id);
                    }
                }
                case COMMITTED -> {
                    if (settle(id, tick).isAvailable()) {
                        settled.add(id);
                    }
                }
                default -> unsettled.remove(id);
            }
        }
        return new TransitionRecoveryReport(rolledBack, settled);
    }

    /**
     * Reinstate persisted transitions after a load, before recovery runs.
     *
     * <p>Prepared transitions retake their destination reservation, because the reservation lives
     * in memory and the transition outlived it. A reservation that cannot be retaken — the sector
     * filled up while the server was down — leaves the transition prepared, and the recovery pass
     * that follows rolls it back, which is the outcome the ship would have got anyway.
     *
     * <p><b>Idempotent.</b> Restoring an id this pipeline already holds does nothing at all. An
     * earlier revision reserved unconditionally, so a retried load or a boot path that restored
     * twice took two reservations and gave one back — leaving the destination permanently
     * non-empty, and therefore permanently active, for the life of the process. A review found
     * that; {@code SpaceTransitionPipelineTest.Recovery.restoreTwice} pins it.
     *
     * @param restored the persisted transitions
     * @param tick the current tick
     */
    public void restore(Iterable<SpaceTransition> restored, TickStamp tick) {
        Objects.requireNonNull(restored, "restored");
        Objects.requireNonNull(tick, "tick");
        for (SpaceTransition transition : restored) {
            if (transitions.putIfAbsent(transition.id(), transition) != null) {
                continue;
            }
            nextId = Math.max(nextId, transition.id().value() + 1L);
            if (transition.stage().isTerminal()) {
                continue;
            }
            unsettled.add(transition.id());
            if (transition.stage() == TransitionStage.PREPARED) {
                activity.reserve(transition.to());
            }
        }
    }

    /**
     * Look a transition up.
     *
     * @param id the transition
     * @return the record, or empty
     */
    public Optional<SpaceTransition> transition(TransitionId id) {
        return Optional.ofNullable(transitions.get(Objects.requireNonNull(id, "id")));
    }

    /** @return the transitions that have not reached a terminal stage, in creation order */
    public List<SpaceTransition> unsettled() {
        List<SpaceTransition> open = new ArrayList<>();
        for (TransitionId id : unsettled) {
            SpaceTransition transition = transitions.get(id);
            if (transition != null && !transition.stage().isTerminal()) {
                open.add(transition);
            }
        }
        return List.copyOf(open);
    }

    /**
     * The unsettled transition for one hull, if it has one.
     *
     * @param ship the hull
     * @return the transition, or empty
     */
    private Optional<SpaceTransition> unsettledFor(ShipKey ship) {
        for (TransitionId id : unsettled) {
            SpaceTransition transition = transitions.get(id);
            if (transition != null && transition.ship().equals(ship)
                    && !transition.stage().isTerminal()) {
                return Optional.of(transition);
            }
        }
        return Optional.empty();
    }

    /** @return every transition this run knows about, terminal ones included */
    public List<SpaceTransition> all() {
        return List.copyOf(transitions.values());
    }

    /**
     * Forget terminal transitions, which is what a save does after writing them.
     *
     * @return how many records were pruned
     */
    public int pruneTerminal() {
        int before = transitions.size();
        transitions.values().removeIf(transition -> transition.stage().isTerminal());
        return before - transitions.size();
    }

    private SpaceResult<SpaceTransition> refuse(
            ShipKey ship, SectorIndex from, SectorIndex to, TickStamp tick, SpaceFault fault) {
        appendRefusal(
                ship, 0L, Optional.ofNullable(from), Optional.ofNullable(to), fault, tick);
        return SpaceResult.unavailable(fault);
    }

    private void refuseExisting(
            SpaceTransition transition, SpaceFault fault, TickStamp tick) {
        appendRefusal(
                transition.ship(),
                transition.id().value(),
                Optional.of(transition.from()),
                Optional.of(transition.to()),
                fault,
                tick);
    }

    private void appendRefusal(
            ShipKey ship,
            long transitionId,
            Optional<SectorIndex> from,
            Optional<SectorIndex> to,
            SpaceFault fault,
            TickStamp tick) {
        journal.append(new BoundedCausalJournal.Draft(
                ship,
                tick,
                CausalKind.SPACE_TRANSITION,
                "space.transition.refused:" + fault.code(),
                InvalidationTopic.SPACE_TOPOLOGY,
                Optional.empty(),
                Optional.empty(),
                0L,
                0L,
                new CausalOutcome.SectorTransition(
                        transitionId, Optional.empty(), from, to, Optional.of(fault.code())),
                REFUSAL_CONSUMERS,
                CausalSeverity.WARNING));
    }

    private void record(SpaceTransition transition, CausalSeverity severity, TickStamp tick) {
        journal.append(new BoundedCausalJournal.Draft(
                transition.ship(),
                tick,
                CausalKind.SPACE_TRANSITION,
                "space.transition:" + transition.id().value() + ":" + transition.stage(),
                InvalidationTopic.SPACE_TOPOLOGY,
                Optional.empty(),
                Optional.empty(),
                0L,
                0L,
                new CausalOutcome.SectorTransition(
                        transition.id().value(),
                        Optional.of(transition.stage()),
                        Optional.of(transition.from()),
                        Optional.of(transition.to()),
                        Optional.empty()),
                STAGE_CONSUMERS,
                severity));
    }
}
