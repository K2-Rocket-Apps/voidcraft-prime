package dev.voidcraft.domain.combat;

import dev.voidcraft.domain.component.ComponentListener;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.condition.ComponentConditionLedger;
import dev.voidcraft.domain.damage.DamageOutcomeObserver;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.combat.CombatCapability;
import dev.voidcraft.model.combat.DestructionKind;
import dev.voidcraft.model.combat.EquipmentLoss;
import dev.voidcraft.model.combat.LostEquipment;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.combat.ShipCombatStatusChange;
import dev.voidcraft.model.combat.StrikeProvenance;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.condition.SystemFamily;
import dev.voidcraft.model.damage.ComponentStrike;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerNetworkFlow;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Issue #312: the server's one answer to "is this ship still in the fight", per ship, with its cause
 * (ADR-0121, the per-ship states of ADR-0120 D4).
 *
 * <p><b>Change-driven.</b> A ship is derived again only when something that can change the answer
 * changed: a committed component event of a weapon, launcher, magazine, thruster or power component
 * that moved its operating state or its readiness to fire; a committed damage outcome; a structural
 * change to her hull; or her allocation's supplied networks or topology version changing. Nothing
 * walks a ship's blocks, and a derivation reads the capability indexes of her weapons, launchers,
 * magazines and thrusters, the {@link ComponentConditionLedger}'s generator tallies, and her
 * allocation's per-network flows. At most {@link #DERIVATIONS_PER_TICK} ships are derived per tick;
 * the rest stay dirty for the next.
 *
 * <p><b>Grace.</b> A loss to damage (no core equipment of a capability left intact) counts at once. A
 * loss of power alone (intact equipment no network powers, which is how a ship looks for a tick or
 * two after any hit while her topology is rebuilt) counts only once it has held for
 * {@link #POWER_GRACE_TICKS}. A return to {@link ShipCombatStatus#OPERATIONAL} counts at once.
 *
 * <p><b>Persistence.</b> The record a ship has latched (what she fielded, her generators, her peak
 * hull) cannot be re-derived from a ship that has lost them, so it is saved through
 * {@link #snapshotDirty} and restored through {@link #install} once she is active again.
 */
@CalledOn(ThreadRole.GAME)
public final class ShipCombatStatusSystem
        implements ComponentListener, ShipLifecycleListener, ShipStructureListener, DamageOutcomeObserver {

    /** How long a loss of power alone must hold before it mission-kills: one second. */
    public static final int POWER_GRACE_TICKS = 20;

    /** The most ships derived in one tick. */
    public static final int DERIVATIONS_PER_TICK = 16;

    /** The soonest a hull's blocks are counted again after the last count: two seconds. */
    public static final int RECOUNT_INTERVAL_TICKS = 40;

    /**
     * The most hull counts taken in one tick, across every ship. A count reads the hull's resident
     * sections (bounded by the adapter), so it is budgeted on its own rather than spent with every
     * derivation: a ship whose count is not due derives on what she was last counted at.
     */
    public static final int RECOUNTS_PER_TICK = 1;


    /** The most struck components remembered per ship for provenance. */
    static final int MAX_STRIKES_PER_SHIP = 256;

    /** The most removed core components remembered per ship. */
    static final int MAX_REMOVED_PER_SHIP = 64;

    private final Sources sources;
    private final Map<ShipKey, Ship> ships = new HashMap<>();
    private final Set<ShipKey> dirty = new LinkedHashSet<>();
    private final Set<ShipKey> persistDirty = new LinkedHashSet<>();
    private final Set<ShipKey> retired = new LinkedHashSet<>();
    private final List<ShipCombatStatusListener> listeners = new CopyOnWriteArrayList<>();
    private long derivations;
    private int recountsLeft;
    private long lastTickNanos;
    private long listenerFailures;

    /**
     * @param sources the committed state a status is derived from
     */
    public ShipCombatStatusSystem(Sources sources) {
        this.sources = Objects.requireNonNull(sources, "sources");
    }

    /**
     * Subscribes a listener to every status change from now on.
     *
     * @param listener the listener
     */
    public void addListener(ShipCombatStatusListener listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /**
     * One ship's status: {@link ShipCombatStatus#OPERATIONAL} for a ship never derived.
     *
     * @param ship the ship
     * @return her status
     */
    public ShipCombatStatus status(ShipKey ship) {
        return record(ship).map(ShipCombatRecord::status).orElse(ShipCombatStatus.OPERATIONAL);
    }

    /**
     * One ship's record, with its cause.
     *
     * @param ship the ship
     * @return her record, empty when she has never been derived
     */
    public Optional<ShipCombatRecord> record(ShipKey ship) {
        Ship state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state == null || state.record == null ? Optional.empty() : Optional.of(state.record);
    }

    /**
     * Constant-work admission for a checkpoint that retains only the published record. Empty means missing or
     * unsettled state, never permission to substitute a fresh record. Pending derivation, grace and live provenance
     * are not fully represented by the bounded saved history, so this prototype refuses them before moving a hull.
     * The caller must separately hold the lifecycle and interaction fences and recheck until the writer finishes.
     */
    public Optional<ShipCombatRecord> checkpointRecord(ShipKey ship) {
        Ship state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state == null || state.record == null || dirty.contains(ship) || state.structureDirty
                || state.pendingSince != Long.MIN_VALUE || state.unsolvableSince != Long.MIN_VALUE
                || state.withdrawnGenerators != 0 || state.rebaseline || state.structuralStrike != null
                || !state.removed.isEmpty() || !state.struck.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(state.record);
    }

    /**
     * Whether a loss of power is being held in its grace for a ship, and since when.
     *
     * @param ship the ship
     * @return the tick the loss was first seen, empty when none is pending
     */
    public OptionalLong pendingSince(ShipKey ship) {
        Ship state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state == null || state.pendingSince == Long.MIN_VALUE
                ? OptionalLong.empty() : OptionalLong.of(state.pendingSince);
    }

    /**
     * Derives every dirty active ship, within the budget, and every ship whose grace has run out.
     * Runs once per Voidcraft tick, after every commit of the tick and before persistence.
     *
     * @param now the Voidcraft tick
     * @param active the ships simulated this tick
     */
    public void tick(long now, Collection<ShipKey> active) {
        Objects.requireNonNull(active, "active");
        long started = System.nanoTime();
        for (ShipKey ship : active) {
            Ship state = ships.computeIfAbsent(ship, ignored -> new Ship());
            state.active = true;
            if (state.record == null) {
                state.record = ShipCombatRecord.fresh(ship, now);
                state.structureDirty = true;
                dirty.add(ship);
            }
            if (powerChanged(ship, state, now)) {
                dirty.add(ship);
            }
            if (state.pendingSince != Long.MIN_VALUE && now - state.pendingSince >= POWER_GRACE_TICKS) {
                dirty.add(ship);
            }
            if (state.structureDirty && now - state.countedAt >= RECOUNT_INTERVAL_TICKS) {
                dirty.add(ship);
            }
        }
        int budget = DERIVATIONS_PER_TICK;
        recountsLeft = RECOUNTS_PER_TICK;
        Iterator<ShipKey> each = dirty.iterator();
        while (budget > 0 && each.hasNext()) {
            ShipKey ship = each.next();
            Ship state = ships.get(ship);
            if (state == null || !state.active || state.record == null) {
                each.remove();
                continue;
            }
            each.remove();
            budget--;
            derive(ship, state, now);
        }
        for (Ship state : ships.values()) {
            state.active = false;
        }
        lastTickNanos = System.nanoTime() - started;
    }

    /**
     * Returns a ship to a fresh record: operational, nothing fielded, nothing counted. For the match
     * runtime (#313) when it builds a ship for a new match, and for developer tooling.
     *
     * @param ship the ship
     * @param now the Voidcraft tick
     */
    public void reset(ShipKey ship, long now) {
        Ship state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state == null || state.record == null) {
            return;
        }
        ShipCombatRecord before = state.record;
        state.record = ShipCombatRecord.fresh(ship, now);
        state.pendingSince = Long.MIN_VALUE;
        state.removed.clear();
        state.struck.clear();
        state.withdrawnGenerators = 0;
        state.rebaseline = false;
        state.unsolvableSince = Long.MIN_VALUE;
        state.topologyVersion = Long.MIN_VALUE;
        state.supplied = Set.of();
        state.blocks = OptionalInt.empty();
        state.structureDirty = true;
        state.countedAt = Long.MIN_VALUE / 2;
        state.structuralStrike = null;
        dirty.add(ship);
        persistDirty.add(ship);
        if (before.status() != ShipCombatStatus.OPERATIONAL) {
            publish(new ShipCombatStatusChange(before, state.record, now));
        }
    }

    // ------------------------------------------------------------------ listeners

    @Override
    public void onComponentEvent(ComponentEvent event) {
        Objects.requireNonNull(event, "event");
        if (event instanceof ComponentEvent.Registered registered) {
            ComponentRecord record = registered.record();
            if (relevant(record)) {
                Ship state = ships.get(record.ship());
                if (state != null) {
                    state.removed.remove(record.placement().cell());
                }
                dirty.add(record.ship());
            }
        } else if (event instanceof ComponentEvent.Removed removed) {
            ComponentRecord record = removed.record();
            Ship withdrawnFrom = ships.get(record.ship());
            if (withdrawnFrom != null && SystemFamily.of(record.typeId()) == SystemFamily.POWER
                    && SystemFamily.core(record.typeId()) && intact(record.operatingState())
                    && !withdrawnFrom.struck.containsKey(record.key())) {
                // A generator taken out whole and never struck is a refit, not a loss: it neither counts
                // as lost nor towards the most generators she has carried.
                withdrawnFrom.withdrawnGenerators++;
                dirty.add(record.ship());
                return;
            }
            if (relevant(record)) {
                // A core component of a capability, or any power component: a cut conduit is what removes
                // intact equipment's power, and is named when it does.
                capabilityOf(record).filter(capability -> SystemFamily.core(record.typeId())
                                || capability == CombatCapability.POWER)
                        .ifPresent(capability -> remember(record, capability));
                dirty.add(record.ship());
            }
        } else if (event instanceof ComponentEvent.Updated updated) {
            if (relevant(updated.after()) && (updated.before().operatingState() != updated.after().operatingState()
                    || readiness(updated.before()) != readiness(updated.after()))) {
                dirty.add(updated.after().ship());
            }
        } else if (event instanceof ComponentEvent.OwnershipTransferred moved) {
            if (relevant(moved.before()) || relevant(moved.after())) {
                dirty.add(moved.before().ship());
                dirty.add(moved.after().ship());
            }
        }
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ShipKey ship = transition.after().ship();
        if (transition.to() == ShipLifecycleState.RETIRED) {
            ships.remove(ship);
            dirty.remove(ship);
            persistDirty.remove(ship);
            retired.add(ship);
        } else if (transition.to() == ShipLifecycleState.ACTIVE) {
            // Tracked from the tick she becomes active, so a saved record can be installed in P2 of
            // that same tick, before her first derivation could write a fresh one over it.
            ships.computeIfAbsent(ship, ignored -> new Ship()).structureDirty = true;
            dirty.add(ship);
        }
    }

    @Override
    public void onStructureChanged(ShipStructureChange change) {
        Objects.requireNonNull(change, "change");
        Ship state = ships.get(change.ship().ship());
        if (state != null) {
            state.structureDirty = true;
            if (change.plan().isEmpty()) {
                // Built or dismantled by hand rather than by a Voidcraft commit (damage, repair, a build):
                // what she is now is her new whole, not a hull broken down to it.
                state.rebaseline = true;
                state.structuralStrike = null;
            }
        }
    }

    @Override
    public void onDamageOutcome(DamageOutcome outcome) {
        Objects.requireNonNull(outcome, "outcome");
        if (!outcome.committed()) {
            return;
        }
        DamagePlan plan = outcome.plan().orElseThrow();
        ShipKey ship = plan.ship().ship();
        Ship state = ships.get(ship);
        if (state == null) {
            return;
        }
        StrikeProvenance provenance = StrikeProvenance.of(
                outcome.queued().request().provenance().flatMap(DamageProvenance::sourceShip),
                plan.causeRef(), outcome.tick().tick());
        if (plan.mutations().stream().anyMatch(mutation -> mutation instanceof BlockMutation.RemoveBlock
                || mutation instanceof BlockMutation.SetBlock set && set.type().equals(
                        dev.voidcraft.model.block.BlockTypeId.AIR))) {
            // Environmental and friendly evidence supersede old hostile evidence as well.
            state.structuralStrike = provenance;
        }
        for (ComponentStrike strike : plan.componentStrikes()) {
            state.struck.put(strike.key(), provenance);
        }
        if (!state.removed.isEmpty()) {
            for (BlockMutation mutation : plan.mutations()) {
                LostEquipment gone = state.removed.get(mutation.cell());
                if (gone != null && gone.struck().isEmpty()) {
                    state.removed.put(mutation.cell(), new LostEquipment(gone.component(), gone.type(), gone.cell(),
                            gone.capability(), gone.loss(), Optional.of(provenance)));
                }
            }
        }
        if (!plan.componentStrikes().isEmpty() || !plan.mutations().isEmpty()) {
            dirty.add(ship);
        }
    }

    // ------------------------------------------------------------------ persistence

    /** @return every ship's record that changed since it was last acknowledged */
    public List<ShipCombatRecord> snapshotDirty() {
        List<ShipCombatRecord> out = new ArrayList<>();
        for (ShipKey ship : persistDirty) {
            Ship state = ships.get(ship);
            if (state != null && state.record != null) {
                out.add(state.record);
            }
        }
        return List.copyOf(out);
    }

    /**
     * Acknowledges saved records that still match the live ones.
     *
     * @param saved the records written
     */
    public void acknowledge(List<ShipCombatRecord> saved) {
        Objects.requireNonNull(saved, "saved");
        for (ShipCombatRecord record : saved) {
            Ship state = ships.get(record.ship());
            if (state == null || record.equals(state.record)) {
                persistDirty.remove(record.ship());
            }
        }
    }

    /**
     * Restores a saved record once its ship is tracked. A restored loss of power starts its grace
     * again rather than counting the ticks the server was down.
     *
     * @param record the saved record
     */
    public void install(ShipCombatRecord record) {
        Objects.requireNonNull(record, "record");
        Ship state = ships.computeIfAbsent(record.ship(), ignored -> new Ship());
        state.record = record;
        state.pendingSince = Long.MIN_VALUE;
        state.removed.clear();
        for (LostEquipment equipment : record.cause().equipment()) {
            if (equipment.loss() == EquipmentLoss.REMOVED) {
                state.removed.put(equipment.cell(), equipment);
            }
        }
        state.structureDirty = true;
        dirty.add(record.ship());
        state.structuralStrike = null;
        persistDirty.remove(record.ship());
    }

    /** @return the ships whose records may be installed: those this system has seen */
    public Set<ShipKey> trackedShips() {
        return Set.copyOf(ships.keySet());
    }

    /** @return ships retired since last acknowledged, whose saved records should be deleted */
    public Set<ShipKey> retiredShips() {
        return Set.copyOf(retired);
    }

    /**
     * @param ships retired ships whose saved records were deleted
     */
    public void acknowledgeRetired(Set<ShipKey> ships) {
        retired.removeAll(Objects.requireNonNull(ships, "ships"));
    }

    // ------------------------------------------------------------------ diagnostics

    /** @return derivations run since start, for cost tests */
    public long derivations() {
        return derivations;
    }

    /** @return wall time of the last {@link #tick}, in nanoseconds */
    public long lastTickNanos() {
        return lastTickNanos;
    }

    /** @return listener calls that threw */
    public long listenerFailures() {
        return listenerFailures;
    }

    /** @return ships waiting to be derived */
    public int dirtyCount() {
        return dirty.size();
    }

    // ------------------------------------------------------------------ derivation

    private void derive(ShipKey ship, Ship state, long now) {
        derivations++;
        boolean rebaselined = false;
        Optional<StrikeProvenance> countedStrike = Optional.empty();
        if (state.structureDirty && now - state.countedAt >= RECOUNT_INTERVAL_TICKS && recountsLeft > 0) {
            recountsLeft--;
            state.blocks = sources.blockCount().apply(ship);
            state.countedAt = now;
            state.structureDirty = false;
            rebaselined = state.rebaseline && state.blocks.isPresent();
            state.rebaseline = false;
            if (state.blocks.isPresent()) {
                if (!rebaselined) {
                    countedStrike = Optional.ofNullable(state.structuralStrike);
                }
                state.structuralStrike = null;
            }
        }
        // A view the solver could not solve (a topology rebuilt this instant, as it is for a tick or two
        // after any hit) says nothing about what the networks deliver: power is unknown, not absent.
        Optional<PowerAllocationView> view = sources.allocation().apply(ship)
                .filter(PowerAllocationView::solvable);
        boolean powerKnown = view.isPresent();
        Set<PowerNetworkId> supplied = view.map(each -> suppliedNetworks(ship, each)).orElse(Set.of());
        boolean anySupply = !supplied.isEmpty();
        Powered powered = cell -> !powerKnown || sources.networkAt().apply(ship, cell)
                .map(supplied::contains).orElse(false);

        Map<CombatCapability, ShipCombatStatusRules.Reading> readings = new EnumMap<>(CombatCapability.class);
        readings.put(CombatCapability.WEAPONS, weapons(ship, state, powered));
        readings.put(CombatCapability.PROPULSION, propulsion(ship, state, powered));
        int generatorsInstalled = 0;
        int generatorsIntact = 0;
        int generatorsInoperative = 0;
        List<LostEquipment> generatorRows = new ArrayList<>();
        List<LostEquipment> powerPath = new ArrayList<>();
        ComponentConditionLedger.FamilyCondition power =
                sources.ledger().families(ship).get(SystemFamily.POWER);
        if (power != null) {
            generatorsInstalled = power.coreInstalled();
            generatorsIntact = power.coreInstalled() - power.coreLost();
            for (ComponentConditionLedger.Impaired impaired : power.impaired()) {
                if (impaired.core() && impaired.state() == ComponentOperatingState.INOPERATIVE) {
                    generatorsInoperative++;
                }
                if (impaired.lost()) {
                    (impaired.core() ? generatorRows : powerPath).add(new LostEquipment(impaired.component(),
                            impaired.type(), impaired.cell(), CombatCapability.POWER, lossOf(impaired.state()),
                            state.strikeOn(impaired.component())));
                }
            }
        }
        for (LostEquipment gone : state.removedOf(CombatCapability.POWER)) {
            (SystemFamily.core(gone.type()) ? generatorRows : powerPath).add(gone);
        }
        readings.put(CombatCapability.POWER, new ShipCombatStatusRules.Reading(
                generatorsIntact > 0 && (anySupply || !powerKnown), generatorsIntact > 0, generatorRows));

        ShipCombatRecord before = state.record;
        ShipCombatRecord previous = before;
        if (rebaselined && before.peakBlocks() > state.blocks.getAsInt()) {
            previous = new ShipCombatRecord(ship, before.status(), before.since(), before.cause(), before.fielded(),
                    before.generatorsFielded(), state.blocks.getAsInt());
        }
        int withdrawn = state.withdrawnGenerators;
        state.withdrawnGenerators = 0;
        ShipCombatStatusRules.Derived derived = ShipCombatStatusRules.derive(new ShipCombatStatusRules.Inputs(
                previous, now, readings, generatorsInstalled, generatorsIntact, generatorsInoperative, withdrawn,
                state.blocks, powerPath));
        ShipCombatRecord next = derived.record();
        if (!powerKnown && before.status() == ShipCombatStatus.MISSION_KILLED
                && next.status() == ShipCombatStatus.OPERATIONAL) {
            // With power unknown she reads as powered, which is not evidence she is back: she stays out until
            // the networks are solved again (a solved view re-derives her), keeping what she latched.
            next = new ShipCombatRecord(ship, before.status(), before.since(), before.cause(), next.fielded(),
                    next.generatorsFielded(), next.peakBlocks());
        }
        if (before.status() == ShipCombatStatus.OPERATIONAL && next.status() == ShipCombatStatus.MISSION_KILLED
                && !derived.lostToDamage()) {
            if (state.pendingSince == Long.MIN_VALUE) {
                state.pendingSince = now;
            }
            if (now - state.pendingSince < POWER_GRACE_TICKS) {
                // Held: keep what she latched, but not the loss, until the grace has run.
                next = new ShipCombatRecord(ship, before.status(), before.since(), before.cause(),
                        next.fielded(), next.generatorsFielded(), next.peakBlocks());
            }
        } else if (powerKnown || next.status() != ShipCombatStatus.OPERATIONAL) {
            // An unknown read does not end a grace: only a solved one that shows her powered does.
            state.pendingSince = Long.MIN_VALUE;
        }
        if (!next.equals(before)) {
            state.record = next;
            persistDirty.add(ship);
            if (next.status() != before.status()) {
                Optional<StrikeProvenance> destructionStrike = Optional.empty();
                if (next.cause().destruction().orElse(null) == DestructionKind.STRUCTURAL) {
                    destructionStrike = countedStrike;
                } else if (next.cause().destruction().orElse(null) == DestructionKind.CORE_LOSS) {
                    destructionStrike = generatorRows.stream().filter(row -> row.loss() == EquipmentLoss.DESTROYED
                                    || row.loss() == EquipmentLoss.REMOVED)
                            .flatMap(row -> row.struck().stream())
                            .max(java.util.Comparator.comparingLong(StrikeProvenance::tick));
                }
                publish(new ShipCombatStatusChange(before, next, now, destructionStrike));
            }
        }
        if (next.status() == ShipCombatStatus.OPERATIONAL && state.pendingSince == Long.MIN_VALUE && powerKnown) {
            // Nothing is lost, so nothing removed is owed a report any more.
            state.removed.clear();
        }
    }

    private ShipCombatStatusRules.Reading weapons(ShipKey ship, Ship state, Powered powered) {
        Map<ComponentKey, ComponentRecord> fed = new HashMap<>();
        for (ComponentRecord magazine : sources.registry().byCapability(ship, LauncherTypes.MAGAZINE_CAPABILITY)) {
            if (intact(magazine.operatingState())
                    && magazine.extension().orElse(null) instanceof MagazineExtension loaded) {
                loaded.feedsLauncher().ifPresent(launcher -> fed.put(launcher, magazine));
            }
        }
        boolean available = false;
        boolean intact = false;
        List<LostEquipment> rows = new ArrayList<>();
        List<ComponentRecord> mounts = new ArrayList<>(sources.registry().byCapability(ship, WeaponTypes.WEAPON_MOUNT));
        mounts.addAll(sources.registry().byCapability(ship, LauncherTypes.LAUNCHER_CAPABILITY));
        for (ComponentRecord mount : mounts) {
            if (!SystemFamily.core(mount.typeId())) {
                continue;
            }
            if (!intact(mount.operatingState())) {
                rows.add(row(mount, CombatCapability.WEAPONS, lossOf(mount.operatingState()), state));
                continue;
            }
            intact = true;
            Optional<EquipmentLoss> cannot = cannotFire(mount, fed, powered);
            if (cannot.isEmpty()) {
                available = true;
            } else {
                rows.add(row(mount, CombatCapability.WEAPONS, cannot.orElseThrow(), state));
            }
        }
        rows.addAll(state.removedOf(CombatCapability.WEAPONS));
        return new ShipCombatStatusRules.Reading(available, intact, rows);
    }

    private ShipCombatStatusRules.Reading propulsion(ShipKey ship, Ship state, Powered powered) {
        boolean available = false;
        boolean intact = false;
        List<LostEquipment> rows = new ArrayList<>();
        for (ComponentRecord actuator : sources.registry().byCapability(ship, ThrusterTypes.PROPULSION_ACTUATOR)) {
            if (!intact(actuator.operatingState())) {
                rows.add(row(actuator, CombatCapability.PROPULSION, lossOf(actuator.operatingState()), state));
                continue;
            }
            intact = true;
            if (powered.at(actuator.placement().cell())) {
                available = true;
            } else {
                rows.add(row(actuator, CombatCapability.PROPULSION, EquipmentLoss.UNPOWERED, state));
            }
        }
        rows.addAll(state.removedOf(CombatCapability.PROPULSION));
        return new ShipCombatStatusRules.Reading(available, intact, rows);
    }

    /**
     * Why an intact mount cannot fire now or be powered to, empty when it can: a capacitor holding a shot,
     * or a tube its last allocation served (Issue #239), counts even with nothing behind it; otherwise a
     * network delivering power must reach it. A tube also needs an intact magazine feeding it a round its
     * class can fire, empty or not, since an empty magazine reloads by itself.
     */
    private static Optional<EquipmentLoss> cannotFire(
            ComponentRecord mount, Map<ComponentKey, ComponentRecord> fed, Powered powered) {
        Optional<ComponentExtension> extension = mount.extension();
        if (extension.orElse(null) instanceof WeaponExtension weapon) {
            WeaponTuning tuning = WeaponTuning.forKind(weapon.kind(), mount.grade());
            return weapon.state().capacitorCharge() >= tuning.shotEnergyCost() || powered.at(mount.placement().cell())
                    ? Optional.empty() : Optional.of(EquipmentLoss.UNPOWERED);
        }
        if (extension.orElse(null) instanceof LauncherExtension tube) {
            ComponentRecord magazine = fed.get(mount.key());
            if (!LauncherTuning.chambers(tube.chamberedKind(), mount.grade()) || magazine == null
                    || !(magazine.extension().orElse(null) instanceof MagazineExtension loaded)
                    || !LauncherTuning.chambers(loaded.loadedKind(), mount.grade())) {
                return Optional.of(EquipmentLoss.NO_MAGAZINE);
            }
            return tube.state().powered() || powered.at(mount.placement().cell())
                    ? Optional.empty() : Optional.of(EquipmentLoss.UNPOWERED);
        }
        return powered.at(mount.placement().cell()) ? Optional.empty() : Optional.of(EquipmentLoss.UNPOWERED);
    }

    /**
     * The networks of one solved allocation that can power a load: generating, discharging storage, or
     * holding stored energy to discharge (a battery-only network serves no idle load, so it discharges
     * nothing until something asks).
     */
    private Set<PowerNetworkId> suppliedNetworks(ShipKey ship, PowerAllocationView view) {
        Set<PowerNetworkId> supplied = new HashSet<>();
        for (PowerNetworkFlow flow : view.flows().values()) {
            if (flow.generation() > 0 || flow.storageDischarge() > 0) {
                supplied.add(flow.network());
            }
        }
        for (Map.Entry<PowerNodeId, Integer> stored : view.storedEnergy().entrySet()) {
            if (stored.getValue() > 0) {
                sources.networkOfNode().apply(ship, stored.getKey()).ifPresent(supplied::add);
            }
        }
        return supplied;
    }

    /**
     * A cheap signature of what a component update can change about the answer: a capacitor crossing
     * one shot, a tube gaining or spending its served power, a magazine's feed, a breaker thrown or a
     * declared rating changing. Anything else a weapon or thruster rewrites every tick is not a reason
     * to derive again.
     */
    private static int readiness(ComponentRecord record) {
        Optional<ComponentExtension> extension = record.extension();
        if (extension.orElse(null) instanceof WeaponExtension weapon) {
            WeaponTuning tuning = WeaponTuning.forKind(weapon.kind(), record.grade());
            return weapon.state().capacitorCharge() >= tuning.shotEnergyCost() ? 1 : 0;
        }
        if (extension.orElse(null) instanceof LauncherExtension tube) {
            return tube.state().powered() ? 1 : 0;
        }
        if (extension.orElse(null) instanceof MagazineExtension magazine) {
            return Objects.hash(magazine.feedsLauncher(), magazine.loadedKind());
        }
        if (extension.orElse(null) instanceof PowerLinkExtension link) {
            return Objects.hash(link.closed(), link.declaredCapacity());
        }
        return 0;
    }

    private boolean powerChanged(ShipKey ship, Ship state, long now) {
        Optional<PowerAllocationView> view = sources.allocation().apply(ship);
        if (view.isEmpty()) {
            return false;
        }
        PowerAllocationView last = view.orElseThrow();
        if (!last.solvable()) {
            if (state.unsolvableSince == Long.MIN_VALUE) {
                state.unsolvableSince = now;
            }
            return false;
        }
        boolean wasWaiting = state.unsolvableSince != Long.MIN_VALUE;
        state.unsolvableSince = Long.MIN_VALUE;
        Set<PowerNetworkId> supplied = suppliedNetworks(ship, last);
        boolean changed = last.topologyVersion() != state.topologyVersion || !supplied.equals(state.supplied);
        state.topologyVersion = last.topologyVersion();
        state.supplied = supplied;
        return changed || wasWaiting;
    }

    private void remember(ComponentRecord record, CombatCapability capability) {
        Ship state = ships.get(record.ship());
        if (state == null) {
            return;
        }
        if (state.removed.size() >= MAX_REMOVED_PER_SHIP && !state.removed.containsKey(record.placement().cell())) {
            Iterator<BlockCell> oldest = state.removed.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
        state.removed.put(record.placement().cell(), new LostEquipment(record.key(), record.typeId(),
                record.placement().cell(), capability, EquipmentLoss.REMOVED, state.strikeOn(record.key())));
    }

    private void publish(ShipCombatStatusChange change) {
        for (ShipCombatStatusListener listener : listeners) {
            try {
                listener.onCombatStatusChanged(change);
            } catch (RuntimeException failure) {
                listenerFailures++;
            }
        }
    }

    private static LostEquipment row(ComponentRecord record, CombatCapability capability, EquipmentLoss loss,
            Ship state) {
        return new LostEquipment(record.key(), record.typeId(), record.placement().cell(), capability, loss,
                state.strikeOn(record.key()));
    }

    private static boolean relevant(ComponentRecord record) {
        return capabilityOf(record).isPresent()
                || record.typeId().equals(LauncherTypes.MAGAZINE);
    }

    /**
     * The capability a component serves for this status: core weapons and launchers, every
     * propulsion actuator, and every power component (a conduit or breaker can cut a gun off).
     */
    static Optional<CombatCapability> capabilityOf(ComponentRecord record) {
        SystemFamily family = SystemFamily.of(record.typeId());
        return switch (family) {
            case WEAPONS -> SystemFamily.core(record.typeId())
                    ? Optional.of(CombatCapability.WEAPONS) : Optional.empty();
            case PROPULSION -> Optional.of(CombatCapability.PROPULSION);
            case POWER -> Optional.of(CombatCapability.POWER);
            default -> Optional.empty();
        };
    }

    private static boolean intact(ComponentOperatingState state) {
        return state == ComponentOperatingState.OPERATIONAL || state == ComponentOperatingState.DEGRADED;
    }

    private static EquipmentLoss lossOf(ComponentOperatingState state) {
        return state == ComponentOperatingState.INOPERATIVE ? EquipmentLoss.INOPERATIVE : EquipmentLoss.DESTROYED;
    }

    @FunctionalInterface
    private interface Powered {
        boolean at(BlockCell cell);
    }

    private static final class Ship {
        private ShipCombatRecord record;
        private boolean active;
        private long pendingSince = Long.MIN_VALUE;
        private long unsolvableSince = Long.MIN_VALUE;
        private long topologyVersion = Long.MIN_VALUE;
        private Set<PowerNetworkId> supplied = Set.of();
        private int withdrawnGenerators;
        private boolean rebaseline;
        private boolean structureDirty = true;
        private long countedAt = Long.MIN_VALUE / 2;
        private OptionalInt blocks = OptionalInt.empty();
        private StrikeProvenance structuralStrike;
        private final LinkedHashMap<BlockCell, LostEquipment> removed = new LinkedHashMap<>();
        private final LinkedHashMap<ComponentKey, StrikeProvenance> struck =
                new LinkedHashMap<>(16, 0.75f, false) {
                    @Override
                    protected boolean removeEldestEntry(Map.Entry<ComponentKey, StrikeProvenance> eldest) {
                        return size() > MAX_STRIKES_PER_SHIP;
                    }
                };

        private Optional<StrikeProvenance> strikeOn(ComponentKey component) {
            return Optional.ofNullable(struck.get(component));
        }

        private List<LostEquipment> removedOf(CombatCapability capability) {
            List<LostEquipment> out = new ArrayList<>();
            for (LostEquipment each : removed.values()) {
                if (each.capability() == capability) {
                    out.add(each);
                }
            }
            return out;
        }

    }

    /**
     * Everything a status is derived from. Each is a read of state its own system already committed.
     *
     * @param registry the component registry, for its capability indexes
     * @param ledger the per-family tallies, for generator counts and losses
     * @param allocation each ship's most recent committed allocation
     * @param networkAt the network a load at a ship-local cell attaches to in that allocation's topology
     * @param blockCount a hull's block count, empty when it cannot be counted within the adapter's bound
     * @param networkOfNode the network a power node (a battery) belongs to in the published topology
     */
    public record Sources(
            ComponentRegistry registry,
            ComponentConditionLedger ledger,
            Function<ShipKey, Optional<PowerAllocationView>> allocation,
            BiFunction<ShipKey, BlockCell, Optional<PowerNetworkId>> networkAt,
            Function<ShipKey, OptionalInt> blockCount,
            BiFunction<ShipKey, PowerNodeId, Optional<PowerNetworkId>> networkOfNode) {

        public Sources {
            Objects.requireNonNull(registry, "registry");
            Objects.requireNonNull(ledger, "ledger");
            Objects.requireNonNull(allocation, "allocation");
            Objects.requireNonNull(networkAt, "networkAt");
            Objects.requireNonNull(blockCount, "blockCount");
            Objects.requireNonNull(networkOfNode, "networkOfNode");
        }

        /**
         * Sources that cannot place a battery on its network: stored energy then counts for nothing.
         */
        public Sources(
                ComponentRegistry registry,
                ComponentConditionLedger ledger,
                Function<ShipKey, Optional<PowerAllocationView>> allocation,
                BiFunction<ShipKey, BlockCell, Optional<PowerNetworkId>> networkAt,
                Function<ShipKey, OptionalInt> blockCount) {
            this(registry, ledger, allocation, networkAt, blockCount, (ship, node) -> Optional.empty());
        }
    }
}
