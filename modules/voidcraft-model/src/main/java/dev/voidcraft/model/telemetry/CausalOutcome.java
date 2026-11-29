package dev.voidcraft.model.telemetry;

import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.damage.ContactSource;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.power.ReactorAlarmCause;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.shield.ShieldAlarmCause;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldOccupancy;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.TransitionStage;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.topology.InvalidationSource;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Small typed payloads carried by causal entries. */
public sealed interface CausalOutcome {

    /** A bounded block region changed. */
    record Structure(StructureChangeKind kind) implements CausalOutcome {
        public Structure {
            Objects.requireNonNull(kind, "kind");
        }
    }

    /** The registry mutation represented by a component event. */
    record ComponentMutation(
            MutationKind kind,
            Optional<ComponentHealth> healthBefore,
            Optional<ComponentHealth> healthAfter,
            Optional<ComponentOperatingState> stateBefore,
            Optional<ComponentOperatingState> stateAfter,
            ComponentCause cause)
            implements CausalOutcome {

        public ComponentMutation {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(healthBefore, "healthBefore");
            Objects.requireNonNull(healthAfter, "healthAfter");
            Objects.requireNonNull(stateBefore, "stateBefore");
            Objects.requireNonNull(stateAfter, "stateAfter");
            Objects.requireNonNull(cause, "cause");
        }
    }

    /** A dirty consequence was queued or coalesced. */
    record Invalidation(InvalidationSource source, Set<InvalidationTopic> topics, long causeCount)
            implements CausalOutcome {

        public Invalidation {
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(topics, "topics");
            topics = Set.copyOf(topics);
            if (topics.isEmpty()) {
                throw new IllegalArgumentException("an invalidation outcome needs at least one topic");
            }
            if (causeCount <= 0L) {
                throw new IllegalArgumentException("cause count must be positive, got " + causeCount);
            }
        }
    }

    /** A bounded ownership reconciliation either assigned a successor or invalidated the owner. */
    record Ownership(ShipKey before, Optional<ShipKey> after, boolean resolved) implements CausalOutcome {
        public Ownership {
            Objects.requireNonNull(before, "before");
            Objects.requireNonNull(after, "after");
            if (resolved != after.isPresent()) {
                throw new IllegalArgumentException("resolved ownership must name its successor");
            }
        }
    }

    /** One legal lifecycle transition observed by the component topology service. */
    record Lifecycle(ShipLifecycleState from, ShipLifecycleState to, LifecycleReason reason)
            implements CausalOutcome {
        public Lifecycle {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
            Objects.requireNonNull(reason, "reason");
        }
    }

    /** A classified shield hit was committed. */
    record ShieldHit(ShieldRegion region, long frameVersion, ShieldOccupancy occupancy)
            implements CausalOutcome {
        public ShieldHit {
            Objects.requireNonNull(region, "region");
            Objects.requireNonNull(occupancy, "occupancy");
            if (frameVersion <= 0L) {
                throw new IllegalArgumentException(
                        "frame version must be positive, got " + frameVersion);
            }
        }
    }

    /**
     * A shield region's power picture changed materially: a trip, collapse, recovery, alarm
     * transition, or the start or end of power starvation.
     *
     * <p>Journaled on transitions rather than every tick — a region recharging steadily appends
     * nothing after the first entry — so retention bounds hold on an idle fleet.
     */
    record ShieldPower(
            ShieldRegion region,
            ThermalAlarmLevel alarmLevel,
            ShieldAlarmCause alarmCause,
            boolean tripped,
            boolean collapsed,
            boolean starved,
            int heat,
            long sequence)
            implements CausalOutcome {
        public ShieldPower {
            Objects.requireNonNull(region, "region");
            Objects.requireNonNull(alarmLevel, "alarmLevel");
            Objects.requireNonNull(alarmCause, "alarmCause");
            if (heat < 0) {
                throw new IllegalArgumentException("heat must not be negative, got " + heat);
            }
            if (sequence <= 0L) {
                throw new IllegalArgumentException(
                        "shield power sequence must be positive, got " + sequence);
            }
        }
    }

    /**
     * A privileged Issue #22 frequency-warfare impact stimulus resolved against one region.
     *
     * <p>{@code attackerFrequencyDeciGhz} rides here because the journal's consumer set
     * ({@link CausalConsumer#TEST}) is exactly the privileged fixture surface this outcome exists
     * for; {@link dev.voidcraft.replication} projections never forward this field to a client.
     */
    record ShieldImpact(
            ShieldRegion region,
            int bypassPermille,
            int absorbedEnergy,
            int overflowEnergy,
            ShieldImpactSeverity severity,
            boolean collapsed,
            int attackerFrequencyDeciGhz,
            long sequence)
            implements CausalOutcome {
        public ShieldImpact {
            Objects.requireNonNull(region, "region");
            Objects.requireNonNull(severity, "severity");
            if (bypassPermille < 0 || bypassPermille > 1000) {
                throw new IllegalArgumentException(
                        "bypass permille must be 0..1000, got " + bypassPermille);
            }
            if (absorbedEnergy < 0 || overflowEnergy < 0) {
                throw new IllegalArgumentException("energy terms must not be negative");
            }
            if (sequence <= 0L) {
                throw new IllegalArgumentException(
                        "shield impact sequence must be positive, got " + sequence);
            }
        }
    }

    /**
     * A propulsion allocation's outcome class changed, or its actuator set turned over.
     *
     * <p>Journaled on transitions rather than every tick — a ship cruising at a steady
     * {@code ACHIEVED} appends nothing — so retention bounds hold on an idle fleet.
     */
    record PropulsionAllocation(
            AllocationOutcome outcome,
            int feasibleCount,
            int excludedCount,
            int saturatedCount,
            long generation)
            implements CausalOutcome {
        public PropulsionAllocation {
            Objects.requireNonNull(outcome, "outcome");
            if (feasibleCount < 0 || excludedCount < 0 || saturatedCount < 0) {
                throw new IllegalArgumentException("actuator counts must not be negative");
            }
            if (saturatedCount > feasibleCount) {
                throw new IllegalArgumentException(
                        "saturated count " + saturatedCount + " exceeds feasible count " + feasibleCount);
            }
            if (generation <= 0L) {
                throw new IllegalArgumentException("generation must be positive, got " + generation);
            }
        }
    }

    /**
     * A Helm session transition: grant, revoke, disconnect, e-stop, or a status class change.
     *
     * <p>Journaled on transitions rather than every admitted stick packet, so a held throttle
     * does not fill the journal.
     */
    record HelmControl(HelmStatus status, boolean tokenHeld, long sequence) implements CausalOutcome {
        public HelmControl {
            Objects.requireNonNull(status, "status");
            if (sequence < 0L) {
                throw new IllegalArgumentException("helm sequence must not be negative, got " + sequence);
            }
        }
    }

    /**
     * A validated breaker command was committed.
     *
     * <p>Journaled per admitted command, never per tick: an untouched breaker appends nothing.
     * The edge count is how many physical conduit links the switch actually toggled, so a
     * diagnostic can distinguish an isolating trip from a no-op on an unwired breaker.
     */
    record PowerSwitch(boolean closed, int edgesToggled, long sequence) implements CausalOutcome {
        public PowerSwitch {
            if (edgesToggled < 0) {
                throw new IllegalArgumentException(
                        "toggled edge count must not be negative, got " + edgesToggled);
            }
            if (sequence <= 0L) {
                throw new IllegalArgumentException(
                        "power switch sequence must be positive, got " + sequence);
            }
        }
    }

    /**
     * A P5 allocation's conservation picture changed: shed count, isolation, or degrade.
     *
     * <p>Journaled on transitions rather than every tick — a ship holding a steady served load
     * appends nothing — so retention bounds hold on an idle fleet.
     */
    record PowerAllocation(
            int generation,
            int consumption,
            int shedCount,
            int isolatedDemand,
            boolean degraded,
            long sequence)
            implements CausalOutcome {
        public PowerAllocation {
            if (generation < 0 || consumption < 0 || shedCount < 0 || isolatedDemand < 0) {
                throw new IllegalArgumentException("allocation counts must not be negative");
            }
            if (sequence <= 0L) {
                throw new IllegalArgumentException(
                        "power allocation sequence must be positive, got " + sequence);
            }
        }
    }

    /**
     * A reactor's mode or alarm picture changed: scram, restart, threshold crossing, or
     * thermal component damage.
     *
     * <p>Journaled on transitions rather than every tick — a reactor holding a steady mode and
     * alarm appends nothing — so retention bounds hold on an idle fleet.
     */
    record ReactorThermal(
            ReactorMode mode,
            ThermalAlarmLevel alarmLevel,
            ReactorAlarmCause alarmCause,
            int heat,
            long sequence)
            implements CausalOutcome {
        public ReactorThermal {
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(alarmLevel, "alarmLevel");
            Objects.requireNonNull(alarmCause, "alarmCause");
            if (heat < 0) {
                throw new IllegalArgumentException("heat must not be negative, got " + heat);
            }
            if (sequence <= 0L) {
                throw new IllegalArgumentException(
                        "reactor thermal sequence must be positive, got " + sequence);
            }
        }
    }

    /**
     * An overload consequence was committed: a protective breaker trip or unprotected conduit
     * damage, with the load and rating that caused it preserved.
     */
    record PowerOverload(
            boolean breakerTripped,
            int loadWatts,
            int ratingWatts,
            int stress,
            long sequence)
            implements CausalOutcome {
        public PowerOverload {
            if (loadWatts < 0 || ratingWatts < 0 || stress < 0) {
                throw new IllegalArgumentException("overload terms must not be negative");
            }
            if (sequence <= 0L) {
                throw new IllegalArgumentException(
                        "power overload sequence must be positive, got " + sequence);
            }
        }
    }

    /**
     * One station command reached a terminal status, or one control lease changed hands.
     *
     * <p>This is the causal metadata Issue #18 requires to link an accepted command to its
     * outcome. It is appended once per terminal decision — applied, refused, or superseded — and
     * never per tick, so an operator holding a steady stick appends nothing after the first
     * admitted packet and the journal's declared bounds hold on a crewed fleet.
     *
     * <p>The kind is carried as its {@code namespace:path} identifier rather than an enum, because
     * command kinds are extensible and a fixed enum here would make the journal the one place an
     * add-on could not name its own command.
     *
     * @param kindId the command kind's identifier, or the lease event's name
     * @param status the terminal status
     * @param reason the refusal, empty when the command was applied
     * @param sequence the submitted command sequence, zero for a lease event with no envelope
     * @param leaseId the lease the decision was made under, zero when none was held
     */
    record StationCommand(
            String kindId,
            CommandStatus status,
            Optional<StationFaultCode> reason,
            long sequence,
            long leaseId)
            implements CausalOutcome {
        public StationCommand {
            Objects.requireNonNull(kindId, "kindId");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(reason, "reason");
            if (kindId.isEmpty()) {
                throw new IllegalArgumentException("station command kind id must not be empty");
            }
            if (sequence < 0L) {
                throw new IllegalArgumentException(
                        "station command sequence must not be negative, got " + sequence);
            }
            if (leaseId < 0L) {
                throw new IllegalArgumentException(
                        "station lease id must not be negative, got " + leaseId);
            }
            boolean refused = status == CommandStatus.REJECTED || status == CommandStatus.SUPERSEDED;
            if (refused != reason.isPresent()) {
                throw new IllegalArgumentException(
                        "a " + status + " station outcome must" + (refused ? "" : " not")
                                + " name a reason");
            }
        }
    }

    /**
     * A server-authored weapon hit was resolved into a P7 plan.
     *
     * <p>Journaled only when that plan later commits (ADR-0002: only committed plans are
     * journalled). The payload names no cells and no component outcomes.
     */
    record WeaponHit(
            long hitId,
            long sequence,
            int incoming,
            int residual,
            DamageKind kind,
            Optional<DamageProvenance> provenance)
            implements CausalOutcome {
        public WeaponHit {
            if (kind == DamageKind.CONTACT) {
                throw new IllegalArgumentException("CONTACT has its own causal outcome");
            }
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(provenance, "provenance");
            if (hitId <= 0L || sequence <= 0L) {
                throw new IllegalArgumentException("weapon hit id and sequence must be positive");
            }
            if (incoming < 0 || residual < 0) {
                throw new IllegalArgumentException("weapon hit energy must not be negative");
            }
            if (residual > incoming) {
                throw new IllegalArgumentException(
                        "residual " + residual + " exceeds incoming " + incoming);
            }
        }

        public WeaponHit(long hitId, long sequence, int incoming, int residual, DamageKind kind) {
            this(hitId, sequence, incoming, residual, kind, Optional.empty());
        }
    }

    /** Ordered contact patch committed with the caller's defensive-layer dispositions. */
    record ContactDamage(long hitId, int incoming, String shield, String hullField, ContactSource source)
            implements CausalOutcome {
        public ContactDamage {
            if (hitId <= 0 || incoming < 0) {
                throw new IllegalArgumentException("invalid contact damage account");
            }
            Objects.requireNonNull(shield, "shield");
            Objects.requireNonNull(hullField, "hullField");
            Objects.requireNonNull(source, "source");
        }
    }

    /**
     * A damage plan committed in P8: mutation units, partition observation, and dirty-cell count.
     *
     * <p>Journaled once per committed plan, never per tick and never for a deferred interaction.
     */
    record DamageCommit(
            long hitId,
            long sequence,
            int mutationUnits,
            PartitionVerdict partition,
            int dirtyCells,
            Optional<DamageProvenance> provenance)
            implements CausalOutcome {
        public DamageCommit {
            Objects.requireNonNull(partition, "partition");
            Objects.requireNonNull(provenance, "provenance");
            if (hitId <= 0L || sequence <= 0L) {
                throw new IllegalArgumentException("damage commit id and sequence must be positive");
            }
            if (mutationUnits < 0 || dirtyCells < 0) {
                throw new IllegalArgumentException("damage commit counts must not be negative");
            }
        }

        public DamageCommit(
                long hitId, long sequence, int mutationUnits,
                PartitionVerdict partition, int dirtyCells) {
            this(hitId, sequence, mutationUnits, partition, dirtyCells, Optional.empty());
        }
    }

    /**
     * A sector transition entered a stage, or was refused before entering one.
     *
     * <p>Journaled once per stage, never per tick: a hull that never crosses a sector boundary
     * appends nothing at all. The payload names the sectors and the stage and carries no
     * position, so an operator can read the transaction's history without the journal becoming a
     * flight recorder.
     *
     * @param transitionId the transition, or zero for a refusal that never minted one
     * @param stage the stage entered, empty for a refusal
     * @param from the sector departed, empty for a refusal with no known origin
     * @param to the sector arrived at, empty for a refusal with no known destination
     * @param reason why it was refused, empty when it was not
     */
    record SectorTransition(
            long transitionId,
            Optional<TransitionStage> stage,
            Optional<SectorIndex> from,
            Optional<SectorIndex> to,
            Optional<SpaceFaultCode> reason)
            implements CausalOutcome {
        public SectorTransition {
            Objects.requireNonNull(stage, "stage");
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
            Objects.requireNonNull(reason, "reason");
            if (transitionId < 0L) {
                throw new IllegalArgumentException(
                        "transition id must not be negative, got " + transitionId);
            }
            if (stage.isPresent() == reason.isPresent()) {
                throw new IllegalArgumentException(
                        "a transition outcome names a stage or a refusal reason, never both");
            }
        }
    }

    /**
     * One tractor link transition (ADR-0072): a latch, a refused engage, or an end.
     *
     * <p>Journaled on the source ship. The target is named only as the ship key the server already
     * holds; nothing here reaches a client (the journal is a diagnostics surface).
     *
     * @param link the server-local link id, positive
     * @param emitter the emitter component's key value
     * @param event what happened
     * @param code the refusal or the end, empty for a latch
     * @param target the ship held, empty for a refusal with no target
     * @param strainPermille the accumulated strain at the transition, in permille of the limit
     * @param servedPermille the share of its demand the emitter was served last tick
     */
    record TractorLink(
            long link,
            long emitter,
            TractorLinkEvent event,
            Optional<dev.voidcraft.model.tractor.TractorFaultCode> code,
            Optional<ShipKey> target,
            int strainPermille,
            int servedPermille)
            implements CausalOutcome {
        public TractorLink {
            Objects.requireNonNull(event, "event");
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(target, "target");
            if (link <= 0L || emitter <= 0L) {
                throw new IllegalArgumentException("tractor link and emitter ids must be positive");
            }
            if ((event == TractorLinkEvent.LATCHED) == code.isPresent()) {
                throw new IllegalArgumentException("a latch names no code, and every refusal or end names one");
            }
            if (strainPermille < 0 || servedPermille < 0 || servedPermille > 1000) {
                throw new IllegalArgumentException("strain and served shares must be non-negative permille");
            }
        }
    }

    /** What a {@link TractorLink} entry records. */
    enum TractorLinkEvent {
        /** A link latched onto a target. */
        LATCHED,
        /** An engage request was refused before anything latched. */
        REFUSED,
        /** A latched link ended. */
        ENDED
    }

    /** Component event category, append-only because it is retained in diagnostics. */
    enum MutationKind {
        REGISTERED,
        UPDATED,
        REVALIDATED,
        REMOVED,
        OWNERSHIP_TRANSFERRED
    }
}
