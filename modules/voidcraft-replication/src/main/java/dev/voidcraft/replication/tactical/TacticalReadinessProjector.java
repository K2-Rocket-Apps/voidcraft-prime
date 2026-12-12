package dev.voidcraft.replication.tactical;

import dev.voidcraft.contract.tactical.BankHold;
import dev.voidcraft.contract.tactical.BankReadiness;
import dev.voidcraft.contract.tactical.LauncherReadiness;
import dev.voidcraft.contract.tactical.MagazineReadiness;
import dev.voidcraft.contract.tactical.PointDefenseMountReadiness;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.firecontrol.ArmamentSlots;
import dev.voidcraft.domain.firecontrol.WeaponBankIndex;
import dev.voidcraft.domain.firecontrol.WeaponBankPlanner;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.launcher.LauncherPowerHeatMath;
import dev.voidcraft.model.launcher.LauncherResult;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.launcher.MagazineTuning;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponPowerHeatMath;
import dev.voidcraft.model.weapon.WeaponResult;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Builds a Tactical seat's view of its own hull's armament from committed component state.
 *
 * <p>Nothing here re-derives a rule the fire path already owns. Whether a mount would fire is asked
 * of the same pure maths the fire path runs — {@link WeaponPowerHeatMath#fire} and
 * {@link LauncherPowerHeatMath#launch} — against the same committed state, and each mount's tuning
 * comes from the same {@code forKind} lookup {@code WeaponSystem} and {@code LauncherSystem} use, so
 * the console's "why not" and the pipeline's refusal are one answer. The power reading is the
 * publishing tick's committed allocation share, not a prediction.
 *
 * <p><b>Version 2</b> (Issue #272, ADR-0071). Each row also carries its mount's class and sector, and
 * whether the seat's own target — handed in, already solved on the server from the seat's own
 * designation — lies in its arc, by the bank-fire planner's own bearing rule
 * ({@link WeaponBankPlanner#bears}). The rows a report carries are the bearing ones first. The bank
 * rows count every mount on the hull, carried or not, so a capital broadside still reads whole.
 *
 * <p>Only the observer's own hull is read: the caller passes the ship the seat is bound to, and the
 * projection has no field another hull could fill. Nothing is read at all for a seat that does not
 * hold {@code WEAPONS}.
 *
 * <p>Stateless and cheap: one pass over three capability indexes of one hull, bounded by the
 * projection's own row ceilings for everything it keeps.
 */
public final class TacticalReadinessProjector {

    /** Server ticks per second, for the whole-second countdowns a console shows. */
    static final int TICKS_PER_SECOND = 20;

    /**
     * Projects one hull's armament for one seat with no target.
     *
     * @param components the component registry the mounts are read from
     * @param allocation the publishing tick's committed power allocation for this hull, if any
     * @param ship the hull the seat is bound to
     * @param weaponsPermitted whether the seat's role holds the {@code WEAPONS} domain
     * @return the report, empty when the seat is not entitled to it
     */
    public Optional<TacticalReadinessProjection> project(
            ComponentRegistry components,
            Optional<PowerAllocationView> allocation,
            ShipKey ship,
            boolean weaponsPermitted) {
        return project(components, allocation, ship, weaponsPermitted, Optional.empty());
    }

    /**
     * Projects one hull's armament for one seat.
     *
     * @param components the component registry the mounts are read from
     * @param allocation the publishing tick's committed power allocation for this hull, if any
     * @param ship the hull the seat is bound to
     * @param weaponsPermitted whether the seat's role holds the {@code WEAPONS} domain
     * @param target where the seat's own designation is believed to be, in this hull's model space,
     *     empty when it holds none
     * @return the report, empty when the seat is not entitled to it
     */
    public Optional<TacticalReadinessProjection> project(
            ComponentRegistry components,
            Optional<PowerAllocationView> allocation,
            ShipKey ship,
            boolean weaponsPermitted,
            Optional<ModelPoint> target) {
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(allocation, "allocation");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(target, "target");
        if (!weaponsPermitted) {
            return Optional.empty();
        }
        Map<WeaponBank, Tally> tallies = new TreeMap<>(Comparator.comparingInt(WeaponBank::index));
        List<WeaponMountReadiness> weapons = new ArrayList<>();
        int slot = 0;
        // Slot order is ArmamentSlots' — the one numbering the Fire key resolves W1 by — so the row
        // the console labels W1 is the mount the key fires, wherever the row sorts.
        for (ComponentRecord record : ArmamentSlots.weapons(components, ship)) {
            slot++;
            Optional<WeaponMountReadiness> row = weaponOf(record, slot, allocation, target);
            if (row.isEmpty()) {
                continue;
            }
            weapons.add(row.get());
            WeaponBankIndex.bankOf(record).ifPresent(bank -> tallies.computeIfAbsent(bank, Tally::new)
                    .weapon(row.get()));
        }
        List<LauncherReadiness> launchers = new ArrayList<>();
        slot = 0;
        List<ComponentRecord> magazines = components.byCapability(ship, LauncherTypes.MAGAZINE_CAPABILITY);
        for (ComponentRecord record : ArmamentSlots.launchers(components, ship)) {
            slot++;
            Optional<LauncherReadiness> row = launcherOf(record, slot, magazines, allocation, target);
            if (row.isEmpty()) {
                continue;
            }
            launchers.add(row.get());
            WeaponBankIndex.bankOf(record).ifPresent(bank -> tallies.computeIfAbsent(bank, Tally::new)
                    .launcher(row.get()));
        }
        List<PointDefenseMountReadiness> pointDefense = new ArrayList<>();
        int omittedPointDefense = 0;
        slot = 0;
        for (ComponentRecord record : components.byCapability(ship, PointDefenseTypes.CAPABILITY)) {
            if (!(record.extension().orElse(null) instanceof PointDefenseExtension)) {
                // Not a mount this report can describe, so not one it counts either: the slot
                // numbering and the omitted count cover exactly the rows the report could carry.
                continue;
            }
            slot++;
            if (pointDefense.size() == TacticalReadinessProjection.MAXIMUM_POINT_DEFENSE) {
                omittedPointDefense++;
                continue;
            }
            pointDefenseOf(record, slot, allocation).ifPresent(pointDefense::add);
        }
        List<WeaponMountReadiness> carriedWeapons = bearingFirst(weapons, WeaponMountReadiness::bearing,
                TacticalReadinessProjection.MAXIMUM_WEAPONS);
        List<LauncherReadiness> carriedLaunchers = bearingFirst(launchers, LauncherReadiness::bearing,
                TacticalReadinessProjection.MAXIMUM_LAUNCHERS);
        List<BankReadiness> banks = new ArrayList<>(tallies.size());
        tallies.values().forEach(tally -> banks.add(tally.row()));
        return Optional.of(new TacticalReadinessProjection(
                carriedWeapons, saturate(weapons.size() - carriedWeapons.size()),
                carriedLaunchers, saturate(launchers.size() - carriedLaunchers.size()),
                pointDefense, saturate(omittedPointDefense),
                target.isPresent(), banks));
    }

    /** The rows a report carries: the bearing ones first, each group in slot order, up to the ceiling. */
    private static <T> List<T> bearingFirst(List<T> rows, java.util.function.Predicate<T> bearing, int ceiling) {
        List<T> ordered = new ArrayList<>(rows.size());
        rows.stream().filter(bearing).forEach(ordered::add);
        rows.stream().filter(bearing.negate()).forEach(ordered::add);
        return List.copyOf(ordered.subList(0, Math.min(ceiling, ordered.size())));
    }

    private static Optional<WeaponMountReadiness> weaponOf(
            ComponentRecord record, int slot, Optional<PowerAllocationView> allocation, Optional<ModelPoint> target) {
        if (!(record.extension().orElse(null) instanceof WeaponExtension extension)) {
            return Optional.empty();
        }
        // In the mount's own class (Issue #271); a standard mount reads exactly as it did.
        WeaponTuning tuning = WeaponTuning.forKind(extension.kind(), record.grade());
        WeaponState state = extension.state();
        Optional<WeaponFaultCode> blocking;
        PowerFeed power;
        if (!operational(record)) {
            blocking = Optional.of(WeaponFaultCode.INOPERATIVE);
            power = PowerFeed.IDLE;
        } else {
            WeaponResult<WeaponState> attempt = WeaponPowerHeatMath.fire(state, tuning);
            blocking = attempt.isAvailable()
                    ? Optional.empty()
                    : Optional.of(attempt.fault().orElseThrow().code());
            power = powerOf(record.key(), allocation);
        }
        boolean bearing = target.filter(point -> WeaponBankPlanner.bears(record.placement().cell().centreInModel(),
                record.placement().forward(), tuning.arcToleranceMilliDegrees(), point)).isPresent();
        return Optional.of(new WeaponMountReadiness(
                slot,
                extension.kind(),
                blocking,
                displayPermille(state.capacitorCharge(), tuning.capacitorCapacity(), 1000),
                Math.max(1, (int) ((long) tuning.shotEnergyCost() * 1000 / tuning.capacitorCapacity())),
                power,
                state.alarmLevel(),
                heatPermille(state.heat(), tuning.trippingHeat()),
                seconds(state.cooldownRemainingTicks()),
                record.grade(),
                BankSector.of(record.placement().forward()),
                bearing));
    }

    private static Optional<LauncherReadiness> launcherOf(
            ComponentRecord record,
            int slot,
            List<ComponentRecord> magazines,
            Optional<PowerAllocationView> allocation,
            Optional<ModelPoint> target) {
        if (!(record.extension().orElse(null) instanceof LauncherExtension extension)) {
            return Optional.empty();
        }
        // A launcher whose class cannot chamber its round (Issue #271) can never launch; it is
        // reported against the standard tube's thresholds for its heat bar, and blocked.
        boolean chambered = LauncherTuning.chambers(extension.chamberedKind(), record.grade());
        LauncherTuning tuning = chambered
                ? LauncherTuning.forKind(extension.chamberedKind(), record.grade())
                : LauncherTuning.forKind(extension.chamberedKind());
        LauncherState state = extension.state();
        Optional<ComponentRecord> feeding = magazineFeeding(record.key(), magazines);
        Optional<MagazineReadiness> magazine = feeding.flatMap(TacticalReadinessProjector::magazineOf);
        Optional<LauncherFaultCode> blocking;
        PowerFeed power;
        if (!operational(record)) {
            blocking = Optional.of(LauncherFaultCode.INOPERATIVE);
            power = PowerFeed.IDLE;
        } else if (!chambered || feeding.filter(fed -> !feedsFireable(record, fed)).isPresent()) {
            blocking = Optional.of(LauncherFaultCode.MUNITION_UNSUPPORTED);
            power = powerOf(record.key(), allocation);
        } else {
            blocking = launchBlocking(state, tuning, feeding, magazine);
            power = powerOf(record.key(), allocation);
        }
        boolean bearing = target.filter(point -> WeaponBankPlanner.bears(record.placement().cell().centreInModel(),
                record.placement().forward(), WeaponBankPlanner.tubeArcMilliDegrees(), point)).isPresent();
        return Optional.of(new LauncherReadiness(
                slot,
                extension.chamberedKind(),
                blocking,
                power,
                state.alarmLevel(),
                heatPermille(state.heat(), tuning.trippingHeat()),
                seconds(state.cooldownRemainingTicks()),
                magazine,
                record.grade(),
                BankSector.of(record.placement().forward()),
                bearing));
    }

    /**
     * The refusal {@code LauncherSystem.requestLaunch} would give, in its own order, for an aim in
     * arc with a target designated: cooldown and heat first, then the magazine.
     */
    private static Optional<LauncherFaultCode> launchBlocking(
            LauncherState state,
            LauncherTuning tuning,
            Optional<ComponentRecord> feeding,
            Optional<MagazineReadiness> magazine) {
        LauncherResult<LauncherState> attempt = LauncherPowerHeatMath.launch(state, tuning);
        if (!attempt.isAvailable()) {
            return Optional.of(attempt.fault().orElseThrow().code());
        }
        if (feeding.isEmpty() || magazine.isEmpty()) {
            // No magazine wired is what the launch path itself answers LAUNCHER_UNKNOWN for; a
            // record whose extension is not a magazine's cannot feed a launch either.
            return Optional.of(LauncherFaultCode.LAUNCHER_UNKNOWN);
        }
        if (!operational(feeding.get())) {
            return Optional.of(LauncherFaultCode.INOPERATIVE);
        }
        if (magazine.get().rounds() == 0) {
            return Optional.of(LauncherFaultCode.MAGAZINE_EMPTY);
        }
        return Optional.empty();
    }

    /** Whether a feeding magazine holds a round this launcher's class can fire. */
    private static boolean feedsFireable(ComponentRecord launcher, ComponentRecord magazine) {
        return !(magazine.extension().orElse(null) instanceof MagazineExtension extension)
                || LauncherTuning.chambers(extension.loadedKind(), launcher.grade());
    }

    private static Optional<ComponentRecord> magazineFeeding(ComponentKey launcher, List<ComponentRecord> magazines) {
        for (ComponentRecord record : magazines) {
            if (record.extension().orElse(null) instanceof MagazineExtension extension
                    && extension.feedsLauncher().filter(launcher::equals).isPresent()) {
                return Optional.of(record);
            }
        }
        return Optional.empty();
    }

    private static Optional<MagazineReadiness> magazineOf(ComponentRecord record) {
        if (!(record.extension().orElse(null) instanceof MagazineExtension extension)) {
            return Optional.empty();
        }
        MagazineState state = extension.state();
        MagazineTuning tuning = MagazineTuning.forKind(state.loadedKind(), record.grade());
        int capacity = Math.min(tuning.capacity(), MagazineReadiness.MAXIMUM_CAPACITY);
        int rounds = Math.min(state.roundsLoaded(), capacity);
        // MagazineState.tickReload starts a fresh round's countdown when none is running, so a
        // magazine below capacity with no countdown is a whole round away, not zero.
        int reloadTicks = rounds >= capacity
                ? 0
                : state.reloadTicksRemaining() > 0 ? state.reloadTicksRemaining() : tuning.reloadTicksPerRound();
        return Optional.of(new MagazineReadiness(
                state.loadedKind(), rounds, capacity, seconds(reloadTicks), operational(record)));
    }

    private static Optional<PointDefenseMountReadiness> pointDefenseOf(
            ComponentRecord record, int slot, Optional<PowerAllocationView> allocation) {
        if (!(record.extension().orElse(null) instanceof PointDefenseExtension extension)) {
            return Optional.empty();
        }
        PointDefenseTuning tuning = PointDefenseTuning.forGrade(record.grade());
        PointDefenseState state = extension.state();
        boolean operational = operational(record);
        return Optional.of(new PointDefenseMountReadiness(
                slot,
                state.mode(),
                operational,
                operational && state.cooldownRemainingTicks() > 0,
                operational ? powerOf(record.key(), allocation) : PowerFeed.IDLE,
                state.alarmLevel(),
                heatPermille(state.heat(), tuning.trippingHeat()),
                record.grade()));
    }

    /**
     * What the committed allocation did for one consumer, in the vocabulary a shield region's feed
     * uses ({@code TacticalStationProjector.feedOf}).
     *
     * <p>The share is the whole answer. A mount the allocation served in full is
     * {@link PowerFeed#FED}, even if the charge it bought has since filled its capacitor. One served
     * nothing because no network reaches it — {@link PowerShedReason#ISOLATED}, a cut conduit — is
     * {@link PowerFeed#UNFED}. Any other shortfall, including a zero share lost to priority or to a
     * degraded solve, is {@link PowerFeed#SHORT}: Engineering's allocation, not wiring. A mount with
     * no share asked for nothing when P3 reserved, and is {@link PowerFeed#IDLE} — even if its demand
     * began later in the tick, when a cooldown ran out in P6 or a repair landed in P8, because
     * whether that demand will be served is next tick's allocation to answer, not this one's.
     */
    static PowerFeed powerOf(ComponentKey key, Optional<PowerAllocationView> allocation) {
        Optional<PowerConsumerShare> share = allocation.map(view -> view.attached().get(key));
        if (share.isEmpty() || share.get().demand() <= 0) {
            return PowerFeed.IDLE;
        }
        PowerConsumerShare served = share.get();
        if (served.served() >= served.demand()) {
            return PowerFeed.FED;
        }
        return served.served() == 0 && served.reason() == PowerShedReason.ISOLATED ? PowerFeed.UNFED : PowerFeed.SHORT;
    }

    private static boolean operational(ComponentRecord record) {
        return record.operatingState() == ComponentOperatingState.OPERATIONAL
                || record.operatingState() == ComponentOperatingState.DEGRADED;
    }

    /** A ratio in permille, floored onto the display step and clamped to {@code ceiling}. */
    static int displayPermille(long value, long of, int ceiling) {
        if (of <= 0 || value <= 0) {
            return 0;
        }
        long permille = Math.min(ceiling, value * 1000 / of);
        if (permille >= ceiling) {
            return ceiling;
        }
        int step = TacticalReadinessProjection.DISPLAY_STEP_PERMILLE;
        return (int) (permille / step * step);
    }

    static int heatPermille(int heat, int trippingHeat) {
        return displayPermille(heat, trippingHeat, TacticalReadinessProjection.MAXIMUM_HEAT_PERMILLE);
    }

    /** Whole seconds, rounded up so a mount one tick from ready never reads as ready. */
    static int seconds(int ticks) {
        if (ticks <= 0) {
            return 0;
        }
        return Math.min(TacticalReadinessProjection.MAXIMUM_SECONDS,
                (ticks + TICKS_PER_SECOND - 1) / TICKS_PER_SECOND);
    }

    private static int saturate(int omitted) {
        return Math.min(omitted, TacticalReadinessProjection.MAXIMUM_OMITTED);
    }

    /** One bank's counts as its mounts are read, in slot order. */
    private static final class Tally {
        private final WeaponBank bank;
        private int mounts;
        private int ready;
        private int bearing;
        private int readyBearing;
        private ComponentGrade grade = ComponentGrade.LIGHT;
        private int heat;
        private int cooldown = Integer.MAX_VALUE;
        private int rounds;
        private final Map<BankHold, Integer> holds = new EnumMap<>(BankHold.class);

        Tally(WeaponBank bank) {
            this.bank = bank;
        }

        void weapon(WeaponMountReadiness row) {
            count(row.ready(), row.bearing(), row.grade(), row.heatPermille());
            if (!row.ready()) {
                BankHold hold = switch (row.blocking().orElseThrow()) {
                    case ON_COOLDOWN -> BankHold.COOLING;
                    // A capacitor charging on a full share is recharging between shots; one charging on
                    // less than it asked for, or on nothing, is waiting on Engineering or on a conduit.
                    case INSUFFICIENT_CHARGE -> row.power() == PowerFeed.UNFED || row.power() == PowerFeed.SHORT
                            ? BankHold.NO_POWER
                            : BankHold.COOLING;
                    case OVERHEATED -> BankHold.OVERHEATED;
                    case INOPERATIVE, WEAPON_UNKNOWN, OUT_OF_ARC, OWN_HULL_IN_LINE -> BankHold.OFFLINE;
                    // ADR-0148: held by the ship's own stealth field, not by the mount.
                    case CLOAKED, STEALTH_RECOVERY -> BankHold.OFFLINE;
                };
                hold(hold, row.cooldownSeconds());
            }
        }

        void launcher(LauncherReadiness row) {
            count(row.ready(), row.bearing(), row.grade(), row.heatPermille());
            row.magazine().ifPresent(magazine -> rounds += magazine.rounds());
            if (!row.ready()) {
                BankHold hold = switch (row.blocking().orElseThrow()) {
                    case ON_COOLDOWN -> BankHold.COOLING;
                    case OVERHEATED -> BankHold.OVERHEATED;
                    // Issue #239: a tube no network reaches has no power; one coming off its cycle or
                    // served short is charging. The ordnance row words it the same way (NO PWR / CHARGE).
                    case UNPOWERED -> row.power() == PowerFeed.UNFED ? BankHold.NO_POWER : BankHold.COOLING;
                    case MAGAZINE_EMPTY, LAUNCHER_UNKNOWN -> BankHold.RELOADING;
                    case INOPERATIVE, OUT_OF_ARC, NO_TARGET_FOR_GUIDED_ROUND, MUNITION_UNSUPPORTED -> BankHold.OFFLINE;
                    case CLOAKED, STEALTH_RECOVERY -> BankHold.OFFLINE;
                };
                int wait = hold == BankHold.RELOADING
                        ? row.magazine().map(MagazineReadiness::reloadSeconds).orElse(0)
                        : row.cooldownSeconds();
                hold(hold, wait);
            }
        }

        private void count(boolean isReady, boolean isBearing, ComponentGrade mountGrade, int mountHeat) {
            mounts++;
            ready += isReady ? 1 : 0;
            bearing += isBearing ? 1 : 0;
            readyBearing += isReady && isBearing ? 1 : 0;
            if (mountGrade.sizeRank() > grade.sizeRank() || mounts == 1) {
                grade = mountGrade;
            }
            heat = Math.max(heat, mountHeat - mountHeat % TacticalReadinessProjection.DISPLAY_STEP_PERMILLE);
        }

        private void hold(BankHold hold, int waitSeconds) {
            holds.merge(hold, 1, Integer::sum);
            if (waitSeconds > 0) {
                cooldown = Math.min(cooldown, waitSeconds);
            }
        }

        BankReadiness row() {
            BankHold hold = BankHold.NONE;
            int most = 0;
            for (Map.Entry<BankHold, Integer> entry : holds.entrySet()) {
                // Most mounts first; a tie goes to the later, more serious word.
                if (entry.getValue() >= most) {
                    most = entry.getValue();
                    hold = entry.getKey();
                }
            }
            int cap = BankReadiness.MAXIMUM_COUNT;
            int shownMounts = Math.min(cap, mounts);
            // Past a byte of mounts the counts saturate; a bank with a mount down must still read one short.
            int shownReady = ready == mounts ? shownMounts : Math.min(shownMounts - 1, ready);
            int shownBearing = Math.min(cap, bearing);
            return new BankReadiness(bank, shownMounts, shownReady, shownBearing,
                    Math.min(Math.min(shownReady, shownBearing), readyBearing), grade, hold, heat,
                    cooldown == Integer.MAX_VALUE ? 0 : Math.min(BankReadiness.MAXIMUM_SECONDS, cooldown),
                    Math.min(cap, rounds));
        }
    }
}
