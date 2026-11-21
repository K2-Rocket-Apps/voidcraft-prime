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
import dev.voidcraft.domain.projectile.ProjectileWorldDudEvent;
import dev.voidcraft.domain.shield.ShieldFailureEffectHook;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Lets a single-slot domain hook reach two consumers.
 *
 * <p>Shield, projectile, point-defense and lock systems each hold one hook, and each slot was
 * already filled by its presentation or diagnostics consumer when Issue #161 arrived. Rather than
 * widen four domain systems to lists, the composition root hands each one of these, which calls
 * the existing consumer first and the alert feed second — so the alert feed can never change what
 * the existing consumer sees, and a system's own contract is untouched.
 *
 * <p>Each consumer is isolated from the other: every one is called even if an earlier one throws,
 * and the first failure is rethrown afterwards with any later ones suppressed on it, which is
 * {@code DamageEngine}'s own rule for its commit observers. Without that a presentation bug in the
 * broadcast hook would silently swallow a committed-outcome alert, which an independent review of
 * the first draft caught.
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
                each(all, hook -> hook.onShieldFailure(event));
            }

            @Override
            public void onShieldImpact(ShieldImpactEvent event) {
                each(all, hook -> hook.onShieldImpact(event));
            }
        };
    }

    /** @return one projectile hook calling each of {@code hooks} in order */
    public static ProjectileEffectHook projectiles(ProjectileEffectHook... hooks) {
        List<ProjectileEffectHook> all = List.of(hooks);
        return new ProjectileEffectHook() {
            @Override
            public void onLaunch(ProjectileLaunchEvent event) {
                each(all, hook -> hook.onLaunch(event));
            }

            @Override
            public void onImpact(ProjectileImpactEvent event) {
                each(all, hook -> hook.onImpact(event));
            }

            @Override
            public void onMiss(ProjectileMissEvent event) {
                each(all, hook -> hook.onMiss(event));
            }

            @Override
            public void onIntercept(ProjectileInterceptEvent event) {
                each(all, hook -> hook.onIntercept(event));
            }

            @Override
            public void onSnapshot(ProjectileSnapshotEvent event) {
                each(all, hook -> hook.onSnapshot(event));
            }

            @Override
            public void onDud(dev.voidcraft.domain.projectile.ProjectileDudEvent event) {
                each(all, hook -> hook.onDud(event));
            }

            @Override
            public void onWorldDud(ProjectileWorldDudEvent event) {
                each(all, hook -> hook.onWorldDud(event));
            }

            @Override
            public void onFlakShot(dev.voidcraft.domain.projectile.FlakShotEvent event) {
                each(all, hook -> hook.onFlakShot(event));
            }

            @Override
            public void onFlakBurst(dev.voidcraft.domain.projectile.FlakBurstEvent event) {
                each(all, hook -> hook.onFlakBurst(event));
            }
        };
    }

    /** @return one volley hook calling each of {@code hooks} in order */
    public static PointDefenseFireHook volleys(PointDefenseFireHook... hooks) {
        List<PointDefenseFireHook> all = List.of(hooks);
        return event -> {
            Objects.requireNonNull(event, "event");
            each(all, hook -> hook.onVolley(event));
        };
    }

    /** @return one lock hook calling each of {@code hooks} in order */
    public static LockEventHook locks(LockEventHook... hooks) {
        List<LockEventHook> all = List.of(hooks);
        return new LockEventHook() {
            @Override
            public void onLockChanged(LockChangeEvent event) {
                each(all, hook -> hook.onLockChanged(event));
            }
        };
    }

    private static <T> void each(List<T> hooks, Consumer<T> call) {
        RuntimeException first = null;
        for (T hook : hooks) {
            try {
                call.accept(hook);
            } catch (RuntimeException failure) {
                if (first == null) {
                    first = failure;
                } else {
                    first.addSuppressed(failure);
                }
            }
        }
        if (first != null) {
            throw first;
        }
    }
}
