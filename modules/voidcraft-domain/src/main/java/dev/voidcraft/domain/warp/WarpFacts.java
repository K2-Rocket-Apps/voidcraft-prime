package dev.voidcraft.domain.warp;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.warp.Warp.Kind;
import dev.voidcraft.model.warp.WarpFactors;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Everything the warp state machine is told about one ship on one tick (ADR-0171 D4), gathered by the runtime from
 * committed state: her route, her drive, her reactors, her condition and where she is. The machine decides only from
 * this record and its own, so every guard and every transition is a pure function a test can drive.
 *
 * @param enabled whether the operator allows warp
 * @param route the route's status and the warp leg it offers from where she is
 * @param drive her warp coils
 * @param core her reactors
 * @param navigationOk whether her Helm, computer core and search sensors are intact
 * @param critical whether her condition is critical (ADR-0068)
 * @param destroyed whether she is destroyed or mission killed (ADR-0121); an ordinary warp is refused for either
 * @param speedMetresPerSecond her speed through space
 * @param inSpace whether she is in open space (the space dimension, not a surface world)
 * @param inGravityWell whether she is inside a body's approach radius
 * @param blockers the names of systems holding state that cannot go to warp
 * @param policyHold whether a match or scenario holds her
 * @param destinationAvailable whether the leg's far end can take her now (registry, arrival clear, corridor slot)
 * @param bubbleFull whether more is inside her bubble than a warp carries
 * @param missionKilledOnly whether {@code destroyed} is only a mission kill (ADR-0121's MISSION_KILLED: weapons,
 *     propulsion or power capability lost) and not her terminal destruction. ADR-0171 Amendment 5: an emergency warp
 *     overrides a mission kill, never a destruction. False whenever {@code destroyed} is false.
 * @param linedUp whether her bow points down her lane and has stopped turning; an ordinary warp is not READY until it
 *     does, so she is always seen to turn onto her heading before she goes
 * @param driveCores her Transwarp and Riptide cores (ADR-0185); not {@code core}, which is her reactors
 * @param laneRules the drive each lane needs (ADR-0194), read from the charts each tick, so a lane in hand after a
 *     restart is held to the rule of the charts it is flown under, and nothing of it is saved
 */
public record WarpFacts(boolean enabled, RouteFact route, DriveFacts drive, CoreFacts core, boolean navigationOk,
        boolean critical, boolean destroyed, double speedMetresPerSecond, boolean inSpace, boolean inGravityWell,
        List<String> blockers, boolean policyHold, boolean destinationAvailable,
        boolean bubbleFull, boolean missionKilledOnly, boolean linedUp, DriveCoreFacts driveCores,
        LaneRules laneRules) {

    /** ADR-0194: the drive a lane needs, by its key; empty for an ordinary lane, and for an in-system jump. */
    @FunctionalInterface
    public interface LaneRules {
        /** No lane needs a drive: every lane as it was before ADR-0194. */
        LaneRules NONE = lane -> Optional.empty();

        /**
         * @param lane a lane's key
         * @return the drive it needs, never {@link Kind#NORMAL}; empty when it needs none
         */
        Optional<Kind> requiredDrive(CelestialKey lane);
    }

    public WarpFacts {
        Objects.requireNonNull(laneRules, "laneRules");
        Objects.requireNonNull(route, "route");
        Objects.requireNonNull(drive, "drive");
        Objects.requireNonNull(core, "core");
        Objects.requireNonNull(driveCores, "driveCores");
        blockers = List.copyOf(Objects.requireNonNull(blockers, "blockers"));
        if (!Double.isFinite(speedMetresPerSecond) || speedMetresPerSecond < 0) {
            throw new IllegalArgumentException("speed must be finite and non-negative");
        }
        if (missionKilledOnly && !destroyed) {
            throw new IllegalArgumentException("a mission kill is one kind of out-of-the-fight");
        }
    }

    /** The facts with no lane rule, as every lane was before ADR-0194. */
    public WarpFacts(boolean enabled, RouteFact route, DriveFacts drive, CoreFacts core, boolean navigationOk,
            boolean critical, boolean destroyed, double speedMetresPerSecond, boolean inSpace, boolean inGravityWell,
            List<String> blockers, boolean policyHold, boolean destinationAvailable, boolean bubbleFull,
            boolean missionKilledOnly, boolean linedUp, DriveCoreFacts driveCores) {
        this(enabled, route, drive, core, navigationOk, critical, destroyed, speedMetresPerSecond, inSpace,
                inGravityWell, blockers, policyHold, destinationAvailable, bubbleFull, missionKilledOnly, linedUp,
                driveCores, LaneRules.NONE);
    }

    /**
     * @param rules the drive each lane needs
     * @return these facts under those lane rules
     */
    public WarpFacts withLaneRules(LaneRules rules) {
        return new WarpFacts(enabled, route, drive, core, navigationOk, critical, destroyed, speedMetresPerSecond,
                inSpace, inGravityWell, blockers, policyHold, destinationAvailable, bubbleFull, missionKilledOnly,
                linedUp, driveCores, rules);
    }

    /**
     * @param fact a route
     * @return these facts with that route
     */
    public WarpFacts withRoute(RouteFact fact) {
        return new WarpFacts(enabled, fact, drive, core, navigationOk, critical, destroyed, speedMetresPerSecond,
                inSpace, inGravityWell, blockers, policyHold, destinationAvailable, bubbleFull, missionKilledOnly,
                linedUp, driveCores, laneRules);
    }

    /**
     * ADR-0194: whether a leg may be flown by a drive now: a lane that needs a drive is flown only by that drive,
     * with its core working.
     *
     * @param leg a leg
     * @param way the drive she would fly it by
     * @return whether she may
     */
    public boolean laneFlownBy(WarpLeg leg, Kind way) {
        return laneRules.requiredDrive(leg.lane()).map(need -> need == way && driveCores.available(need))
                .orElse(true);
    }

    /** The facts of a ship with no Transwarp or Riptide core, as every ship was before ADR-0185. */
    public WarpFacts(boolean enabled, RouteFact route, DriveFacts drive, CoreFacts core, boolean navigationOk,
            boolean critical, boolean destroyed, double speedMetresPerSecond, boolean inSpace, boolean inGravityWell,
            List<String> blockers, boolean policyHold, boolean destinationAvailable, boolean bubbleFull,
            boolean missionKilledOnly, boolean linedUp) {
        this(enabled, route, drive, core, navigationOk, critical, destroyed, speedMetresPerSecond, inSpace,
                inGravityWell, blockers, policyHold, destinationAvailable, bubbleFull, missionKilledOnly, linedUp,
                DriveCoreFacts.none());
    }

    /** The facts of a ship already pointing down her lane. */
    public WarpFacts(boolean enabled, RouteFact route, DriveFacts drive, CoreFacts core, boolean navigationOk,
            boolean critical, boolean destroyed, double speedMetresPerSecond, boolean inSpace, boolean inGravityWell,
            List<String> blockers, boolean policyHold, boolean destinationAvailable, boolean bubbleFull,
            boolean missionKilledOnly) {
        this(enabled, route, drive, core, navigationOk, critical, destroyed, speedMetresPerSecond, inSpace,
                inGravityWell, blockers, policyHold, destinationAvailable, bubbleFull, missionKilledOnly, true);
    }

    /**
     * The facts as they were before ADR-0171 Amendment 5: {@code destroyed} is taken as her terminal destruction, so
     * an emergency warp is refused for it too.
     */
    public WarpFacts(boolean enabled, RouteFact route, DriveFacts drive, CoreFacts core, boolean navigationOk,
            boolean critical, boolean destroyed, double speedMetresPerSecond, boolean inSpace, boolean inGravityWell,
            List<String> blockers, boolean policyHold, boolean destinationAvailable, boolean bubbleFull) {
        this(enabled, route, drive, core, navigationOk, critical, destroyed, speedMetresPerSecond, inSpace,
                inGravityWell, blockers, policyHold, destinationAvailable, bubbleFull, false);
    }

    /** @return whether she is destroyed outright (ADR-0121's terminal DESTROYED), which nothing overrides */
    public boolean wrecked() {
        return destroyed && !missionKilledOnly;
    }

    /**
     * ADR-0185: the highest factor she can fly a drive at: her coils' top, held to her core's for a drive that has
     * one (a light core reaches factor 3 whatever coils she carries).
     *
     * @param kind a drive
     * @return its top factor, 1 to 9
     */
    public int topFactor(Kind kind) {
        int coils = drive.coilTop();
        return driveCores.grade(kind).map(grade -> Math.min(coils, WarpFactors.top(grade))).orElse(coils);
    }

    /** The confirmed route, as {@code RoutePlanBook.check} answers it, and the warp leg it offers from here. */
    public enum RouteStatus { NONE, CURRENT, STALE, SUPERSEDED }

    /**
     * @param status the route's status
     * @param warpLeg the route's warp leg starting at the system she is in, if it has one
     * @param hasWarpLeg whether the route has any warp leg at all (so a missing one here means she is elsewhere)
     */
    public record RouteFact(RouteStatus status, Optional<WarpLeg> warpLeg, boolean hasWarpLeg) {
        public RouteFact {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(warpLeg, "warpLeg");
        }

        public static RouteFact none() {
            return new RouteFact(RouteStatus.NONE, Optional.empty(), false);
        }
    }

    /**
     * Her warp coils this tick.
     *
     * @param coils intact coils
     * @param damaged coils below full health or not operational
     * @param chargeWatts what the coils demand while charging
     * @param sustainWatts what they demand in transit
     * @param servedWatts what the allocator served them on the last solve
     * @param coolingMicroPerTick how much coil heat (millionths of the limit) her coolant sheds a tick
     * @param heatMicroAtRated how much coil heat a tick served the full charge watts adds (millionths of the limit);
     *     a tick served less adds the same share of it
     * @param requiredWattTicks the field a full charge holds for the leg she would fly (her drive model's)
     * @param transitTicks how long the leg's transit lasts (her drive model's)
     * @param coilTop the top factor of the lowest class among her working coils (ADR-0185), 1 to 9; a standard coil's
     *     when none works
     */
    public record DriveFacts(int coils, int damaged, long chargeWatts, long sustainWatts, long servedWatts,
            long coolingMicroPerTick, long heatMicroAtRated, long requiredWattTicks, long transitTicks, int coilTop) {
        public DriveFacts {
            if (coils < 0 || damaged < 0 || chargeWatts < 0 || sustainWatts < 0 || servedWatts < 0
                    || coolingMicroPerTick < 0 || heatMicroAtRated < 0 || requiredWattTicks < 0
                    || transitTicks < 0) {
                throw new IllegalArgumentException("drive facts are non-negative");
            }
            if (coilTop < WarpFactors.MIN || coilTop > WarpFactors.MAX) {
                throw new IllegalArgumentException("a top factor is 1 to 9, not " + coilTop);
            }
        }

        /** Her coils as they were before ADR-0185: standard coils, top factor 5. */
        public DriveFacts(int coils, int damaged, long chargeWatts, long sustainWatts, long servedWatts,
                long coolingMicroPerTick, long heatMicroAtRated, long requiredWattTicks, long transitTicks) {
            this(coils, damaged, chargeWatts, sustainWatts, servedWatts, coolingMicroPerTick, heatMicroAtRated,
                    requiredWattTicks, transitTicks, WarpFactors.top(ComponentGrade.STANDARD));
        }

        public static DriveFacts none() {
            return new DriveFacts(0, 0, 0, 0, 0, 0, 0, 0, 0);
        }

        /**
         * ADR-0171 Amendment 5: the coils that can drive a warp. A damaged coil still counts in {@link #coils()} (it
         * is a coil, and an ordinary warp is held for it), but it contributes nothing to the draw, the field or the
         * bubble, so an emergency warp counts only these.
         *
         * @return intact coils at full health and operating
         */
        public int functional() {
            return Math.max(0, coils - damaged);
        }
    }

    /**
     * Her Transwarp and Riptide cores this tick (ADR-0185). A core counts here only when it works: operational and at
     * full health. Whether it is served is the power its drive's attempt reserved for it on the last solve.
     *
     * @param transwarp the class of her working Transwarp core, empty when she has none that works
     * @param riptide the class of her working Riptide core
     * @param servedWatts what the allocator served the core of the drive in hand on the last solve
     * @param demandWatts what that core asked for; zero when no attempt is in hand, or it goes by Warp
     */
    public record DriveCoreFacts(Optional<ComponentGrade> transwarp, Optional<ComponentGrade> riptide,
            long servedWatts, long demandWatts) {
        public DriveCoreFacts {
            Objects.requireNonNull(transwarp, "transwarp");
            Objects.requireNonNull(riptide, "riptide");
            if (servedWatts < 0 || demandWatts < 0) {
                throw new IllegalArgumentException("core watts are non-negative");
            }
        }

        /** @return a ship with no drive core */
        public static DriveCoreFacts none() {
            return new DriveCoreFacts(Optional.empty(), Optional.empty(), 0, 0);
        }

        /**
         * @param kind a drive
         * @return the class of its working core; always empty for Warp, which needs none
         */
        public Optional<ComponentGrade> grade(Kind kind) {
            return switch (kind) {
                case NORMAL -> Optional.empty();
                case TRANSWARP -> transwarp;
                case RIPTIDE -> riptide;
            };
        }

        /**
         * @param kind a drive
         * @return whether she has what it needs: Warp always, the others a working core
         */
        public boolean available(Kind kind) {
            return kind == Kind.NORMAL || grade(kind).isPresent();
        }

        /**
         * @return which drives she can choose now, a bit per {@link Kind} ordinal: Warp always, the others when their
         *     core works (what {@code Warp.Progress.drives()} carries to her crew)
         */
        public int drives() {
            int drives = 0;
            for (Kind kind : Kind.values()) {
                if (available(kind)) {
                    drives |= 1 << kind.ordinal();
                }
            }
            return drives;
        }

        /**
         * @param fraction the share of its demand a core must be served to count as powered
         * @return whether the core in hand is served enough; true when it asks for nothing
         */
        public boolean powered(double fraction) {
            return demandWatts == 0 || servedWatts >= fraction * demandWatts;
        }
    }

    /**
     * Her reactors this tick.
     *
     * @param producing whether any reactor is producing
     * @param overheated whether any reactor is past its warning heat
     * @param coolingFailed whether any reactor's cooling is damaged
     * @param scrammed whether a reactor scrammed this tick (a transit drops out)
     */
    public record CoreFacts(boolean producing, boolean overheated, boolean coolingFailed, boolean scrammed) {
        public static CoreFacts offline() {
            return new CoreFacts(false, false, false, false);
        }
    }
}
