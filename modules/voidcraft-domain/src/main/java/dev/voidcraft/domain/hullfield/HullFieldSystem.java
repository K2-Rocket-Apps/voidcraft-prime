package dev.voidcraft.domain.hullfield;

import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.domain.sensor.StealthSignature;
import dev.voidcraft.domain.shield.ShieldRaiseGate;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.domain.tractor.TractorResistancePort;
import dev.voidcraft.domain.weapon.FireGate;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.OpenCells;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.hullfield.BreachFieldMath;
import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.BreachSealPlan;
import dev.voidcraft.model.hullfield.CloakTuning;
import dev.voidcraft.model.hullfield.HullFieldEvent;
import dev.voidcraft.model.hullfield.HullFieldFaultCode;
import dev.voidcraft.model.hullfield.HullFieldHeatMath;
import dev.voidcraft.model.hullfield.HullFieldPresentation;
import dev.voidcraft.model.hullfield.HullFieldReport;
import dev.voidcraft.model.hullfield.HullFieldSnapshot;
import dev.voidcraft.model.hullfield.HullFieldTuning;
import dev.voidcraft.model.hullfield.PolarizationMath;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.hullfield.StealthMath;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.hullfield.TractorResistanceMath;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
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
import java.util.OptionalDouble;
import java.util.Set;

/**
 * Hull polarization, emergency breach fields, camouflage and the full cloak (Issue #548, ADR-0148): one server-side
 * system per server, holding every ship's hull field state.
 *
 * <p><b>Where it runs in the tick.</b> P3 {@link #declareDemand} reserves each emitter's and device's watts on the
 * power allocator; P6 {@link #step} reads what P5 served and advances charge, heat, field timers and the stealth
 * field; P7 the damage engine plans a hit's hull field share with {@link #planImpact} after the shield's; P8 it
 * applies, rolls back or publishes that share inside its own transaction, this system learns of destroyed hull as
 * a {@link DamageCommitObserver}, and {@link #commit} turns holes into breach fields and writes field blocks through
 * the Ship API within a per-tick budget.
 *
 * <p><b>Ownership of field blocks.</b> The breach field ledger here is the only owner of every
 * {@code voidcraft:breach_field} block. {@link #ownerOf} is what a field block's own scheduled tick asks; a block the
 * ledger does not hold is removed. Nothing here ever places a field into a cell that is not empty, or removes a block
 * that is not a field.
 */
@CalledOn(ThreadRole.GAME)
public final class HullFieldSystem
        implements ShipLifecycleListener, ShipStructureListener, DamageCommitObserver, FireGate, ShieldRaiseGate,
                TractorResistancePort, StealthSignature {

    /** How fast polarization spreads over the hull from an emitter: 12 blocks a second. */
    public static final double SPREAD_BLOCKS_PER_TICK = 0.6;

    /** Field blocks written a tick, across every ship. */
    public static final int BLOCK_OPS_PER_TICK = 32;

    /** Ticks an emitter may go unserved before its sections fail. */
    public static final int EMITTER_UNPOWERED_GRACE_TICKS = 20;

    /** Ticks a device may go unserved before the stealth field drops. */
    public static final int DEVICE_UNPOWERED_GRACE_TICKS = 20;

    /** Share of a failing section's charge it loses a tick. */
    public static final double FAILING_DECAY = 0.05;

    /** Charge restored faster while polarization first spreads over a section. */
    public static final double SPREAD_PRIMING = 4.0;

    /** Ticks a breach field must go unstruck before it regains integrity. */
    public static final int FIELD_REGEN_DELAY_TICKS = 60;

    /** Share of its full integrity a resting field regains a tick. */
    public static final double FIELD_REGEN_SHARE = 0.005;

    /** The most events held for replication between drains. */
    public static final int MAX_PENDING_EVENTS = 256;

    /** How many warnings a ship keeps for its console. */
    public static final int MAX_WARNINGS = 8;

    /** The power level a ship starts at: 3 of 4, so level 4 is an overcharge the crew choose. */
    public static final int DEFAULT_POWER_LEVEL = 3;

    /** Heat an emitter gains a tick while overcharged (power level 4) and restoring charge. */
    public static final int OVERCHARGE_HEAT_PER_TICK = 3;

    /**
     * Energy a section absorbs for each point of heat it puts into the emitters covering it, for the original
     * three classes ({@code HullFieldTuning.impactHeatDivisor}; ADR-0174 raises it above capital).
     */
    public static final int IMPACT_ENERGY_PER_HEAT = 20;

    /** Device load, in thousandths of its rating, above which a cloaking device heats. */
    public static final int DEVICE_HEAT_LOAD_PERMILLE = 400;

    /** Device load above {@link #DEVICE_HEAT_LOAD_PERMILLE}, in thousandths, for each point of heat a tick. */
    public static final int DEVICE_HEAT_LOAD_STEP = 200;

    /** How far an impact may be from an exterior cell and still be on it. */
    public static final int IMPACT_REACH_BLOCKS = 2;

    /**
     * The most emitters one hull's coverage is coordinated over: each takes one bit of a cell's coverage mask. An
     * emitter fitted beyond these covers nothing, and is presented to clients as offline so none draws it covering
     * (Issue #600).
     */
    public static final int MAX_COVERING_EMITTERS = 63;

    private static final int[][] FACES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1},
    };

    /** Reserves and reads one component's watts. */
    public interface PowerPort {

        /**
         * Reserves same-tick demand on a load.
         *
         * @param ship the incarnation
         * @param component the load
         * @param watts the demand
         */
        void reserve(ShipHandle ship, ComponentKey component, int watts);

        /**
         * @param ship the ship
         * @param component the load
         * @return the watts the last solve served it, empty when it was not a load in that solve
         */
        OptionalDouble served(ShipKey ship, ComponentKey component);
    }

    /** Raises, lowers and reads a ship's shields. */
    public interface ShieldPort {

        /**
         * @param ship the ship
         * @return true while any region is raised
         */
        boolean raised(ShipKey ship);

        /**
         * Asks every region to stand down.
         *
         * @param ship the incarnation
         */
        void lower(ShipHandle ship);

        /**
         * Asks every region to rise.
         *
         * @param ship the incarnation
         */
        void raise(ShipHandle ship);
    }

    /** What else this system reads, each a narrow port so tests can supply it. */
    public record Ports(
            ShipDirectory directory,
            ShipBlockPort blocks,
            ComponentRegistry components,
            ExteriorShellService shells,
            PowerPort power,
            java.util.function.ToDoubleFunction<ShipKey> shieldsPip,
            ShieldPort shields,
            java.util.function.ToDoubleFunction<ShipKey> thrustNewtons,
            java.util.function.Function<ShipKey, List<BlockCell>> durableBreaches) {

        public Ports {
            Objects.requireNonNull(directory, "directory");
            Objects.requireNonNull(blocks, "blocks");
            Objects.requireNonNull(components, "components");
            Objects.requireNonNull(shells, "shells");
            Objects.requireNonNull(power, "power");
            Objects.requireNonNull(shieldsPip, "shieldsPip");
            Objects.requireNonNull(shields, "shields");
            Objects.requireNonNull(thrustNewtons, "thrustNewtons");
            Objects.requireNonNull(durableBreaches, "durableBreaches");
        }
    }

    /** What the field system wants done to one field cell. */
    enum FieldOp {
        PLACE_FORMING, SET_STABLE, SET_UNSTABLE, REMOVE
    }

    static final class Section {
        double charge;
        int capacity;
        double regen;
        SectionState state = SectionState.OFF;
        long lastHitTick = Long.MIN_VALUE / 4;
        long spreadUntil;
        int spreadTicks;
        int covered;
        int exterior;
    }

    static final class Emitter {
        final ComponentKey key;
        final BlockCell cell;
        final HullFieldTuning tuning;
        int heat;
        int extraHeat;
        boolean tripped;
        boolean operational;
        int demand;
        int containmentDemand;
        double served;
        double polarizationServed;
        double containmentServed = 1.0;
        int unpoweredTicks;
        long activationTick = -1;
        int slot = -1;
        int coveredCells;
        final EnumMap<ShieldRegion, Integer> sectionCells = new EnumMap<>(ShieldRegion.class);
        Set<BlockCell> covered = Set.of();

        Emitter(ComponentKey key, BlockCell cell, HullFieldTuning tuning) {
            this.key = key;
            this.cell = cell;
            this.tuning = tuning;
        }

        boolean online() {
            return operational && !tripped && unpoweredTicks < EMITTER_UNPOWERED_GRACE_TICKS;
        }
    }

    static final class Device {
        final ComponentKey key;
        final BlockCell cell;
        final CloakTuning tuning;
        int heat;
        boolean tripped;
        boolean operational;
        int demand;
        double served;

        Device(ComponentKey key, BlockCell cell, CloakTuning tuning) {
            this.key = key;
            this.cell = cell;
            this.tuning = tuning;
        }

        boolean online() {
            return operational && !tripped;
        }
    }

    static final class Cluster {
        final int id;
        long nonce;
        /** Its cells, the seal's first. */
        final List<BlockCell> cells;
        /**
         * How many of {@link #cells} hold the air in ({@link BreachSealPlan#seal()}); the rest patch the hole after
         * them. Not stored: a field restored from disk forms over all its cells at once, as before.
         */
        int seal;
        ComponentKey emitter;
        BlockCell emitterCell;
        BlockCell arrival;
        Map<BlockCell, Integer> delays = Map.of();
        BreachFieldPhase phase = BreachFieldPhase.FORMING;
        int integrity;
        int maxIntegrity;
        long formStart;
        int formTicks;
        int projectionTicks;
        long recoverAt;
        /** Taken down by an operator's {@code fields clear}: never re-formed, first to be evicted. */
        boolean cleared;
        int unpoweredTicks;
        long lastHit = Long.MIN_VALUE / 4;
        double regenCarry;
        String fault = "";

        Cluster(int id, List<BlockCell> cells) {
            this.id = id;
            this.cells = new ArrayList<>(cells);
        }
    }

    static final class Ship {
        ShipHandle handle;
        boolean polarize;
        int level = DEFAULT_POWER_LEVEL;
        final EnumMap<ShieldRegion, Section> sections = new EnumMap<>(ShieldRegion.class);
        final LinkedHashMap<ComponentKey, Emitter> emitters = new LinkedHashMap<>();
        final LinkedHashMap<ComponentKey, Device> devices = new LinkedHashMap<>();
        long coverageShell = -1;
        String coverageEmitters = "";
        final HashMap<BlockCell, Long> coverMask = new HashMap<>();
        final EnumMap<ShieldRegion, Map<Long, Integer>> maskCounts = new EnumMap<>(ShieldRegion.class);
        StealthMode mode = StealthMode.OFF;
        StealthPhase phase = StealthPhase.OFF;
        long phaseStart;
        int phaseTicks;
        int load;
        int stability = 1000;
        int unstableTicks;
        int concealment;
        int exposureLeft;
        int distortionLeft;
        int recentFireLeft;
        boolean raiseShieldsAfter;
        boolean shieldsWereUp;
        int deviceUnpoweredTicks;
        boolean loweredShields;
        String stealthFault = "";
        final LinkedHashMap<Integer, Cluster> clusters = new LinkedHashMap<>();
        final HashMap<BlockCell, Integer> owner = new HashMap<>();
        int nextCluster = 1;
        final LinkedHashMap<BlockCell, FieldOp> ops = new LinkedHashMap<>();
        final List<List<BlockCell>> holes = new ArrayList<>();
        /** Exterior holes inside coverage no field could take yet (no shell, no emitter, at the limit, too hot). */
        final LinkedHashSet<BlockCell> unsealed = new LinkedHashSet<>();
        /** Cells the ledger owns where a block stands that lets air past: no field's block is in them until it goes. */
        final Set<BlockCell> heldOpen = new HashSet<>();
        /** How often each queued block write has failed, so a write that never lands is given up on. */
        final HashMap<BlockCell, Integer> opAttempts = new HashMap<>();
        boolean validated = true;
        boolean recoverFromBreaches;
        long revision;
        boolean dirty;
        long version;
        final Deque<String> warnings = new ArrayDeque<>();

        Ship(ShipHandle handle) {
            this.handle = handle;
            for (ShieldRegion region : ShieldRegion.values()) {
                sections.put(region, new Section());
                maskCounts.put(region, new HashMap<>());
            }
        }
    }

    /** One applied hull field share, reversible until the damage engine publishes it. */
    public static final class ImpactTransaction {
        private final PlannedFieldImpact planned;
        private final double previous;
        private final long previousRevision;
        private boolean active = true;

        ImpactTransaction(PlannedFieldImpact planned, double previous, long previousRevision) {
            this.planned = planned;
            this.previous = previous;
            this.previousRevision = previousRevision;
        }

        /** @return what was planned */
        public PlannedFieldImpact planned() {
            return planned;
        }
    }

    private final Ports ports;
    /** The most fields one ship's file stores (HullFieldFileCodec.MAX_FIELDS), and so the most its ledger keeps. */
    static final int MAX_STORED_FIELDS = 64;
    /** How often holes no field could take are tried again, in ticks. */
    static final int UNSEALED_RETRY_TICKS = 20;
    /** How many such cells one retry samples. */
    static final int UNSEALED_RETRY_CELLS = 256;
    /** The most such cells one ship remembers. */
    static final int MAX_UNSEALED = 4_096;
    /** How often one field block write may fail before it is given up on. */
    static final int MAX_OP_ATTEMPTS = 40;

    private final Map<ShipKey, Ship> ships = new LinkedHashMap<>();
    private java.util.function.Predicate<ShipKey> stealthForbidden = ship -> false;
    private java.util.function.BiFunction<ShipKey, StealthMode, Optional<HullFieldFaultCode>> stealthRefused =
            (ship, mode) -> Optional.empty();
    private final Map<ShipKey, Presented> presented = new HashMap<>();
    private final Map<ShipKey, HullFieldSnapshot> pendingInstall = new LinkedHashMap<>();
    private final Set<ShipKey> retired = new LinkedHashSet<>();
    private final List<HullFieldEvent> events = new ArrayList<>();
    private long now;
    private long nextNonce = 1L;
    private long nextPlan = 7_480_000_000L;
    private long opsWritten;
    private long orphansRemoved;

    /**
     * @param ports what this system reads and writes through
     */
    public HullFieldSystem(Ports ports) {
        this.ports = Objects.requireNonNull(ports, "ports");
    }

    // ------------------------------------------------------------------ crew commands

    /**
     * Switches polarization on or off.
     *
     * @param ship the incarnation
     * @param on whether to energise the hull
     * @param tick this tick
     * @return the applied state, or a named fault
     */
    public Result<Boolean> setPolarization(ShipHandle ship, boolean on, TickStamp tick) {
        Ship state = live(ship, tick);
        if (state == null) {
            return Result.refused(HullFieldFaultCode.SHIP_UNKNOWN);
        }
        refreshComponents(state);
        if (on && state.emitters.values().stream().noneMatch(e -> e.operational)) {
            return Result.refused(HullFieldFaultCode.NO_EMITTER);
        }
        if (state.polarize != on) {
            state.polarize = on;
            if (on) {
                for (Emitter emitter : state.emitters.values()) {
                    emitter.activationTick = tick.tick();
                }
                for (Section section : state.sections.values()) {
                    section.spreadUntil = tick.tick() + section.spreadTicks;
                    section.charge = 0.0;
                }
            } else {
                for (Emitter emitter : state.emitters.values()) {
                    emitter.activationTick = -1;
                }
            }
            touch(state);
        }
        return Result.of(on);
    }

    /**
     * Sets the polarization power level.
     *
     * @param ship the incarnation
     * @param level 1 to 4
     * @param tick this tick
     * @return the applied level, or a named fault
     */
    public Result<Integer> setPowerLevel(ShipHandle ship, int level, TickStamp tick) {
        Ship state = live(ship, tick);
        if (state == null) {
            return Result.refused(HullFieldFaultCode.SHIP_UNKNOWN);
        }
        if (level < PolarizationMath.MIN_POWER_LEVEL || level > PolarizationMath.MAX_POWER_LEVEL) {
            return Result.refused(HullFieldFaultCode.INVALID_VALUE);
        }
        if (state.level != level) {
            state.level = level;
            touch(state);
        }
        return Result.of(level);
    }

    /**
     * Asks for a stealth mode, or for none.
     *
     * @param ship the incarnation
     * @param mode the mode, {@link StealthMode#OFF} to drop the field
     * @param tick this tick
     * @return the requested mode, or a named fault
     */
    /**
     * Names the ships that may not camouflage or cloak (the owner's ruling: a Fleet Battle allows neither; survival
     * allows both). A ship that becomes one while stealthed drops her field. Composition-root wiring, before the first
     * tick.
     *
     * @param rule whether a ship is forbidden stealth now
     */
    public void forbidStealthWhere(java.util.function.Predicate<ShipKey> rule) {
        this.stealthForbidden = Objects.requireNonNull(rule, "rule");
    }

    /**
     * Refuses a request to raise a stealth field, by name, where another system forbids it now (Issue #43, the owner's
     * ruling: a ship in warp may not raise her cloak). Unlike {@link #forbidStealthWhere}, a field already up is left
     * alone. Composition-root wiring, before the first tick.
     *
     * @param rule the fault a ship's request for a mode is refused with now, or empty to allow it
     */
    public void refuseStealthWhere(
            java.util.function.BiFunction<ShipKey, StealthMode, Optional<HullFieldFaultCode>> rule) {
        this.stealthRefused = Objects.requireNonNull(rule, "rule");
    }

    public Result<StealthMode> setStealth(ShipHandle ship, StealthMode mode, TickStamp tick) {
        Objects.requireNonNull(mode, "mode");
        Ship state = live(ship, tick);
        if (state == null) {
            return Result.refused(HullFieldFaultCode.SHIP_UNKNOWN);
        }
        refreshComponents(state);
        if (mode == StealthMode.OFF) {
            if (state.phase == StealthPhase.SHIELDS_DROPPING) {
                state.mode = StealthMode.OFF;
                enterPhase(state, StealthPhase.OFF, 0, tick.tick());
                touch(state);
            } else if (state.phase == StealthPhase.ENGAGING || state.phase == StealthPhase.ACTIVE) {
                disengage(state, "", tick.tick());
            }
            return Result.of(StealthMode.OFF);
        }
        if (stealthForbidden.test(state.handle.ship())) {
            // A Fleet Battle allows neither camouflage nor the cloak; anywhere else (survival) both are allowed.
            return refuseStealth(state, HullFieldFaultCode.MATCH_FORBIDS);
        }
        Optional<HullFieldFaultCode> refused = stealthRefused.apply(state.handle.ship(), mode);
        if (refused.isPresent()) {
            return refuseStealth(state, refused.get());
        }
        if (state.phase == StealthPhase.RECOVERY || state.phase == StealthPhase.DISENGAGING) {
            return refuseStealth(state, HullFieldFaultCode.IN_RECOVERY);
        }
        if (state.phase != StealthPhase.OFF) {
            if (state.mode == mode) {
                return Result.of(mode);
            }
            return refuseStealth(state, HullFieldFaultCode.MODE_EXCLUSIVE);
        }
        List<Device> working = state.devices.values().stream().filter(Device::online).toList();
        if (working.isEmpty()) {
            boolean anyTripped = state.devices.values().stream().anyMatch(d -> d.operational && d.tripped);
            return refuseStealth(state, anyTripped ? HullFieldFaultCode.OVERHEATED : HullFieldFaultCode.NO_DEVICE);
        }
        state.mode = mode;
        state.shieldsWereUp = ports.shields().raised(ship.ship());
        state.raiseShieldsAfter = state.shieldsWereUp;
        state.loweredShields = false;
        state.stealthFault = "";
        state.unstableTicks = 0;
        state.deviceUnpoweredTicks = 0;
        enterPhase(state, StealthPhase.SHIELDS_DROPPING, 0, tick.tick());
        touch(state);
        return Result.of(mode);
    }

    private Result<StealthMode> refuseStealth(Ship state, HullFieldFaultCode code) {
        warn(state, "stealth refused: " + code);
        return Result.refused(code);
    }

    // ------------------------------------------------------------------ P3

    /**
     * Reserves this tick's watts for every emitter and device on one ship (P3, before the power solve).
     *
     * @param ship the incarnation
     * @param tick this tick
     */
    public void declareDemand(ShipHandle ship, TickStamp tick) {
        Ship state = live(ship, tick);
        if (state == null) {
            return;
        }
        refreshComponents(state);
        if (state.emitters.isEmpty() && state.devices.isEmpty() && state.clusters.isEmpty()) {
            return;
        }
        ports.shells().demand(ship.ship(), tick);
        double modeFactor = StealthMath.polarizationFactor(state.mode, state.phase);
        Map<ComponentKey, int[]> fieldLoads = new HashMap<>();
        for (Cluster cluster : state.clusters.values()) {
            if (cluster.emitter == null || !cluster.phase.hasBlocks()) {
                continue;
            }
            int[] load = fieldLoads.computeIfAbsent(cluster.emitter, k -> new int[2]);
            if (cluster.phase == BreachFieldPhase.FORMING) {
                load[0]++;
            } else {
                load[1]++;
            }
        }
        for (Emitter emitter : state.emitters.values()) {
            int watts = 0;
            int containment = 0;
            if (emitter.operational && !emitter.tripped) {
                boolean energised = state.polarize && modeFactor > 0.0 && emitter.coveredCells > 0;
                watts = PolarizationMath.polarizationWatts(emitter.tuning, energised, restoring(state, emitter),
                        state.level);
                int[] load = fieldLoads.get(emitter.key);
                if (load != null) {
                    containment = BreachFieldMath.containmentWatts(emitter.tuning, load[0], load[1]);
                    watts += containment;
                }
            }
            emitter.demand = watts;
            emitter.containmentDemand = containment;
            if (watts > 0) {
                ports.power().reserve(ship, emitter.key, watts);
            }
        }
        for (Device device : state.devices.values()) {
            int watts = device.online() && state.phase.drawsPower() ? device.tuning.drawWatts(state.mode) : 0;
            device.demand = watts;
            if (watts > 0) {
                ports.power().reserve(ship, device.key, watts);
            }
        }
    }

    private boolean restoring(Ship state, Emitter emitter) {
        for (Map.Entry<ShieldRegion, Integer> entry : emitter.sectionCells.entrySet()) {
            if (entry.getValue() == 0) {
                continue;
            }
            Section section = state.sections.get(entry.getKey());
            if (section.charge + 0.5 < section.capacity
                    && PolarizationMath.regenWindow(now - section.lastHitTick, emitter.tuning) > 0.0) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ P6

    /**
     * Advances one ship's hull fields against what the power solve served (P6).
     *
     * @param ship the incarnation
     * @param tick this tick
     */
    public void step(ShipHandle ship, TickStamp tick) {
        Ship state = live(ship, tick);
        if (state == null) {
            return;
        }
        refreshComponents(state);
        servedAndHeat(state);
        rebuildCoverage(state);
        stepSections(state);
        stepStealth(state);
        stepClusters(state);
        if (state.exposureLeft > 0) {
            state.exposureLeft--;
        }
        if (state.distortionLeft > 0) {
            state.distortionLeft--;
        }
        if (state.recentFireLeft > 0) {
            state.recentFireLeft--;
        }
    }

    private void servedAndHeat(Ship state) {
        for (Emitter emitter : state.emitters.values()) {
            double served = 0.0;
            if (emitter.demand > 0) {
                OptionalDouble watts = ports.power().served(state.handle.ship(), emitter.key);
                double servedWatts = watts.isPresent() ? Math.max(0.0, watts.getAsDouble()) : 0.0;
                served = Math.min(1.0, servedWatts / emitter.demand);
                // Containment is served first (ADR-0148 D7): holding a hole shut outranks topping up the plating.
                double containmentWatts = Math.min(servedWatts, emitter.containmentDemand);
                emitter.containmentServed = emitter.containmentDemand <= 0 ? 1.0
                        : containmentWatts / emitter.containmentDemand;
                int polarizationDemand = emitter.demand - emitter.containmentDemand;
                emitter.polarizationServed = polarizationDemand <= 0 ? 0.0
                        : Math.min(1.0, (servedWatts - containmentWatts) / polarizationDemand);
                emitter.unpoweredTicks = polarizationDemand > 0 && emitter.polarizationServed < 0.5
                        ? emitter.unpoweredTicks + 1 : 0;
            } else {
                emitter.unpoweredTicks = 0;
                emitter.containmentServed = 1.0;
                emitter.polarizationServed = 0.0;
            }
            emitter.served = served;
            int fullDraw = emitter.tuning.holdWatts() + emitter.tuning.regenWatts()
                    + 3 * emitter.tuning.containmentWatts();
            double drawn = emitter.demand <= 0 ? 0.0 : served * emitter.demand / fullDraw;
            boolean wasOnline = emitter.online();
            if (state.level >= PolarizationMath.MAX_POWER_LEVEL
                    && emitter.demand - emitter.containmentDemand > emitter.tuning.holdWatts()) {
                emitter.extraHeat += OVERCHARGE_HEAT_PER_TICK;
            }
            emitter.heat = HullFieldHeatMath.step(emitter.heat, drawn, emitter.extraHeat, emitter.tuning.heat());
            emitter.extraHeat = 0;
            boolean wasTripped = emitter.tripped;
            emitter.tripped = HullFieldHeatMath.tripped(emitter.heat, emitter.tripped, emitter.tuning.heat());
            if (!wasTripped && emitter.tripped) {
                warn(state, "emitter at " + emitter.cell + " tripped on heat");
            }
            if (wasOnline && !emitter.online() && (state.polarize || hasFields(state, emitter.key))) {
                event(new HullFieldEvent.EmitterFailure(state.handle.ship(), emitter.cell));
            }
            if (!wasOnline && emitter.online() && state.polarize) {
                emitter.activationTick = now;
            }
        }
        for (Device device : state.devices.values()) {
            double served = 0.0;
            if (device.demand > 0) {
                OptionalDouble watts = ports.power().served(state.handle.ship(), device.key);
                served = watts.isPresent() ? Math.min(1.0, watts.getAsDouble() / device.demand) : 0.0;
            }
            device.served = served;
            double drawn = device.demand <= 0 ? 0.0 : served * device.demand / device.tuning.cloakWatts();
            int loadHeat = device.demand > 0 && state.load > DEVICE_HEAT_LOAD_PERMILLE
                    ? (state.load - DEVICE_HEAT_LOAD_PERMILLE) / DEVICE_HEAT_LOAD_STEP : 0;
            device.heat = HullFieldHeatMath.step(device.heat, drawn, loadHeat, device.tuning.heat());
            device.tripped = HullFieldHeatMath.tripped(device.heat, device.tripped, device.tuning.heat());
        }
    }

    private static boolean hasFields(Ship state, ComponentKey emitter) {
        for (Cluster cluster : state.clusters.values()) {
            if (emitter.equals(cluster.emitter) && cluster.phase.hasBlocks()) {
                return true;
            }
        }
        return false;
    }

    private void rebuildCoverage(Ship state) {
        Optional<ExteriorShell> shell = ports.shells().shell(state.handle.ship());
        StringBuilder signature = new StringBuilder();
        for (Emitter emitter : state.emitters.values()) {
            signature.append(emitter.key).append('@').append(emitter.cell).append(emitter.operational ? '+' : '-')
                    .append(';');
        }
        long generation = shell.map(ExteriorShell::generation).orElse(-1L);
        if (generation == state.coverageShell && signature.toString().equals(state.coverageEmitters)) {
            return;
        }
        state.coverageShell = generation;
        state.coverageEmitters = signature.toString();
        state.coverMask.clear();
        for (Map<Long, Integer> counts : state.maskCounts.values()) {
            counts.clear();
        }
        for (Section section : state.sections.values()) {
            section.exterior = 0;
            section.spreadTicks = 0;
        }
        int slot = 0;
        for (Emitter emitter : state.emitters.values()) {
            emitter.slot = slot < MAX_COVERING_EMITTERS ? slot++ : -1;
            emitter.covered = Set.of();
            emitter.coveredCells = 0;
            emitter.sectionCells.clear();
        }
        if (shell.isEmpty()) {
            return;
        }
        ExteriorShell exterior = shell.orElseThrow();
        for (Map.Entry<ShieldRegion, Integer> entry : exterior.sectionCounts().entrySet()) {
            state.sections.get(entry.getKey()).exterior = entry.getValue();
        }
        for (Emitter emitter : state.emitters.values()) {
            if (!emitter.operational || emitter.slot < 0) {
                continue;
            }
            List<BlockCell> reach = exterior.within(emitter.cell, emitter.tuning.coverageRadiusBlocks());
            emitter.covered = new HashSet<>(reach);
            emitter.coveredCells = reach.size();
            long bit = 1L << emitter.slot;
            for (BlockCell cell : reach) {
                state.coverMask.merge(cell, bit, (a, b) -> a | b);
                ShieldRegion region = exterior.sectionOf(cell);
                emitter.sectionCells.merge(region, 1, Integer::sum);
                Section section = state.sections.get(region);
                int ticks = (int) Math.ceil(distance(emitter.cell, cell) / SPREAD_BLOCKS_PER_TICK);
                section.spreadTicks = Math.max(section.spreadTicks, Math.min(200, ticks));
            }
        }
        for (Map.Entry<BlockCell, Long> entry : state.coverMask.entrySet()) {
            ShieldRegion region = exterior.sectionOf(entry.getKey());
            state.maskCounts.get(region).merge(entry.getValue(), 1, Integer::sum);
        }
    }

    private void stepSections(Ship state) {
        long active = 0L;
        HullFieldTuning best = null;
        for (Emitter emitter : state.emitters.values()) {
            if (emitter.online() && emitter.slot >= 0) {
                active |= 1L << emitter.slot;
            }
        }
        double modeFactor = StealthMath.polarizationFactor(state.mode, state.phase);
        double pip = ports.shieldsPip().applyAsDouble(state.handle.ship());
        boolean anyChange = false;
        for (Map.Entry<ShieldRegion, Section> entry : state.sections.entrySet()) {
            ShieldRegion region = entry.getKey();
            Section section = entry.getValue();
            int covered = 0;
            long everCovering = 0L;
            for (Map.Entry<Long, Integer> mask : state.maskCounts.get(region).entrySet()) {
                everCovering |= mask.getKey();
                if ((mask.getKey() & active) != 0L) {
                    covered += mask.getValue();
                }
            }
            section.covered = covered;
            List<PolarizationMath.EmitterShare> shares = new ArrayList<>();
            double heatFactor = 1.0;
            best = null;
            for (Emitter emitter : state.emitters.values()) {
                int inSection = emitter.sectionCells.getOrDefault(region, 0);
                if (inSection == 0 || !emitter.online()) {
                    continue;
                }
                shares.add(new PolarizationMath.EmitterShare(emitter.tuning, inSection, emitter.coveredCells,
                        emitter.polarizationServed));
                if (HullFieldHeatMath.warm(emitter.heat, emitter.tuning.heat())) {
                    heatFactor = 0.5;
                }
                if (best == null || emitter.tuning.regenPauseTicks() > best.regenPauseTicks()) {
                    best = emitter.tuning;
                }
            }
            SectionState before = section.state;
            if (!state.polarize || modeFactor <= 0.0) {
                section.capacity = 0;
                section.charge = 0.0;
                section.regen = 0.0;
                section.state = SectionState.OFF;
            } else if (covered == 0 || shares.isEmpty()) {
                section.capacity = 0;
                section.regen = 0.0;
                boolean hadCover = (everCovering != 0L);
                if (hadCover && section.charge > 0.5) {
                    section.charge = section.charge * (1.0 - FAILING_DECAY);
                    section.state = SectionState.FAILING;
                } else {
                    section.charge = 0.0;
                    section.state = SectionState.OFF;
                }
            } else {
                section.capacity = PolarizationMath.sectionCapacity(shares, covered, modeFactor, state.level, pip);
                double regen = PolarizationMath.sectionRegenPerTick(shares, state.level, pip, heatFactor);
                double window = PolarizationMath.regenWindow(now - section.lastHitTick, best);
                boolean spreading = now < section.spreadUntil;
                section.regen = regen * window * (spreading ? SPREAD_PRIMING : 1.0);
                section.charge = PolarizationMath.regenStep(section.charge, section.capacity, section.regen);
                if (spreading) {
                    section.state = SectionState.SPREADING;
                } else if (section.charge < 1.0) {
                    section.state = SectionState.DEPLETED;
                } else {
                    section.state = SectionState.ACTIVE;
                }
            }
            if (section.state != before) {
                anyChange = true;
            }
        }
        if (anyChange) {
            touch(state);
        }
    }

    // ------------------------------------------------------------------ stealth

    private void stepStealth(Ship state) {
        if (state.phase == StealthPhase.OFF) {
            state.concealment = 0;
            state.load = 0;
            state.stability = 1000;
            return;
        }
        ShipHandle handle = state.handle;
        if (stealthForbidden.test(handle.ship()) && state.mode != StealthMode.OFF
                && (state.phase == StealthPhase.SHIELDS_DROPPING || state.phase == StealthPhase.ENGAGING
                        || state.phase == StealthPhase.ACTIVE)) {
            // A ship that became a match ship while stealthed drops her field at once.
            if (state.phase == StealthPhase.SHIELDS_DROPPING) {
                state.mode = StealthMode.OFF;
                state.stealthFault = HullFieldFaultCode.MATCH_FORBIDS.name();
                enterPhase(state, StealthPhase.OFF, 0, now);
                touch(state);
                return;
            }
            disengage(state, HullFieldFaultCode.MATCH_FORBIDS.name(), now);
            return;
        }
        if (state.phase.holdsShieldsDown() && ports.shields().raised(handle.ship())) {
            ports.shields().lower(handle);
            state.loweredShields = true;
        }
        List<Device> working = state.devices.values().stream().filter(Device::online).toList();
        double rating = working.stream().mapToDouble(d -> d.tuning.stableThrustNewtons()).sum();
        state.load = StealthMath.loadPermille(ports.thrustNewtons().applyAsDouble(handle.ship()), rating);
        state.stability = StealthMath.stabilityPermille(state.load);
        switch (state.phase) {
            case SHIELDS_DROPPING -> {
                if (working.isEmpty()) {
                    state.mode = StealthMode.OFF;
                    state.stealthFault = HullFieldFaultCode.NO_DEVICE.name();
                    enterPhase(state, StealthPhase.OFF, 0, now);
                    touch(state);
                } else if (!ports.shields().raised(handle.ship())) {
                    enterPhase(state, StealthPhase.ENGAGING, best(working).engageTicks(), now);
                    touch(state);
                }
            }
            case ENGAGING, ACTIVE -> {
                Optional<HullFieldFaultCode> failure = fieldFailure(state, working);
                if (failure.isPresent()) {
                    disengage(state, failure.orElseThrow().name(), now);
                } else if (state.phase == StealthPhase.ENGAGING && now - state.phaseStart >= state.phaseTicks) {
                    enterPhase(state, StealthPhase.ACTIVE, 0, now);
                    touch(state);
                }
            }
            case DISENGAGING -> {
                if (now - state.phaseStart >= state.phaseTicks) {
                    int recovery = state.devices.values().stream().mapToInt(d -> d.tuning.recoveryTicks()).max()
                            .orElse(CloakTuning.STANDARD.recoveryTicks());
                    enterPhase(state, StealthPhase.RECOVERY, recovery, now);
                    touch(state);
                }
            }
            case RECOVERY -> {
                if (now - state.phaseStart >= state.phaseTicks) {
                    state.mode = StealthMode.OFF;
                    enterPhase(state, StealthPhase.OFF, 0, now);
                    if (state.raiseShieldsAfter) {
                        ports.shields().raise(handle);
                    }
                    state.raiseShieldsAfter = false;
                    touch(state);
                }
            }
            default -> {
            }
        }
        boolean overheated = working.stream().anyMatch(d -> HullFieldHeatMath.warm(d.heat, d.tuning.heat()));
        CloakTuning tuning = working.isEmpty() ? CloakTuning.STANDARD : best(working);
        state.concealment = StealthMath.concealmentPermille(state.mode, state.phase == StealthPhase.ACTIVE, tuning,
                state.load, overheated, state.exposureLeft, state.distortionLeft);
    }

    private Optional<HullFieldFaultCode> fieldFailure(Ship state, List<Device> working) {
        if (working.isEmpty()) {
            boolean tripped = state.devices.values().stream().anyMatch(d -> d.operational && d.tripped);
            return Optional.of(tripped ? HullFieldFaultCode.OVERHEATED : HullFieldFaultCode.NO_DEVICE);
        }
        double served = working.stream().mapToDouble(d -> d.served).min().orElse(0.0);
        state.deviceUnpoweredTicks = served < 0.5 ? state.deviceUnpoweredTicks + 1 : 0;
        if (state.deviceUnpoweredTicks > DEVICE_UNPOWERED_GRACE_TICKS) {
            return Optional.of(HullFieldFaultCode.UNPOWERED);
        }
        StealthMath.Stability stability = StealthMath.stabilityOf(state.load);
        if (stability == StealthMath.Stability.BREAKING) {
            return Optional.of(HullFieldFaultCode.UNSTABLE);
        }
        if (stability == StealthMath.Stability.UNSTABLE) {
            state.unstableTicks++;
            if (state.unstableTicks > best(working).unstableGraceTicks()) {
                return Optional.of(HullFieldFaultCode.UNSTABLE);
            }
        } else {
            state.unstableTicks = 0;
        }
        return Optional.empty();
    }

    private static CloakTuning best(List<Device> devices) {
        CloakTuning best = devices.get(0).tuning;
        for (Device device : devices) {
            if (device.tuning.stableThrustNewtons() > best.stableThrustNewtons()) {
                best = device.tuning;
            }
        }
        return best;
    }

    private void disengage(Ship state, String fault, long tick) {
        int ticks = state.devices.values().stream().mapToInt(d -> d.tuning.disengageTicks()).max()
                .orElse(CloakTuning.STANDARD.disengageTicks());
        if (!fault.isEmpty()) {
            state.stealthFault = fault;
            warn(state, "stealth field dropped: " + fault);
        }
        enterPhase(state, StealthPhase.DISENGAGING, ticks, tick);
        touch(state);
    }

    private static void enterPhase(Ship state, StealthPhase phase, int ticks, long tick) {
        state.phase = phase;
        state.phaseStart = tick;
        state.phaseTicks = ticks;
    }

    // ------------------------------------------------------------------ breach fields

    private void stepClusters(Ship state) {
        for (Cluster cluster : new ArrayList<>(state.clusters.values())) {
            switch (cluster.phase) {
                case FORMING -> {
                    if (!holdFieldPower(state, cluster)) {
                        continue;
                    }
                    if (now >= cluster.formStart + cluster.formTicks) {
                        cluster.phase = BreachFieldMath.upPhaseOf(cluster.integrity, cluster.maxIntegrity);
                        queueAll(state, cluster, cluster.phase == BreachFieldPhase.UNSTABLE
                                ? FieldOp.SET_UNSTABLE : FieldOp.SET_STABLE);
                        touch(state);
                    }
                }
                case STABLE, UNSTABLE -> {
                    if (!holdFieldPower(state, cluster)) {
                        continue;
                    }
                    if (now - cluster.lastHit > FIELD_REGEN_DELAY_TICKS && cluster.integrity < cluster.maxIntegrity) {
                        cluster.regenCarry += cluster.maxIntegrity * FIELD_REGEN_SHARE;
                        int whole = (int) cluster.regenCarry;
                        cluster.regenCarry -= whole;
                        cluster.integrity = Math.min(cluster.maxIntegrity, cluster.integrity + whole);
                    }
                    BreachFieldPhase up = BreachFieldMath.upPhaseOf(cluster.integrity, cluster.maxIntegrity);
                    if (up != cluster.phase && up != BreachFieldPhase.COLLAPSED) {
                        cluster.phase = up;
                        queueAll(state, cluster, up == BreachFieldPhase.UNSTABLE
                                ? FieldOp.SET_UNSTABLE : FieldOp.SET_STABLE);
                        touch(state);
                    }
                }
                case COLLAPSED -> {
                    if (cluster.cells.isEmpty()) {
                        dropCluster(state, cluster);
                    } else if (now >= cluster.recoverAt && state.validated && underFieldLimit(state)) {
                        Optional<Emitter> emitter = responsible(state, cluster);
                        if (emitter.isPresent()) {
                            form(state, cluster, emitter.orElseThrow());
                        }
                    }
                }
                default -> {
                }
            }
        }
    }

    /** Whether one more field may stand on her: fewer than her best working emitter's limit. */
    private boolean underFieldLimit(Ship state) {
        int limit = 0;
        for (Emitter emitter : state.emitters.values()) {
            if (emitter.operational) {
                limit = Math.max(limit, emitter.tuning.maxClusters());
            }
        }
        long held = state.clusters.values().stream().filter(c -> c.phase.hasBlocks()).count();
        return held < limit;
    }

    /** @return false when the field collapsed for want of power or its emitter */
    private boolean holdFieldPower(Ship state, Cluster cluster) {
        Emitter emitter = cluster.emitter == null ? null : state.emitters.get(cluster.emitter);
        if (emitter == null || !emitter.operational || emitter.tripped) {
            Optional<Emitter> other = responsible(state, cluster);
            if (other.isPresent()) {
                Emitter taken = other.orElseThrow();
                cluster.emitter = taken.key;
                cluster.emitterCell = taken.cell;
                if (!cluster.cells.isEmpty()) {
                    cluster.arrival = BreachFieldMath.nearestCell(cluster.cells, taken.cell.x() + 0.5,
                            taken.cell.y() + 0.5, taken.cell.z() + 0.5);
                }
                cluster.unpoweredTicks = 0;
                touch(state);
                return true;
            }
            collapse(state, cluster, emitter != null && emitter.tripped
                    ? HullFieldFaultCode.OVERHEATED : HullFieldFaultCode.EMITTER_LOST);
            return false;
        }
        cluster.unpoweredTicks = emitter.containmentServed < 0.5 ? cluster.unpoweredTicks + 1 : 0;
        if (cluster.unpoweredTicks > BreachFieldMath.UNPOWERED_GRACE_TICKS) {
            collapse(state, cluster, HullFieldFaultCode.UNPOWERED);
            return false;
        }
        return true;
    }

    private void collapse(Ship state, Cluster cluster, HullFieldFaultCode reason) {
        cluster.phase = BreachFieldPhase.COLLAPSED;
        cluster.fault = reason.name();
        int recovery = cluster.emitter != null && state.emitters.containsKey(cluster.emitter)
                ? state.emitters.get(cluster.emitter).tuning.recoveryTicks() : HullFieldTuning.STANDARD.recoveryTicks();
        cluster.recoverAt = now + recovery;
        cluster.integrity = 0;
        queueAll(state, cluster, FieldOp.REMOVE);
        event(new HullFieldEvent.FieldCollapse(state.handle.ship(), cluster.id,
                cluster.arrival != null ? cluster.arrival
                        : cluster.cells.isEmpty() ? new BlockCell(0, 0, 0) : cluster.cells.get(0), reason));
        warn(state, "breach field " + cluster.id + " collapsed: " + reason);
        touch(state);
    }

    private void dropCluster(Ship state, Cluster cluster) {
        state.clusters.remove(cluster.id);
        for (BlockCell cell : cluster.cells) {
            state.owner.remove(cell, cluster.id);
            state.heldOpen.remove(cell);
        }
        touch(state);
    }

    private void queueAll(Ship state, Cluster cluster, FieldOp op) {
        for (BlockCell cell : cluster.cells) {
            state.ops.put(cell, op);
        }
    }

    private Optional<Emitter> responsible(Ship state, Cluster cluster) {
        return responsible(state, cluster.cells, cluster.seal, cluster.cells.size());
    }

    /**
     * The emitter that takes a field: one in reach whose containment holds the seal and whose field limit holds every
     * cell, the least loaded first, then the nearest.
     */
    private Optional<Emitter> responsible(Ship state, List<BlockCell> cells, int seal, int total) {
        Emitter best = null;
        int bestLoad = Integer.MAX_VALUE;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (Emitter emitter : state.emitters.values()) {
            if (!emitter.operational || emitter.tripped || seal > emitter.tuning.breachCellsPerCluster()
                    || total > BreachFieldMath.cellLimit(emitter.tuning)) {
                continue;
            }
            boolean covers = false;
            for (BlockCell cell : cells) {
                if (withinReach(emitter, cell)) {
                    covers = true;
                    break;
                }
            }
            if (!covers) {
                continue;
            }
            int load = 0;
            for (Cluster cluster : state.clusters.values()) {
                if (emitter.key.equals(cluster.emitter) && cluster.phase.hasBlocks()) {
                    load++;
                }
            }
            double d = distance(emitter.cell, cells.get(0));
            if (load < bestLoad || (load == bestLoad && d < bestDistance)) {
                best = emitter;
                bestLoad = load;
                bestDistance = d;
            }
        }
        return Optional.ofNullable(best);
    }

    private static boolean withinReach(Emitter emitter, BlockCell cell) {
        if (emitter.covered.contains(cell)) {
            return true;
        }
        int r = emitter.tuning.coverageRadiusBlocks();
        return distance(emitter.cell, cell) <= r;
    }

    private void form(Ship state, Cluster cluster, Emitter emitter) {
        cluster.nonce = nextNonce++;
        cluster.emitter = emitter.key;
        cluster.emitterCell = emitter.cell;
        int seal = Math.max(0, Math.min(cluster.seal, cluster.cells.size()));
        List<BlockCell> sealCells = cluster.cells.subList(0, seal);
        cluster.arrival = BreachFieldMath.nearestCell(seal > 0 ? sealCells : cluster.cells, emitter.cell.x() + 0.5,
                emitter.cell.y() + 0.5, emitter.cell.z() + 0.5);
        double path = distance(emitter.cell, cluster.arrival) * 1.3;
        cluster.projectionTicks = BreachFieldMath.projectionTicks(path);
        if (seal > 0) {
            // The seal first: the field holds the air in as soon as it is filled, and the rest of the hole is
            // patched outward from it after (drawn by the client from the same delays).
            List<BlockCell> fillCells = cluster.cells.subList(seal, cluster.cells.size());
            int sealSpread = BreachFieldMath.spreadTicks(seal);
            int fillSpread = fillCells.isEmpty() ? 0 : BreachFieldMath.spreadTicks(fillCells.size());
            cluster.formTicks = cluster.projectionTicks + sealSpread;
            cluster.delays = BreachFieldMath.sealThenFillDelays(sealCells, fillCells, cluster.arrival, sealSpread,
                    fillSpread);
        } else {
            int spread = BreachFieldMath.spreadTicks(cluster.cells.size());
            cluster.formTicks = cluster.projectionTicks + spread;
            cluster.delays = BreachFieldMath.spreadDelays(cluster.cells, cluster.arrival, spread);
        }
        cluster.formStart = now;
        cluster.phase = BreachFieldPhase.FORMING;
        cluster.maxIntegrity = emitter.tuning.clusterIntegrity();
        cluster.integrity = cluster.maxIntegrity;
        cluster.unpoweredTicks = 0;
        cluster.fault = "";
        queueAll(state, cluster, FieldOp.PLACE_FORMING);
        touch(state);
    }

    // ------------------------------------------------------------------ P7/P8 damage

    /**
     * Plans a hull field's share of a hit, after the shield's (P7). Nothing is mutated.
     *
     * @param ship the struck incarnation
     * @param localImpact where the hit met the hull, model space
     * @param residualEnergy what got past the shield
     * @param tick this tick
     * @return the plan, empty when no hull field is involved
     */
    public Optional<PlannedFieldImpact> planImpact(
            ShipHandle ship, ModelPoint localImpact, int residualEnergy, TickStamp tick) {
        return planImpact(ship, localImpact, Optional.empty(), residualEnergy, tick);
    }

    /**
     * Plans a hit's hull field share, knowing where a ray came from (ADR-0149). A ray whose origin is in one of her
     * rooms is inside her hull, like a charge set off there: it passes her polarization and her breach fields by, so
     * a crewman firing at the inside of her plating meets the plating, not the field drawn on its outside.
     *
     * @param ship the struck ship
     * @param localImpact the impact, ship-local
     * @param localOrigin where a ray started, ship-local, when it is a ray
     * @param residualEnergy what got past the shield
     * @param tick the tick
     * @return the planned share, if any
     */
    public Optional<PlannedFieldImpact> planImpact(
            ShipHandle ship, ModelPoint localImpact, Optional<ModelPoint> localOrigin, int residualEnergy,
            TickStamp tick) {
        Objects.requireNonNull(localImpact, "localImpact");
        Objects.requireNonNull(localOrigin, "localOrigin");
        Ship state = ships.get(Objects.requireNonNull(ship, "ship").ship());
        if (state == null || !state.handle.epoch().equals(ship.epoch())) {
            return Optional.empty();
        }
        boolean stealthed = state.phase == StealthPhase.ENGAGING || state.phase == StealthPhase.ACTIVE
                || state.phase == StealthPhase.DISENGAGING;
        BlockCell home = new BlockCell((int) Math.floor(localImpact.x()), (int) Math.floor(localImpact.y()),
                (int) Math.floor(localImpact.z()));
        Optional<ExteriorShell> shell = ports.shells().shell(ship.ship());
        boolean firedFromInside = shell.isPresent() && localOrigin.map(origin -> shell.orElseThrow().isInterior(
                new BlockCell((int) Math.floor(origin.x()), (int) Math.floor(origin.y()),
                        (int) Math.floor(origin.z())))).orElse(false);
        if (shell.isPresent() && (shell.orElseThrow().isInterior(home) || firedFromInside)) {
            // A blast in one of her rooms is inside the hull: like TNT inside a shield's bubble, it passes her
            // exterior layers by, the polarization and the breach fields alike.
            return stealthed ? Optional.of(new PlannedFieldImpact(ship, localImpact, Optional.empty(),
                    Optional.empty(), 0.0, 0, true)) : Optional.empty();
        }
        Optional<Cluster> struckField = struckField(state, home, localImpact);
        if (struckField.isPresent() && residualEnergy > 0) {
            Cluster cluster = struckField.orElseThrow();
            int absorbed = BreachFieldMath.absorb(cluster.integrity, residualEnergy);
            return Optional.of(new PlannedFieldImpact(ship, localImpact, Optional.empty(), Optional.of(cluster.id),
                    cluster.integrity, absorbed, stealthed));
        }
        if (residualEnergy > 0 && state.polarize && shell.isPresent()) {
            Optional<BlockCell> struck = shell.orElseThrow().struck(localImpact, IMPACT_REACH_BLOCKS);
            if (struck.isPresent() && reached(state, struck.orElseThrow(), tick.tick())) {
                ShieldRegion region = shell.orElseThrow().sectionOf(struck.orElseThrow());
                Section section = state.sections.get(region);
                int absorbed = PolarizationMath.absorb(section.charge, residualEnergy);
                if (absorbed > 0) {
                    return Optional.of(new PlannedFieldImpact(ship, localImpact, Optional.of(region),
                            Optional.empty(), section.charge, absorbed, stealthed));
                }
            }
        }
        if (stealthed) {
            return Optional.of(new PlannedFieldImpact(ship, localImpact, Optional.empty(), Optional.empty(), 0.0, 0,
                    true));
        }
        return Optional.empty();
    }

    private Optional<Cluster> struckField(Ship state, BlockCell home, ModelPoint point) {
        // Neighbour lookup tolerates an impact on a block edge. It must never bridge a known gap.
        if (state.heldOpen.contains(home)) {
            return Optional.empty();
        }
        Cluster best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    BlockCell cell = home.offset(dx, dy, dz);
                    Integer id = state.owner.get(cell);
                    if (id == null || state.heldOpen.contains(cell)) {
                        continue;
                    }
                    Cluster cluster = state.clusters.get(id);
                    if (cluster == null || !cluster.phase.seals()) {
                        continue;
                    }
                    double ex = cell.x() + 0.5 - point.x();
                    double ey = cell.y() + 0.5 - point.y();
                    double ez = cell.z() + 0.5 - point.z();
                    double distance = ex * ex + ey * ey + ez * ez;
                    if (distance < bestDistance) {
                        best = cluster;
                        bestDistance = distance;
                    }
                }
            }
        }
        return Optional.ofNullable(best);
    }

    /** Whether the spreading energy of some online emitter has reached a covered cell. */
    private boolean reached(Ship state, BlockCell cell, long tick) {
        for (Emitter emitter : state.emitters.values()) {
            if (!emitter.online() || !emitter.covered.contains(cell)) {
                continue;
            }
            if (emitter.activationTick < 0) {
                continue;
            }
            if ((tick - emitter.activationTick) * SPREAD_BLOCKS_PER_TICK + 0.5 >= distance(emitter.cell, cell)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a plan still matches the committed state it was made against (P8 preflight).
     *
     * @param planned the plan
     * @return true when it may be applied
     */
    public boolean validateImpact(PlannedFieldImpact planned) {
        Ship state = ships.get(planned.ship().ship());
        if (state == null || !state.handle.epoch().equals(planned.ship().epoch())) {
            return false;
        }
        if (planned.section().isPresent()) {
            return state.sections.get(planned.section().orElseThrow()).charge == planned.before();
        }
        if (planned.field().isPresent()) {
            Cluster cluster = state.clusters.get(planned.field().orElseThrow());
            return cluster != null && cluster.phase.seals() && cluster.integrity == (int) planned.before();
        }
        return true;
    }

    /**
     * Applies a plan reversibly (P8, inside the damage engine's transaction).
     *
     * @param planned the plan
     * @return the transaction, empty when the plan no longer applies
     */
    public Optional<ImpactTransaction> applyImpactTransaction(PlannedFieldImpact planned) {
        if (!validateImpact(planned)) {
            return Optional.empty();
        }
        Ship state = ships.get(planned.ship().ship());
        ImpactTransaction transaction;
        if (planned.section().isPresent()) {
            Section section = state.sections.get(planned.section().orElseThrow());
            transaction = new ImpactTransaction(planned, section.charge, state.revision);
            section.charge = Math.max(0.0, section.charge - planned.absorbed());
        } else if (planned.field().isPresent()) {
            Cluster cluster = state.clusters.get(planned.field().orElseThrow());
            transaction = new ImpactTransaction(planned, cluster.integrity, state.revision);
            cluster.integrity = Math.max(0, cluster.integrity - planned.absorbed());
        } else {
            transaction = new ImpactTransaction(planned, 0.0, state.revision);
        }
        state.revision++;
        return Optional.of(transaction);
    }

    /**
     * Restores an applied plan whose enclosing damage transaction failed.
     *
     * @param transaction the applied plan
     */
    public void rollbackImpactTransaction(ImpactTransaction transaction) {
        requireActive(transaction);
        PlannedFieldImpact planned = transaction.planned;
        Ship state = ships.get(planned.ship().ship());
        if (state != null) {
            if (planned.section().isPresent()) {
                state.sections.get(planned.section().orElseThrow()).charge = transaction.previous;
            } else if (planned.field().isPresent()) {
                Cluster cluster = state.clusters.get(planned.field().orElseThrow());
                if (cluster != null) {
                    cluster.integrity = (int) transaction.previous;
                }
            }
            state.revision = transaction.previousRevision;
        }
        transaction.active = false;
    }

    /**
     * Publishes an applied plan once the whole damage transaction committed: the regeneration pause, the
     * presentation event, and a field's collapse.
     *
     * @param transaction the applied plan
     */
    public void publishImpactTransaction(ImpactTransaction transaction) {
        requireActive(transaction);
        PlannedFieldImpact planned = transaction.planned;
        Ship state = ships.get(planned.ship().ship());
        transaction.active = false;
        if (state == null) {
            return;
        }
        ShipKey key = state.handle.ship();
        if (planned.stealthed()) {
            state.distortionLeft = StealthMath.HIT_DISTORTION_TICKS;
            event(new HullFieldEvent.CloakedHit(key, planned.point()));
        }
        if (planned.section().isPresent()) {
            ShieldRegion region = planned.section().orElseThrow();
            Section section = state.sections.get(region);
            section.lastHitTick = now;
            List<Emitter> covering = state.emitters.values().stream()
                    .filter(e -> e.online() && e.sectionCells.getOrDefault(region, 0) > 0).toList();
            for (Emitter emitter : covering) {
                // ADR-0174: each emitter's class sets how much of an absorbed hit becomes its heat; the original
                // three keep IMPACT_ENERGY_PER_HEAT.
                int heat = planned.absorbed() / emitter.tuning.impactHeatDivisor();
                emitter.extraHeat += Math.max(heat > 0 ? 1 : 0, heat / covering.size());
            }
            if (!planned.stealthed()) {
                event(new HullFieldEvent.PolarizedImpact(key, planned.point(), planned.section().orElseThrow(),
                        planned.absorbed(), PolarizationMath.bandOf(section.charge, section.capacity)));
            }
            touch(state);
        } else if (planned.field().isPresent()) {
            Cluster cluster = state.clusters.get(planned.field().orElseThrow());
            if (cluster != null) {
                cluster.lastHit = now;
                if (!planned.stealthed()) {
                    event(new HullFieldEvent.FieldHit(key, cluster.id, planned.point(), planned.absorbed(),
                            BreachFieldMath.bandOf(cluster.integrity, cluster.maxIntegrity)));
                }
                if (cluster.integrity <= 0) {
                    collapse(state, cluster, HullFieldFaultCode.INTEGRITY_EXHAUSTED);
                } else {
                    BreachFieldPhase up = BreachFieldMath.upPhaseOf(cluster.integrity, cluster.maxIntegrity);
                    if (up != cluster.phase) {
                        cluster.phase = up;
                        queueAll(state, cluster, up == BreachFieldPhase.UNSTABLE
                                ? FieldOp.SET_UNSTABLE : FieldOp.SET_STABLE);
                    }
                }
                touch(state);
            }
        }
    }

    private static void requireActive(ImpactTransaction transaction) {
        if (!Objects.requireNonNull(transaction, "transaction").active) {
            throw new IllegalStateException("hull field transaction is no longer active");
        }
    }

    @Override
    public void onDamageCommitted(DamagePlan plan, TickStamp tick) {
        Ship state = ships.get(plan.ship().ship());
        if (state == null || !state.handle.epoch().equals(plan.ship().epoch())) {
            return;
        }
        List<BlockCell> removed = new ArrayList<>();
        for (BlockMutation mutation : plan.mutations()) {
            if (mutation instanceof BlockMutation.RemoveBlock remove) {
                removed.add(remove.cell());
            }
        }
        if (!removed.isEmpty()) {
            state.holes.add(removed);
        }
    }

    // ------------------------------------------------------------------ P8 commit

    /**
     * Turns this tick's holes into breach fields and writes field blocks within the per-tick budget (P8, after the
     * damage commit).
     *
     * @param tick this tick
     */
    public void commit(TickStamp tick) {
        now = tick.tick();
        for (Ship state : ships.values()) {
            if (!state.validated) {
                validate(state);
            }
            if (state.recoverFromBreaches && state.validated) {
                state.recoverFromBreaches = false;
                List<BlockCell> durable = ports.durableBreaches().apply(state.handle.ship());
                if (!durable.isEmpty()) {
                    state.holes.add(new ArrayList<>(durable));
                }
            }
            if (!state.holes.isEmpty()) {
                List<List<BlockCell>> holes = new ArrayList<>(state.holes);
                state.holes.clear();
                for (List<BlockCell> hole : holes) {
                    seal(state, hole, false);
                }
            }
            if (!state.unsealed.isEmpty() && state.validated && now % UNSEALED_RETRY_TICKS == 0) {
                retryUnsealed(state);
            }
        }
        // The block-write budget is shared: every ship with writes waiting gets a fair share first, starting from a
        // different ship each tick, then what is left goes round again, so one ship under fire never starves another.
        List<Ship> writing = new ArrayList<>();
        for (Ship state : ships.values()) {
            if (!state.ops.isEmpty()) {
                writing.add(state);
            }
        }
        if (!writing.isEmpty()) {
            int budget = BLOCK_OPS_PER_TICK;
            int start = (int) Math.floorMod(now, (long) writing.size());
            int share = Math.max(1, BLOCK_OPS_PER_TICK / writing.size());
            for (int pass = 0; pass < 2 && budget > 0; pass++) {
                for (int i = 0; i < writing.size() && budget > 0; i++) {
                    Ship state = writing.get((start + i) % writing.size());
                    budget -= writeOps(state, pass == 0 ? Math.min(share, budget) : budget);
                }
            }
        }
    }

    /**
     * Holes no field could take when they opened are tried again, a bounded handful at a time: a field forms for
     * every hole inside coverage as soon as an emitter can take it (ADR-0148 D4).
     */
    private void retryUnsealed(Ship state) {
        ShipResult<ShipHandle> handle = ports.directory().resolve(state.handle.ship());
        if (!handle.isAvailable()) {
            return;
        }
        List<BlockCell> retry = new ArrayList<>();
        List<BlockCell> heldOpen = new ArrayList<>();
        Iterator<BlockCell> it = state.unsealed.iterator();
        int remaining = UNSEALED_RETRY_CELLS;
        while (it.hasNext() && remaining-- > 0) {
            BlockCell cell = it.next();
            it.remove();
            if (state.owner.containsKey(cell)) {
                continue;
            }
            ShipResult<BlockSample> sample = ports.blocks().sample(handle.orElseThrow(), cell);
            if (!sample.isAvailable()) {
                // An unreadable section says nothing about a repair. Revisit it after the other holes.
                heldOpen.add(cell);
            } else if (OpenCells.isOpen(sample.orElseThrow().type())) {
                retry.add(cell);
            } else if (!ProductionSealCatalog.closes(sample.orElseThrow())) {
                // A chest or a fence stands in the hole and closes nothing: it waits, behind the others.
                heldOpen.add(cell);
            }
        }
        unsealed(state, heldOpen);
        if (!retry.isEmpty()) {
            seal(state, retry, true);
        }
    }

    private void unsealed(Ship state, Collection<BlockCell> cells) {
        for (BlockCell cell : cells) {
            if (state.unsealed.size() >= MAX_UNSEALED) {
                return;
            }
            state.unsealed.add(cell);
        }
    }

    /**
     * Seals what a hit removed (ADR-0148 D4, as amended 2026-11-03). The removed cells are grouped into holes
     * (face-connected); a hole that opened none of her exterior hull is damage inside her and is left alone. Each other
     * hole is planned by {@link BreachSealPlan}: the fewest of its cells that hold the air in are the seal, filled
     * first and the only cells that count against an emitter's containment, and the rest of the hole is patched after
     * them, as much as the field's {@link BreachFieldMath#cellLimit cell limit} allows.
     */
    private void seal(Ship state, List<BlockCell> removed, boolean retrying) {
        Optional<ExteriorShell> shell = ports.shells().shell(state.handle.ship());
        if (shell.isEmpty() || state.emitters.isEmpty()) {
            // Not yet: before her first shell scan, or with no emitter fitted. Tried again later.
            unsealed(state, removed);
            return;
        }
        ExteriorShell scanned = shell.orElseThrow();
        Set<BlockCell> open = new LinkedHashSet<>();
        for (BlockCell cell : removed) {
            if (state.owner.containsKey(cell)) {
                Cluster owned = state.clusters.get(state.owner.get(cell));
                if (owned != null && state.heldOpen.remove(cell)) {
                    // What stood in the field's cell was shot away: the field takes the cell back.
                    putBack(state, owned, cell);
                    touch(state);
                }
                continue;
            }
            // Recorded as a hull hole when it opened (or before her first scan). A shell scanned since sees it as
            // air, neither exterior hull nor covered, so the record is trusted; only a cell that has become enclosed
            // air, inside a room sealed again, is let go.
            if (retrying && scanned.isInterior(cell)) {
                continue;
            }
            open.add(cell);
        }
        while (!open.isEmpty()) {
            List<BlockCell> group = new ArrayList<>();
            Deque<BlockCell> queue = new ArrayDeque<>();
            BlockCell first = open.iterator().next();
            open.remove(first);
            queue.add(first);
            while (!queue.isEmpty()) {
                BlockCell cell = queue.removeFirst();
                group.add(cell);
                for (int[] face : FACES) {
                    BlockCell next = cell.offset(face[0], face[1], face[2]);
                    if (open.remove(next)) {
                        queue.addLast(next);
                    }
                }
            }
            if (!retrying) {
                boolean breached = false;
                boolean covered = false;
                for (BlockCell cell : group) {
                    if (scanned.isExterior(cell)) {
                        breached = true;
                        covered |= state.coverMask.containsKey(cell);
                    }
                }
                if (!breached) {
                    // Nothing of her exterior went: damage inside her, with nothing open to space to seal.
                    continue;
                }
                if (!covered) {
                    // Outside every emitter's reach today; a repaired or new emitter may cover it tomorrow.
                    unsealed(state, group);
                    continue;
                }
            }
            sealGroup(state, group, plan(state, scanned, group), retrying);
        }
    }

    /** One hole's seal and fill, asking the shell (and, for air, the world) what lies beyond each of its faces. */
    private BreachSealPlan plan(Ship state, ExteriorShell shell, List<BlockCell> group) {
        ShipResult<ShipHandle> handle = ports.directory().resolve(state.handle.ship());
        return BreachSealPlan.of(group, cell -> {
            if (shell.isInterior(cell)) {
                return BreachSealPlan.Neighbour.ROOM;
            }
            if (!handle.isAvailable()) {
                return BreachSealPlan.Neighbour.CLOSED;
            }
            ShipResult<BlockSample> sample = ports.blocks().sample(handle.orElseThrow(), cell);
            return sample.isAvailable() && !ProductionSealCatalog.closes(sample.orElseThrow())
                    ? BreachSealPlan.Neighbour.SPACE : BreachSealPlan.Neighbour.CLOSED;
        });
    }

    private void sealGroup(Ship state, List<BlockCell> group, BreachSealPlan plan, boolean retrying) {
        HullFieldTuning bestClass = null;
        for (Emitter emitter : state.emitters.values()) {
            if (emitter.operational && (bestClass == null
                    || emitter.tuning.breachCellsPerCluster() > bestClass.breachCellsPerCluster())) {
                bestClass = emitter.tuning;
            }
        }
        if (bestClass == null) {
            unsealed(state, group);
            if (!retrying) {
                warn(state, "breach not sealed: " + HullFieldFaultCode.NO_EMITTER);
            }
            return;
        }
        long held = state.clusters.values().stream().filter(c -> c.phase.hasBlocks()).count();
        if (held < bestClass.maxClusters() && state.clusters.size() >= ledgerLimit(bestClass)) {
            evictParked(state);
        }
        if (held >= bestClass.maxClusters() || state.clusters.size() >= ledgerLimit(bestClass)) {
            unsealed(state, group);
            if (!retrying) {
                warn(state, "breach not sealed: " + HullFieldFaultCode.CLUSTER_LIMIT);
            }
            return;
        }
        // The seal and as much of the rest as the best emitter that can take the seal may hold.
        int seal = plan.seal().size();
        Optional<Emitter> emitter = Optional.empty();
        List<BlockCell> cells = List.of();
        for (int limit : cellLimits(state, seal)) {
            cells = plan.cells(limit);
            emitter = responsible(state, cells, seal, cells.size());
            if (emitter.isPresent()) {
                break;
            }
        }
        if (emitter.isEmpty()) {
            unsealed(state, group);
            if (!retrying) {
                boolean tooLarge = seal > bestClass.breachCellsPerCluster();
                warn(state, "breach of " + group.size() + " cells (seal " + seal + ") not sealed: "
                        + (tooLarge ? HullFieldFaultCode.TOO_LARGE : HullFieldFaultCode.NOT_COVERED));
            }
            return;
        }
        Cluster cluster = new Cluster(state.nextCluster++, cells);
        cluster.seal = seal;
        state.clusters.put(cluster.id, cluster);
        for (BlockCell cell : cells) {
            state.owner.put(cell, cluster.id);
        }
        form(state, cluster, emitter.orElseThrow());
    }

    /**
     * The field sizes worth trying for a seal, largest first: each working emitter class's cell limit whose
     * containment holds the seal. A hole with no seal (a crater) has nothing to hold in, and is patched as far as
     * the largest of them allows.
     */
    private static List<Integer> cellLimits(Ship state, int seal) {
        java.util.TreeSet<Integer> limits = new java.util.TreeSet<>(java.util.Comparator.reverseOrder());
        for (Emitter emitter : state.emitters.values()) {
            if (emitter.operational && !emitter.tripped && seal <= emitter.tuning.breachCellsPerCluster()) {
                limits.add(BreachFieldMath.cellLimit(emitter.tuning));
            }
        }
        return new ArrayList<>(limits);
    }

    /** Makes room in a full ledger: the oldest field an operator cleared, else the longest-collapsed one. */
    private void evictParked(Ship state) {
        Cluster oldest = null;
        for (Cluster cluster : state.clusters.values()) {
            if (cluster.phase.hasBlocks()) {
                continue;
            }
            if (oldest == null || (cluster.cleared && !oldest.cleared)
                    || (cluster.cleared == oldest.cleared && cluster.id < oldest.id)) {
                oldest = cluster;
            }
        }
        if (oldest != null) {
            dropCluster(state, oldest);
        }
    }

    /**
     * Whether a ship's cell is a hole her ledger holds, sealed or not: asked by component discovery, so a destroyed
     * component at a hole keeps its destroyed record when the field's own block is taken away.
     *
     * @param ship the ship
     * @param cell the cell
     * @return true while a field, standing or down, owns the cell
     */
    public boolean ownsHole(ShipKey ship, BlockCell cell) {
        Ship state = ships.get(ship);
        return state != null && state.owner.containsKey(cell);
    }

    /**
     * The most clusters, standing or collapsed, one ship's ledger keeps: twice the best emitter's field limit, and
     * never more than a stored ship file can carry.
     */
    private static int ledgerLimit(HullFieldTuning best) {
        return Math.min(MAX_STORED_FIELDS, 2 * best.maxClusters());
    }

    /** @return ops written */
    private int writeOps(Ship state, int budget) {
        if (state.ops.isEmpty()) {
            return 0;
        }
        ShipResult<ShipHandle> handle = ports.directory().resolve(state.handle.ship());
        if (!handle.isAvailable()) {
            return 0;
        }
        List<BlockMutation> mutations = new ArrayList<>();
        Map<BlockCell, FieldOp> written = new LinkedHashMap<>();
        Map<BlockCell, FieldOp> retry = new LinkedHashMap<>();
        int spent = 0;
        Iterator<Map.Entry<BlockCell, FieldOp>> it = state.ops.entrySet().iterator();
        while (it.hasNext() && spent < budget) {
            Map.Entry<BlockCell, FieldOp> entry = it.next();
            it.remove();
            spent++;
            BlockCell cell = entry.getKey();
            ShipResult<BlockSample> sample = ports.blocks().sample(handle.orElseThrow(), cell);
            if (!sample.isAvailable()) {
                retry.put(cell, entry.getValue());
                continue;
            }
            written.put(cell, entry.getValue());
            BlockTypeId standing = sample.orElseThrow().type();
            boolean field = HullFieldTypes.BREACH_FIELD_BLOCK.equals(standing);
            boolean empty = OpenCells.isOpen(standing);
            switch (entry.getValue()) {
                case REMOVE -> {
                    if (field) {
                        mutations.add(new BlockMutation.RemoveBlock(cell));
                    }
                }
                case PLACE_FORMING, SET_STABLE, SET_UNSTABLE -> {
                    Integer id = state.owner.get(cell);
                    Cluster cluster = id == null ? null : state.clusters.get(id);
                    if (cluster == null || !cluster.phase.hasBlocks()) {
                        if (field) {
                            mutations.add(new BlockMutation.RemoveBlock(cell));
                        }
                        continue;
                    }
                    if (!empty && !field) {
                        // Built into before the field reached it.
                        stoodIn(state, cluster, sample.orElseThrow());
                        continue;
                    }
                    if (state.heldOpen.remove(cell)) {
                        touch(state);
                    }
                    mutations.add(new BlockMutation.SetBlock(cell, HullFieldTypes.BREACH_FIELD_BLOCK, Optional.empty(),
                            BlockProperties.of(Map.of(HullFieldTypes.PHASE_PROPERTY,
                                    cluster.phase.blockStateValue()))));
                }
                default -> {
                }
            }
        }
        if (!mutations.isEmpty()) {
            ShipResult<?> committed = ports.blocks().commit(
                    new BlockMutationPlan(handle.orElseThrow(), new PlanId(nextPlan++), mutations));
            if (committed.isAvailable()) {
                opsWritten += mutations.size();
                for (BlockCell cell : written.keySet()) {
                    state.opAttempts.remove(cell);
                }
            } else {
                retry.putAll(written);
            }
        }
        // A write that did not land is queued again behind the others, unless it has failed too often: a placement
        // the ledger counts as sealed must not stay air silently, and a removal the block's own check would heal.
        for (Map.Entry<BlockCell, FieldOp> entry : retry.entrySet()) {
            int attempts = state.opAttempts.merge(entry.getKey(), 1, Integer::sum);
            if (attempts <= MAX_OP_ATTEMPTS) {
                state.ops.putIfAbsent(entry.getKey(), entry.getValue());
            } else {
                state.opAttempts.remove(entry.getKey());
                warn(state, "breach field block at " + entry.getKey() + " could not be written");
            }
        }
        return spent;
    }

    /**
     * Settles a cell of a field's that a block now stands in. One that closes the cell has repaired it, and the field
     * gives the cell up. One that lets air past (a chest, a fence, a torch) has not: it is left standing, and the
     * field keeps the cell and takes it back once that block is gone.
     */
    private void stoodIn(Ship state, Cluster cluster, BlockSample standing) {
        BlockCell cell = standing.cell();
        if (ProductionSealCatalog.closes(standing)) {
            releaseCell(state, cluster, cell);
            return;
        }
        boolean told = cluster.cells.stream().anyMatch(state.heldOpen::contains);
        if (state.heldOpen.add(cell)) {
            if (!told) {
                warn(state, "breach field " + cluster.id + " held open: " + standing.type() + " at " + cell
                        + " lets air past");
            }
            touch(state);
        }
    }

    /** Has the field's own block written into a cell of it that holds none. */
    private static void putBack(Ship state, Cluster cluster, BlockCell cell) {
        if (cluster.phase.hasBlocks() && !state.ops.containsKey(cell)) {
            state.ops.put(cell, cluster.phase == BreachFieldPhase.FORMING ? FieldOp.PLACE_FORMING
                    : cluster.phase == BreachFieldPhase.UNSTABLE ? FieldOp.SET_UNSTABLE : FieldOp.SET_STABLE);
        }
    }

    private void releaseCell(Ship state, Cluster cluster, BlockCell cell) {
        int at = cluster.cells.indexOf(cell);
        if (at >= 0 && at < cluster.seal) {
            cluster.seal--;
        }
        cluster.cells.remove(cell);
        state.owner.remove(cell, cluster.id);
        state.heldOpen.remove(cell);
        event(new HullFieldEvent.CellRepaired(state.handle.ship(), cluster.id, cell));
        if (cluster.cells.isEmpty()) {
            dropCluster(state, cluster);
        }
        touch(state);
    }

    private void validate(Ship state) {
        ShipResult<ShipHandle> handle = ports.directory().resolve(state.handle.ship());
        if (!handle.isAvailable()) {
            return;
        }
        for (Cluster cluster : new ArrayList<>(state.clusters.values())) {
            for (BlockCell cell : new ArrayList<>(cluster.cells)) {
                ShipResult<BlockSample> sample = ports.blocks().sample(handle.orElseThrow(), cell);
                if (!sample.isAvailable()) {
                    return;
                }
                BlockTypeId standing = sample.orElseThrow().type();
                boolean field = HullFieldTypes.BREACH_FIELD_BLOCK.equals(standing);
                boolean empty = OpenCells.isOpen(standing);
                if (!field && !empty) {
                    stoodIn(state, cluster, sample.orElseThrow());
                } else if (cluster.phase.hasBlocks()) {
                    state.ops.put(cell, cluster.phase == BreachFieldPhase.FORMING ? FieldOp.PLACE_FORMING
                            : cluster.phase == BreachFieldPhase.UNSTABLE ? FieldOp.SET_UNSTABLE : FieldOp.SET_STABLE);
                } else if (field) {
                    state.ops.put(cell, FieldOp.REMOVE);
                }
            }
            if (cluster.phase == BreachFieldPhase.FORMING && state.clusters.containsKey(cluster.id)) {
                // A formation the restart interrupted forms again from the start, under a new nonce.
                Optional<Emitter> emitter = responsible(state, cluster);
                if (emitter.isPresent()) {
                    form(state, cluster, emitter.orElseThrow());
                } else {
                    collapse(state, cluster, HullFieldFaultCode.EMITTER_LOST);
                }
            }
        }
        state.validated = true;
    }

    // ------------------------------------------------------------------ structure, lifecycle, ownership

    @Override
    public void onStructureChanged(ShipStructureChange change) {
        Ship state = ships.get(change.ship().ship());
        if (state == null || state.owner.isEmpty() || !state.handle.epoch().equals(change.ship().epoch())) {
            return;
        }
        List<BlockCell> touched = new ArrayList<>();
        for (BlockCell cell : state.owner.keySet()) {
            if (change.region().contains(cell)) {
                touched.add(cell);
            }
        }
        for (BlockCell cell : touched) {
            Integer id = state.owner.get(cell);
            Cluster cluster = id == null ? null : state.clusters.get(id);
            if (cluster == null) {
                state.owner.remove(cell);
                continue;
            }
            ShipResult<BlockSample> sample = ports.blocks().sample(change.ship(), cell);
            if (!sample.isAvailable()) {
                continue;
            }
            BlockTypeId standing = sample.orElseThrow().type();
            if (HullFieldTypes.BREACH_FIELD_BLOCK.equals(standing)) {
                continue;
            }
            if (OpenCells.isOpen(standing)) {
                // A field block vanished without the ledger removing it, or what stood in its place is gone.
                if (state.heldOpen.remove(cell)) {
                    touch(state);
                }
                putBack(state, cluster, cell);
                continue;
            }
            stoodIn(state, cluster, sample.orElseThrow());
        }
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        ShipKey key = transition.after().ship();
        if (transition.to() == ShipLifecycleState.RETIRED) {
            ships.remove(key);
            presented.remove(key);
            pendingInstall.remove(key);
            ports.shells().forget(key);
            retired.add(key);
            return;
        }
        Ship state = ships.get(key);
        if (state != null) {
            state.handle = transition.after();
            if (transition.runsLifecycleFence()) {
                state.ops.clear();
                state.holes.clear();
                state.validated = false;
                state.coverageShell = -1;
            }
        }
    }

    /**
     * What the ledger says about one field block, for the block's own scheduled check.
     *
     * @param ship the ship the block is on
     * @param cell its cell
     * @return {@code OWNED}, or {@code UNOWNED} after queuing its removal, or {@code UNKNOWN} while the ship is not
     *     yet validated
     */
    public Ownership ownerOf(ShipKey ship, BlockCell cell) {
        Ship state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state == null) {
            // A ship this system has no state for holds no fields: whatever is there is unowned.
            ShipResult<ShipHandle> handle = ports.directory().resolve(ship);
            if (!handle.isAvailable()) {
                return Ownership.UNKNOWN;
            }
            state = new Ship(handle.orElseThrow());
            ships.put(ship, state);
        }
        if (!state.validated) {
            return Ownership.UNKNOWN;
        }
        Integer id = state.owner.get(cell);
        Cluster cluster = id == null ? null : state.clusters.get(id);
        if (cluster != null && cluster.phase.hasBlocks()) {
            return Ownership.OWNED;
        }
        state.ops.put(cell, FieldOp.REMOVE);
        orphansRemoved++;
        return Ownership.UNOWNED;
    }

    /** What the ledger says about a field block. */
    public enum Ownership {
        /** Held by a live field. */
        OWNED,
        /** Not held: its removal is queued. */
        UNOWNED,
        /** Not known yet. */
        UNKNOWN
    }

    /**
     * Collapses and removes every field of one ship: an operator's recovery command.
     *
     * @param ship the ship
     * @param tick this tick
     * @return how many fields were collapsed
     */
    public int clearFields(ShipKey ship, TickStamp tick) {
        Ship state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state == null) {
            return 0;
        }
        now = tick.tick();
        int cleared = 0;
        for (Cluster cluster : new ArrayList<>(state.clusters.values())) {
            if (cluster.phase.hasBlocks()) {
                collapse(state, cluster, HullFieldFaultCode.CLEARED);
                cleared++;
            }
            // Parked, not forgotten: it re-forms no more, but its holes stay its own, so what damage destroyed there
            // stays destroyed (component discovery asks ownsHole) and no new field takes them. The bounded ledger
            // evicts the oldest parked field when a new hole needs the room (sealGroup).
            cluster.recoverAt = Long.MAX_VALUE;
            cluster.cleared = true;
        }
        // Holes waiting for a field are given up too: a cleared ship forms no field until she is breached again.
        state.unsealed.clear();
        return cleared;
    }

    // ------------------------------------------------------------------ gates

    @Override
    public Optional<FireGate.Refusal> refusal(ShipKey ship) {
        Ship state = ships.get(ship);
        if (state == null || StealthMath.weaponsMayFire(state.mode, state.phase)) {
            return Optional.empty();
        }
        return Optional.of(state.phase == StealthPhase.RECOVERY
                ? FireGate.Refusal.STEALTH_RECOVERY : FireGate.Refusal.CLOAKED);
    }

    @Override
    public void fired(ShipKey ship, ComponentKey mount) {
        Ship state = ships.get(ship);
        if (state == null) {
            return;
        }
        state.recentFireLeft = StealthMath.FIRE_EXPOSURE_TICKS;
        if (state.mode == StealthMode.CAMOUFLAGE
                && (state.phase == StealthPhase.ACTIVE || state.phase == StealthPhase.ENGAGING)) {
            state.exposureLeft = StealthMath.FIRE_EXPOSURE_TICKS;
            ports.components().get(mount, ship).value().ifPresent(record -> event(
                    new HullFieldEvent.FireExposure(ship, record.placement().cell())));
        }
    }

    @Override
    public boolean deferRaise(ShipKey ship) {
        Ship state = ships.get(ship);
        if (state == null || state.phase == StealthPhase.OFF) {
            return false;
        }
        state.raiseShieldsAfter = true;
        if (state.phase == StealthPhase.SHIELDS_DROPPING) {
            state.mode = StealthMode.OFF;
            enterPhase(state, StealthPhase.OFF, 0, now);
            state.raiseShieldsAfter = false;
            touch(state);
            return false;
        }
        if (state.phase == StealthPhase.ENGAGING || state.phase == StealthPhase.ACTIVE) {
            disengage(state, "", now);
        }
        return true;
    }

    @Override
    public double resistance(ShipKey target, BlockCell attachment) {
        Ship state = ships.get(target);
        if (state == null || !state.polarize) {
            return 0.0;
        }
        Optional<ExteriorShell> shell = ports.shells().shell(target);
        if (shell.isEmpty()) {
            return 0.0;
        }
        ShieldRegion region = shell.orElseThrow().sectionOf(attachment);
        Section section = state.sections.get(region);
        if (section.capacity <= 0) {
            return 0.0;
        }
        HullFieldTuning best = null;
        for (Emitter emitter : state.emitters.values()) {
            if (emitter.online() && emitter.sectionCells.getOrDefault(region, 0) > 0
                    && (best == null || emitter.tuning.tractorResistanceMaxPermille()
                            > best.tractorResistanceMaxPermille())) {
                best = emitter.tuning;
            }
        }
        if (best == null) {
            return 0.0;
        }
        return TractorResistanceMath.resistance(best, section.charge / section.capacity, state.level);
    }

    @Override
    public void resisted(ShipKey target, BlockCell attachment, double newtons) {
        Ship state = ships.get(target);
        if (state == null || !(newtons > 0.0)) {
            return;
        }
        Optional<ExteriorShell> shell = ports.shells().shell(target);
        if (shell.isEmpty()) {
            return;
        }
        ShieldRegion region = shell.orElseThrow().sectionOf(attachment);
        Section section = state.sections.get(region);
        section.charge = Math.max(0.0, section.charge - TractorResistanceMath.drain(newtons));
        int heat = TractorResistanceMath.heat(newtons);
        for (Emitter emitter : state.emitters.values()) {
            if (emitter.online() && emitter.sectionCells.getOrDefault(region, 0) > 0) {
                emitter.extraHeat += heat;
            }
        }
    }

    @Override
    public int concealmentPermille(ShipKey ship) {
        Ship state = ships.get(ship);
        return state == null ? 0 : state.concealment;
    }

    /** Direct sensor input. Avoid building a presentation or traversing cells for this one switch. */
    public Optional<Boolean> polarizationSetting(ShipKey ship) {
        Ship state = ships.get(ship);
        return state == null || state.emitters.isEmpty() || hidingMode(ship) != StealthMode.OFF
                ? Optional.empty() : Optional.of(state.polarize);
    }

    @Override
    public int polarizationPermille(ShipKey ship) {
        Ship state = ships.get(ship);
        if (state == null || !state.polarize) {
            return 0;
        }
        double charge = 0.0;
        int capacity = 0;
        for (Section section : state.sections.values()) {
            charge += section.charge;
            capacity += section.capacity;
        }
        return capacity <= 0 ? 0 : (int) Math.min(1000, Math.round(400 + 600 * charge / capacity));
    }

    @Override
    public int recentFirePermille(ShipKey ship) {
        Ship state = ships.get(ship);
        if (state == null || state.recentFireLeft <= 0) {
            return 0;
        }
        return (int) Math.round(800.0 * state.recentFireLeft / StealthMath.FIRE_EXPOSURE_TICKS);
    }

    /**
     * Whether a ship's stealth field is up or changing.
     *
     * @param ship the ship
     * @return its mode and phase, or empty when it has none
     */
    public Optional<StealthPhase> stealthPhase(ShipKey ship) {
        Ship state = ships.get(ship);
        return state == null ? Optional.empty() : Optional.of(state.phase);
    }

    // ------------------------------------------------------------------ views

    /**
     * Everything a client is told about one ship's hull fields.
     *
     * @param ship the ship
     * @return its presentation, empty when it has no hull field state
     */
    public Optional<HullFieldPresentation> presentation(ShipKey ship) {
        Ship state = ships.get(ship);
        if (state == null) {
            presented.remove(ship);
            return Optional.empty();
        }
        // Built at most once a tick and version: replication, and every plume, spark and event it filters, ask it.
        Presented cached = presented.get(ship);
        if (cached != null && cached.tick() == now && cached.version() == state.version) {
            return cached.value();
        }
        Optional<HullFieldPresentation> value = buildPresentation(ship, state);
        presented.put(ship, new Presented(now, state.version, value));
        return value;
    }

    /**
     * Whether, and how, a ship's stealth field hides her from outsiders now, without building her presentation: the
     * question every replication hook asks for every player and every plume, spark or event.
     *
     * @param ship the ship
     * @return CAMOUFLAGE or CLOAK while it hides her (engaging, active or disengaging); OFF otherwise
     */
    public StealthMode hidingMode(ShipKey ship) {
        Ship state = ships.get(ship);
        if (state == null || state.mode == StealthMode.OFF) {
            return StealthMode.OFF;
        }
        return state.phase == StealthPhase.ENGAGING || state.phase == StealthPhase.ACTIVE
                || state.phase == StealthPhase.DISENGAGING ? state.mode : StealthMode.OFF;
    }

    private record Presented(long tick, long version, Optional<HullFieldPresentation> value) {
    }

    private Optional<HullFieldPresentation> buildPresentation(ShipKey ship, Ship state) {
        if (state.emitters.isEmpty() && state.devices.isEmpty() && state.clusters.isEmpty()) {
            return Optional.empty();
        }
        Map<ShieldRegion, HullFieldPresentation.Section> sections = new EnumMap<>(ShieldRegion.class);
        for (Map.Entry<ShieldRegion, Section> entry : state.sections.entrySet()) {
            Section section = entry.getValue();
            sections.put(entry.getKey(), new HullFieldPresentation.Section(section.state,
                    PolarizationMath.bandOf(section.charge, section.capacity)));
        }
        List<HullFieldPresentation.Emitter> emitters = new ArrayList<>();
        for (Emitter emitter : state.emitters.values()) {
            // Lit as the server counts it: online, polarized, and holding a coverage slot (HullFieldSystem#reached).
            emitters.add(new HullFieldPresentation.Emitter(emitter.cell, emitter.tuning.grade(),
                    emitter.online() && state.polarize && emitter.slot >= 0,
                    state.polarize ? emitter.activationTick : -1,
                    emitter.tuning.coverageRadiusBlocks()));
        }
        List<HullFieldPresentation.Field> fields = new ArrayList<>();
        for (Cluster cluster : state.clusters.values()) {
            if (!cluster.phase.hasBlocks() || cluster.emitterCell == null || cluster.cells.isEmpty()) {
                continue;
            }
            BlockCell arrival = cluster.arrival != null ? cluster.arrival : cluster.cells.get(0);
            // Every cell the field holds now, seal first: a field restored from disk has no schedule yet, and a cell
            // given up to a repair, or with somebody's block in it, is not drawn. The client draws the field from
            // these cells alone (its blocks have no model).
            Map<BlockCell, Integer> cells = new LinkedHashMap<>();
            for (BlockCell cell : cluster.cells) {
                if (!state.heldOpen.contains(cell)) {
                    cells.put(cell, cluster.delays.getOrDefault(cell, 0));
                }
            }
            if (cells.isEmpty()) {
                continue;
            }
            fields.add(new HullFieldPresentation.Field(cluster.id, cluster.nonce, cluster.phase,
                    BreachFieldMath.bandOf(cluster.integrity, cluster.maxIntegrity), cluster.emitterCell,
                    arrival, cluster.formStart, cluster.formTicks, cluster.projectionTicks, cells));
        }
        return Optional.of(new HullFieldPresentation(ship, state.mode, state.phase, state.phaseStart,
                state.phaseTicks, state.polarize, sections, emitters, fields));
    }

    /**
     * The crew's whole picture of one ship's hull fields.
     *
     * @param ship the ship
     * @return the report, empty when it has no hull field state
     */
    public Optional<HullFieldReport> report(ShipKey ship) {
        Ship state = ships.get(ship);
        if (state == null) {
            return Optional.empty();
        }
        Map<ShieldRegion, HullFieldReport.Section> sections = new EnumMap<>(ShieldRegion.class);
        for (Map.Entry<ShieldRegion, Section> entry : state.sections.entrySet()) {
            Section s = entry.getValue();
            boolean paused = s.capacity > 0 && now - s.lastHitTick
                    < HullFieldTuning.STANDARD.regenPauseTicks();
            sections.put(entry.getKey(), new HullFieldReport.Section(s.state, (int) Math.floor(s.charge), s.capacity,
                    s.regen, paused, s.covered, s.exterior));
        }
        int demand = 0;
        int served = 0;
        List<HullFieldReport.Emitter> emitters = new ArrayList<>();
        for (Emitter emitter : state.emitters.values()) {
            int servedWatts = (int) Math.round(emitter.served * emitter.demand);
            demand += emitter.demand;
            served += servedWatts;
            int held = 0;
            for (Cluster cluster : state.clusters.values()) {
                if (emitter.key.equals(cluster.emitter) && cluster.phase.hasBlocks()) {
                    held++;
                }
            }
            emitters.add(new HullFieldReport.Emitter(emitter.cell, emitter.tuning.grade(), emitter.online(),
                    emitter.heat, emitter.tripped, emitter.demand, servedWatts, emitter.coveredCells, held));
        }
        List<HullFieldReport.Device> devices = new ArrayList<>();
        double rating = 0.0;
        for (Device device : state.devices.values()) {
            int servedWatts = (int) Math.round(device.served * device.demand);
            demand += device.demand;
            served += servedWatts;
            if (device.online()) {
                rating += device.tuning.stableThrustNewtons();
            }
            devices.add(new HullFieldReport.Device(device.cell, device.tuning.grade(), device.online(), device.heat,
                    device.tripped, device.demand, servedWatts));
        }
        List<HullFieldReport.Field> fields = new ArrayList<>();
        for (Cluster cluster : state.clusters.values()) {
            fields.add(new HullFieldReport.Field(cluster.id, cluster.phase, cluster.cells.size(), cluster.integrity,
                    Math.max(1, cluster.maxIntegrity),
                    cluster.phase == BreachFieldPhase.COLLAPSED
                            ? (int) Math.max(0L, Math.min(Integer.MAX_VALUE, cluster.recoverAt - now)) : 0,
                    cluster.emitterCell == null ? new BlockCell(0, 0, 0) : cluster.emitterCell, cluster.fault));
        }
        int progress = state.phaseTicks <= 0 ? 0
                : (int) Math.max(0, Math.min(1000, (now - state.phaseStart) * 1000 / state.phaseTicks));
        HullFieldReport.Stealth stealth = new HullFieldReport.Stealth(state.mode, state.phase, progress, state.load,
                state.stability, state.concealment, rating, !StealthMath.weaponsMayFire(state.mode, state.phase),
                state.stealthFault);
        Optional<ExteriorShell> shell = ports.shells().shell(ship);
        return Optional.of(new HullFieldReport(ship, state.polarize, state.level, sections,
                emitters, devices, fields, stealth, demand, served, shell.map(ExteriorShell::exteriorCount).orElse(0),
                ports.shells().scanning(ship), List.copyOf(state.warnings)));
    }

    private void event(HullFieldEvent happened) {
        // Bounded: a server that never drains (a test, a tick with no replication) keeps only the newest.
        if (events.size() >= MAX_PENDING_EVENTS) {
            events.remove(0);
        }
        events.add(happened);
    }

    /**
     * Takes the events committed since the last call.
     *
     * @return the events, oldest first
     */
    public List<HullFieldEvent> drainEvents() {
        List<HullFieldEvent> drained = List.copyOf(events);
        events.clear();
        return drained;
    }

    /**
     * A version that changes whenever anything a client draws changes.
     *
     * @param ship the ship
     * @return the version, zero for a ship with no state
     */
    public long presentationVersion(ShipKey ship) {
        Ship state = ships.get(ship);
        return state == null ? 0L : state.version;
    }

    /**
     * The exterior shell this system reads for a ship, for the developer tools that aim at her hull.
     *
     * @param ship the ship
     * @return her shell, empty until it has been scanned
     */
    public Optional<ExteriorShell> exteriorShell(ShipKey ship) {
        return ports.shells().shell(ship);
    }

    /** @return the simulation tick this system last ran on: the clock every phase and formation start is stamped in */
    public long now() {
        return now;
    }

    /** @return every ship with hull field state */
    public Set<ShipKey> ships() {
        return Set.copyOf(ships.keySet());
    }

    /** @return field blocks written since the server started */
    public long opsWritten() {
        return opsWritten;
    }

    /** @return field blocks found unowned since the server started */
    public long orphansRemoved() {
        return orphansRemoved;
    }

    // ------------------------------------------------------------------ persistence

    /**
     * Ships whose state changed since they were last persisted, cleared by the call.
     *
     * @return their snapshots
     */
    public List<HullFieldSnapshot> drainDirty() {
        List<HullFieldSnapshot> dirty = new ArrayList<>();
        for (Ship state : ships.values()) {
            if (state.dirty) {
                state.dirty = false;
                snapshot(state).ifPresent(dirty::add);
            }
        }
        return dirty;
    }

    /**
     * Ships retired since the last call, whose stored state must be deleted.
     *
     * @return their keys
     */
    public List<ShipKey> drainRetired() {
        List<ShipKey> drained = List.copyOf(retired);
        retired.clear();
        return drained;
    }

    /**
     * One ship's state as it would be stored now.
     *
     * @param ship the ship
     * @return its snapshot, empty when it has none worth storing
     */
    public Optional<HullFieldSnapshot> snapshot(ShipKey ship) {
        Ship state = ships.get(ship);
        return state == null ? Optional.empty() : snapshot(state);
    }

    private Optional<HullFieldSnapshot> snapshot(Ship state) {
        Map<ShieldRegion, Double> charges = new EnumMap<>(ShieldRegion.class);
        for (Map.Entry<ShieldRegion, Section> entry : state.sections.entrySet()) {
            charges.put(entry.getKey(), entry.getValue().charge);
        }
        List<HullFieldSnapshot.Field> fields = new ArrayList<>();
        // At most a stored file's worth, standing fields first: the ledger is bounded to it already (ledgerLimit),
        // and this keeps a file writable whatever happened.
        List<Cluster> stored = new ArrayList<>(state.clusters.values());
        stored.sort(java.util.Comparator.comparing((Cluster c) -> !c.phase.hasBlocks()));
        for (Cluster cluster : stored) {
            if (cluster.cells.isEmpty() || fields.size() >= MAX_STORED_FIELDS) {
                continue;
            }
            int recover = cluster.phase == BreachFieldPhase.COLLAPSED
                    ? (int) Math.max(0L, Math.min(Integer.MAX_VALUE, cluster.recoverAt - now)) : 0;
            fields.add(new HullFieldSnapshot.Field(cluster.id, cluster.phase,
                    Math.min(cluster.integrity, Math.max(1, cluster.maxIntegrity)), Math.max(1, cluster.maxIntegrity),
                    recover, cluster.cells));
        }
        int remaining = state.phaseTicks <= 0 ? 0
                : (int) Math.max(0L, Math.min(Integer.MAX_VALUE, state.phaseStart + state.phaseTicks - now));
        return Optional.of(new HullFieldSnapshot(state.handle.ship(), state.polarize, state.level,
                charges, state.mode, state.phase, remaining, state.raiseShieldsAfter, fields, state.nextCluster));
    }

    /**
     * Stages stored state for a ship, adopted when it is next seen live.
     *
     * @param snapshot the stored state
     */
    public void install(HullFieldSnapshot snapshot) {
        pendingInstall.put(Objects.requireNonNull(snapshot, "snapshot").ship(), snapshot);
    }

    /**
     * A ship's stored state could not be read: trust none of its fields, let every field block remove itself, and
     * re-seal its durable breaches once it is live.
     *
     * @param ship the ship
     */
    public void storedStateLost(ShipKey ship) {
        pendingInstall.remove(Objects.requireNonNull(ship, "ship"));
        Ship state = ships.get(ship);
        if (state != null) {
            state.recoverFromBreaches = true;
        } else {
            lostOnLoad.add(ship);
        }
    }

    private final Set<ShipKey> lostOnLoad = new LinkedHashSet<>();

    // ------------------------------------------------------------------ internals

    private Ship live(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        now = tick.tick();
        Ship state = ships.get(ship.ship());
        if (state == null) {
            state = new Ship(ship);
            ships.put(ship.ship(), state);
            HullFieldSnapshot stored = pendingInstall.remove(ship.ship());
            if (stored != null) {
                adopt(state, stored);
            }
            if (lostOnLoad.remove(ship.ship())) {
                state.recoverFromBreaches = true;
            }
        } else if (!state.handle.epoch().equals(ship.epoch())) {
            if (ship.supersedes(state.handle)) {
                state.handle = ship;
                state.validated = false;
                state.coverageShell = -1;
            } else {
                return null;
            }
        }
        return state;
    }

    private void adopt(Ship state, HullFieldSnapshot stored) {
        state.polarize = stored.polarized();
        state.level = stored.powerLevel();
        for (Map.Entry<ShieldRegion, Double> entry : stored.charges().entrySet()) {
            double charge = entry.getValue();
            state.sections.get(entry.getKey()).charge = Double.isFinite(charge) ? Math.max(0.0, charge) : 0.0;
        }
        if (state.polarize) {
            for (Section section : state.sections.values()) {
                section.spreadUntil = now;
            }
        }
        state.mode = stored.stealthMode();
        state.phase = stored.stealthPhase();
        state.phaseStart = now;
        state.phaseTicks = stored.phaseRemainingTicks();
        state.raiseShieldsAfter = stored.raiseShieldsAfter();
        if (state.mode == StealthMode.OFF && state.phase != StealthPhase.OFF && state.phase != StealthPhase.RECOVERY) {
            state.phase = StealthPhase.OFF;
        }
        for (HullFieldSnapshot.Field field : stored.fields()) {
            Cluster cluster = new Cluster(field.id(), field.cells());
            cluster.phase = field.phase();
            cluster.integrity = field.integrity();
            cluster.maxIntegrity = field.maxIntegrity();
            cluster.recoverAt = now + field.recoverRemainingTicks();
            cluster.formStart = now;
            // Where its formation arrived is not stored: until an emitter takes it on (and form() or the hand-over
            // in holdFieldPower names the nearest cell), its first cell stands in, so nothing downstream reads null.
            cluster.arrival = cluster.cells.isEmpty() ? null : cluster.cells.get(0);
            state.clusters.put(cluster.id, cluster);
            for (BlockCell cell : cluster.cells) {
                state.owner.putIfAbsent(cell, cluster.id);
            }
        }
        state.nextCluster = Math.max(stored.nextField(),
                state.clusters.keySet().stream().mapToInt(Integer::intValue).max().orElse(0) + 1);
        state.validated = false;
    }

    private void refreshComponents(Ship state) {
        ShipKey ship = state.handle.ship();
        Set<ComponentKey> seen = new HashSet<>();
        for (ComponentRecord record : ports.components().byCapability(ship, HullFieldTypes.HULL_FIELD)) {
            Optional<HullFieldTuning> tuning = HullFieldTypes.tuningOf(record);
            if (tuning.isEmpty()) {
                continue;
            }
            seen.add(record.key());
            Emitter emitter = state.emitters.get(record.key());
            if (emitter == null || !emitter.cell.equals(record.placement().cell())
                    || emitter.tuning != tuning.orElseThrow()) {
                emitter = new Emitter(record.key(), record.placement().cell(), tuning.orElseThrow());
                if (state.polarize) {
                    emitter.activationTick = now;
                }
                state.emitters.put(record.key(), emitter);
            }
            emitter.operational = operational(record);
        }
        state.emitters.keySet().retainAll(seen);
        seen.clear();
        for (ComponentRecord record : ports.components().byCapability(ship, CloakingDeviceTypes.CLOAKING)) {
            Optional<CloakTuning> tuning = CloakingDeviceTypes.tuningOf(record);
            if (tuning.isEmpty()) {
                continue;
            }
            seen.add(record.key());
            Device device = state.devices.get(record.key());
            if (device == null || !device.cell.equals(record.placement().cell())
                    || device.tuning != tuning.orElseThrow()) {
                device = new Device(record.key(), record.placement().cell(), tuning.orElseThrow());
                state.devices.put(record.key(), device);
            }
            device.operational = operational(record);
        }
        state.devices.keySet().retainAll(seen);
    }

    private static boolean operational(ComponentRecord record) {
        return record.operatingState() == ComponentOperatingState.OPERATIONAL
                || record.operatingState() == ComponentOperatingState.DEGRADED;
    }

    private void touch(Ship state) {
        state.dirty = true;
        state.version++;
    }

    private void warn(Ship state, String warning) {
        state.warnings.addFirst(warning);
        while (state.warnings.size() > MAX_WARNINGS) {
            state.warnings.removeLast();
        }
        touch(state);
    }

    private static double distance(BlockCell a, BlockCell b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * The answer to a crew command.
     *
     * @param <T> the applied value
     */
    public record Result<T>(Optional<T> value, Optional<HullFieldFaultCode> fault) {

        public Result {
            Objects.requireNonNull(value, "value");
            Objects.requireNonNull(fault, "fault");
        }

        static <T> Result<T> of(T value) {
            return new Result<>(Optional.of(value), Optional.empty());
        }

        static <T> Result<T> refused(HullFieldFaultCode code) {
            return new Result<>(Optional.empty(), Optional.of(code));
        }

        /** @return true when the command was applied */
        public boolean applied() {
            return value.isPresent();
        }
    }
}
