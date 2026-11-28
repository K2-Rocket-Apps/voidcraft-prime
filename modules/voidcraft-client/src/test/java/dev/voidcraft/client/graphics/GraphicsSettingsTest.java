package dev.voidcraft.client.graphics;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GraphicsSettingsTest {
    @Test
    void namedPresetCapsAndStableIds() {
        int[][] sizes = {{512, 288}, {768, 432}, {1280, 720}, {1920, 1080}, {2560, 1440}, {3840, 2160}};
        String[] ids = {"low_pc", "low", "medium", "high", "ultra", "cinematic"};
        for (int i = 0; i < sizes.length; i++) {
            GraphicsPreset preset = GraphicsPreset.named().get(i);
            assertEquals(ids[i], preset.id());
            assertEquals(preset, GraphicsPreset.fromId(ids[i]).orElseThrow());
            assertEquals(sizes[i][0], preset.profile().viewscreenWidth());
            assertEquals(sizes[i][1], preset.profile().viewscreenHeight());
        }
    }

    @Test
    void customRetainsLastNamedPresetAndChangesOnlyRequestedControl() {
        GraphicsSettings high = GraphicsSettings.forPreset(GraphicsPreset.HIGH);
        GraphicsSettings custom = high.withMotes(false);
        assertEquals(GraphicsPreset.CUSTOM, custom.selected());
        assertEquals(GraphicsPreset.HIGH, custom.lastNamed());
        assertEquals(high.profile().viewscreenWidth(), custom.profile().viewscreenWidth());
        assertFalse(custom.profile().motes());
        assertTrue(GraphicsSettings.forPreset(GraphicsPreset.HIGH).profile().motes());
    }

    @Test
    void explicitOverridesWinOverProfile() {
        GraphicsProfile profile = GraphicsPreset.CINEMATIC.profile();
        assertFalse(profile.effectiveMotes(false));
        assertFalse(profile.effectiveSunlight(false, false));
        assertFalse(profile.effectiveSunlight(true, true));
        assertTrue(profile.effectiveSunlight(true, false));
    }

    @Test
    void malformedTypesAreRejectedAndNewerFilesAreNotOverwritten(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("graphics.json");
        GraphicsSettings.forPreset(GraphicsPreset.HIGH).withMotes(true).save(file);
        String valid = Files.readString(file);
        Files.writeString(file, valid.replace("\"motes\": true", "\"motes\": \"garbage\""));
        assertEquals(GraphicsSettings.defaults(), GraphicsSettings.load(file));
        String newer = "{\"schemaVersion\":999,\"future\":true}";
        Files.writeString(file, newer);
        assertThrows(java.io.IOException.class, () -> GraphicsSettings.defaults().save(file));
        assertEquals(newer, Files.readString(file));
    }

    @Test
    void changingOneCustomTargetKeepsOtherSettings() {
        GraphicsSettings before = GraphicsSettings.forPreset(GraphicsPreset.HIGH);
        GraphicsTargets changed = before.profile().targets().withHologramPixelsPerMetre(600);
        GraphicsSettings after = before.withTargets(changed);
        assertEquals(GraphicsPreset.CUSTOM, after.selected());
        assertEquals(GraphicsPreset.HIGH, after.lastNamed());
        assertEquals(600, after.profile().targets().hologramPixelsPerMetre());
        assertEquals(before.profile().targets().shieldEffects(), after.profile().targets().shieldEffects());
        assertEquals(before.profile().viewscreenWidth(), after.profile().viewscreenWidth());
    }

    @Test
    void customViewscreenCapDoesNotResetOtherFeatureChoices() {
        GraphicsSettings before = GraphicsSettings.forPreset(GraphicsPreset.HIGH).withMotes(false);
        GraphicsSettings after = before.withViewscreenCap(768, 432);
        assertEquals(GraphicsPreset.CUSTOM, after.selected());
        assertEquals(GraphicsPreset.HIGH, after.lastNamed());
        assertEquals(768, after.profile().viewscreenWidth());
        assertFalse(after.profile().motes());
        assertEquals(before.profile().targets(), after.profile().targets());
    }

    @Test
    void hologramDensityScalesTheExistingTextureWithoutChangingItsLogicalLayout() {
        var panel = dev.voidcraft.client.seat.holo.RigPanel.OWN_SHIP;
        HologramTextureSize full = HologramTextureSize.forPanel(panel, 1200);
        HologramTextureSize half = HologramTextureSize.forPanel(panel, 600);
        assertEquals(640, full.width());
        assertEquals(460, full.height());
        assertEquals(320, half.width());
        assertEquals(230, half.height());
        assertThrows(IllegalArgumentException.class, () -> HologramTextureSize.forPanel(panel, 0));
    }

    @Test
    void effectiveSnapshotSeparatesSelectedTargetsFromCurrentCapabilities() {
        GraphicsProfile cinematic = GraphicsPreset.CINEMATIC.profile();
        EffectiveGraphicsProfile effective = EffectiveGraphicsProfile.resolve(cinematic, false, true, true);
        assertEquals(3840, cinematic.viewscreenWidth());
        assertEquals(1280, effective.viewscreenWidth());
        assertEquals(720, effective.viewscreenHeight());
        assertFalse(effective.motes());
        assertFalse(effective.sunlight());
        assertTrue(effective.shaderFallback());
        assertEquals(10, effective.workSharePercent());
        assertFalse(EffectiveGraphicsProfile.sunlightAllowedNow(true, true));
        assertTrue(EffectiveGraphicsProfile.sunlightAllowedNow(true, false));
        assertFalse(EffectiveGraphicsProfile.sunlightAllowedNow(false, false));
        EffectiveGraphicsProfile limited = EffectiveGraphicsProfile.resolve(cinematic, true, true, false, 2048);
        assertEquals(1920, limited.viewscreenWidth());
        assertEquals(1080, limited.viewscreenHeight());
        assertEquals(512, EffectiveGraphicsProfile.resolve(GraphicsPreset.LOW_PC.profile(), true, true,
                false, 4096).viewscreenWidth());
    }

    @Test
    void pendingRendererTargetsAreBoundedAndPersistInCustom(@TempDir Path dir) throws Exception {
        GraphicsTargets baseline = GraphicsPreset.MEDIUM.profile().targets();
        assertEquals(100, baseline.coveragePercent());
        assertEquals(1200, baseline.hologramPixelsPerMetre());
        assertEquals(24, baseline.impactSequences());
        assertEquals(512, baseline.trailPoints());
        assertEquals(24, baseline.shieldEffects());
        assertEquals(36, baseline.hullSparksPerTick());
        GraphicsTargets lower = new GraphicsTargets(75, 900, 16, 256, 12, 24);
        GraphicsSettings settings = GraphicsSettings.forPreset(GraphicsPreset.HIGH).withTargets(lower);
        assertEquals(GraphicsPreset.CUSTOM, settings.selected());
        assertEquals(GraphicsPreset.HIGH, settings.lastNamed());
        Path file = dir.resolve("graphics.json");
        settings.save(file);
        assertEquals(settings, GraphicsSettings.load(file));
        assertThrows(IllegalArgumentException.class, () -> new GraphicsTargets(100, 1200, 25, 512, 24, 36));
        assertThrows(IllegalArgumentException.class, () -> new GraphicsTargets(100, 1200, 24, 512, 5, 36));
        assertThrows(IllegalArgumentException.class, () -> new GraphicsTargets(100, 1200, 24, 512, 24, 11));
    }

    @Test
    void versionOneWithoutLaterTargetsPreservesExistingCustomValues(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("graphics.json");
        Files.writeString(file, "{\"schemaVersion\":1,\"selected\":\"custom\","
                + "\"lastNamed\":\"high\",\"profile\":{\"viewscreenWidth\":1920,"
                + "\"viewscreenHeight\":1080,\"motes\":false,\"sunlight\":true,"
                + "\"workSharePercent\":7}}");
        GraphicsSettings loaded = GraphicsSettings.load(file);
        assertEquals(GraphicsPreset.CUSTOM, loaded.selected());
        assertEquals(GraphicsPreset.HIGH, loaded.lastNamed());
        assertFalse(loaded.profile().motes());
        assertEquals(GraphicsPreset.HIGH.profile().targets(), loaded.profile().targets());
    }

    @Test
    void newerVersionIsReportedBeforeAnyChange(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("graphics.json");
        Files.writeString(file, "{\"schemaVersion\":999}");
        try (GraphicsSettingsService service = new GraphicsSettingsService(file, error -> { })) {
            assertEquals(GraphicsSettings.defaults(), service.get());
            assertTrue(service.lastFailure().isPresent());
        }
    }

    @Test
    void asynchronousServiceFlushesLatestSnapshot(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("graphics.json");
        GraphicsSettings last = GraphicsSettings.forPreset(GraphicsPreset.CINEMATIC).withSunlight(false);
        try (GraphicsSettingsService service = new GraphicsSettingsService(file, failure -> fail(failure))) {
            for (int i = 0; i < 200; i++) {
                service.set(GraphicsSettings.forPreset(i % 2 == 0 ? GraphicsPreset.LOW : GraphicsPreset.HIGH));
            }
            service.set(last);
            assertEquals(last, service.get());
        }
        assertEquals(last, GraphicsSettings.load(file));
    }

    @Test
    void concurrentChangesPersistTheLastPublishedSnapshot(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("graphics.json");
        GraphicsSettingsService service = new GraphicsSettingsService(file, failure -> fail(failure));
        Thread first = new Thread(() -> {
            for (int i = 0; i < 100; i++) {
                service.set(GraphicsSettings.forPreset(GraphicsPreset.LOW));
            }
        });
        Thread second = new Thread(() -> {
            for (int i = 0; i < 100; i++) {
                service.set(GraphicsSettings.forPreset(GraphicsPreset.ULTRA));
            }
        });
        first.start();
        second.start();
        first.join();
        second.join();
        GraphicsSettings latest = service.get();
        service.close();
        assertEquals(latest, GraphicsSettings.load(file));
        assertThrows(IllegalStateException.class, () -> service.set(GraphicsSettings.defaults()));
    }

    @Test
    void saveFailureIsVisibleAndClearsAfterSuccessfulRetry(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("graphics.json");
        Files.createDirectory(file);
        java.util.concurrent.CountDownLatch failed = new java.util.concurrent.CountDownLatch(1);
        GraphicsSettingsService service = new GraphicsSettingsService(file, error -> failed.countDown());
        try (service) {
            service.set(GraphicsSettings.forPreset(GraphicsPreset.LOW));
            assertTrue(failed.await(5, java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(service.lastFailure().isPresent());
            Files.delete(file);
            service.set(GraphicsSettings.forPreset(GraphicsPreset.HIGH));
        }
        assertEquals(GraphicsSettings.forPreset(GraphicsPreset.HIGH), GraphicsSettings.load(file));
        assertTrue(service.lastFailure().isEmpty());
    }

    @Test
    void persistenceAndSafeRecovery(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("graphics.json");
        assertEquals(GraphicsSettings.defaults(), GraphicsSettings.load(file));
        GraphicsSettings settings = GraphicsSettings.forPreset(GraphicsPreset.ULTRA).withMotes(false);
        settings.save(file);
        assertEquals(settings, GraphicsSettings.load(file));
        Files.writeString(file, "{bad json");
        assertEquals(GraphicsSettings.defaults(), GraphicsSettings.load(file));
        Files.writeString(file, "{\"schemaVersion\":999}");
        assertEquals(GraphicsSettings.defaults(), GraphicsSettings.load(file));
    }
    @Test
    void plasmaIsDefaultAndLegacyToggleSurvivesSavePresetAndCustomEdits(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("graphics.json");
        GraphicsSettings original = GraphicsSettings.forPreset(GraphicsPreset.HIGH);
        assertFalse(original.legacyShieldEffects(), "new visuals are on by default");
        GraphicsSettings legacy = original.withLegacyShieldEffects(true);
        assertEquals(GraphicsPreset.HIGH, legacy.selected(), "a visual style is not a quality preset");
        GraphicsSettings edited = legacy.withSunlight(false).withViewscreenCap(768, 432);
        assertTrue(edited.legacyShieldEffects(), "other graphics controls must not reset the shield style");
        edited.save(file);
        assertEquals(edited, GraphicsSettings.load(file));
        assertFalse(edited.withLegacyShieldEffects(false).legacyShieldEffects());
        assertTrue(edited.withLegacyShieldEffects(false).withLegacyShieldEffects(true).legacyShieldEffects());
    }

    @Test
    void existingVersionOneFilesMigrateToPlasmaWithoutLosingProfile(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("graphics.json");
        GraphicsSettings old = GraphicsSettings.forPreset(GraphicsPreset.LOW).withMotes(false);
        old.save(file);
        com.google.gson.JsonObject former = com.google.gson.JsonParser
                .parseString(Files.readString(file)).getAsJsonObject();
        former.remove("legacyShieldEffects");
        Files.writeString(file, former.toString());
        GraphicsSettings loaded = GraphicsSettings.load(file);
        assertEquals(old.profile(), loaded.profile());
        assertFalse(loaded.legacyShieldEffects());
        former.addProperty("legacyShieldEffects", "no");
        Files.writeString(file, former.toString());
        assertEquals(GraphicsSettings.defaults(), GraphicsSettings.load(file));
    }

}
