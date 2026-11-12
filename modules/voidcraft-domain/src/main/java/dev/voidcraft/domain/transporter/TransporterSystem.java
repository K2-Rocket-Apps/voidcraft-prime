package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.transporter.PatternBufferRatings;
import dev.voidcraft.model.transporter.TransporterPowerHeatMath;
import dev.voidcraft.model.transporter.TransporterPowerHeatMath.DemandState;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;

/**
 * Every ship's transporter installations (ADR-0152): which parts each core binds, what each core and buffer asks the
 * power allocator for, whether it was served, and each core's heat.
 *
 * <p><b>Where it runs in the tick.</b> P3 {@link #declareDemand} rebinds a ship's installations when her transporter
 * parts changed and reserves each in-service core's and buffer's watts on the allocator (the same-tick transient idiom
 * hull fields use); P6 {@link #step} reads what P5 served, decides each installation OFFLINE or IDLE, and cools its
 * core. Operations arrive in T3; until then an installation is never anything but OFFLINE or IDLE and its heat only
 * falls.
 *
 * <p><b>Bounded.</b> Each tick reads only the ship's transporter components through the capability index, never her
 * blocks; binding runs only when the signature of those components (keys, cells, types, classes, states) changes.
 */
@CalledOn(ThreadRole.GAME)
public final class TransporterSystem {

    /** Reserves and reads one load's watts. */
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

        /**
         * The port over the authoritative allocator: same-tick transient reservations, and what its last P5 solve
         * served each attached load.
         *
         * @param allocation the power allocator
         * @return the port
         */
        static PowerPort ofAllocation(PowerAllocationSystem allocation) {
            Objects.requireNonNull(allocation, "allocation");
            return new PowerPort() {
                @Override
                public void reserve(ShipHandle ship, ComponentKey component, int watts) {
                    allocation.reserveTransient(ship, component, watts);
                }

                @Override
                public OptionalDouble served(ShipKey ship, ComponentKey component) {
                    PowerConsumerShare share = allocation.last(ship)
                            .map(view -> view.attached().get(component)).orElse(null);
                    return share == null ? OptionalDouble.empty() : OptionalDouble.of(share.served());
                }
            };
        }
    }

    /** An installation's power state. */
    public enum InstallationState {
        /** The core is destroyed, inoperative, or not served its idle watts. */
        OFFLINE,
        /** Served and waiting. */
        IDLE
    }

    /**
     * What one installation is, for presentation, diagnostics and later phases.
     *
     * @param installation the bound parts
     * @param state OFFLINE or IDLE
     * @param coreDemand the watts the core asked for this tick
     * @param coreServed the watts the last solve served the core
     * @param heat the core's heat units
     * @param tripped whether the heat trip holds
     * @param alarm the heat's alarm level
     * @param servedBuffers the in-service buffers the last solve served their idle watts, in key order
     */
    public record InstallationView(TransporterInstallations.Installation installation, InstallationState state,
            int coreDemand, double coreServed, int heat, boolean tripped, ThermalAlarmLevel alarm,
            List<ComponentKey> servedBuffers) {

        public InstallationView {
            Objects.requireNonNull(installation, "installation");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(alarm, "alarm");
            servedBuffers = List.copyOf(servedBuffers);
        }
    }

    /** How one transporter block looks: what its {@code condition} block state shows. */
    public enum PartCondition {
        /** Served and working: the idle glow. */
        ACTIVE,
        /** Dark: unbound, unpowered, inoperative, or its installation is OFFLINE. */
        OFFLINE,
        /** Working but DEGRADED: the damaged flicker. */
        DAMAGED
    }

    private final ComponentRegistry components;
    private java.util.function.BiPredicate<ShipKey, ComponentKey> brigHolding = (ship, brig) -> false;
    private java.util.function.BiPredicate<ShipKey, ComponentKey> projectorWanted = (ship, key) -> false;
    private java.util.function.BiPredicate<ShipKey, ComponentKey> beaconWanted = (ship, key) -> false;
    private final Map<ShipKey, Map<ComponentKey, Integer>> projectorAsked = new HashMap<>();
    private final Map<ShipKey, Map<ComponentKey, Integer>> brigAsked = new HashMap<>();
    private final PowerPort power;
    private final InhibitorFields inhibitors;
    private final Map<ShipKey, ShipState> ships = new HashMap<>();

    /**
     * @param components the component index, read by capability
     * @param power the allocator's reserve and served views
     */
    public TransporterSystem(ComponentRegistry components, PowerPort power) {
        this.components = Objects.requireNonNull(components, "components");
        this.power = Objects.requireNonNull(power, "power");
        this.inhibitors = new InhibitorFields(components, power);
    }

    /**
     * @param ship the ship
     * @return her transport inhibitors, in key order
     */
    public List<ComponentRecord> inhibitorsOf(ShipKey ship) {
        List<ComponentRecord> inhibitors = new ArrayList<>(components.byCapability(
                Objects.requireNonNull(ship, "ship"), TransporterTypes.INHIBITION));
        inhibitors.sort(java.util.Comparator.comparingLong(record -> record.key().value()));
        return inhibitors;
    }

    /** @return every ship's transport inhibitors: their modes and the rooms they protect */
    public InhibitorFields inhibitors() {
        return inhibitors;
    }

    /**
     * P3: rebinds the ship's installations if her parts changed, then reserves each in-service core's idle watts and
     * each in-service buffer's idle watts.
     *
     * @param ship the incarnation
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareDemand(ShipHandle ship) {
        declareDemand(ship, core -> DemandState.IDLE);
    }

    /**
     * P3, as {@link #declareDemand(ShipHandle)}, with each core's demand state chosen by its operation: TARGETING
     * while a target is chosen and locked, PRE_CHARGING while the capacitor fills, SEQUENCE through a transport (when
     * its buffers draw their active watts too), OFFLINE in STANDBY.
     *
     * @param ship the incarnation
     * @param stateOf each in-service core's demand state, by core key
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareDemand(ShipHandle ship, java.util.function.Function<ComponentKey, DemandState> stateOf) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(stateOf, "stateOf");
        // An inhibitor needs no core: it reserves its own watts (ADR-0152 Amendments 9 and 15).
        inhibitors.declareDemand(ship);
        declareProjectors(ship);
        declareBeacons(ship);
        List<ComponentRecord> cores = components.byCapability(ship.ship(), TransporterTypes.CONTROL);
        if (cores.isEmpty()) {
            ships.remove(ship.ship());
            return;
        }
        List<ComponentRecord> parts = components.byCapability(ship.ship(), TransporterTypes.BINDABLE);
        ShipState state = ships.computeIfAbsent(ship.ship(), key -> new ShipState());
        List<PartSignature> signature = signature(cores, parts);
        if (state.installations == null || !signature.equals(state.signature)) {
            state.installations = TransporterInstallations.bind(cores, parts);
            state.signature = signature;
            state.cores.keySet().retainAll(state.installations.stream().map(i -> i.core().key()).toList());
        }
        for (TransporterInstallations.Installation installation : state.installations) {
            CoreState core = state.cores.computeIfAbsent(installation.core().key(), key -> new CoreState());
            boolean inService = TransporterInstallations.inService(installation.core());
            DemandState wanted = inService ? Objects.requireNonNull(stateOf.apply(installation.core().key()),
                    "demand state") : DemandState.OFFLINE;
            core.demand = TransporterPowerHeatMath.demandWatts(installation.tuning(), wanted);
            if (core.demand > 0) {
                power.reserve(ship, installation.core().key(), core.demand);
            }
            core.bufferDemand = new LinkedHashMap<>();
            if (wanted == DemandState.OFFLINE) {
                continue;
            }
            for (ComponentRecord brig : installation.brigs()) {
                // A brig receiver draws its own watts whatever its core does (plan section 5.12): a prisoner is held
                // by the receiver's power, not the core's.
                if (TransporterInstallations.inService(brig)) {
                    int watts = brigHolding.test(ship.ship(), brig.key()) ? TransporterTypes.BRIG_HOLDING_WATTS
                            : TransporterTypes.BRIG_IDLE_WATTS;
                    power.reserve(ship, brig.key(), watts);
                    brigAsked.computeIfAbsent(ship.ship(), key -> new HashMap<>()).put(brig.key(), watts);
                }
            }
            for (ComponentRecord buffer : installation.buffers()) {
                if (TransporterInstallations.inService(buffer)) {
                    PatternBufferRatings ratings = PatternBufferRatings.of(buffer.grade());
                    int watts = wanted == DemandState.SEQUENCE ? ratings.activeWatts() : ratings.idleWatts();
                    core.bufferDemand.put(buffer.key(), watts);
                    power.reserve(ship, buffer.key(), watts);
                }
            }
        }
    }

    /** Plan section 5.9: a beacon on a ship draws its charging watts while its cell is below full. */
    private void declareBeacons(ShipHandle ship) {
        for (ComponentRecord beacon : components.byCapability(ship.ship(), TransporterTypes.BEACON_SIGNAL)) {
            if (TransporterInstallations.inService(beacon) && beaconWanted.test(ship.ship(), beacon.key())) {
                power.reserve(ship, beacon.key(), dev.voidcraft.model.transporter.BeaconRatings.CHARGE_WATTS);
            }
        }
    }

    /**
     * Tells the system which beacons are below full and ask for their charging watts (plan section 5.9).
     *
     * @param wanted whether a ship's beacon component wants charge
     */
    public void useBeacons(java.util.function.BiPredicate<ShipKey, ComponentKey> wanted) {
        this.beaconWanted = Objects.requireNonNull(wanted, "wanted");
    }

    /**
     * @param ship a ship
     * @param beacon one of her beacon components
     * @return the watts her power served it in the last solve
     */
    public double beaconServed(ShipKey ship, ComponentKey beacon) {
        return power.served(ship, beacon).orElse(0.0);
    }

    /** Plan section 5.7: a projector table draws its watts while it shows a console's hologram. */
    private void declareProjectors(ShipHandle ship) {
        Map<ComponentKey, Integer> projectors = new HashMap<>();
        for (ComponentRecord projector : components.byCapability(ship.ship(), TransporterTypes.PROJECTION)) {
            if (TransporterInstallations.inService(projector) && projectorWanted.test(ship.ship(), projector.key())) {
                int watts = dev.voidcraft.model.transporter.ProjectorRatings.of(projector.grade()).watts();
                power.reserve(ship, projector.key(), watts);
                projectors.put(projector.key(), watts);
            }
        }
        if (projectors.isEmpty()) {
            projectorAsked.remove(ship.ship());
        } else {
            projectorAsked.put(ship.ship(), projectors);
        }
    }

    /**
     * Tells the system which projector tables are bound to a console (plan section 5.7), so they ask for their watts.
     *
     * @param wanted whether a ship's table is bound to one of her transporter consoles
     */
    public void useProjectors(java.util.function.BiPredicate<ShipKey, ComponentKey> wanted) {
        this.projectorWanted = Objects.requireNonNull(wanted, "wanted");
    }

    /**
     * @param ship a ship
     * @return her projector tables, in key order
     */
    public List<ComponentRecord> projectorsOf(ShipKey ship) {
        List<ComponentRecord> tables = new ArrayList<>(components.byCapability(ship, TransporterTypes.PROJECTION));
        tables.sort(java.util.Comparator.comparingLong(record -> record.key().value()));
        return tables;
    }

    /**
     * Whether a projector table is in service and was served the watts it asked for in the last solve: it draws the
     * hologram; else its console's own projector does (plan section 5.7).
     *
     * @param ship the ship
     * @param projector the table
     * @return whether it works
     */
    public boolean projectorServed(ShipKey ship, ComponentKey projector) {
        Integer asked = projectorAsked.getOrDefault(ship, Map.of()).get(projector);
        return asked != null && power.served(ship, projector).orElse(0.0) + 0.5 >= asked;
    }

    /**
     * Tells the system which brig receivers hold someone, so they ask for their holding watts.
     *
     * @param holding whether a ship's brig receiver holds a prisoner
     */
    public void useBrigHolding(java.util.function.BiPredicate<ShipKey, ComponentKey> holding) {
        this.brigHolding = Objects.requireNonNull(holding, "holding");
    }

    /**
     * Whether a brig receiver is in service and was served the watts it asked for in the last solve.
     *
     * @param ship the ship
     * @param brig the receiver
     * @return whether it works
     */
    public boolean brigServed(ShipKey ship, ComponentKey brig) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(brig, "brig");
        for (ComponentRecord record : components.byCapability(ship, TransporterTypes.BINDABLE)) {
            if (record.key().equals(brig)) {
                if (!TransporterTypes.BRIG_RECEIVER.equals(record.typeId())
                        || !TransporterInstallations.inService(record)) {
                    return false;
                }
                // Against what it asked for in the solve that served it: a receiver that has just taken a prisoner
                // asks for its holding watts from the next solve on.
                Integer asked = brigAsked.getOrDefault(ship, Map.of()).get(brig);
                return asked != null && power.served(ship, brig).orElse(0.0) + 0.5 >= asked;
            }
        }
        return false;
    }

    /**
     * Whether a hostile transport into or out of a point of a ship is refused by one of her inhibitors (plan section
     * 5.8): {@link InhibitorFields#covers} for a transport not friendly to her.
     *
     * @param ship the ship
     * @param at a point in her model space
     * @return whether an inhibitor refuses a hostile transport there
     */
    public boolean inhibited(ShipKey ship, dev.voidcraft.model.space.ModelPoint at) {
        return inhibitors.covers(ship, at, false);
    }

    /**
     * Whether a transport into or out of a point of a ship is refused by one of her inhibitors (plan section 5.8).
     *
     * @param ship the ship
     * @param at a point in her model space
     * @param friendly whether the installation doing the transport is hers or friendly to her
     * @return whether an inhibitor refuses it: any in LOCKDOWN, or one in HOSTILE_ONLY when it is not friendly
     */
    public boolean inhibited(ShipKey ship, dev.voidcraft.model.space.ModelPoint at, boolean friendly) {
        return inhibitors.covers(ship, at, friendly);
    }

    /**
     * P6: reads what P5 served each core, decides each installation's state, and cools each core.
     *
     * @param ship the ship
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public void step(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        inhibitors.step(ship);
        ShipState state = ships.get(ship);
        if (state == null || state.installations == null) {
            return;
        }
        for (TransporterInstallations.Installation installation : state.installations) {
            CoreState core = state.cores.computeIfAbsent(installation.core().key(), key -> new CoreState());
            core.served = power.served(ship, installation.core().key()).orElse(0.0);
            boolean inService = TransporterInstallations.inService(installation.core());
            core.state = inService && core.demand > 0 && core.served + 0.5 >= core.demand
                    ? InstallationState.IDLE : InstallationState.OFFLINE;
            core.servedBuffers = new ArrayList<>();
            for (ComponentRecord buffer : installation.buffers()) {
                Integer asked = core.bufferDemand.get(buffer.key());
                if (asked != null && TransporterInstallations.inService(buffer)
                        && power.served(ship, buffer.key()).orElse(0.0) + 0.5 >= asked) {
                    core.servedBuffers.add(buffer.key());
                }
            }
            core.heat = TransporterPowerHeatMath.cool(installation.tuning(), core.heat);
            core.tripped = TransporterPowerHeatMath.tripped(installation.tuning(), core.heat, core.tripped);
        }
    }

    /**
     * @param ship the ship
     * @return her installations as they stand, in core key order; empty when she has none
     */
    public List<InstallationView> installationsOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        ShipState state = ships.get(ship);
        if (state == null || state.installations == null) {
            return List.of();
        }
        List<InstallationView> views = new ArrayList<>();
        for (TransporterInstallations.Installation installation : state.installations) {
            CoreState core = state.cores.getOrDefault(installation.core().key(), new CoreState());
            views.add(new InstallationView(installation, core.state, core.demand, core.served, core.heat,
                    core.tripped, TransporterPowerHeatMath.alarmOf(installation.tuning(), core.heat, core.tripped),
                    core.servedBuffers));
        }
        return List.copyOf(views);
    }

    /**
     * How every transporter block of a ship should look, from the last {@link #step}: a bound part glows while its
     * installation is IDLE and it is in service (a buffer only while it was served too), flickers while it is DEGRADED,
     * and is dark otherwise. A part no core binds is dark. Destroyed parts are left out: their block is gone.
     *
     * @param ship the ship
     * @return each part's cell and look, in no particular order; empty when she has no installation
     */
    public Map<BlockCell, PartCondition> appearanceOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Map<BlockCell, PartCondition> looks = new LinkedHashMap<>();
        for (ComponentRecord part : components.byCapability(ship, TransporterTypes.BINDABLE)) {
            looks.put(part.placement().cell(), PartCondition.OFFLINE);
        }
        for (InstallationView view : installationsOf(ship)) {
            boolean idle = view.state() == InstallationState.IDLE;
            TransporterInstallations.Installation installation = view.installation();
            looks.put(installation.core().placement().cell(), lookOf(installation.core(), idle));
            for (List<ComponentRecord> parts : List.of(installation.pads(), installation.emitters())) {
                for (ComponentRecord part : parts) {
                    looks.put(part.placement().cell(), lookOf(part, idle));
                }
            }
            for (ComponentRecord buffer : installation.buffers()) {
                looks.put(buffer.placement().cell(),
                        lookOf(buffer, idle && view.servedBuffers().contains(buffer.key())));
            }
            for (ComponentRecord brig : installation.brigs()) {
                // A brig receiver is lit by its own watts, not its core's (plan section 5.12).
                looks.put(brig.placement().cell(), lookOf(brig, brigServed(ship, brig.key())));
            }
        }
        for (ComponentRecord inhibitor : components.byCapability(ship, TransporterTypes.INHIBITION)) {
            // An inhibitor is lit while it is on and served (plan section 5.8).
            looks.put(inhibitor.placement().cell(), lookOf(inhibitor, inhibitors.working(ship, inhibitor)));
        }
        looks.values().removeIf(Objects::isNull);
        return looks;
    }

    private static PartCondition lookOf(ComponentRecord part, boolean lit) {
        if (part.operatingState() == ComponentOperatingState.DESTROYED) {
            return null;
        }
        if (!lit || !TransporterInstallations.inService(part)) {
            return PartCondition.OFFLINE;
        }
        return part.operatingState() == ComponentOperatingState.DEGRADED
                ? PartCondition.DAMAGED : PartCondition.ACTIVE;
    }

    /**
     * Adds the heat of an operation's spent energy to a core (P6 or P8); the trip latches at once.
     *
     * @param ship the ship
     * @param core the core
     * @param heat heat units, not negative
     */
    public void addHeat(ShipKey ship, ComponentKey core, int heat) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(core, "core");
        if (heat < 0) {
            throw new IllegalArgumentException("heat must not be negative, got " + heat);
        }
        ShipState state = ships.get(ship);
        if (state == null || state.installations == null) {
            return;
        }
        for (TransporterInstallations.Installation installation : state.installations) {
            if (installation.core().key().equals(core)) {
                CoreState held = state.cores.computeIfAbsent(core, key -> new CoreState());
                held.heat = (int) Math.min(Integer.MAX_VALUE, (long) held.heat + heat);
                held.tripped = TransporterPowerHeatMath.tripped(installation.tuning(), held.heat, held.tripped);
                return;
            }
        }
    }

    /**
     * One installation as it stands.
     *
     * @param ship the ship
     * @param core its core
     * @return its view, empty when no installation has that core
     */
    public java.util.Optional<InstallationView> installationOf(ShipKey ship, ComponentKey core) {
        Objects.requireNonNull(core, "core");
        return installationsOf(ship).stream().filter(view -> view.installation().core().key().equals(core))
                .findFirst();
    }

    /**
     * Every pad on a ship, bound to a core or not, in key order: a transport may arrive on any of them.
     *
     * @param ship the ship
     * @return her pads
     */
    public List<ComponentRecord> padsOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        List<ComponentRecord> pads = new ArrayList<>();
        for (ComponentRecord part : components.byCapability(ship, TransporterTypes.BINDABLE)) {
            if (part.typeId().equals(TransporterTypes.PAD)) {
                pads.add(part);
            }
        }
        pads.sort(java.util.Comparator.comparingLong(pad -> pad.key().value()));
        return pads;
    }

    /**
     * Drops a retired ship.
     *
     * @param ship the ship
     */
    public void forget(ShipKey ship) {
        ships.remove(Objects.requireNonNull(ship, "ship"));
        brigAsked.remove(ship);
        projectorAsked.remove(ship);
        inhibitors.forget(ship);
    }

    private static List<PartSignature> signature(List<ComponentRecord> cores, List<ComponentRecord> parts) {
        List<PartSignature> signature = new ArrayList<>(cores.size() + parts.size());
        for (List<ComponentRecord> list : List.of(cores, parts)) {
            for (ComponentRecord record : list) {
                signature.add(new PartSignature(record.key(), record.placement().cell(), record.typeId(),
                        record.grade(), record.operatingState()));
            }
        }
        return List.copyOf(signature);
    }

    /** What binding depends on, compared exactly so a change is never missed. */
    private record PartSignature(ComponentKey key, BlockCell cell,
            ComponentTypeId type, ComponentGrade grade,
            ComponentOperatingState state) {
    }

    private static final class ShipState {
        private List<TransporterInstallations.Installation> installations;
        private List<PartSignature> signature = List.of();
        private final Map<ComponentKey, CoreState> cores = new LinkedHashMap<>();
    }

    private static final class CoreState {
        private InstallationState state = InstallationState.OFFLINE;
        private int demand;
        private double served;
        private int heat;
        private boolean tripped;
        private List<ComponentKey> servedBuffers = List.of();
        private Map<ComponentKey, Integer> bufferDemand = new LinkedHashMap<>();
    }
}
