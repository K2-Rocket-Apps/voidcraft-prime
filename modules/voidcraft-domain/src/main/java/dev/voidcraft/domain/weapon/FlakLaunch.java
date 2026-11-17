package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.projectile.FlakShotEvent;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileLaunchEvent;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.projectile.ProjectileRegistryResult;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.FlakTuning;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * What a {@link WeaponSystem} needs to turn a flak cannon's committed shot into a shell (Issue #716):
 * the shared projectile registry, the server's fuse-range answer, and the presentation hook told
 * about each shell. A flak cannon is a weapon mount, so its capacitor, cooldown and heat are spent by
 * {@link WeaponSystem#requestFire}; this only spawns what that shot paid for.
 *
 * <p>The shell is unguided and flies the committed heading at the class's constant muzzle speed. Its
 * world velocity is the heading times that speed and nothing else: it does not inherit the firing
 * ship's motion, so a cannon on a fast ship fires where its barrel points.
 */
@CalledOn(ThreadRole.GAME)
public final class FlakLaunch {

    /** The server's answer to "how far down this line of fire should the shell burst". */
    @FunctionalInterface
    public interface FuseRange {
        /** A lookup that never designates a range: every shell is fused at its class's maximum. */
        FuseRange NONE = (firer, dimension, muzzle, heading) -> OptionalDouble.empty();

        /**
         * @param firer the firing ship
         * @param dimension where it fires
         * @param muzzle the barrel tip, world space
         * @param heading the unit world heading
         * @return metres along the heading to the firing ship's designated target's closest approach,
         *     empty when it designates nothing
         */
        OptionalDouble rangeAlong(ShipKey firer, DimensionKey dimension, WorldPoint muzzle, WorldVector heading);
    }

    /**
     * First key this launcher mints. {@code LauncherSystem} counts up from 1 and {@link NullstarLaunch}
     * from {@code 1L << 62}, so flak keys start in a range neither reaches.
     */
    static final long FIRST_KEY = 3L << 60;

    private final ProjectileRegistry projectiles;
    private final FuseRange fuses;
    private final Optional<ProjectileEffectHook> effectHook;
    private long nextKey = FIRST_KEY;
    private long effectHookFailures;

    /**
     * @param projectiles the live projectile set {@code ProjectileSystem} advances
     * @param fuses the fuse-range lookup
     * @param effectHook told about each shell, if any
     */
    public FlakLaunch(ProjectileRegistry projectiles, FuseRange fuses, Optional<ProjectileEffectHook> effectHook) {
        this.projectiles = Objects.requireNonNull(projectiles, "projectiles");
        this.fuses = Objects.requireNonNull(fuses, "fuses");
        this.effectHook = Objects.requireNonNull(effectHook, "effectHook");
    }

    /**
     * The barrel tip a shell leaves from: the mount's centre moved a barrel's length along the heading.
     *
     * @param grade the cannon's class
     * @param mountCentre the mount block's world centre
     * @param heading the unit world heading
     * @return the muzzle, world space
     */
    public static WorldPoint muzzle(ComponentGrade grade, WorldPoint mountCentre, WorldVector heading) {
        return mountCentre.plus(heading.scaled(FlakTuning.of(grade).barrelLengthMetres()));
    }

    /**
     * The fuse distance a shot fired now along {@code heading} is set to.
     *
     * @param firer the firing ship
     * @param grade the cannon's class
     * @param dimension where it fires
     * @param muzzle the barrel tip
     * @param heading the unit world heading
     * @return the fuse, whole metres, within the class's arming and maximum range
     */
    public int fuseFor(ShipKey firer, ComponentGrade grade, DimensionKey dimension, WorldPoint muzzle,
            WorldVector heading) {
        OptionalDouble range = Objects.requireNonNull(fuses.rangeAlong(firer, dimension, muzzle, heading), "range");
        return FlakTuning.of(grade).fuseMetres(range.isPresent() ? range.getAsDouble() : Double.NaN);
    }

    /**
     * Spawns one shell.
     *
     * @param owner the firing ship
     * @param mount the cannon
     * @param grade its class
     * @param dimension where it fires
     * @param muzzle the barrel tip
     * @param heading the world heading; need not be normalised
     * @param fuseMetres the fuse distance
     * @param barrageIndex 0 for a single shot, 0 to 2 for a Barrage's shells
     * @param barrage whether the shell is part of a Barrage
     * @param sequence the fire command's sequence
     * @param provenance the firing actor
     * @param tick the tick it leaves the barrel
     * @return the registry's spawn outcome
     */
    public ProjectileRegistryResult<ProjectileState> launch(
            ShipKey owner, ComponentKey mount, ComponentGrade grade, DimensionKey dimension, WorldPoint muzzle,
            WorldVector heading, int fuseMetres, int barrageIndex, boolean barrage, long sequence,
            Optional<DamageProvenance> provenance, TickStamp tick) {
        Objects.requireNonNull(heading, "heading");
        double length = heading.length();
        if (!(length > 0.0)) {
            throw new IllegalArgumentException("a shell needs a heading");
        }
        ProjectileTuning tuning = ProjectileTuning.flak(grade, fuseMetres);
        WorldVector velocity = heading.scaled(tuning.propulsion().maxSpeedMetresPerTick() / length);
        ProjectileState state = new ProjectileState(
                new ProjectileKey(nextKey++), owner, mount, tuning, Optional.empty(), muzzle, velocity, 0,
                LockQuality.NONE, ProjectilePhase.IN_FLIGHT, tick, sequence, provenance);
        ProjectileRegistryResult<ProjectileState> result = projectiles.spawn(dimension, state);
        if (result.isAvailable()) {
            effectHook.ifPresent(hook -> {
                try {
                    hook.onLaunch(new ProjectileLaunchEvent(
                            state.key(), dimension, MunitionKind.FLAK, muzzle, velocity, tick));
                    hook.onFlakShot(new FlakShotEvent(state.key(), owner, mount, grade, dimension, muzzle, velocity,
                            tuning.propulsion().maxRangeMetres(), barrageIndex, barrage, tick, sequence,
                            provenance));
                } catch (RuntimeException failed) {
                    if (effectHookFailures < Long.MAX_VALUE) {
                        effectHookFailures++;
                    }
                }
            });
        }
        return result;
    }

    /** How many times the launch hook threw and was swallowed. */
    public long effectHookFailures() {
        return effectHookFailures;
    }
}
