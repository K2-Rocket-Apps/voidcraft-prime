package dev.voidcraft.replication.tactical;

import dev.voidcraft.contract.tactical.LauncherReadiness;
import dev.voidcraft.contract.tactical.MagazineReadiness;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.PointDefenseMountReadiness;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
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
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponPowerHeatMath;
import dev.voidcraft.model.weapon.WeaponResult;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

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
 * <p>Only the observer's own hull is read: the caller passes the ship the seat is bound to, and the
 * projection has no field another hull could fill. Nothing is read at all for a seat that does not
 * hold {@code WEAPONS}.
 *
 * <p>Stateless and cheap: one pass over three capability indexes of one hull, bounded by the
 * projection's own row ceilings for everything it allocates.
 */
public final class TacticalReadinessProjector {

    /** Server ticks per second, for the whole-second countdowns a console shows. */
    static final int TICKS_PER_SECOND = 20;

    /**
     * Projects one hull's armament for one seat.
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
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(allocation, "allocation");
        Objects.requireNonNull(ship, "ship");
        if (!weaponsPermitted) {
            return Optional.empty();
        }
        List<WeaponMountReadiness> weapons = new ArrayList<>();
        int omittedWeapons = 0;
        int slot = 0;
        for (ComponentRecord record : components.byCapability(ship, WeaponTypes.WEAPON_MOUNT)) {
            slot++;
            if (weapons.size() == TacticalReadinessProjection.MAXIMUM_WEAPONS) {
                omittedWeapons++;
                continue;
            }
            weaponOf(record, slot, allocation).ifPresent(weapons::add);
        }
        List<LauncherReadiness> launchers = new ArrayList<>();
        int omittedLaunchers = 0;
        slot = 0;
        List<ComponentRecord> magazines = components.byCapability(ship, LauncherTypes.MAGAZINE_CAPABILITY);
        for (ComponentRecord record : components.byCapability(ship, LauncherTypes.LAUNCHER_CAPABILITY)) {
            slot++;
            if (launchers.size() == TacticalReadinessProjection.MAXIMUM_LAUNCHERS) {
                omittedLaunchers++;
                continue;
            }
            launcherOf(record, slot, magazines, allocation).ifPresent(launchers::add);
        }
        List<PointDefenseMountReadiness> pointDefense = new ArrayList<>();
        int omittedPointDefense = 0;
        slot = 0;
        for (ComponentRecord record : components.byCapability(ship, PointDefenseTypes.CAPABILITY)) {
            slot++;
            if (pointDefense.size() == TacticalReadinessProjection.MAXIMUM_POINT_DEFENSE) {
                omittedPointDefense++;
                continue;
            }
            pointDefenseOf(record, slot, allocation).ifPresent(pointDefense::add);
        }
        return Optional.of(new TacticalReadinessProjection(
                weapons, saturate(omittedWeapons),
                launchers, saturate(omittedLaunchers),
                pointDefense, saturate(omittedPointDefense)));
    }

    private static Optional<WeaponMountReadiness> weaponOf(
            ComponentRecord record, int slot, Optional<PowerAllocationView> allocation) {
        if (!(record.extension().orElse(null) instanceof WeaponExtension extension)) {
            return Optional.empty();
        }
        WeaponTuning tuning = WeaponTuning.forKind(extension.kind());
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
            power = powerOf(record.key(), WeaponPowerHeatMath.demand(state, tuning), allocation);
        }
        return Optional.of(new WeaponMountReadiness(
                slot,
                extension.kind(),
                blocking,
                displayPermille(state.capacitorCharge(), tuning.capacitorCapacity(), 1000),
                Math.max(1, (int) ((long) tuning.shotEnergyCost() * 1000 / tuning.capacitorCapacity())),
                power,
                state.alarmLevel(),
                heatPermille(state.heat(), tuning.trippingHeat()),
                seconds(state.cooldownRemainingTicks())));
    }

    private static Optional<LauncherReadiness> launcherOf(
            ComponentRecord record,
            int slot,
            List<ComponentRecord> magazines,
            Optional<PowerAllocationView> allocation) {
        if (!(record.extension().orElse(null) instanceof LauncherExtension extension)) {
            return Optional.empty();
        }
        LauncherTuning tuning = LauncherTuning.forKind(extension.chamberedKind());
        LauncherState state = extension.state();
        Optional<ComponentRecord> feeding = magazineFeeding(record.key(), magazines);
        Optional<MagazineReadiness> magazine = feeding.flatMap(TacticalReadinessProjector::magazineOf);
        Optional<LauncherFaultCode> blocking;
        PowerFeed power;
        if (!operational(record)) {
            blocking = Optional.of(LauncherFaultCode.INOPERATIVE);
            power = PowerFeed.IDLE;
        } else {
            blocking = launchBlocking(state, tuning, feeding, magazine);
            power = powerOf(record.key(), LauncherPowerHeatMath.demand(state, tuning), allocation);
        }
        return Optional.of(new LauncherReadiness(
                slot,
                extension.chamberedKind(),
                blocking,
                power,
                state.alarmLevel(),
                heatPermille(state.heat(), tuning.trippingHeat()),
                seconds(state.cooldownRemainingTicks()),
                magazine));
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
        MagazineTuning tuning = MagazineTuning.forKind(state.loadedKind());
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
        PointDefenseTuning tuning = PointDefenseTuning.defaults();
        PointDefenseState state = extension.state();
        boolean operational = operational(record);
        // PointDefenseSystem.declareDemand reserves the engagement watts for every operational mount
        // that is not OFF, every tick; that is the demand the share answers.
        int demand = operational && state.mode() != PointDefenseMode.OFF ? tuning.engagementPowerWatts() : 0;
        return Optional.of(new PointDefenseMountReadiness(
                slot,
                state.mode(),
                operational,
                operational && state.cooldownRemainingTicks() > 0,
                operational ? powerOf(record.key(), demand, allocation) : PowerFeed.IDLE,
                state.alarmLevel(),
                heatPermille(state.heat(), tuning.trippingHeat())));
    }

    /**
     * What the committed allocation did for one consumer.
     *
     * <p>The share is authoritative when it exists: a mount the allocation served in full is
     * {@link PowerFeed#FED} even if the charge it bought has since filled its capacitor. With no
     * share, the mount's own current demand decides between asking for nothing and being unfed.
     */
    static PowerFeed powerOf(ComponentKey key, int currentDemand, Optional<PowerAllocationView> allocation) {
        Optional<PowerConsumerShare> share = allocation.map(view -> view.attached().get(key));
        if (share.isPresent() && share.get().demand() > 0) {
            return share.get().served() >= share.get().demand() ? PowerFeed.FED : PowerFeed.SHORT;
        }
        return currentDemand > 0 ? PowerFeed.UNFED : PowerFeed.IDLE;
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
}
