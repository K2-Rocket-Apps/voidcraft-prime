package dev.voidcraft.domain.condition;

import dev.voidcraft.domain.bridge.BridgeAlertSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.BridgeReadoutCadence;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.environment.EnvironmentReadout;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.condition.ShipCondition;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.shield.ShieldPowerView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.weapon.WeaponExtension;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * ADR-0068: the one place a ship's condition is derived, and the one cached answer every surface
 * reads.
 *
 * <p>The bridge readout's level, the console lights, every console's container arrays, the
 * ship-alert channel's condition and its held rows, the Captain's display and the Damage Control
 * console's "offline because of damage elsewhere" list all read {@link #current} — so they cannot
 * disagree, and a ship that has lost its weapons is not {@code NOMINAL} on one screen and
 * {@code WARNING} on another.
 *
 * <p><b>Cost.</b> A ship's condition is derived at most once per
 * {@link BridgeReadoutCadence#MIN_PUBLISH_INTERVAL_TICKS} ticks, however many surfaces ask, and only
 * for a ship something asked about. One derivation reads committed state only: Issue #19's bridge
 * view (bounded at 32 entries), one propulsion solution, the {@link ComponentConditionLedger}'s
 * per-family tallies (kept by registry events, never by walking the ship), one allocation view's
 * shares, the first breach cells and the constant-time breach count, one shield view, one thermal
 * view, the repair queue's destroyed-block cells (bounded by the repair tuning's task cap), the
 * weapon mounts through the capability index, and one interference value.
 */
@CalledOn(ThreadRole.GAME)
public final class ShipConditionSystem {

    private final Sources sources;
    private final LongSupplier clock;
    private Predicate<ShipKey> lifeSupportLocked = ship -> false;
    private final Map<ShipKey, ShipCondition> cache = new HashMap<>();
    private final Map<ShipKey, PowerAllocationView> lastSolvable = new HashMap<>();
    private final ConditionHysteresis hysteresis = new ConditionHysteresis();
    private long derivations;

    /**
     * @param sources the committed state a condition is derived from
     * @param clock the server's current tick, for the cadence
     */
    public ShipConditionSystem(Sources sources, LongSupplier clock) {
        this.sources = Objects.requireNonNull(sources, "sources");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * One ship's condition now, as every surface shows it: the cached one when it is fresh, a new
     * derivation otherwise, with its CAUTION flicker removed by {@link ConditionHysteresis} (a WARNING or
     * CRITICAL cause still shows, and clears, at once).
     *
     * @param ship the ship
     * @return its condition
     */
    public ShipCondition current(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        long now = clock.getAsLong();
        ShipCondition cached = cache.get(ship);
        if (cached != null && !BridgeReadoutCadence.pastInterval(cached.computedAt(), now)) {
            return cached;
        }
        ShipCondition derived = hysteresis.steady(deriveAt(ship, now), now);
        derivations++;
        cache.put(ship, derived);
        return derived;
    }

    /**
     * Derives one ship's condition afresh, bypassing and not touching the cache or the hysteresis: the raw
     * derivation, for a caller that keeps its own cadence, for diagnostics, and for tests.
     *
     * @param ship the ship
     * @return its condition now
     */
    public ShipCondition derive(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        derivations++;
        return deriveAt(ship, clock.getAsLong());
    }

    public void attachLifeSupportLock(Predicate<ShipKey> locked) {
        lifeSupportLocked = Objects.requireNonNull(locked, "locked");
    }

    private ShipCondition deriveAt(ShipKey ship, long tick) {
        ShipCondition condition = ShipConditionDerivation.derive(inputs(ship, tick));
        if (!lifeSupportLocked.test(ship)) {
            return condition;
        }
        var causes = new ArrayList<>(condition.causes().stream().limit(ShipCondition.MAX_CAUSES - 1L).toList());
        causes.add(new ShipAlertCondition(ShipAlertKind.LIFE_SUPPORT_LOCK, Optional.empty(), AlertLevel.WARNING));
        return new ShipCondition(ship, tick, ShipCondition.levelOf(causes), causes, condition.unpowered(),
                condition.unpoweredOmitted());
    }

    /**
     * One ship's condition level: what every "ship condition" line shows.
     *
     * @param ship the ship
     * @return its level
     */
    public AlertLevel level(ShipKey ship) {
        return current(ship).level();
    }

    /**
     * Forgets every ship not in the set.
     *
     * @param active the ships still simulated
     */
    public void retainOnly(Set<ShipKey> active) {
        Objects.requireNonNull(active, "active");
        cache.keySet().removeIf(ship -> !active.contains(ship));
        lastSolvable.keySet().removeIf(ship -> !active.contains(ship));
        hysteresis.retainOnly(active);
        sources.ledger().ifPresent(ledger -> ledger.retainOnly(active));
    }

    /** @return how many derivations have run, for bounded diagnostics and cost tests */
    public long derivations() {
        return derivations;
    }

    /** @return the sources this system reads */
    public Sources sources() {
        return sources;
    }

    private ShipConditionDerivation.Inputs inputs(ShipKey ship, long now) {
        Optional<PowerAllocationView> allocation = sources.allocation().apply(ship);
        // A view the solver could not solve (a topology that is dirty this instant, as it is for a
        // tick or two after every hit) says nothing about supply; the last solved one still does.
        if (allocation.isPresent() && allocation.get().solvable()) {
            lastSolvable.put(ship, allocation.get());
        }
        Optional<PowerAllocationView> solved = Optional.ofNullable(lastSolvable.get(ship));
        ComponentRegistry registry = sources.registry();
        return new ShipConditionDerivation.Inputs(
                ship,
                now,
                sources.bridge().view(ship),
                sources.propulsion().apply(ship),
                sources.ledger().map(ledger -> ledger.families(ship)).orElse(Map.of()),
                solved,
                key -> registry.get(key, ship).value(),
                sources.breaches().first(ship, ShipConditionDerivation.SUBJECTS_PER_KIND),
                Math.max(0, sources.breaches().count(ship)),
                sources.shields().apply(ship),
                sources.reactors().apply(ship),
                sources.destroyedBlocks().apply(ship),
                overheated(registry, ship),
                Objects.requireNonNull(sources.jamming().apply(ship), "band"),
                Objects.requireNonNull(sources.tractorHeld().apply(ship), "tractorHeld"),
                Objects.requireNonNull(sources.combat().apply(ship), "combat"))
                .withEnvironment(Objects.requireNonNull(sources.environment().apply(ship), "environment"));
    }

    private static List<ComponentKey> overheated(ComponentRegistry registry, ShipKey ship) {
        List<ComponentKey> keys = new ArrayList<>();
        for (ComponentRecord record : registry.byCapability(ship, WeaponTypes.WEAPON_MOUNT)) {
            if (record.extension().orElse(null) instanceof WeaponExtension weapon
                    && (weapon.state().alarmLevel() == ThermalAlarmLevel.CRITICAL
                            || weapon.state().alarmLevel() == ThermalAlarmLevel.DAMAGING)) {
                keys.add(record.key());
            }
        }
        return keys;
    }

    /** A hull's durable breach cells, read without copying the whole set. */
    public interface BreachCells {

        /** No breach cells ever. */
        BreachCells NONE = new BreachCells() {
            @Override
            public List<BlockCell> first(ShipKey ship, int limit) {
                return List.of();
            }

            @Override
            public int count(ShipKey ship) {
                return 0;
            }
        };

        /**
         * @param ship the hull
         * @param limit the most cells to return
         * @return at most {@code limit} breach cells
         */
        List<BlockCell> first(ShipKey ship, int limit);

        /**
         * @param ship the hull
         * @return how many breach cells it holds
         */
        int count(ShipKey ship);
    }

    /**
     * Everything a condition is derived from. Each is a read of state its own system already
     * committed.
     *
     * @param bridge Issue #19's derived bridge alerts, <em>without</em> a condition level composed
     *     onto them (that level is this system's output)
     * @param propulsion each ship's committed propulsion solution
     * @param registry the component registry, for lookups and the weapon-mount capability index
     * @param ledger the per-family component tallies, empty where none is wired
     * @param allocation each ship's committed power allocation
     * @param breaches each ship's durable breach cells
     * @param shields each ship's committed shield power view
     * @param reactors each ship's committed reactor thermal view
     * @param destroyedBlocks each ship's destroyed blocks still owed a rebuild
     * @param jamming the band of interference against each ship's own suite
     * @param tractorHeld the strain fraction of the tractor beam holding each ship hardest, empty when
     *     none holds it (ADR-0072 D10)
     * @param combat each ship's combat status record (Issue #312), empty where none is derived
     */
    public record Sources(
            BridgeAlertSystem bridge,
            Function<ShipKey, Optional<PropulsionSolution>> propulsion,
            ComponentRegistry registry,
            Optional<ComponentConditionLedger> ledger,
            Function<ShipKey, Optional<PowerAllocationView>> allocation,
            BreachCells breaches,
            Function<ShipKey, Optional<ShieldPowerView>> shields,
            Function<ShipKey, Optional<ReactorThermalView>> reactors,
            Function<ShipKey, List<BlockCell>> destroyedBlocks,
            Function<ShipKey, InterferenceBand> jamming,
            Function<ShipKey, Optional<Double>> tractorHeld,
            Function<ShipKey, Optional<ShipCombatRecord>> combat,
            Function<ShipKey, Optional<EnvironmentReadout>> environment) {

        public Sources {
            Objects.requireNonNull(environment, "environment");
            Objects.requireNonNull(bridge, "bridge");
            Objects.requireNonNull(propulsion, "propulsion");
            Objects.requireNonNull(registry, "registry");
            Objects.requireNonNull(ledger, "ledger");
            Objects.requireNonNull(allocation, "allocation");
            Objects.requireNonNull(breaches, "breaches");
            Objects.requireNonNull(shields, "shields");
            Objects.requireNonNull(reactors, "reactors");
            Objects.requireNonNull(destroyedBlocks, "destroyedBlocks");
            Objects.requireNonNull(jamming, "jamming");
            Objects.requireNonNull(tractorHeld, "tractorHeld");
            Objects.requireNonNull(combat, "combat");
        }

        /**
         * The sources of a server with no combat status: every source before Issue #312.
         */
        public Sources(
                BridgeAlertSystem bridge,
                Function<ShipKey, Optional<PropulsionSolution>> propulsion,
                ComponentRegistry registry,
                Optional<ComponentConditionLedger> ledger,
                Function<ShipKey, Optional<PowerAllocationView>> allocation,
                BreachCells breaches,
                Function<ShipKey, Optional<ShieldPowerView>> shields,
                Function<ShipKey, Optional<ReactorThermalView>> reactors,
                Function<ShipKey, List<BlockCell>> destroyedBlocks,
                Function<ShipKey, InterferenceBand> jamming,
                Function<ShipKey, Optional<Double>> tractorHeld) {
            this(bridge, propulsion, registry, ledger, allocation, breaches, shields, reactors, destroyedBlocks,
                    jamming, tractorHeld, ship -> Optional.empty(), ship -> Optional.empty());
        }

        /**
         * These sources, reading each ship's combat status record as well (Issue #312).
         *
         * @param status each ship's record
         * @return the sources
         */
        public Sources withCombat(Function<ShipKey, Optional<ShipCombatRecord>> status) {
            return new Sources(bridge, propulsion, registry, ledger, allocation, breaches, shields, reactors,
                    destroyedBlocks, jamming, tractorHeld, status, environment);
        }

        /** These sources with the environmental engine's readouts (ADR-0180). */
        public Sources withEnvironment(Function<ShipKey, Optional<EnvironmentReadout>> readouts) {
            return new Sources(bridge, propulsion, registry, ledger, allocation, breaches, shields, reactors,
                    destroyedBlocks, jamming, tractorHeld, combat, readouts);
        }

        /**
         * The sources of a server with no tractor beams: every source before ADR-0072.
         */
        public Sources(
                BridgeAlertSystem bridge,
                Function<ShipKey, Optional<PropulsionSolution>> propulsion,
                ComponentRegistry registry,
                Optional<ComponentConditionLedger> ledger,
                Function<ShipKey, Optional<PowerAllocationView>> allocation,
                BreachCells breaches,
                Function<ShipKey, Optional<ShieldPowerView>> shields,
                Function<ShipKey, Optional<ReactorThermalView>> reactors,
                Function<ShipKey, List<BlockCell>> destroyedBlocks,
                Function<ShipKey, InterferenceBand> jamming) {
            this(bridge, propulsion, registry, ledger, allocation, breaches, shields, reactors, destroyedBlocks,
                    jamming, ship -> Optional.empty(), ship -> Optional.empty(), ship -> Optional.empty());
        }

        /**
         * Only what Issue #161's first condition reader had: the bridge alerts, the propulsion
         * solution, the weapon mounts and the jamming band. Every other input is empty.
         *
         * @param bridge Issue #19's derived bridge alerts
         * @param propulsion each ship's committed propulsion solution
         * @param registry the component registry
         * @param jamming the interference band against each ship's own suite
         * @return the sources
         */
        public static Sources minimal(
                BridgeAlertSystem bridge,
                Function<ShipKey, Optional<PropulsionSolution>> propulsion,
                ComponentRegistry registry,
                Function<ShipKey, InterferenceBand> jamming) {
            return new Sources(bridge, propulsion, registry, Optional.empty(), ship -> Optional.empty(),
                    BreachCells.NONE, ship -> Optional.empty(), ship -> Optional.empty(), ship -> List.of(), jamming);
        }
    }
}
