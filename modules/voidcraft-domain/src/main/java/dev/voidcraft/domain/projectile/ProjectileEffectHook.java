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

    /**
     * A flak shell left its barrel (Issue #716). Fired in addition to {@link #onLaunch}, which every
     * projectile listener already hears; this one carries the class and barrel tip a turret's
     * presentation needs.
     *
     * @param event the committed shot
     */
    default void onFlakShot(FlakShotEvent event) {
    }

    /**
     * A flak shell burst (Issue #716). Fired in addition to {@link #onImpact} or {@link #onMiss}, so
     * fire results keep their existing meaning: a burst that submitted a ship request is an impact,
     * an airburst that reached nothing is a miss.
     *
     * @param event the committed burst
     */
    default void onFlakBurst(FlakBurstEvent event) {
    }
}
