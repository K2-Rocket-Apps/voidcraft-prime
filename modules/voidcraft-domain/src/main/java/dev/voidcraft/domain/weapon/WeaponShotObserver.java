package dev.voidcraft.domain.weapon;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * Told how {@link WeaponSystem#resolveFire} resolved each paid-for shot: where its line ended and,
 * when it struck another ship, what the damage pipeline said to the request it was submitted as.
 *
 * <p>{@link WeaponFireEffectHook} carries the same geometry to presentation, but deliberately
 * without the shooter's identity or the request: a tracer is for everyone within sight, and this is
 * for the one seat that pressed the key (ADR-0067). Runs on the game thread, synchronously, after
 * the request was submitted. It must not mutate weapon or damage state; one that throws is counted
 * and the next shot is still resolved.
 */
@FunctionalInterface
@CalledOn(ThreadRole.GAME)
public interface WeaponShotObserver {

    /**
     * One paid-for shot was resolved.
     *
     * @param shot how it ended
     */
    void onShotResolved(Shot shot);

    /**
     * A paid-for mount shot was admitted as a physical projectile. Called synchronously before
     * the projectile system can advance or terminate it, with the real command and round identities.
     *
     * @param round the committed launch state, including server-owned provenance
     */
    default void onProjectileLaunched(ProjectileState round) {
    }

    /** Where a shot's line ended. */
    enum End {
        /** Clear of every hull and field to the shot's maximum range. */
        MISS,
        /** The firing ship's own hull, before anything else. */
        OWN_HULL,
        /** Another ship's block. */
        FOREIGN_HULL,
        /** Another ship's charged shield face, before any block. */
        FOREIGN_FIELD,
        /** An ordinary world block, including an unbreakable or unreadable stopping cell. */
        WORLD_BLOCK,
        /** Nothing: the mount was lost, or the ship had no frame, before the shot could be cast. */
        LOST,
        /**
         * An own-hull-interlocked shot (Issue #272) whose line met its own hull first when it
         * resolved: nothing was struck and nothing was submitted.
         */
        INTERLOCKED,
        /** Living bodies on the line stopped all of its energy before it reached anything else (ADR-0149). */
        PERSONNEL
    }

    /**
     * One resolved shot.
     *
     * @param source the firing ship
     * @param weapon the mount that fired
     * @param commandSequence the fire command's own sequence, which the seat knows its press by
     * @param provenance who fired, when a server principal was resolved for the command
     * @param end where the line ended
     * @param struck the ship the shot was submitted against, present for every end but a miss and a
     *     lost shot
     * @param submitted the damage pipeline's answer to that submission, present when one was made
     * @param muzzleWorld the mount's world position when it fired, present unless the shot was lost
     * @param axisWorld the mount's world axis when it fired, present unless the shot was lost
     * @param maxRangeCells how far the shot could reach
     * @param tick the resolving tick
     */
    record Shot(
            ShipKey source,
            ComponentKey weapon,
            long commandSequence,
            Optional<DamageProvenance> provenance,
            End end,
            Optional<ShipKey> struck,
            Optional<DamageResult<QueuedDamage>> submitted,
            Optional<WorldPoint> muzzleWorld,
            Optional<WorldVector> axisWorld,
            int maxRangeCells,
            TickStamp tick) {

        public Shot {
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(weapon, "weapon");
            Objects.requireNonNull(provenance, "provenance");
            Objects.requireNonNull(end, "end");
            Objects.requireNonNull(struck, "struck");
            Objects.requireNonNull(submitted, "submitted");
            Objects.requireNonNull(muzzleWorld, "muzzleWorld");
            Objects.requireNonNull(axisWorld, "axisWorld");
            Objects.requireNonNull(tick, "tick");
        }
    }
}
