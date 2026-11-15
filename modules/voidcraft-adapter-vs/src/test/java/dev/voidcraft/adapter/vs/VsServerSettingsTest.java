package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

final class VsServerSettingsTest {

    @Test
    void readsBothDefaultsFromThePinnedEngine() {
        assertEquals(new VsServerSettings(128, 196), VsServerSettings.active());
    }
}
