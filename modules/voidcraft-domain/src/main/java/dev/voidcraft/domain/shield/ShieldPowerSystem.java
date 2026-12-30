package dev.voidcraft.domain.shield;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDistributionLookup;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerFamily;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeContribution;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.shield.ShieldAlarmCause;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldFault;
import dev.voidcraft.model.shield.ShieldFaultCode;
import dev.voidcraft.model.shield.ShieldFeedbackTuning;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldFrequencyMath;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldImpactOutcome;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldImpactSurface;
import dev.voidcraft.model.shield.ShieldEmitterSupport;
import dev.voidcraft.model.shield.ShieldPowerMath;
import dev.voidcraft.model.shield.ShieldPowerView;
import dev.voidcraft.model.shield.ShieldQuadrantStatus;
import dev.voidcraft.model.shield.ShieldQuadrantTick;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Authoritative Issue #21 per-quadrant shield power behavior: recharge demand, allocation of
 * delivered watts, heat, overcharge, deterministic failure risk, trips, collapse, recovery, and
 * bounded damage intents.
 *
 * <p>P3 declares each region's demand as same-tick transient reservations on its operational
 * emitters (ADR-0016 D7), so physical emitter placement and conduit topology — not this class —
 * decide whether the watts arrive. P5, after the allocation solve, reads the served shares and
 * advances each region by {@link ShieldPowerMath}. Consequences are staged and commit in P8
 * through the same authoritative paths everything else uses: the {@link ShieldSystem} bank for
 * region state and the component registry for damage, bounded by the configured intent budget.
 * Each quadrant is independent; nothing here sums a ship-wide health pool.
 */
@CalledOn(ThreadRole.GAME)
public final class ShieldPowerSystem implements ShipLifecycleListener {

    private final ComponentRegistry components;
    private final ShieldSystem shields;
    private final PowerAllocationSystem allocation;
    private PowerDistributionLookup distribution = PowerDistributionLookup.BALANCED;
    private final PowerNetworkSystem topology;
    private final ShieldTuning tuning;
    private final ShieldFrequencyTuning frequencyTuning;
    private final ShieldFeedbackTuning feedbackTuning;
    private final Optional<BoundedCausalJournal> journal;
    private final Optional<ShieldFailureEffectHook> hook;
    private final Map<ShipKey, ShipHandle> liveHandles = new LinkedHashMap<>();
    private final Map<ShipKey, Map<ShieldRegion, Declared>> declared = new LinkedHashMap<>();
    private final Map<ShipKey, Staged> staged = new LinkedHashMap<>();
    private final Map<ShipKey, TickStamp> lastStepped = new LinkedHashMap<>();
    private final Map<ShipKey, ShieldPowerView> last = new LinkedHashMap<>();
    private final Map<ShipKey, Map<ShieldRegion, JournalKey>> lastJournaled = new LinkedHashMap<>();
    private final Map<ShipKey, Long> journalSequences = new LinkedHashMap<>();
    private final Map<ShipKey, Map<ShieldRegion, BlockCell>> overchargeCommanders =
            new LinkedHashMap<>();
    private final Map<ShipKey, ShieldImpactEvent> lastImpact = new LinkedHashMap<>();
    private long effectHookFailures;
    private long publicationFailures;

    /**
     * @param components the registry emitters and damage targets live in
     * @param shields the authoritative bank this system commits region state through
     * @param allocation the P5 solver demand is reserved against and shares are read from
     * @param topology the published-view source used to name an emitter's relay node
     * @param tuning the Issue #21 power/collapse balance configuration
     * @param frequencyTuning the Issue #22 frequency/bypass balance configuration
     * @param journal causal journal for material shield power and impact transitions
     * @param hook presentation hook for committed failure and impact consequences
     */
    public ShieldPowerSystem(
            ComponentRegistry components,
            ShieldSystem shields,
            PowerAllocationSystem allocation,
            PowerNetworkSystem topology,
            ShieldTuning tuning,
            ShieldFrequencyTuning frequencyTuning,
            Optional<BoundedCausalJournal> journal,
            Optional<ShieldFailureEffectHook> hook) {
        this(components, shields, allocation, topology, tuning, frequencyTuning,
                ShieldFeedbackTuning.defaults(), journal, hook);
    }

    /**
     * The same system with explicit presentation bounds.
     *
     * <p>Additive rather than a replacement: the feedback bounds decide only how large and how
     * long-lived a rendered ripple may be, never an absorption or a collapse, so a caller that
     * does not care about presentation keeps the constructor it already had.
     *
     * @param components the registry emitters and damage targets live in
     * @param shields the authoritative bank this system commits region state through
     * @param allocation the P5 solver demand is reserved against and shares are read from
     * @param topology the published-view source used to name an emitter's relay node
     * @param tuning the Issue #21 power/collapse balance configuration
     * @param frequencyTuning the Issue #22 frequency/bypass balance configuration
     * @param feedbackTuning the presentation bounds impact anchors are capped by
     * @param journal causal journal for material shield power and impact transitions
     * @param hook presentation hook for committed failure and impact consequences
     */
    public ShieldPowerSystem(
            ComponentRegistry components,
            ShieldSystem shields,
            PowerAllocationSystem allocation,
            PowerNetworkSystem topology,
            ShieldTuning tuning,
            ShieldFrequencyTuning frequencyTuning,
            ShieldFeedbackTuning feedbackTuning,
            Optional<BoundedCausalJournal> journal,
            Optional<ShieldFailureEffectHook> hook) {
        this.components = Objects.requireNonNull(components, "components");
        this.shields = Objects.requireNonNull(shields, "shields");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
        this.topology = Objects.requireNonNull(topology, "topology");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
        this.frequencyTuning = Objects.requireNonNull(frequencyTuning, "frequencyTuning");
        this.feedbackTuning = Objects.requireNonNull(feedbackTuning, "feedbackTuning");
        this.journal = Objects.requireNonNull(journal, "journal");
        this.hook = Objects.requireNonNull(hook, "hook");
    }

    /** The Issue #21 power/collapse balance configuration this system runs. */
    public ShieldTuning tuning() {
        return tuning;
    }

    /** The Issue #22 frequency/bypass balance configuration this system runs. */
    public ShieldFrequencyTuning frequencyTuning() {
        return frequencyTuning;
    }

    /**
     * Reads each ship's power distribution from her Helm (task #35, ADR-0098): every region's recharge rate is asked
     * of the allocator scaled by the shields' factor. A composition-root activity, before the first tick; without
     * it every ship is balanced.
     *
     * @param lookup where the distribution is kept
     */
    public void useDistribution(PowerDistributionLookup lookup) {
        this.distribution = Objects.requireNonNull(lookup, "lookup");
    }

    /** The presentation bounds impact anchors and rendered ripples are capped by. */
    public ShieldFeedbackTuning feedbackTuning() {
        return feedbackTuning;
    }

    /**
     * Declares each region's recharge and overcharge demand as transient reservations on its
     * operational emitters, so this tick's solve serves them.
     *
     * @param ship the incarnation
     * @param tick the ingesting tick
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareDemand(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipHandle live = liveHandles.get(ship.ship());
        if (live == null || !live.epoch().equals(ship.epoch())) {
            return;
        }
        ShieldResult<ShieldBankSnapshot> bank = shields.snapshot(ship.ship());
        if (!bank.isAvailable()) {
            declared.remove(ship.ship());
            return;
        }
        Map<ShieldRegion, Declared> byRegion = new EnumMap<>(ShieldRegion.class);
        double rateFactor = distribution.distributionOf(ship.ship()).factor(PowerFamily.SHIELDS);
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldRegionState state = bank.orElseThrow().region(region);
            List<ComponentKey> operational = operationalEmitters(ship.ship(), state);
            int demand = ShieldPowerMath.demand(state, tuning, supportOf(ship.ship(), operational), rateFactor);
            Map<ComponentKey, Integer> shares = new LinkedHashMap<>();
            if (demand > 0) {
                int base = demand / operational.size();
                int remainder = demand % operational.size();
                for (ComponentKey emitter : operational) {
                    int share = base + (remainder > 0 ? 1 : 0);
                    if (remainder > 0) {
                        remainder--;
                    }
                    if (share > 0
                            && allocation.reserveTransient(ship, emitter, share).isAvailable()) {
                        shares.put(emitter, share);
                    }
                }
            }
            byRegion.put(region, new Declared(demand, shares));
        }
        declared.put(ship.ship(), byRegion);
    }

    /**
     * Advances every region of one admitted ship by one tick against the served shares, staging
     * the P8 commit.
     *
     * @param ship the incarnation
     * @param tick the solving tick
     * @return the power view, empty when the ship is not live or has no bank
     */
    @CalledIn(TickPhase.P5_SOLVE_POWER)
    public Optional<ShieldPowerView> step(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipHandle live = liveHandles.get(ship.ship());
        if (live == null || !live.epoch().equals(ship.epoch())) {
            return Optional.empty();
        }
        // A second step in one tick would advance the bank twice from one delivery: the served
        // watts were consumed by the first advance, so the repeat returns it unchanged.
        if (tick.equals(lastStepped.get(ship.ship()))) {
            Staged pending = staged.get(ship.ship());
            return Optional.ofNullable(pending == null ? last.get(ship.ship()) : pending.view());
        }
        ShieldResult<ShieldBankSnapshot> bankResult = shields.snapshot(ship.ship());
        if (!bankResult.isAvailable()) {
            return Optional.empty();
        }
        lastStepped.put(ship.ship(), tick);
        ShieldBankSnapshot bank = bankResult.orElseThrow();
        Optional<PowerAllocationView> allocated = allocation.last(ship.ship());
        Map<ShieldRegion, Declared> demands =
                declared.remove(ship.ship());
        Map<ShieldRegion, ShieldRegionState> nextStates = new EnumMap<>(ShieldRegion.class);
        Map<ShieldRegion, ShieldQuadrantStatus> statuses = new EnumMap<>(ShieldRegion.class);
        List<DamageIntent> intents = new ArrayList<>();
        List<ShieldFailureEvent> events = new ArrayList<>();
        // The last tick this ship actually committed, read before this tick's own commit — the
        // same "before" shape queueConsequences already reads region state through. Used only to
        // edge-detect the Issue #151 overload transition below; nothing here changes what a tick
        // computes.
        Optional<ShieldPowerView> previousView = Optional.ofNullable(last.get(ship.ship()));
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldRegionState before = bank.region(region);
            List<ComponentKey> operational = operationalEmitters(ship.ship(), before);
            Declared demand = demands == null ? null : demands.get(region);
            int demandWatts = demand == null ? 0 : demand.demandWatts();
            int delivered = 0;
            PowerShedReason worstShed = PowerShedReason.NONE;
            if (demand != null && allocated.isPresent()) {
                for (Map.Entry<ComponentKey, Integer> share : demand.emitterShares().entrySet()) {
                    PowerConsumerShare served = allocated.get().attached().get(share.getKey());
                    if (served == null) {
                        continue;
                    }
                    delivered = Math.addExact(delivered, served.served());
                    if (served.reason() != PowerShedReason.NONE
                            && served.reason().ordinal() > worstShed.ordinal()) {
                        worstShed = served.reason();
                    }
                }
            } else if (demand != null && demandWatts > 0) {
                worstShed = PowerShedReason.DEGRADED;
            }
            ShieldEmitterSupport support = supportOf(ship.ship(), operational);
            ShieldQuadrantTick result = ShieldPowerMath.tick(before, tuning, support, delivered, demandWatts);
            // Frequency modulation is an independent pure step composed onto the power step's
            // result: it never touches the energy/heat stocks ShieldPowerMath.tick already
            // proves conservation over, and it is folded into the same P5-staged/P8-committed
            // mutation so the bank still advances once per ship per tick.
            ShieldRegionState afterFrequency = ShieldFrequencyMath.step(result.next(), frequencyTuning);
            if (!afterFrequency.equals(before)) {
                nextStates.put(region, afterFrequency);
            }
            boolean wasOverloaded = previousView
                    .flatMap(view -> view.region(region))
                    .map(ShieldPowerSystem::overloaded)
                    .orElse(false);
            queueConsequences(
                    ship.ship(), region, result, operational, intents, events, tick, wasOverloaded);
            statuses.put(region, new ShieldQuadrantStatus(
                    region,
                    afterFrequency,
                    result.nominalCapacityWattTicks(),
                    result.operationalEmitters(),
                    demandWatts,
                    delivered,
                    worstShed,
                    result.alarmLevel(),
                    result.alarmCause(),
                    support.thermalScaled(tuning.collapseHeat())));
        }
        ShieldPowerView view = new ShieldPowerView(ship.ship(), bank.revision(), statuses);
        staged.put(ship.ship(), new Staged(bank.revision(), view, nextStates, intents, events));
        return Optional.of(view);
    }

    /**
     * Commits the staged region states, bounded damage intents, causal facts, and failure hooks
     * for one ship.
     *
     * <p>A bank whose revision moved since the P5 read is skipped whole: the next tick recomputes
     * against fresh state rather than committing stale mutations.
     *
     * @param ship the incarnation
     * @param tick the committing tick
     * @return how many region commits and damage intents landed
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public int commitQueued(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipHandle live = liveHandles.get(ship.ship());
        if (live == null || !live.epoch().equals(ship.epoch())) {
            staged.remove(ship.ship());
            return 0;
        }
        Staged pending = staged.remove(ship.ship());
        if (pending == null) {
            return 0;
        }
        int committed = 0;
        if (!pending.nextStates().isEmpty()) {
            ShieldResult<ShieldBankSnapshot> replaced = shields.replaceRegions(
                    ship.ship(), pending.expectedRevision(), pending.nextStates());
            if (!replaced.isAvailable()) {
                // The bank moved between P5 and P8; nothing staged commits, the published view
                // stays at the last committed picture, and the next tick recomputes.
                return 0;
            }
            committed += pending.nextStates().size();
        }
        int budget = tuning.damageIntentBudgetPerTick();
        // One component takes at most one intent per tick: without the dedup, a shared relay
        // adjacent to every emitter of a collapsing region would stack its damage N times.
        Set<ComponentKey> struck = new LinkedHashSet<>();
        for (DamageIntent intent : pending.intents()) {
            if (budget == 0) {
                break;
            }
            if (!struck.add(intent.component())) {
                continue;
            }
            if (applyDamage(ship.ship(), intent, tick)) {
                budget--;
                committed++;
                notifyFailure(new ShieldFailureEvent(
                        ship.ship(),
                        intent.region(),
                        intent.kind(),
                        Optional.of(intent.component()),
                        intent.cell(),
                        tick));
            }
        }
        for (ShieldFailureEvent event : pending.events()) {
            notifyFailure(event);
        }
        last.put(ship.ship(), pending.view());
        journalTransitions(ship.ship(), tick);
        return committed;
    }

    /**
     * The most recent power view for a ship.
     *
     * @param ship the ship
     * @return empty when the ship has never been stepped this process
     */
    public Optional<ShieldPowerView> last(ShipKey ship) {
        return Optional.ofNullable(last.get(Objects.requireNonNull(ship, "ship")));
    }

    /**
     * The most recent committed Issue #22 frequency-warfare impact for a ship.
     *
     * @param ship the ship
     * @return empty when no impact has been resolved this process
     */
    public Optional<ShieldImpactEvent> lastImpact(ShipKey ship) {
        return Optional.ofNullable(lastImpact.get(Objects.requireNonNull(ship, "ship")));
    }

    /** Number of presentation-hook failures suppressed after authoritative state committed. */
    public long effectHookFailures() {
        return effectHookFailures;
    }

    /** Number of bounded-journal impact publications that degraded after a core commit. */
    public long publicationFailures() {
        return publicationFailures;
    }

    /**
     * Commands one region's overcharge ceiling.
     *
     * <p>A CLIENT origin is refused before any state is read. Raising the ceiling above the
     * configured maximum is {@link ShieldFaultCode#OVERCHARGE_LIMIT}; raising it on a collapsed,
     * tripped, disabled, or emitterless region is {@link ShieldFaultCode#QUADRANT_UNAVAILABLE}.
     * Resetting to 1000 is always allowed so a crew can stand down a damaged quadrant.
     *
     * @param origin who is asking
     * @param ship the incarnation
     * @param region the face
     * @param targetPermille the commanded ceiling, at least 1000
     * @param commander the commanding station's cell, for collapse console consequences
     * @return the applied target, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public ShieldResult<Integer> setOverchargeTarget(
            ShieldCommandOrigin origin,
            ShipHandle ship,
            ShieldRegion region,
            int targetPermille,
            Optional<BlockCell> commander) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(commander, "commander");
        if (origin == ShieldCommandOrigin.CLIENT) {
            return ShieldResult.unavailable(
                    ShieldFault.of(ShieldFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        if (targetPermille < 1000) {
            throw new IllegalArgumentException(
                    "overcharge target must be at least 1000, got " + targetPermille);
        }
        ShieldResult<ShieldRegionState> state = liveRegion(ship, region);
        if (!state.isAvailable()) {
            return ShieldResult.unavailable(state.fault().orElseThrow());
        }
        if (targetPermille > tuning.maxOverchargePermille()) {
            return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.OVERCHARGE_LIMIT, ship));
        }
        ShieldRegionState current = state.orElseThrow();
        if (targetPermille > 1000) {
            List<ComponentKey> operational = operationalEmitters(ship.ship(), current);
            // A region held up by light emitters alone cannot overcharge (Issue #271), so asking
            // it to is refused the way asking an emitterless region is, rather than accepted and
            // then silently never stored.
            if (!current.enabled() || current.collapsed() || current.tripTicksRemaining() > 0
                    || operational.isEmpty()
                    || !supportOf(ship.ship(), operational).overchargeCapable()) {
                return ShieldResult.unavailable(
                        ShieldFault.of(ShieldFaultCode.QUADRANT_UNAVAILABLE, ship));
            }
        }
        ShieldResult<ShieldBankSnapshot> bank = shields.snapshot(ship.ship());
        ShieldResult<ShieldBankSnapshot> replaced = shields.replaceRegions(
                ship.ship(),
                bank.orElseThrow().revision(),
                Map.of(region, current.withOverchargeTarget(targetPermille)));
        if (!replaced.isAvailable()) {
            return ShieldResult.unavailable(replaced.fault().orElseThrow());
        }
        Map<ShieldRegion, BlockCell> commanders = overchargeCommanders
                .computeIfAbsent(ship.ship(), ignored -> new EnumMap<>(ShieldRegion.class));
        if (targetPermille > 1000 && commander.isPresent()) {
            commanders.put(region, commander.get());
        } else {
            // Standing down, or commanding without a named console, clears the recorded
            // commander so a stale station is never blamed for a later collapse.
            commanders.remove(region);
        }
        return ShieldResult.of(targetPermille);
    }

    /**
     * Commands one region's allocation priority by ranking every associated emitter.
     *
     * <p>A CLIENT origin is refused before any state is read. The band persists with the
     * ADR-0016 allocation state, exactly as component-targeted priority commands do.
     *
     * @param origin who is asking
     * @param ship the incarnation
     * @param region the face
     * @param priority the commanded band
     * @return the band, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public ShieldResult<PowerPriority> setAllocationPriority(
            ShieldCommandOrigin origin, ShipHandle ship, ShieldRegion region,
            PowerPriority priority) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(priority, "priority");
        if (origin == ShieldCommandOrigin.CLIENT) {
            return ShieldResult.unavailable(
                    ShieldFault.of(ShieldFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        ShieldResult<ShieldRegionState> state = liveRegion(ship, region);
        if (!state.isAvailable()) {
            return ShieldResult.unavailable(state.fault().orElseThrow());
        }
        if (state.orElseThrow().emitters().isEmpty()) {
            // An emitterless region has nothing to rank; acknowledging APPLIED here would be
            // the fake-success path the handler contract forbids.
            return ShieldResult.unavailable(
                    ShieldFault.of(ShieldFaultCode.QUADRANT_UNAVAILABLE, ship));
        }
        for (ComponentKey emitter : state.orElseThrow().emitters()) {
            allocation.setPriority(ship, emitter, priority);
        }
        return ShieldResult.of(priority);
    }

    /**
     * SERVER-origin fault injection: adds heat to one region so tests can reach thresholds
     * without hours of overcharge.
     *
     * @param ship the incarnation
     * @param region the face
     * @param amount non-negative heat to add
     * @return the new heat, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public ShieldResult<Integer> injectHeat(ShipHandle ship, ShieldRegion region, int amount) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        if (amount < 0) {
            throw new IllegalArgumentException("injected heat must not be negative, got " + amount);
        }
        ShieldResult<ShieldRegionState> state = liveRegion(ship, region);
        if (!state.isAvailable()) {
            return ShieldResult.unavailable(state.fault().orElseThrow());
        }
        ShieldRegionState current = state.orElseThrow();
        int heat = Math.addExact(current.heat(), amount);
        ShieldResult<ShieldBankSnapshot> bank = shields.snapshot(ship.ship());
        ShieldResult<ShieldBankSnapshot> replaced = shields.replaceRegions(
                ship.ship(), bank.orElseThrow().revision(),
                Map.of(region, current.withHeat(heat)));
        if (!replaced.isAvailable()) {
            return ShieldResult.unavailable(replaced.fault().orElseThrow());
        }
        return ShieldResult.of(heat);
    }

    /**
     * Spends one face's charge against the environment's sustained load: starlight, a flare, re-entry (issue #1055).
     *
     * <p>The face meets the load as it meets an unmatched weapon (frequency matching is a weapon's, so nothing bypasses
     * it here), through the same {@link ShieldFrequencyMath#resolveImpact} accounting: it takes what its charge
     * holds, and when the load is more than the charge it collapses by the rule a weapon hit follows, with its
     * recovery. Its emitters recharge it through their own demand on the next ticks, so how long a face holds is what
     * its emitters' count, class, power and pips can recharge against the load. Unlike a hit this is not an impact:
     * no impact event, no hit alert, no flash; a collapse is published as the failure it is.
     *
     * @param ship the incarnation
     * @param region the face meeting the load
     * @param energy the energy that arrived on that face this interval
     * @param tick the committing tick
     * @return the energy the face took; zero for a face that is down, disabled or absent
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public int absorbEnvironment(ShipHandle ship, ShieldRegion region, int energy, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(tick, "tick");
        if (energy <= 0) {
            return 0;
        }
        ShieldResult<ShieldRegionState> state = liveRegion(ship, region);
        if (!state.isAvailable()) {
            return 0;
        }
        ShieldRegionState current = state.orElseThrow();
        if (!current.enabled() || current.collapsed() || current.charge() < 1.0) {
            return 0;
        }
        int own = ShieldFrequencyMath.clampDeciGhz(ShieldFrequencyMath.toDeciGhz(current.frequency()));
        int unmatched = own - ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ
                > ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ - own
                ? ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ : ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ;
        ShieldImpactOutcome outcome = ShieldFrequencyMath.resolveImpact(
                current, tuning, frequencyTuning, energy, unmatched);
        ShieldResult<ShieldBankSnapshot> bank = shields.snapshot(ship.ship());
        if (!bank.isAvailable()) {
            return 0;
        }
        ShieldResult<ShieldBankSnapshot> replaced = shields.replaceRegions(
                ship.ship(), bank.orElseThrow().revision(), Map.of(region, outcome.next()));
        if (!replaced.isAvailable()) {
            return 0;
        }
        if (outcome.collapsedThisImpact()) {
            notifyFailure(new ShieldFailureEvent(
                    ship.ship(), region, ShieldFailureEvent.Kind.COLLAPSE, Optional.empty(), Optional.empty(), tick));
        }
        return outcome.absorbedEnergy();
    }

    /**
     * Commands one region's frequency target. Tactical's frequency-warfare control; the
     * commanded value only changes what the field oscillates around, not the radiated frequency
     * itself, which the next {@link #step} advances toward it.
     *
     * <p>A CLIENT origin is refused before any state is read. A target outside the fixed design
     * range is {@link ShieldFaultCode#FREQUENCY_LIMIT}.
     *
     * @param origin who is asking
     * @param ship the incarnation
     * @param region the face
     * @param targetDeciGhz the commanded target, tenths of a GHz
     * @return the applied target, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public ShieldResult<Integer> setFrequencyTarget(
            ShieldCommandOrigin origin, ShipHandle ship, ShieldRegion region, int targetDeciGhz) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        if (origin == ShieldCommandOrigin.CLIENT) {
            return ShieldResult.unavailable(
                    ShieldFault.of(ShieldFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        if (targetDeciGhz < ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ
                || targetDeciGhz > ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ) {
            return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.FREQUENCY_LIMIT, ship));
        }
        ShieldResult<ShieldRegionState> state = liveRegion(ship, region);
        if (!state.isAvailable()) {
            return ShieldResult.unavailable(state.fault().orElseThrow());
        }
        ShieldRegionState current = state.orElseThrow();
        ShieldResult<ShieldBankSnapshot> bank = shields.snapshot(ship.ship());
        ShieldResult<ShieldBankSnapshot> replaced = shields.replaceRegions(
                ship.ship(), bank.orElseThrow().revision(),
                Map.of(region, current.withFrequencyTarget(targetDeciGhz)));
        if (!replaced.isAvailable()) {
            return ShieldResult.unavailable(replaced.fault().orElseThrow());
        }
        return ShieldResult.of(targetDeciGhz);
    }

    /**
     * Commands one region's reinforcement level: a data-driven bypass reduction Tactical trades
     * for no other resource in this issue.
     *
     * <p>A CLIENT origin is refused before any state is read. A level above the tuned maximum, or
     * any positive level on a disabled, collapsed, or emitterless region, is
     * {@link ShieldFaultCode#FREQUENCY_LIMIT} and {@link ShieldFaultCode#QUADRANT_UNAVAILABLE}
     * respectively. Standing down to zero is always allowed.
     *
     * @param origin who is asking
     * @param ship the incarnation
     * @param region the face
     * @param permille the commanded level, non-negative
     * @return the applied level, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public ShieldResult<Integer> setReinforcement(
            ShieldCommandOrigin origin, ShipHandle ship, ShieldRegion region, int permille) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        if (origin == ShieldCommandOrigin.CLIENT) {
            return ShieldResult.unavailable(
                    ShieldFault.of(ShieldFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        if (permille < 0) {
            throw new IllegalArgumentException(
                    "reinforcement permille must not be negative, got " + permille);
        }
        if (permille > frequencyTuning.maxReinforcementPermille()) {
            return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.FREQUENCY_LIMIT, ship));
        }
        ShieldResult<ShieldRegionState> state = liveRegion(ship, region);
        if (!state.isAvailable()) {
            return ShieldResult.unavailable(state.fault().orElseThrow());
        }
        ShieldRegionState current = state.orElseThrow();
        if (permille > 0 && (!current.enabled() || current.collapsed()
                || operationalEmitters(ship.ship(), current).isEmpty())) {
            return ShieldResult.unavailable(
                    ShieldFault.of(ShieldFaultCode.QUADRANT_UNAVAILABLE, ship));
        }
        ShieldResult<ShieldBankSnapshot> bank = shields.snapshot(ship.ship());
        ShieldResult<ShieldBankSnapshot> replaced = shields.replaceRegions(
                ship.ship(), bank.orElseThrow().revision(),
                Map.of(region, current.withReinforcement(permille)));
        if (!replaced.isAvailable()) {
            return ShieldResult.unavailable(replaced.fault().orElseThrow());
        }
        return ShieldResult.of(permille);
    }

    /**
     * Commands the colour of the ship's shield bubble (ADR-0063 D13). Tactical's control; the whole
     * ship has one bubble, so this names no region.
     *
     * <p>A CLIENT origin is refused before any state is read, exactly as every other shield command
     * is. The colour is written even when it is already the bank's, as every desired-state command
     * here writes what it was asked to: the bank then holds the requested colour, and the next
     * impact carries it. Nothing the field simulates reads the colour.
     *
     * @param origin who is asking
     * @param ship the incarnation
     * @param colour the commanded colour
     * @return the applied colour, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public ShieldResult<ShieldColour> setColour(
            ShieldCommandOrigin origin, ShipHandle ship, ShieldColour colour) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(colour, "colour");
        if (origin == ShieldCommandOrigin.CLIENT) {
            return ShieldResult.unavailable(
                    ShieldFault.of(ShieldFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        ShieldResult<ShieldBankSnapshot> bank = liveBank(ship);
        if (!bank.isAvailable()) {
            return ShieldResult.unavailable(bank.fault().orElseThrow());
        }
        ShieldResult<ShieldBankSnapshot> replaced = shields.setColour(
                ship.ship(), bank.orElseThrow().revision(), colour);
        if (!replaced.isAvailable()) {
            return ShieldResult.unavailable(replaced.fault().orElseThrow());
        }
        return ShieldResult.of(colour);
    }

    /**
     * Raises or stands down every region of the ship's shield. Tactical's ON/OFF control.
     *
     * <p>A CLIENT origin is refused before any state is read. A stood-down region holds nothing up
     * and asks the network for no recharge power ({@code ShieldPowerMath.demand}); its charge,
     * collapse state and other commanded levels are kept, so raising it again resumes from them. Overcharge,
     * its stress and its commanded target are vented (see {@link ShieldRegionState#withEnabled}), so a
     * stood-down region cannot keep heating or collapse. A region
     * that is already in the requested state is written unchanged, as every desired-state command
     * here writes what it was asked to.
     *
     * @param origin who is asking
     * @param ship the incarnation
     * @param enabled whether the shield should be raised
     * @return the applied state, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public ShieldResult<Boolean> setEnabled(
            ShieldCommandOrigin origin, ShipHandle ship, boolean enabled) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        if (origin == ShieldCommandOrigin.CLIENT) {
            return ShieldResult.unavailable(
                    ShieldFault.of(ShieldFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        ShieldResult<ShieldBankSnapshot> bank = liveBank(ship);
        if (!bank.isAvailable()) {
            return ShieldResult.unavailable(bank.fault().orElseThrow());
        }
        ShieldBankSnapshot current = bank.orElseThrow();
        Map<ShieldRegion, ShieldRegionState> replacements = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegionState region : current.regionList()) {
            replacements.put(region.region(), region.withEnabled(enabled));
        }
        ShieldResult<ShieldBankSnapshot> replaced =
                shields.replaceRegions(ship.ship(), current.revision(), replacements);
        if (!replaced.isAvailable()) {
            return ShieldResult.unavailable(replaced.fault().orElseThrow());
        }
        return ShieldResult.of(enabled);
    }

    /**
     * Raises or stands down one region of the ship's shield (ADR-0156): a transport window stands a face down and
     * raises it again. Everything {@link #setEnabled} says of a stood-down region holds for this one region.
     *
     * @param origin who is asking
     * @param ship the incarnation
     * @param region the region
     * @param enabled whether it should be raised
     * @return the applied state, or a named fault
     */
    public ShieldResult<Boolean> setRegionEnabled(
            ShieldCommandOrigin origin, ShipHandle ship, ShieldRegion region, boolean enabled) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        if (origin == ShieldCommandOrigin.CLIENT) {
            return ShieldResult.unavailable(
                    ShieldFault.of(ShieldFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        ShieldResult<ShieldBankSnapshot> bank = liveBank(ship);
        if (!bank.isAvailable()) {
            return ShieldResult.unavailable(bank.fault().orElseThrow());
        }
        ShieldBankSnapshot current = bank.orElseThrow();
        Map<ShieldRegion, ShieldRegionState> replacements = new EnumMap<>(ShieldRegion.class);
        replacements.put(region, current.region(region).withEnabled(enabled));
        ShieldResult<ShieldBankSnapshot> replaced =
                shields.replaceRegions(ship.ship(), current.revision(), replacements);
        if (!replaced.isAvailable()) {
            return ShieldResult.unavailable(replaced.fault().orElseThrow());
        }
        return ShieldResult.of(enabled);
    }

    /**
     * SERVER-origin privileged impact stimulus: resolves one Issue #22 frequency-warfare hit
     * against a region's actual committed state and commits the outcome at once, the same
     * immediate-apply shape {@link #injectHeat} uses. Standing in for the weapon integration
     * Issues #24/#25 own and the sensor-discovered attacker frequency Issue #35 owns — the
     * attacker's exact frequency is a test/server-supplied stimulus, never a client-submitted
     * value, and this method is not wired to any station command or client ingress.
     *
     * <p>The overload that takes no impact point resolves the same outcome and anchors its
     * presentation event at the struck face's centre: a caller that never classified a position
     * cannot be given one, and saying "this face, centre" is honest where inventing a location
     * would not be.
     *
     * @param ship the incarnation
     * @param region the face
     * @param incomingEnergy the stimulus energy, non-negative
     * @param attackerFrequencyDeciGhz the attacker's frequency, inside the fixed design range
     * @param tick the committing tick
     * @return the resolved outcome, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public ShieldResult<ShieldImpactOutcome> applyTestImpact(
            ShipHandle ship,
            ShieldRegion region,
            int incomingEnergy,
            int attackerFrequencyDeciGhz,
            TickStamp tick) {
        return applyTestImpact(
                ship, region, Optional.empty(), incomingEnergy, attackerFrequencyDeciGhz, tick);
    }

    /**
     * The same privileged stimulus, told where on the region's face the hit landed.
     *
     * <p>The point is the one a {@link ShieldSystem} classification already produced in the ship's
     * own model space, so this method never converts a coordinate — it clamps the point onto the
     * face of the same {@link dev.voidcraft.model.shield.ShieldFieldGeometry} the classification
     * used, and hands the resulting anchor to presentation unchanged.
     *
     * @param ship the incarnation
     * @param region the face
     * @param localImpact the model-space impact point, empty when the caller has none
     * @param incomingEnergy the stimulus energy, non-negative
     * @param attackerFrequencyDeciGhz the attacker's frequency, inside the fixed design range
     * @param tick the committing tick
     * @return the resolved outcome, or a named fault
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public ShieldResult<ShieldImpactOutcome> applyTestImpact(
            ShipHandle ship,
            ShieldRegion region,
            Optional<ModelPoint> localImpact,
            int incomingEnergy,
            int attackerFrequencyDeciGhz,
            TickStamp tick) {
        ShieldResult<PlannedShieldImpact> planned = planImpact(
                ship,
                region,
                localImpact,
                incomingEnergy,
                attackerFrequencyDeciGhz);
        if (!planned.isAvailable()) {
            return ShieldResult.unavailable(planned.fault().orElseThrow());
        }
        return commitImpact(planned.orElseThrow(), tick);
    }

    /** Plans a real shield drain for Issue #24 without mutating the bank in P7; nothing names its source. */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public ShieldResult<PlannedShieldImpact> planImpact(
            ShipHandle ship,
            ShieldRegion region,
            Optional<ModelPoint> localImpact,
            int incomingEnergy,
            int attackerFrequencyDeciGhz) {
        return planImpact(ship, region, localImpact, incomingEnergy, attackerFrequencyDeciGhz,
                ShieldHitSource.OTHER);
    }

    /**
     * Plans a real shield drain without mutating the bank in P7, naming what struck.
     *
     * <p>The source rides the plan to the committed {@link ShieldImpactEvent} and nowhere else: the outcome is
     * the same whatever it is (ADR-0063's 2026-12-28 amendment).
     *
     * @param ship the incarnation
     * @param region the face
     * @param localImpact the model-space impact point, empty when the caller has none
     * @param incomingEnergy the stimulus energy, non-negative
     * @param attackerFrequencyDeciGhz the attacker's frequency, inside the fixed design range
     * @param source what struck the face
     * @return the plan, or a named fault
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public ShieldResult<PlannedShieldImpact> planImpact(
            ShipHandle ship,
            ShieldRegion region,
            Optional<ModelPoint> localImpact,
            int incomingEnergy,
            int attackerFrequencyDeciGhz,
            ShieldHitSource source) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(localImpact, "localImpact");
        ShieldResult<ShieldRegionState> state = liveRegion(ship, region);
        if (!state.isAvailable()) {
            return ShieldResult.unavailable(state.fault().orElseThrow());
        }
        ShieldImpactOutcome outcome = ShieldFrequencyMath.resolveImpact(
                state.orElseThrow(), tuning, frequencyTuning, incomingEnergy,
                attackerFrequencyDeciGhz);
        ShieldResult<ShieldBankSnapshot> bank = shields.snapshot(ship.ship());
        ShieldFieldGeometry geometry = bank.orElseThrow().geometry();
        ShieldSurfaceAnchor anchor = localImpact
                .map(point -> ShieldImpactSurface.anchor(geometry, region, point, feedbackTuning))
                .orElseGet(() -> ShieldImpactSurface.faceCentre(geometry, region, feedbackTuning));
        return ShieldResult.of(new PlannedShieldImpact(
                ship,
                region,
                bank.orElseThrow().revision(),
                state.orElseThrow(),
                outcome,
                anchor,
                attackerFrequencyDeciGhz,
                source));
    }

    /** Commits a P7-planned impact and only then publishes its causal/presentation event. */
    @CalledIn(TickPhase.P8_COMMIT)
    public ShieldResult<ShieldImpactOutcome> commitImpact(
            PlannedShieldImpact planned, TickStamp tick) {
        ShieldResult<ImpactTransaction> applied = applyImpactTransaction(planned, tick);
        if (!applied.isAvailable()) {
            return ShieldResult.unavailable(applied.fault().orElseThrow());
        }
        ImpactTransaction transaction = applied.orElseThrow();
        publishImpactTransaction(transaction);
        return ShieldResult.of(transaction.outcome());
    }

    /** Applies reversible bank/impact state without publishing causal or presentation feedback. */
    @CalledIn(TickPhase.P8_COMMIT)
    public ShieldResult<ImpactTransaction> applyImpactTransaction(
            PlannedShieldImpact planned, TickStamp tick) {
        Objects.requireNonNull(planned, "planned");
        Objects.requireNonNull(tick, "tick");
        ShieldResult<Boolean> valid = validateImpact(planned);
        if (!valid.isAvailable()) {
            return ShieldResult.unavailable(valid.fault().orElseThrow());
        }
        Optional<Long> previousSequence = Optional.ofNullable(
                journalSequences.get(planned.ship().ship()));
        if (previousSequence.orElse(0L) == Long.MAX_VALUE) {
            throw new IllegalStateException(
                    "shield impact sequence exhausted for " + planned.ship().ship());
        }
        ShieldImpactOutcome outcome = planned.outcome();
        long sequence = previousSequence.orElse(0L) + 1L;
        // validateImpact has just proved the bank exists at the planned revision, so this is the
        // colour of the bank the impact was resolved against.
        ShieldColour colour = shields.snapshot(planned.ship().ship()).orElseThrow().colour();
        ShieldImpactEvent event = new ShieldImpactEvent(
                planned.ship().ship(), planned.region(), planned.anchor(),
                outcome.bypassPermille(), outcome.absorbedEnergy(),
                outcome.severity(), outcome.collapsedThisImpact(), colour, tick, sequence, planned.source());
        ShieldResult<ShieldSystem.RegionTransaction> replaced = shields.applyRegionTransaction(
                planned.ship().ship(),
                planned.expectedBankRevision(),
                Map.of(planned.region(), planned.outcome().next()));
        if (!replaced.isAvailable()) {
            return ShieldResult.unavailable(replaced.fault().orElseThrow());
        }
        Optional<ShieldImpactEvent> previousImpact = Optional.ofNullable(
                lastImpact.get(planned.ship().ship()));
        journalSequences.put(planned.ship().ship(), sequence);
        lastImpact.put(planned.ship().ship(), event);
        return ShieldResult.of(new ImpactTransaction(
                this,
                planned,
                replaced.orElseThrow(),
                outcome,
                event,
                previousSequence,
                previousImpact));
    }

    /** Restores an applied impact whose enclosing composite transaction failed. */
    @CalledIn(TickPhase.P8_COMMIT)
    public void rollbackImpactTransaction(ImpactTransaction transaction) {
        requireActive(transaction);
        ShipKey ship = transaction.event.ship();
        if (!transaction.event.equals(lastImpact.get(ship))
                || journalSequences.getOrDefault(ship, 0L) != transaction.event.sequence()) {
            throw new IllegalStateException("shield impact transaction is no longer the live head");
        }
        shields.rollbackRegionTransaction(transaction.region);
        restore(journalSequences, ship, transaction.previousSequence);
        restore(lastImpact, ship, transaction.previousImpact);
        transaction.active = false;
    }

    /** Publishes feedback only after every resource in the outer damage transaction committed. */
    @CalledIn(TickPhase.P8_COMMIT)
    public void publishImpactTransaction(ImpactTransaction transaction) {
        requireActive(transaction);
        shields.completeRegionTransaction(transaction.region);
        PlannedShieldImpact planned = transaction.planned;
        ShieldImpactOutcome outcome = transaction.outcome;
        ShieldImpactEvent event = transaction.event;
        try {
            journal.ifPresent(active -> active.append(new BoundedCausalJournal.Draft(
                    planned.ship().ship(),
                    event.tick(),
                    CausalKind.SHIELD_IMPACT,
                    "shield:impact",
                    InvalidationTopic.SHIELD_STATE,
                    Optional.empty(),
                    Optional.empty(),
                    0L,
                    event.sequence(),
                    new CausalOutcome.ShieldImpact(
                            planned.region(),
                            outcome.bypassPermille(),
                            outcome.absorbedEnergy(),
                            outcome.overflowEnergy(),
                            outcome.severity(),
                            outcome.collapsedThisImpact(),
                            planned.attackerFrequencyDeciGhz(),
                            event.sequence()),
                    Set.of(CausalConsumer.PRESENTATION, CausalConsumer.DIAGNOSTIC,
                            CausalConsumer.TEST),
                    outcome.severity() == ShieldImpactSeverity.NONE
                            ? CausalSeverity.INFO : CausalSeverity.WARNING)));
        } catch (RuntimeException failed) {
            publicationFailures = publicationFailures == Long.MAX_VALUE
                    ? Long.MAX_VALUE : publicationFailures + 1L;
        }
        notifyImpact(event);
        transaction.active = false;
    }

    /** Pure P8 preflight used before the outer damage transaction mutates a hull. */
    @CalledIn(TickPhase.P8_COMMIT)
    public ShieldResult<Boolean> validateImpact(PlannedShieldImpact planned) {
        Objects.requireNonNull(planned, "planned");
        ShieldResult<ShieldRegionState> live = liveRegion(planned.ship(), planned.region());
        if (!live.isAvailable()) {
            return ShieldResult.unavailable(live.fault().orElseThrow());
        }
        if (!live.orElseThrow().equals(planned.before())) {
            return ShieldResult.unavailable(ShieldFault.of(
                    ShieldFaultCode.STALE_REVISION, planned.ship()));
        }
        ShieldResult<ShieldBankSnapshot> bank = shields.snapshot(planned.ship().ship());
        if (!bank.isAvailable()) {
            return ShieldResult.unavailable(bank.fault().orElseThrow());
        }
        if (bank.orElseThrow().revision() != planned.expectedBankRevision()) {
            return ShieldResult.unavailable(ShieldFault.of(
                    ShieldFaultCode.STALE_REVISION, planned.ship()));
        }
        return ShieldResult.of(Boolean.TRUE);
    }

    private void notifyFailure(ShieldFailureEvent event) {
        hook.ifPresent(active -> {
            try {
                active.onShieldFailure(event);
            } catch (RuntimeException failed) {
                recordHookFailure();
            }
        });
    }

    private void notifyImpact(ShieldImpactEvent event) {
        hook.ifPresent(active -> {
            try {
                active.onShieldImpact(event);
            } catch (RuntimeException failed) {
                recordHookFailure();
            }
        });
    }

    private void recordHookFailure() {
        if (effectHookFailures < Long.MAX_VALUE) {
            effectHookFailures++;
        }
    }

    private void requireActive(ImpactTransaction transaction) {
        if (transaction == null || transaction.owner != this || !transaction.active) {
            throw new IllegalArgumentException("inactive or foreign shield impact transaction");
        }
    }

    private static <T> void restore(Map<ShipKey, T> values, ShipKey ship, Optional<T> previous) {
        if (previous.isPresent()) {
            values.put(ship, previous.orElseThrow());
        } else {
            values.remove(ship);
        }
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ShipKey key = transition.after().ship();
        liveHandles.put(key, transition.after());
        if (transition.runsLifecycleFence()) {
            declared.remove(key);
            staged.remove(key);
            last.remove(key);
            lastStepped.remove(key);
            overchargeCommanders.remove(key);
            lastImpact.remove(key);
        }
        if (transition.to() == ShipLifecycleState.RETIRED) {
            declared.remove(key);
            staged.remove(key);
            last.remove(key);
            lastStepped.remove(key);
            lastJournaled.remove(key);
            journalSequences.remove(key);
            overchargeCommanders.remove(key);
            lastImpact.remove(key);
            liveHandles.remove(key);
        }
    }

    private ShieldResult<ShieldRegionState> liveRegion(ShipHandle ship, ShieldRegion region) {
        ShieldResult<ShieldBankSnapshot> bank = liveBank(ship);
        if (!bank.isAvailable()) {
            return ShieldResult.unavailable(bank.fault().orElseThrow());
        }
        return ShieldResult.of(bank.orElseThrow().region(region));
    }

    /** The bank of a live incarnation, or why there is none to command. */
    private ShieldResult<ShieldBankSnapshot> liveBank(ShipHandle ship) {
        ShipHandle live = liveHandles.get(ship.ship());
        if (live == null) {
            return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.SHIP_NOT_LOADED, ship));
        }
        if (!live.epoch().equals(ship.epoch())) {
            return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.EPOCH_SUPERSEDED, ship));
        }
        return shields.snapshot(ship.ship());
    }

    /**
     * What a region's operational emitters support, summed over their classes (Issue #271). For a
     * region of standard emitters this is exactly {@code ShieldEmitterSupport.standard(n)}, which
     * is what the count meant before classes existed.
     */
    private ShieldEmitterSupport supportOf(ShipKey ship, List<ComponentKey> operational) {
        List<ComponentGrade> grades = new ArrayList<>(operational.size());
        for (ComponentKey key : operational) {
            grades.add(components.get(key, ship).value()
                    .map(ComponentRecord::grade)
                    .orElse(ComponentGrade.STANDARD));
        }
        return ShieldEmitterSupport.of(grades);
    }

    private List<ComponentKey> operationalEmitters(ShipKey ship, ShieldRegionState state) {
        List<ComponentKey> operational = new ArrayList<>(state.emitters().size());
        for (ComponentKey key : state.emitters()) {
            ComponentResult<ComponentRecord> found = components.get(key, ship);
            if (!found.isAvailable()) {
                continue;
            }
            ComponentOperatingState operating = found.orElseThrow().operatingState();
            if (operating == ComponentOperatingState.INOPERATIVE
                    || operating == ComponentOperatingState.DESTROYED) {
                continue;
            }
            operational.add(key);
        }
        return operational;
    }

    private void queueConsequences(
            ShipKey ship,
            ShieldRegion region,
            ShieldQuadrantTick result,
            List<ComponentKey> operational,
            List<DamageIntent> intents,
            List<ShieldFailureEvent> events,
            TickStamp tick,
            boolean wasOverloaded) {
        if (result.trippedThisTick()) {
            events.add(new ShieldFailureEvent(
                    ship, region, ShieldFailureEvent.Kind.TRIP,
                    Optional.empty(), Optional.empty(), tick));
        }
        if (result.recoveredThisTick()) {
            events.add(new ShieldFailureEvent(
                    ship, region, ShieldFailureEvent.Kind.RECOVERY,
                    Optional.empty(), Optional.empty(), tick));
        }
        if (result.damagingTick()) {
            for (ComponentKey emitter : operational) {
                intents.add(new DamageIntent(
                        region, ShieldFailureEvent.Kind.EMITTER_DAMAGE, emitter,
                        tuning.emitterDamagePerDamagingTick(), Optional.empty()));
            }
        }
        if (result.collapsedThisTick()) {
            events.add(new ShieldFailureEvent(
                    ship, region, ShieldFailureEvent.Kind.COLLAPSE,
                    Optional.empty(), Optional.empty(), tick));
            if (result.collapsedByStress()) {
                queueCollapseDamage(ship, region, operational, intents);
            }
        } else {
            // Issue #151: the presentation edge for "sustained overload", detected from the same
            // committed alarmLevel the causal journal already classifies with, compared against
            // the region's last committed tick rather than inferred client-side. Suppressed on a
            // collapsing tick: COLLAPSE is its own, stronger presentation and already supersedes
            // it, and a region that just collapsed reports no alarm level of its own to compare.
            boolean isOverloaded = overloaded(result);
            if (isOverloaded && !wasOverloaded) {
                events.add(new ShieldFailureEvent(
                        ship, region, ShieldFailureEvent.Kind.OVERLOAD_ENGAGED,
                        Optional.empty(), Optional.empty(), tick));
            } else if (!isOverloaded && wasOverloaded) {
                events.add(new ShieldFailureEvent(
                        ship, region, ShieldFailureEvent.Kind.OVERLOAD_CLEARED,
                        Optional.empty(), Optional.empty(), tick));
            }
        }
    }

    /**
     * Whether a committed tick's successor state counts as "sustained load" for Issue #151's
     * overload presentation: an alarm above {@link ThermalAlarmLevel#NOMINAL} on a region that is
     * not collapsed, driven by heat or overcharge stress. Collapse is excluded so the two
     * presentations never both claim one region at once — a collapsed region is always shown as
     * collapsed, never as merely overloaded. {@link ShieldAlarmCause#NO_EMITTERS} is excluded too:
     * an unconfigured region with nothing attached is not "under strain" in any sense a crew would
     * read as a shield problem, and every region starts life that way before it is ever wired up.
     */
    private static boolean overloaded(ShieldQuadrantTick result) {
        return overloaded(result.next().collapsed(), result.alarmLevel(), result.alarmCause());
    }

    /** The same predicate against a previously committed status, for the edge comparison. */
    private static boolean overloaded(ShieldQuadrantStatus status) {
        return overloaded(status.state().collapsed(), status.alarmLevel(), status.alarmCause());
    }

    private static boolean overloaded(
            boolean collapsed, ThermalAlarmLevel alarmLevel, ShieldAlarmCause alarmCause) {
        return !collapsed
                && alarmLevel != ThermalAlarmLevel.NOMINAL
                && alarmCause != ShieldAlarmCause.NO_EMITTERS;
    }

    private void queueCollapseDamage(
            ShipKey ship,
            ShieldRegion region,
            List<ComponentKey> operational,
            List<DamageIntent> intents) {
        if (tuning.relayDamageOnCollapse() > 0) {
            Optional<PowerPublishedView> published = topology.published(ship);
            if (published.isPresent()) {
                Map<BlockCell, Relay> byCell = conductingByCell(published.get());
                Set<ComponentKey> relays = new LinkedHashSet<>();
                for (ComponentKey emitter : operational) {
                    relayOf(ship, emitter, byCell).ifPresent(relays::add);
                }
                for (ComponentKey relay : relays) {
                    intents.add(new DamageIntent(
                            region, ShieldFailureEvent.Kind.RELAY_DAMAGE, relay,
                            tuning.relayDamageOnCollapse(), Optional.empty()));
                }
            }
        }
        if (tuning.consoleDamageOnCollapse() > 0) {
            BlockCell console = overchargeCommanders
                    .getOrDefault(ship, Map.of()).get(region);
            if (console != null) {
                componentAt(ship, console).ifPresent(target ->
                        intents.add(new DamageIntent(
                                region, ShieldFailureEvent.Kind.CONSOLE_DAMAGE, target,
                                tuning.consoleDamageOnCollapse(), Optional.of(console))));
            }
        }
    }

    /**
     * The conducting nodes of a published view indexed by cell, keeping the best claimant per
     * cell by the ADR-0016 D5 tie rule: smaller network id, then smaller node id. Built once
     * per collapse so the relay lookup is a handful of map reads per emitter rather than a
     * sweep of every node.
     */
    private static Map<BlockCell, Relay> conductingByCell(PowerPublishedView published) {
        Map<BlockCell, Relay> byCell = new LinkedHashMap<>();
        for (Map.Entry<PowerNodeId, PowerNetworkId> entry : published.networkOf().entrySet()) {
            PowerNodeContribution contribution = published.contributions().get(entry.getKey());
            if (contribution == null) {
                continue;
            }
            Relay candidate = new Relay(entry.getKey(), entry.getValue());
            byCell.merge(contribution.cell(), candidate, ShieldPowerSystem::betterRelay);
        }
        return byCell;
    }

    private static Relay betterRelay(Relay left, Relay right) {
        if (left.network().value() != right.network().value()) {
            return left.network().value() < right.network().value() ? left : right;
        }
        return left.node().value() < right.node().value() ? left : right;
    }

    /**
     * The conducting node an emitter attaches through, by the ADR-0016 D5 adjacency rule: the
     * same cell or a face neighbour, ties to the smaller network id then the smaller node id.
     */
    private Optional<ComponentKey> relayOf(
            ShipKey ship, ComponentKey emitter, Map<BlockCell, Relay> conductingByCell) {
        ComponentResult<ComponentRecord> found = components.get(emitter, ship);
        if (!found.isAvailable()) {
            return Optional.empty();
        }
        BlockCell cell = found.orElseThrow().placement().cell();
        Relay best = conductingByCell.get(cell);
        for (BlockCell neighbour : new BlockCell[] {
                cell.offset(1, 0, 0), cell.offset(-1, 0, 0),
                cell.offset(0, 1, 0), cell.offset(0, -1, 0),
                cell.offset(0, 0, 1), cell.offset(0, 0, -1)}) {
            Relay candidate = conductingByCell.get(neighbour);
            if (candidate != null) {
                best = best == null ? candidate : betterRelay(best, candidate);
            }
        }
        return best == null
                ? Optional.empty()
                : Optional.of(new ComponentKey(best.node().value()));
    }

    private record Relay(PowerNodeId node, PowerNetworkId network) {
    }

    private Optional<ComponentKey> componentAt(ShipKey ship, BlockCell cell) {
        ComponentResult<List<ComponentRecord>> found = components.inRegion(
                ship, dev.voidcraft.model.space.BlockRegion.of(cell));
        if (!found.isAvailable()) {
            return Optional.empty();
        }
        return found.orElseThrow().stream()
                .map(ComponentRecord::key)
                .min((a, b) -> Long.compare(a.value(), b.value()));
    }

    private boolean applyDamage(ShipKey ship, DamageIntent intent, TickStamp tick) {
        ComponentResult<ComponentRecord> found = components.get(intent.component(), ship);
        if (!found.isAvailable()) {
            return false;
        }
        ComponentRecord record = found.orElseThrow();
        if (record.operatingState() == ComponentOperatingState.DESTROYED) {
            return false;
        }
        int current = Math.max(0, record.health().current() - intent.amount());
        ComponentHealth health = record.health().withCurrent(current);
        ComponentOperatingState state = current == 0
                ? ComponentOperatingState.INOPERATIVE
                : record.operatingState();
        return components.update(
                record.key(),
                ship,
                record.revision(),
                health,
                state,
                record.extension(),
                ComponentCause.DAMAGE,
                tick).isAvailable();
    }

    private void journalTransitions(ShipKey ship, TickStamp tick) {
        if (journal.isEmpty()) {
            return;
        }
        ShieldPowerView view = last.get(ship);
        if (view == null) {
            return;
        }
        Map<ShieldRegion, JournalKey> byRegion =
                lastJournaled.computeIfAbsent(ship, ignored -> new EnumMap<>(ShieldRegion.class));
        for (Map.Entry<ShieldRegion, ShieldQuadrantStatus> entry : view.regions().entrySet()) {
            ShieldQuadrantStatus status = entry.getValue();
            // Starvation is not part of the transition key: oscillating delivery would other-
            // wise append every flip and flood the shared bounded journal. The bit still rides
            // on every entry another transition produces, and the projection reports it live.
            JournalKey now = new JournalKey(
                    status.alarmLevel(),
                    status.alarmCause(),
                    status.state().collapsed(),
                    status.state().tripTicksRemaining() > 0);
            if (now.equals(byRegion.get(entry.getKey()))) {
                continue;
            }
            byRegion.put(entry.getKey(), now);
            long sequence = journalSequences.merge(ship, 1L, Long::sum);
            CausalSeverity severity = now.level() == ThermalAlarmLevel.NOMINAL
                    && !now.collapsed() && !now.tripped()
                    ? CausalSeverity.INFO
                    : CausalSeverity.WARNING;
            journal.get().append(new BoundedCausalJournal.Draft(
                    ship,
                    tick,
                    CausalKind.SHIELD_POWER,
                    "shield:power",
                    InvalidationTopic.SHIELD_STATE,
                    Optional.empty(),
                    Optional.empty(),
                    0L,
                    sequence,
                    new CausalOutcome.ShieldPower(
                            entry.getKey(),
                            now.level(),
                            now.cause(),
                            now.tripped(),
                            now.collapsed(),
                            status.unmetDemandWatts() > 0,
                            status.state().heat(),
                            sequence),
                    Set.of(CausalConsumer.PRESENTATION, CausalConsumer.DIAGNOSTIC,
                            CausalConsumer.TEST),
                    severity));
        }
    }

    /** Opaque undo token for one applied, unpublished frequency impact. */
    public static final class ImpactTransaction {
        private final ShieldPowerSystem owner;
        private final PlannedShieldImpact planned;
        private final ShieldSystem.RegionTransaction region;
        private final ShieldImpactOutcome outcome;
        private final ShieldImpactEvent event;
        private final Optional<Long> previousSequence;
        private final Optional<ShieldImpactEvent> previousImpact;
        private boolean active = true;

        private ImpactTransaction(
                ShieldPowerSystem owner,
                PlannedShieldImpact planned,
                ShieldSystem.RegionTransaction region,
                ShieldImpactOutcome outcome,
                ShieldImpactEvent event,
                Optional<Long> previousSequence,
                Optional<ShieldImpactEvent> previousImpact) {
            this.owner = owner;
            this.planned = planned;
            this.region = region;
            this.outcome = outcome;
            this.event = event;
            this.previousSequence = previousSequence;
            this.previousImpact = previousImpact;
        }

        public ShieldImpactOutcome outcome() {
            return outcome;
        }
    }

    private record Declared(int demandWatts, Map<ComponentKey, Integer> emitterShares) {
    }

    private record Staged(
            long expectedRevision,
            ShieldPowerView view,
            Map<ShieldRegion, ShieldRegionState> nextStates,
            List<DamageIntent> intents,
            List<ShieldFailureEvent> events) {
    }

    private record DamageIntent(
            ShieldRegion region,
            ShieldFailureEvent.Kind kind,
            ComponentKey component,
            int amount,
            Optional<BlockCell> cell) {
    }

    private record JournalKey(
            ThermalAlarmLevel level,
            ShieldAlarmCause cause,
            boolean collapsed,
            boolean tripped) {
    }
}
