package dev.voidcraft.domain.projectile;

/**
 * Receives committed guided-weapon presentation events.
 *
 * <p>The trail, flash, and audio issues subscribe here. Each hook runs on the game thread after the
 * causing outcome committed; implementations must be cheap and must not mutate projectile state
 * re-entrantly. Every method defaults to a no-op so a listener may implement only the events it
 * cares about.
 */
public interface ProjectileEffectHook {

    /**
     * One committed launch.
     *
     * @param event what happened
     */
    default void onLaunch(ProjectileLaunchEvent event) {
    }

    /**
     * One committed impact.
     *
     * @param event what happened
     */
    default void onImpact(ProjectileImpactEvent event) {
    }

    /**
     * One committed self-destruct or range-exceeded miss.
     *
     * @param event what happened
     */
    default void onMiss(ProjectileMissEvent event) {
    }

    /**
     * One committed point-defense kill.
     *
     * @param event what happened
     */
    default void onIntercept(ProjectileInterceptEvent event) {
    }

    /**
     * A round met a hull before its warhead armed and stopped there without detonating.
     *
     * @param event the dud
     */
    default void onDud(ProjectileDudEvent event) {
    }

    /** A world obstruction stopped an unarmed round, or an unreadable cell stopped any round. */
    default void onWorldDud(ProjectileWorldDudEvent event) {
    }

    /**
     * One periodic in-flight trajectory update.
     *
     * @param event what happened
     */
    default void onSnapshot(ProjectileSnapshotEvent event) {
    }
}
