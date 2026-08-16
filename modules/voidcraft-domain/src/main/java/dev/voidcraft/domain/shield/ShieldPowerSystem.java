package dev.voidcraft.domain.shield;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeContribution;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.shield.ShieldAlarmCause;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFault;
import dev.voidcraft.model.shield.ShieldFaultCode;
import dev.voidcraft.model.shield.ShieldPowerMath;
import dev.voidcraft.model.shield.ShieldPowerView;
import dev.voidcraft.model.shield.ShieldQuadrantStatus;
import dev.voidcraft.model.shield.ShieldQuadrantTick;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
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
    private final PowerNetworkSystem topology;
    private final ShieldTuning tuning;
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

    /**
     * @param components the registry emitters and damage targets live in
     * @param shields the authoritative bank this system commits region state through
     * @param allocation the P5 solver demand is reserved against and shares are read from
     * @param topology the published-view source used to name an emitter's relay node
     * @param tuning the balance configuration
     * @param journal causal journal for material shield power transitions
     * @param hook presentation hook for committed failure consequences
     */
    public ShieldPowerSystem(
            ComponentRegistry components,
            ShieldSystem shields,
            PowerAllocationSystem allocation,
            PowerNetworkSystem topology,
            ShieldTuning tuning,
            Optional<BoundedCausalJournal> journal,
            Optional<ShieldFailureEffectHook> hook) {
        this.components = Objects.requireNonNull(components, "components");
        this.shields = Objects.requireNonNull(shields, "shields");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
        this.topology = Objects.requireNonNull(topology, "topology");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
        this.journal = Objects.requireNonNull(journal, "journal");
        this.hook = Objects.requireNonNull(hook, "hook");
    }

    /** The balance configuration this system runs. */
    public ShieldTuning tuning() {
        return tuning;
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
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldRegionState state = bank.orElseThrow().region(region);
            List<ComponentKey> operational = operationalEmitters(ship.ship(), state);
            int demand = ShieldPowerMath.demand(state, tuning, operational.size());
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
            ShieldQuadrantTick result = ShieldPowerMath.tick(
                    before, tuning, operational.size(), delivered, demandWatts);
            if (!result.next().equals(before)) {
                nextStates.put(region, result.next());
            }
            queueConsequences(ship.ship(), region, result, operational, intents, events, tick);
            statuses.put(region, new ShieldQuadrantStatus(
                    region,
                    result.next(),
                    result.nominalCapacityWattTicks(),
                    result.operationalEmitters(),
                    demandWatts,
                    delivered,
                    worstShed,
                    result.alarmLevel(),
                    result.alarmCause()));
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
                hook.ifPresent(active -> active.onShieldFailure(new ShieldFailureEvent(
                        ship.ship(),
                        intent.region(),
                        intent.kind(),
                        Optional.of(intent.component()),
                        intent.cell(),
                        tick)));
            }
        }
        for (ShieldFailureEvent event : pending.events()) {
            hook.ifPresent(active -> active.onShieldFailure(event));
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
            if (!current.enabled() || current.collapsed() || current.tripTicksRemaining() > 0
                    || operational.isEmpty()) {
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
        }
        if (transition.to() == ShipLifecycleState.RETIRED) {
            declared.remove(key);
            staged.remove(key);
            last.remove(key);
            lastStepped.remove(key);
            lastJournaled.remove(key);
            journalSequences.remove(key);
            overchargeCommanders.remove(key);
            liveHandles.remove(key);
        }
    }

    private ShieldResult<ShieldRegionState> liveRegion(ShipHandle ship, ShieldRegion region) {
        ShipHandle live = liveHandles.get(ship.ship());
        if (live == null) {
            return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.SHIP_NOT_LOADED, ship));
        }
        if (!live.epoch().equals(ship.epoch())) {
            return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.EPOCH_SUPERSEDED, ship));
        }
        ShieldResult<ShieldBankSnapshot> bank = shields.snapshot(ship.ship());
        if (!bank.isAvailable()) {
            return ShieldResult.unavailable(bank.fault().orElseThrow());
        }
        return ShieldResult.of(bank.orElseThrow().region(region));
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
            TickStamp tick) {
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
        }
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
