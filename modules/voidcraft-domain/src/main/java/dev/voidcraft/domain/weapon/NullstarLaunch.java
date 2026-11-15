package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileLaunchEvent;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.projectile.ProjectileRegistryResult;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.TargetRef;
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
import java.util.Objects;
import java.util.Optional;

/**
 * What a {@link WeaponSystem} needs to turn a Nullstar mount's fire into a guided round (ADR-0151):
 * the shared projectile registry, the firing ship's current lock, and the presentation hook told
 * about the launch. A Nullstar is a weapon mount, so its capacitor, cooldown and heat are spent by
 * {@link WeaponSystem#requestFire}; this only spawns what that shot paid for.
 */
@CalledOn(ThreadRole.GAME)
public final class NullstarLaunch {

    /** The firing ship's current ship lock, if it holds one. */
    @FunctionalInterface
    public interface LockLookup {
        /** A lookup under which no ship ever holds a lock: every Nullstar is ground-fired. */
        LockLookup NONE = firer -> Optional.empty();

        /**
         * @param firer the ship firing
         * @return the ship it is locked onto, empty when it holds no lock
         */
        Optional<TargetRef> lockFor(ShipKey firer);
    }

    /**
     * First key this launcher mints. {@code LauncherSystem} counts its own keys up from 1 into the
     * same registry, so Nullstar keys start in a range that sequence cannot reach.
     */
    static final long FIRST_KEY = 1L << 62;

    private final ProjectileRegistry projectiles;
    private final LockLookup locks;
    private final Optional<ProjectileEffectHook> effectHook;
    private long nextKey = FIRST_KEY;
    private long effectHookFailures;

    /**
     * @param projectiles the live projectile set {@code ProjectileSystem} advances
     * @param locks the firing ship's lock
     * @param effectHook told about each committed launch, if any
     */
    public NullstarLaunch(
            ProjectileRegistry projectiles, LockLookup locks, Optional<ProjectileEffectHook> effectHook) {
        this.projectiles = Objects.requireNonNull(projectiles, "projectiles");
        this.locks = Objects.requireNonNull(locks, "locks");
        this.effectHook = Objects.requireNonNull(effectHook, "effectHook");
    }

    /**
     * @param firer the firing ship
     * @return its current ship lock
     */
    public Optional<TargetRef> lockFor(ShipKey firer) {
        return Objects.requireNonNull(locks.lockFor(Objects.requireNonNull(firer, "firer")), "lock");
    }

    /**
     * Whether a round this launcher fired is still flying: one Nullstar in flight per launcher.
     *
     * @param owner the firing ship
     * @param launcher the mount
     * @return true while its round is live
     */
    public boolean inFlight(ShipKey owner, ComponentKey launcher) {
        Objects.requireNonNull(launcher, "launcher");
        return projectiles.ownedByShip(Objects.requireNonNull(owner, "owner")).stream()
                .anyMatch(round -> round.sourceLauncher().equals(launcher));
    }

    /**
     * Spawns one Nullstar round: lock-following toward {@code lock} when present, otherwise
     * unguided along {@code aimWorld} toward the designated world point.
     *
     * @param owner the firing ship
     * @param launcher the mount
     * @param grade the mount's class
     * @param dimension where it launches
     * @param muzzle the spawn point, the mount's world centre
     * @param aimWorld the world aim direction; need not be normalised
     * @param lock the ship lock to follow, if any
     * @param sequence the fire command's sequence
     * @param provenance the firing actor
     * @param tick the launching tick
     * @return the registry's spawn outcome
     */
    public ProjectileRegistryResult<ProjectileState> launch(
            ShipKey owner, ComponentKey launcher, ComponentGrade grade, DimensionKey dimension,
            WorldPoint muzzle, WorldVector aimWorld, Optional<TargetRef> lock, long sequence,
            Optional<DamageProvenance> provenance, TickStamp tick) {
        Objects.requireNonNull(lock, "lock");
        ProjectileTuning tuning = lock.isPresent()
                ? ProjectileTuning.nullstar(grade)
                : ProjectileTuning.nullstarUnguided(grade);
        double length = aimWorld.length();
        WorldVector heading = length > 0.0 ? aimWorld.scaled(1.0 / length) : aimWorld;
        // A quarter of top speed out of the tube, exactly as LauncherSystem launches a torpedo.
        WorldVector velocity = heading.scaled(tuning.propulsion().maxSpeedMetresPerTick() / 4.0);
        ProjectileState state = new ProjectileState(
                new ProjectileKey(nextKey++), owner, launcher, tuning, lock, muzzle, velocity, 0,
                LockQuality.NONE, ProjectilePhase.IN_FLIGHT, tick, sequence, provenance);
        ProjectileRegistryResult<ProjectileState> result = projectiles.spawn(dimension, state);
        if (result.isAvailable()) {
            effectHook.ifPresent(hook -> {
                try {
                    hook.onLaunch(new ProjectileLaunchEvent(
                            state.key(), dimension, MunitionKind.NULLSTAR, muzzle, velocity, tick));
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
