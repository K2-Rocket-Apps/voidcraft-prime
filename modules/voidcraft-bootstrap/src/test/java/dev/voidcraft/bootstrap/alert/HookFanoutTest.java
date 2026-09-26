package dev.voidcraft.bootstrap.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.domain.lock.LockChangeEvent;
import dev.voidcraft.domain.lock.LockEventHook;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #161: a fan-out reaches every consumer even when one throws, and loses no failure. */
class HookFanoutTest {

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
