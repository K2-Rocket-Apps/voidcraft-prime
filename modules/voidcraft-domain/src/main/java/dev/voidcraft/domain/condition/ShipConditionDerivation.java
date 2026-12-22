package dev.voidcraft.domain.condition;

import dev.voidcraft.domain.alert.ShipAlertConditions;
import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.BridgeAlertView;
import dev.voidcraft.model.combat.LostEquipment;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.environment.EnvironmentReadout;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.condition.ShipCondition;
import dev.voidcraft.model.condition.SystemFamily;
import dev.voidcraft.model.condition.UnpoweredSystem;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.shield.ShieldPowerView;
import dev.voidcraft.model.shield.ShieldQuadrantStatus;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * ADR-0068's severity policy, as one pure function from committed state to a {@link ShipCondition}.
 *
 * <p>Every input is something another system already committed; nothing here reads a block, steps a
 * solver or walks a ship's components. The policy:
 *
 * <ul>
 *   <li><b>CRITICAL</b> — the ship has lost a whole capability: every generator, weapon, sensor
 *       array, shield emitter, life-support unit or thruster gone; almost nothing demanded is served
 *       (under {@value #CRITICAL_SUPPLY_PERMILLE}‰); the hull open to space (a durable breach cell) or
 *       venting; every raised shield face down; and every alert Issue #19 already calls critical.
 *   <li><b>WARNING</b> — part of a capability is lost: any component destroyed or inoperative, a
 *       destroyed block not yet rebuilt, supply under {@value #WARNING_SUPPLY_PERMILLE}‰, a raised
 *       face down or unfed, equipment isolated from every generator, coolant-path damage.
 *   <li><b>CAUTION</b> — something is impaired but working: a component below full health, a small
 *       power shortfall, a face under a quarter charge, equipment shed for supply rather than cut off.
 * </ul>
 *
 * <p>A ship with any destroyed component, destroyed block or durable breach is therefore never
 * {@code NOMINAL}, however much hull is left; and a ship returns to {@code NOMINAL} exactly when
 * every one of those inputs is clear again.
 */
public final class ShipConditionDerivation {

    /** Below this share of demand served, the ship has effectively no power. */
    public static final int CRITICAL_SUPPLY_PERMILLE = 100;

    /** Below this share of demand served, supply is short enough to be a warning. */
    public static final int WARNING_SUPPLY_PERMILLE = 750;

    /** Below this share of demand served, supply is short at all; above it rounding is not a fault. */
    public static final int CAUTION_SUPPLY_PERMILLE = 980;

    /** The most causes one kind contributes; a kind's book keeps 32 and counts the rest. */
    public static final int SUBJECTS_PER_KIND = 64;

    /**
     * ADR-0072 D10: a hull held by a tractor beam is a caution, and a warning once the beam holding it
     * hardest has passed half its strain limit — the point at which the hull is fighting it.
     */
    public static final double TRACTOR_HELD_WARNING_STRAIN = 0.5;

    private static final double FACE_DOWN_FRACTION = 0.01;
    private static final double FACE_LOW_FRACTION = 0.25;

    private ShipConditionDerivation() {
    }

    /**
     * Derives one ship's condition.
     *
     * @param inputs the committed state it is derived from
     * @return the condition
     */
    public static ShipCondition derive(Inputs inputs) {
        Objects.requireNonNull(inputs, "inputs");
        List<ShipAlertCondition> causes = new ArrayList<>(ShipAlertConditions.fromBridge(inputs.bridge()));
        inputs.propulsion().ifPresent(solution -> causes.addAll(ShipAlertConditions.fromPropulsion(solution)));
        families(inputs.families(), causes);
        List<UnpoweredSystem> unpowered = new ArrayList<>();
        int[] unpoweredTotal = {0};
        inputs.allocation().ifPresent(view -> power(view, inputs.components(), causes, unpowered, unpoweredTotal));
        limited(inputs.breachCells(), cell -> new ShipAlertCondition(ShipAlertKind.HULL_BREACH,
                Optional.of(ShipAlertSubject.cell(cell)), AlertLevel.CRITICAL), causes);
        if (inputs.breachCells().isEmpty() && inputs.breachCount() > 0) {
            causes.add(new ShipAlertCondition(ShipAlertKind.HULL_BREACH, Optional.empty(), AlertLevel.CRITICAL));
        }
        inputs.shields().ifPresent(view -> shields(view, causes));
        inputs.reactors().ifPresent(view -> coolant(view, causes));
        limited(inputs.destroyedBlocks(), cell -> new ShipAlertCondition(ShipAlertKind.HULL_DAMAGED,
                Optional.of(ShipAlertSubject.cell(cell)), AlertLevel.WARNING), causes);
        for (ComponentKey weapon : inputs.overheatedWeapons()) {
            causes.add(new ShipAlertCondition(ShipAlertKind.WEAPON_OVERHEATED,
                    Optional.of(ShipAlertSubject.component(weapon)), AlertLevel.WARNING));
        }
        // Never names the ship holding the beam: which hull that is, is a sensor answer (ADR-0031).
        inputs.tractorHeldStrain().ifPresent(strain -> causes.add(new ShipAlertCondition(
                ShipAlertKind.TRACTOR_HELD, Optional.empty(),
                strain >= TRACTOR_HELD_WARNING_STRAIN ? AlertLevel.WARNING : AlertLevel.CAUTION)));
        inputs.combat().ifPresent(record -> combat(record, causes));
        if (inputs.jamming() != InterferenceBand.NONE) {
            causes.add(new ShipAlertCondition(ShipAlertKind.JAMMING_DETECTED, Optional.empty(),
                    inputs.jamming() == InterferenceBand.LIGHT ? AlertLevel.CAUTION : AlertLevel.WARNING));
        }
        inputs.environment().ifPresent(readout -> environment(readout, causes));
        List<ShipAlertCondition> bounded = causes.size() > ShipCondition.MAX_CAUSES
                ? worstFirst(causes).subList(0, ShipCondition.MAX_CAUSES)
                : causes;
        return new ShipCondition(inputs.ship(), inputs.tick(), ShipCondition.levelOf(bounded), bounded, unpowered,
                unpoweredTotal[0] - unpowered.size());
    }

    /**
     * Issue #312: a mission-killed ship names each lost core component as a {@code MISSION_KILLED}
     * cause (none, when only power is lost), and a destroyed one is {@code SHIP_DESTROYED}. Both are
     * critical, and they are her own crew's: an enemy learns only the one bit a scan discloses.
     */
    private static void environment(EnvironmentReadout readout, List<ShipAlertCondition> out) {
        readout.heatSeverity().ifPresent(severity -> out.add(
                new ShipAlertCondition(ShipAlertKind.HULL_HEAT, Optional.empty(), level(severity))));
        readout.radiationSeverity().ifPresent(severity -> out.add(
                new ShipAlertCondition(ShipAlertKind.RADIATION_EXPOSURE, Optional.empty(), level(severity))));
        readout.flareSeverity().ifPresent(severity -> out.add(
                new ShipAlertCondition(ShipAlertKind.SOLAR_FLARE, Optional.empty(), level(severity))));
    }

    private static AlertLevel level(EnvironmentReadout.Severity severity) {
        return switch (severity) {
            case CAUTION -> AlertLevel.CAUTION;
            case WARNING -> AlertLevel.WARNING;
            case CRITICAL -> AlertLevel.CRITICAL;
        };
    }

    private static void combat(ShipCombatRecord record, List<ShipAlertCondition> out) {
        if (record.status() == ShipCombatStatus.DESTROYED) {
            out.add(new ShipAlertCondition(ShipAlertKind.SHIP_DESTROYED, Optional.empty(), AlertLevel.CRITICAL));
            return;
        }
        if (record.status() != ShipCombatStatus.MISSION_KILLED) {
            return;
        }
        int emitted = 0;
        for (LostEquipment lost : record.cause().equipment()) {
            if (emitted == SUBJECTS_PER_KIND) {
                break;
            }
            out.add(new ShipAlertCondition(ShipAlertKind.MISSION_KILLED,
                    Optional.of(ShipAlertSubject.component(lost.component())), AlertLevel.CRITICAL));
            emitted++;
        }
        if (emitted == 0) {
            out.add(new ShipAlertCondition(ShipAlertKind.MISSION_KILLED, Optional.empty(), AlertLevel.CRITICAL));
        }
    }

    private static void families(
            Map<SystemFamily, ComponentConditionLedger.FamilyCondition> families, List<ShipAlertCondition> out) {
        for (Map.Entry<SystemFamily, ComponentConditionLedger.FamilyCondition> entry : families.entrySet()) {
            SystemFamily family = entry.getKey();
            ComponentConditionLedger.FamilyCondition condition = entry.getValue();
            if (condition.impaired().isEmpty()) {
                continue;
            }
            AlertLevel level = condition.capabilityLost() ? AlertLevel.CRITICAL
                    : condition.lostCount() > 0 ? AlertLevel.WARNING : AlertLevel.CAUTION;
            int emitted = 0;
            for (ComponentConditionLedger.Impaired impaired : condition.impaired()) {
                if (emitted == SUBJECTS_PER_KIND) {
                    break;
                }
                ShipAlertKind kind = family.damageKind();
                AlertLevel each = level;
                if (family == SystemFamily.PROPULSION && !impaired.lost()) {
                    // A worn thruster still thrusts: it is owed a repair, not an "offline" alarm.
                    kind = ShipAlertKind.SYSTEMS_DAMAGED;
                    each = AlertLevel.CAUTION;
                }
                out.add(new ShipAlertCondition(kind, Optional.of(ShipAlertSubject.component(impaired.component())),
                        each));
                emitted++;
            }
        }
    }

    private static void power(
            PowerAllocationView view,
            Function<ComponentKey, Optional<ComponentRecord>> components,
            List<ShipAlertCondition> out,
            List<UnpoweredSystem> unpowered,
            int[] unpoweredTotal) {
        if (!view.solvable()) {
            return;
        }
        long demand = 0L;
        long served = 0L;
        TreeMap<Long, UnpoweredSystem> unfed = new TreeMap<>();
        for (Map.Entry<PowerNodeId, PowerConsumerShare> entry : view.consumers().entrySet()) {
            demand += entry.getValue().demand();
            served += entry.getValue().served();
            unfed(new ComponentKey(entry.getKey().value()), entry.getValue(), components, unfed);
        }
        for (Map.Entry<ComponentKey, PowerConsumerShare> entry : view.attached().entrySet()) {
            demand += entry.getValue().demand();
            served += entry.getValue().served();
            unfed(entry.getKey(), entry.getValue(), components, unfed);
        }
        if (demand > 0L) {
            long permille = served * 1_000L / demand;
            AlertLevel level = permille < CRITICAL_SUPPLY_PERMILLE ? AlertLevel.CRITICAL
                    : permille < WARNING_SUPPLY_PERMILLE ? AlertLevel.WARNING
                    : permille < CAUTION_SUPPLY_PERMILLE ? AlertLevel.CAUTION
                    : AlertLevel.NOMINAL;
            if (level != AlertLevel.NOMINAL) {
                out.add(new ShipAlertCondition(ShipAlertKind.POWER_SUPPLY_LOW, Optional.empty(), level));
            }
        }
        boolean cutOff = false;
        for (UnpoweredSystem system : unfed.values()) {
            cutOff |= system.reason() == PowerShedReason.ISOLATED || system.reason() == PowerShedReason.DEGRADED;
        }
        AlertLevel level = cutOff ? AlertLevel.WARNING : AlertLevel.CAUTION;
        int emitted = 0;
        for (UnpoweredSystem system : unfed.values()) {
            if (emitted < SUBJECTS_PER_KIND) {
                out.add(new ShipAlertCondition(ShipAlertKind.SYSTEMS_UNPOWERED,
                        Optional.of(ShipAlertSubject.component(system.component())), level));
                emitted++;
            }
            if (unpowered.size() < ShipCondition.MAX_UNPOWERED) {
                unpowered.add(system);
            }
        }
        unpoweredTotal[0] = unfed.size();
    }

    private static void unfed(
            ComponentKey key,
            PowerConsumerShare share,
            Function<ComponentKey, Optional<ComponentRecord>> components,
            TreeMap<Long, UnpoweredSystem> out) {
        if (share.reason() == PowerShedReason.NONE) {
            return;
        }
        Optional<ComponentRecord> record = components.apply(key);
        // Only intact equipment is "offline because of something else": a destroyed or inoperative
        // consumer is its own damage and is reported, and repaired, as such.
        if (record.isEmpty() || ComponentConditionLedger.lost(record.get().operatingState())) {
            return;
        }
        ComponentRecord found = record.get();
        out.put(key.value(), new UnpoweredSystem(key, found.typeId(), found.placement().cell(), share.reason()));
    }

    private static void shields(ShieldPowerView view, List<ShipAlertCondition> out) {
        int raised = 0;
        int down = 0;
        List<ShipAlertCondition> faces = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            Optional<ShieldQuadrantStatus> found = view.region(region);
            if (found.isEmpty()) {
                continue;
            }
            ShieldQuadrantStatus status = found.get();
            ShieldRegionState state = status.state();
            Optional<ShipAlertSubject> subject = Optional.of(ShipAlertSubject.region(region));
            if (state.collapsed()) {
                raised++;
                down++;
                out.add(new ShipAlertCondition(ShipAlertKind.SHIELDS_COLLAPSED, subject, AlertLevel.CRITICAL));
                continue;
            }
            if (!state.enabled() || state.capacity() <= 0.0) {
                continue;
            }
            raised++;
            boolean empty = state.charge() <= state.capacity() * FACE_DOWN_FRACTION;
            boolean unfed = status.demandWatts() > 0 && status.deliveredWatts() == 0
                    && status.worstShed() != PowerShedReason.NONE;
            if (empty) {
                down++;
            }
            if (empty || unfed) {
                faces.add(new ShipAlertCondition(ShipAlertKind.SHIELD_FAULT, subject, AlertLevel.WARNING));
            } else if (state.charge() < state.capacity() * FACE_LOW_FRACTION) {
                faces.add(new ShipAlertCondition(ShipAlertKind.SHIELD_FAULT, subject, AlertLevel.CAUTION));
            }
        }
        boolean allDown = raised > 0 && down == raised;
        for (ShipAlertCondition face : faces) {
            out.add(allDown ? new ShipAlertCondition(face.kind(), face.subject(), AlertLevel.CRITICAL) : face);
        }
    }

    private static void coolant(ReactorThermalView view, List<ShipAlertCondition> out) {
        List<ReactorStatus> reactors = new ArrayList<>(view.reactors().values());
        reactors.sort(Comparator.comparingLong(status -> status.node().value()));
        for (ReactorStatus status : reactors) {
            if (status.state().coolingDamagePermille() > 0) {
                out.add(new ShipAlertCondition(ShipAlertKind.COOLANT_LOW,
                        Optional.of(ShipAlertSubject.reactor(status.node())), AlertLevel.WARNING));
            }
        }
    }

    private static void limited(
            List<BlockCell> cells, Function<BlockCell, ShipAlertCondition> each, List<ShipAlertCondition> out) {
        int emitted = 0;
        for (BlockCell cell : cells) {
            if (emitted == SUBJECTS_PER_KIND) {
                return;
            }
            out.add(each.apply(cell));
            emitted++;
        }
    }

    private static List<ShipAlertCondition> worstFirst(List<ShipAlertCondition> causes) {
        List<ShipAlertCondition> sorted = new ArrayList<>(causes);
        sorted.sort(Comparator.comparing((ShipAlertCondition cause) -> cause.kind().clamp(cause.level())).reversed());
        return sorted;
    }

    /**
     * Everything a ship's condition is derived from, each already committed by its own system.
     *
     * @param ship the ship
     * @param tick the tick the inputs were read on
     * @param bridge Issue #19's derived bridge alerts (reactor heat and output, overloads, shield
     *     alarms, decompression, fires)
     * @param propulsion the committed propulsion solution, if the ship has been solved
     * @param families the ship's per-family component tallies
     * @param allocation the last solvable power allocation
     * @param components looks a component up by key, for naming unfed equipment
     * @param breachCells the first durable breach cells
     * @param breachCount how many durable breach cells the ship carries
     * @param shields the committed shield power view
     * @param reactors the committed reactor thermal view
     * @param destroyedBlocks the cells of destroyed blocks still owed a rebuild
     * @param overheatedWeapons weapon mounts at tripping heat
     * @param jamming the interference band against the ship's own suite
     * @param tractorHeldStrain the strain, as a fraction of its limit, of the tractor beam holding this
     *     hull hardest; empty when no beam holds it
     * @param combat the ship's combat status record (Issue #312), empty where none is derived
     */
    public record Inputs(
            ShipKey ship,
            long tick,
            BridgeAlertView bridge,
            Optional<PropulsionSolution> propulsion,
            Map<SystemFamily, ComponentConditionLedger.FamilyCondition> families,
            Optional<PowerAllocationView> allocation,
            Function<ComponentKey, Optional<ComponentRecord>> components,
            List<BlockCell> breachCells,
            int breachCount,
            Optional<ShieldPowerView> shields,
            Optional<ReactorThermalView> reactors,
            List<BlockCell> destroyedBlocks,
            List<ComponentKey> overheatedWeapons,
            InterferenceBand jamming,
            Optional<Double> tractorHeldStrain,
            Optional<ShipCombatRecord> combat,
            Optional<EnvironmentReadout> environment) {

        public Inputs {
            Objects.requireNonNull(environment, "environment");
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(bridge, "bridge");
            Objects.requireNonNull(propulsion, "propulsion");
            families = Map.copyOf(Objects.requireNonNull(families, "families"));
            Objects.requireNonNull(allocation, "allocation");
            Objects.requireNonNull(components, "components");
            breachCells = List.copyOf(Objects.requireNonNull(breachCells, "breachCells"));
            Objects.requireNonNull(shields, "shields");
            Objects.requireNonNull(reactors, "reactors");
            destroyedBlocks = List.copyOf(Objects.requireNonNull(destroyedBlocks, "destroyedBlocks"));
            overheatedWeapons = List.copyOf(Objects.requireNonNull(overheatedWeapons, "overheatedWeapons"));
            Objects.requireNonNull(jamming, "jamming");
            Objects.requireNonNull(tractorHeldStrain, "tractorHeldStrain");
            Objects.requireNonNull(combat, "combat");
            if (breachCount < breachCells.size()) {
                throw new IllegalArgumentException("breach count must cover the listed cells");
            }
        }

        /** The inputs of a ship with no environmental sample: every input before ADR-0180. */
        public Inputs(
                ShipKey ship,
                long tick,
                BridgeAlertView bridge,
                Optional<PropulsionSolution> propulsion,
                Map<SystemFamily, ComponentConditionLedger.FamilyCondition> families,
                Optional<PowerAllocationView> allocation,
                Function<ComponentKey, Optional<ComponentRecord>> components,
                List<BlockCell> breachCells,
                int breachCount,
                Optional<ShieldPowerView> shields,
                Optional<ReactorThermalView> reactors,
                List<BlockCell> destroyedBlocks,
                List<ComponentKey> overheatedWeapons,
                InterferenceBand jamming,
                Optional<Double> tractorHeldStrain,
                Optional<ShipCombatRecord> combat) {
            this(ship, tick, bridge, propulsion, families, allocation, components, breachCells, breachCount, shields,
                    reactors, destroyedBlocks, overheatedWeapons, jamming, tractorHeldStrain, combat,
                    Optional.empty());
        }

        /** These inputs with the ship's environmental readout. */
        public Inputs withEnvironment(Optional<EnvironmentReadout> readout) {
            return new Inputs(ship, tick, bridge, propulsion, families, allocation, components, breachCells,
                    breachCount, shields, reactors, destroyedBlocks, overheatedWeapons, jamming, tractorHeldStrain,
                    combat, readout);
        }

        /**
         * The inputs of a ship with no combat status derived: every input before Issue #312.
         */
        public Inputs(
                ShipKey ship,
                long tick,
                BridgeAlertView bridge,
                Optional<PropulsionSolution> propulsion,
                Map<SystemFamily, ComponentConditionLedger.FamilyCondition> families,
                Optional<PowerAllocationView> allocation,
                Function<ComponentKey, Optional<ComponentRecord>> components,
                List<BlockCell> breachCells,
                int breachCount,
                Optional<ShieldPowerView> shields,
                Optional<ReactorThermalView> reactors,
                List<BlockCell> destroyedBlocks,
                List<ComponentKey> overheatedWeapons,
                InterferenceBand jamming,
                Optional<Double> tractorHeldStrain) {
            this(ship, tick, bridge, propulsion, families, allocation, components, breachCells, breachCount, shields,
                    reactors, destroyedBlocks, overheatedWeapons, jamming, tractorHeldStrain, Optional.empty());
        }

        /**
         * The inputs of a ship no tractor beam holds: every input before ADR-0072.
         */
        public Inputs(
                ShipKey ship,
                long tick,
                BridgeAlertView bridge,
                Optional<PropulsionSolution> propulsion,
                Map<SystemFamily, ComponentConditionLedger.FamilyCondition> families,
                Optional<PowerAllocationView> allocation,
                Function<ComponentKey, Optional<ComponentRecord>> components,
                List<BlockCell> breachCells,
                int breachCount,
                Optional<ShieldPowerView> shields,
                Optional<ReactorThermalView> reactors,
                List<BlockCell> destroyedBlocks,
                List<ComponentKey> overheatedWeapons,
                InterferenceBand jamming) {
            this(ship, tick, bridge, propulsion, families, allocation, components, breachCells, breachCount, shields,
                    reactors, destroyedBlocks, overheatedWeapons, jamming, Optional.empty());
        }

        /**
         * A ship about which nothing but its key is known: every input empty.
         *
         * @param ship the ship
         * @param tick the tick
         * @return the inputs
         */
        public static Inputs empty(ShipKey ship, long tick) {
            return new Inputs(ship, tick, BridgeAlertView.nominal(), Optional.empty(), Map.of(), Optional.empty(),
                    key -> Optional.empty(), List.of(), 0, Optional.empty(), Optional.empty(), List.of(), List.of(),
                    InterferenceBand.NONE);
        }
    }
}
