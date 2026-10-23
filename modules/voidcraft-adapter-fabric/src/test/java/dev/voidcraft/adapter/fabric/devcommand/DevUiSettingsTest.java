package dev.voidcraft.adapter.fabric.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Persistence, server authority, and isolation of the personal placement preference. */
class DevUiSettingsTest {

    @TempDir
    Path temp;

    @Test
    void savedOffPreferenceIsIgnoredWhenDeveloperCommandsAreDisabled() throws Exception {
        UUID player = UUID.randomUUID();
        Path file = temp.resolve("voidcraft").resolve("dev-ui-settings.json");
        DevUiSettings.writeDisabled(file, Set.of(player));

        // New JVM/world session: the saved preference survives, but only developer mode applies it.
        Set<UUID> restored = DevUiSettings.readDisabled(file);
        assertEquals(Set.of(player), restored);
        assertFalse(DevUiSettings.popupEnabledFor(player, restored, true));
        assertTrue(DevUiSettings.popupEnabledFor(player, restored, false));
        // Starting in developer mode again restores the chosen preference without rewriting it.
        assertFalse(DevUiSettings.popupEnabledFor(player, DevUiSettings.readDisabled(file), true));
    }

    @Test
    void playerPreferencesAreIndependentAcrossRestart() throws Exception {
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        Path file = temp.resolve("voidcraft").resolve("dev-ui-settings.json");
        DevUiSettings.writeDisabled(file, Set.of(alpha));

        Set<UUID> restored = DevUiSettings.readDisabled(file);
        assertFalse(DevUiSettings.popupEnabledFor(alpha, restored, true));
        assertTrue(DevUiSettings.popupEnabledFor(beta, restored, true));

        DevUiSettings.writeDisabled(file, Set.of(beta));
        Set<UUID> updated = DevUiSettings.readDisabled(file);
        assertTrue(DevUiSettings.popupEnabledFor(alpha, updated, true));
        assertFalse(DevUiSettings.popupEnabledFor(beta, updated, true));
    }

    @Test
    void deniedButtonDoesNotChangeSettingAndAuthoritativeSyncRepairsTheClient() {
        assertFalse(DevSettingsMenu.canToggle(false, true));
        assertFalse(DevSettingsMenu.canToggle(true, false));
        assertTrue(DevSettingsMenu.canToggle(true, true));

        AtomicInteger mutations = new AtomicInteger();
        AtomicInteger corrections = new AtomicInteger();
        Runnable mutate = mutations::incrementAndGet;
        Runnable synchronize = corrections::incrementAndGet;
        assertFalse(DevSettingsMenu.applyButton(0, false, mutate, synchronize));
        assertFalse(DevSettingsMenu.applyButton(9, true, mutate, synchronize));
        assertEquals(0, mutations.get(), "rejected buttons must never persist a preference");
        assertEquals(2, corrections.get(), "each rejection must answer with the authoritative state");
        assertTrue(DevSettingsMenu.applyButton(0, true, mutate, synchronize));
        assertEquals(1, mutations.get());
        assertEquals(2, corrections.get());

        UUID player = UUID.randomUUID();
        Set<UUID> disabled = Set.of(player);
        boolean effective = DevUiSettings.popupEnabledFor(player, disabled, false);
        long before = DevUiSettings.clientSyncVersion();

        // The screen never flips local state on click. A rejected request echoes the server value.
        DevUiSettings.setClientPopupEnabled(false);
        DevUiSettings.setClientPopupEnabled(effective);
        assertTrue(DevUiSettings.clientPlacementPopupEnabled());
        assertEquals(before + 2, DevUiSettings.clientSyncVersion());
    }

    @Test
    void missingPreferenceFileUsesDefaultOn() throws Exception {
        Set<UUID> restored = DevUiSettings.readDisabled(temp.resolve("missing.json"));
        assertTrue(restored.isEmpty());
        assertTrue(DevUiSettings.popupEnabledFor(UUID.randomUUID(), restored, true));
    }
}
