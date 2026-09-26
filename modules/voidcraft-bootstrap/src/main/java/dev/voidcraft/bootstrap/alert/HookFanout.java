package dev.voidcraft.bootstrap.alert;

import dev.voidcraft.domain.lock.LockChangeEvent;
import dev.voidcraft.domain.lock.LockEventHook;
import dev.voidcraft.domain.pointdefense.PointDefenseFireHook;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileImpactEvent;
import dev.voidcraft.domain.projectile.ProjectileInterceptEvent;
import dev.voidcraft.domain.projectile.ProjectileLaunchEvent;
import dev.voidcraft.domain.projectile.ProjectileMissEvent;
import dev.voidcraft.domain.projectile.ProjectileSnapshotEvent;
import dev.voidcraft.domain.shield.ShieldFailureEffectHook;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import java.util.List;
import java.util.Objects;

/**
 * Lets a single-slot domain hook reach two consumers.
 *
 * <p>Shield, projectile, point-defense and lock systems each hold one hook, and each slot was
 * already filled by its presentation or diagnostics consumer when Issue #161 arrived. Rather than
 * widen four domain systems to lists, the composition root hands each one of these, which calls
 * the existing consumer first and the alert feed second — so the alert feed can never change what
 * the existing consumer sees, and a system's own contract is untouched.
 */
public final class HookFanout {

    private HookFanout() {
    }

    /** @return one shield hook calling each of {@code hooks} in order */
    public static ShieldFailureEffectHook shields(ShieldFailureEffectHook... hooks) {
        List<ShieldFailureEffectHook> all = List.of(hooks);
        return new ShieldFailureEffectHook() {
            @Override
            public void onShieldFailure(ShieldFailureEvent event) {
                all.forEach(hook -> hook.onShieldFailure(event));
            }

            @Override
            public void onShieldImpact(ShieldImpactEvent event) {
                all.forEach(hook -> hook.onShieldImpact(event));
            }
        };
    }

    /** @return one projectile hook calling each of {@code hooks} in order */
    public static ProjectileEffectHook projectiles(ProjectileEffectHook... hooks) {
        List<ProjectileEffectHook> all = List.of(hooks);
        return new ProjectileEffectHook() {
            @Override
            public void onLaunch(ProjectileLaunchEvent event) {
                all.forEach(hook -> hook.onLaunch(event));
            }

            @Override
            public void onImpact(ProjectileImpactEvent event) {
                all.forEach(hook -> hook.onImpact(event));
            }

            @Override
            public void onMiss(ProjectileMissEvent event) {
                all.forEach(hook -> hook.onMiss(event));
            }

            @Override
            public void onIntercept(ProjectileInterceptEvent event) {
                all.forEach(hook -> hook.onIntercept(event));
            }

            @Override
            public void onSnapshot(ProjectileSnapshotEvent event) {
                all.forEach(hook -> hook.onSnapshot(event));
            }
        };
    }

    /** @return one volley hook calling each of {@code hooks} in order */
    public static PointDefenseFireHook volleys(PointDefenseFireHook... hooks) {
        List<PointDefenseFireHook> all = List.of(hooks);
        return event -> {
            Objects.requireNonNull(event, "event");
            for (PointDefenseFireHook hook : all) {
                hook.onVolley(event);
            }
        };
    }

    /** @return one lock hook calling each of {@code hooks} in order */
    public static LockEventHook locks(LockEventHook... hooks) {
        List<LockEventHook> all = List.of(hooks);
        return new LockEventHook() {
            @Override
            public void onLockChanged(LockChangeEvent event) {
                all.forEach(hook -> hook.onLockChanged(event));
            }
        };
    }
}
