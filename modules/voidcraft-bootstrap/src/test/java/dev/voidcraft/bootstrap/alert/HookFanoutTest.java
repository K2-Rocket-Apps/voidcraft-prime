package dev.voidcraft.bootstrap.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.domain.lock.LockChangeEvent;
import dev.voidcraft.domain.lock.LockEventHook;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileWorldDudEvent;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #161: a fan-out reaches every consumer even when one throws, and loses no failure. */
class HookFanoutTest {

    @Test
    void worldDudReachesBothProjectileConsumersAtTheSameEndpoint() {
        List<ProjectileWorldDudEvent> received = new ArrayList<>();
        ProjectileEffectHook first = new ProjectileEffectHook() {
            @Override
            public void onWorldDud(ProjectileWorldDudEvent event) {
                received.add(event);
            }
        };
        ProjectileEffectHook second = new ProjectileEffectHook() {
            @Override
            public void onWorldDud(ProjectileWorldDudEvent event) {
                received.add(event);
            }
        };
        ProjectileWorldDudEvent event = new ProjectileWorldDudEvent(
                new ProjectileKey(9L), new DimensionKey("minecraft", "overworld"),
                new WorldPoint(12.0, 3.0, 4.0), new TickStamp(7L));

        HookFanout.projectiles(first, second).onWorldDud(event);

        assertEquals(List.of(event, event), received);
    }

    @Test
    @DisplayName("a throwing first consumer does not starve the alert feed, and its failure still surfaces")
    void consumersAreIsolated() {
        List<String> called = new ArrayList<>();
        IllegalStateException first = new IllegalStateException("broadcast");
        IllegalStateException second = new IllegalStateException("feed");
        LockEventHook fanout = HookFanout.locks(
                new LockEventHook() {
                    @Override
                    public void onLockChanged(LockChangeEvent event) {
                        called.add("broadcast");
                        throw first;
                    }
                },
                new LockEventHook() {
                    @Override
                    public void onLockChanged(LockChangeEvent event) {
                        called.add("feed");
                        throw second;
                    }
                });

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> fanout.onLockChanged(null));

        assertEquals(List.of("broadcast", "feed"), called);
        assertSame(first, thrown);
        assertSame(second, thrown.getSuppressed()[0]);
    }
}
