package dev.voidcraft.client.lumen.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.agent.Persona;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** One player's ship-computer settings on disk (ADR-0136 D10, D12). */
class LumenSettingsStoreTest {

    @TempDir
    Path dir;

    @Test
    @DisplayName("settings survive a save and a load exactly, and the file holds no key")
    void roundTrip() throws Exception {
        LumenSettings settings = LumenSettings.DEFAULTS.withMode(LumenSettings.Mode.CLOUD)
                .withCloud(new LumenSettings.Cloud(LumenSettings.CloudProvider.OPENROUTER, "google/gemma-4-31b-it"))
                .withConsent(LumenSettings.CloudProvider.OPENROUTER, true)
                .withLocal(new LumenSettings.Local("gemma-4-e4b", true, 6))
                .withVoice(new LumenSettings.Voice(true, true, "bm_george", 1.25, 0.5, false, true))
                .withPersona(new Persona("Aria", Persona.Tone.FORMAL, "Commander", "metric"))
                .withProactiveAlerts(false).withKeepHistory(false)
                .withCustomUrl("https://example.com/v1/chat/completions");
        LumenSettingsStore store = new LumenSettingsStore(dir.resolve("player.json"));
        store.save(settings);
        assertEquals(settings, store.load());
        String text = Files.readString(dir.resolve("player.json"), StandardCharsets.UTF_8);
        assertFalse(text.toLowerCase().contains("key"), "no API key field exists to leak");
    }

    @Test
    @DisplayName("the wake word is off by default, off in a file written before it existed, and changing another"
            + " voice setting keeps it")
    void wakeWord() {
        assertFalse(LumenSettings.DEFAULTS.voice().wakeWord());
        String before = "{\"voice\":{\"speak\":true,\"pushToTalk\":true,\"voiceId\":\"bm_george\",\"speed\":1.0,"
                + "\"volume\":0.8,\"subtitles\":true}}";
        LumenSettings.Voice old = LumenSettingsStore.decode(before).voice();
        assertTrue(old.pushToTalk());
        assertFalse(old.wakeWord());
        LumenSettings.Voice on = old.withWakeWord(true);
        assertTrue(on.withSpeed(1.5).withVolume(0.3).withVoiceId("af_heart").withSubtitles(false).withSpeak(false)
                .withPushToTalk(false).wakeWord());
        assertTrue(LumenSettingsStore.decode(LumenSettingsStore.encode(LumenSettings.DEFAULTS.withVoice(on)))
                .voice().wakeWord());
    }

    @Test
    @DisplayName("the backend, GPU and layer count survive a save, and a file written before them reads as automatic")
    void backendOverride() {
        LumenSettings.Local chosen = new LumenSettings.Local("gemma-4-e4b", false, 6)
                .withBackend(LumenSettings.Backend.VULKAN).withDevice("NVIDIA GeForce RTX 4070 Laptop GPU")
                .withGpuLayers(30);
        LumenSettings saved = LumenSettingsStore.decode(LumenSettingsStore.encode(
                LumenSettings.DEFAULTS.withLocal(chosen)));
        assertEquals(chosen, saved.local());
        assertTrue(LumenSettingsStore.encode(LumenSettings.DEFAULTS.withLocal(chosen))
                .contains("\"localBackend\":\"vulkan\""));

        LumenSettings.Local before = LumenSettingsStore.decode("{\"localModel\":\"gemma-4-e4b\",\"localThinking\":"
                + "false,\"localThreads\":6}").local();
        assertEquals(new LumenSettings.Local("gemma-4-e4b", false, 6), before);
        assertEquals(LumenSettings.Backend.AUTO, before.backend());
        assertEquals("", before.device());
        assertEquals(LumenSettings.Local.AUTO_LAYERS, before.gpuLayers());

        LumenSettings.Local wrong = LumenSettingsStore.decode("{\"localModel\":\"gemma-4-e2b\",\"localThreads\":4,"
                + "\"localBackend\":\"cuda\",\"localDevice\":\"Radeon\",\"localGpuLayers\":5000}").local();
        assertEquals(LumenSettings.Backend.AUTO, wrong.backend(), "a backend this version does not know is automatic");
        assertEquals("Radeon", wrong.device(), "each field falls back on its own");
        assertEquals(LumenSettings.Local.AUTO_LAYERS, wrong.gpuLayers());
        assertEquals(4, wrong.threads());
        assertEquals(LumenSettings.Backend.AUTO, LumenSettings.DEFAULTS.local().backend());
    }

    @Test
    @DisplayName("consent counts only at the current consent version")
    void consentVersion() {
        String old = "{\"mode\":\"cloud\",\"consent\":{\"gemini\":0,\"openrouter\":1}}";
        LumenSettings settings = LumenSettingsStore.decode(old);
        assertFalse(settings.consentedTo(LumenSettings.CloudProvider.GEMINI), "an older consent asks again");
        assertTrue(settings.consentedTo(LumenSettings.CloudProvider.OPENROUTER));
        assertFalse(settings.withConsent(LumenSettings.CloudProvider.OPENROUTER, false)
                .consentedTo(LumenSettings.CloudProvider.OPENROUTER), "consent can be withdrawn");
    }

    @Test
    @DisplayName("a missing, corrupt or wrong file never stops the game: whatever cannot be read is the default")
    void forgiving() throws Exception {
        assertEquals(LumenSettings.DEFAULTS, new LumenSettingsStore(dir.resolve("absent.json")).load());
        Path corrupt = dir.resolve("corrupt.json");
        Files.writeString(corrupt, "{\"mode\":", StandardCharsets.UTF_8);
        assertEquals(LumenSettings.DEFAULTS, new LumenSettingsStore(corrupt).load());
        LumenSettings partly = LumenSettingsStore.decode("{\"mode\":\"warp\",\"voice\":{\"speed\":9},"
                + "\"localThreads\":-4,\"cloudProvider\":\"gemini\",\"persona\":{\"tone\":\"angry\",\"name\":\"\"}}");
        assertEquals(LumenSettings.Mode.CONSOLE_ONLY, partly.mode());
        assertEquals(LumenSettings.Voice.DEFAULTS, partly.voice());
        assertEquals(0, partly.local().threads());
        assertEquals(Persona.Tone.CALM, partly.persona().tone());
        assertEquals("Lumen", partly.persona().name());
    }

    @Test
    @DisplayName("the defaults send nothing anywhere: console only, no consent, voice off")
    void defaults() {
        assertEquals(LumenSettings.Mode.CONSOLE_ONLY, LumenSettings.DEFAULTS.mode());
        assertTrue(LumenSettings.DEFAULTS.consented().isEmpty());
        assertFalse(LumenSettings.DEFAULTS.voice().speak());
        assertFalse(LumenSettings.DEFAULTS.voice().pushToTalk());
    }
}
