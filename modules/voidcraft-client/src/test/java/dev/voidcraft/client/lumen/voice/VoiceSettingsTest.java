package dev.voidcraft.client.lumen.voice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VoiceSettingsTest {

    @Test
    @DisplayName("a fresh install is silent until the player turns speech on: af_heart, speed 1, volume 0.8, captions")
    void defaults() {
        VoiceSettings settings = VoiceSettings.defaults();
        assertFalse(settings.enabled());
        assertEquals("af_heart", settings.voiceId());
        assertEquals(1.0, settings.speed());
        assertEquals(0.8, settings.volume());
        assertTrue(settings.subtitles());
        assertEquals(VoiceCatalog.defaultVoice(), settings.voice());
    }

    @Test
    @DisplayName("Kokoro's length scale is the reciprocal of the speed")
    void lengthScale() {
        VoiceSettings settings = VoiceSettings.defaults();
        assertEquals(1.0, settings.lengthScale());
        assertEquals(2.0, settings.withSpeed(0.5).lengthScale());
        assertEquals(0.5, settings.withSpeed(2.0).lengthScale());
        assertEquals(1.0 / 1.5, settings.withSpeed(1.5).lengthScale(), 1e-12);
    }

    @Test
    @DisplayName("an unknown voice, a speed outside 0.5 to 2 and a volume outside 0 to 1 are refused")
    void validation() {
        VoiceSettings settings = VoiceSettings.defaults();
        assertThrows(IllegalArgumentException.class, () -> settings.withVoice("ef_dora"));
        assertThrows(IllegalArgumentException.class, () -> settings.withVoice(null));
        assertThrows(IllegalArgumentException.class, () -> settings.withSpeed(0.49));
        assertThrows(IllegalArgumentException.class, () -> settings.withSpeed(2.01));
        assertThrows(IllegalArgumentException.class, () -> settings.withSpeed(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> settings.withVolume(-0.01));
        assertThrows(IllegalArgumentException.class, () -> settings.withVolume(1.01));
        assertThrows(IllegalArgumentException.class, () -> settings.withVolume(Double.POSITIVE_INFINITY));
    }

    @Test
    @DisplayName("each wither changes its own field and nothing else")
    void withers() {
        VoiceSettings changed = VoiceSettings.defaults().withEnabled(true).withVoice("bm_george").withSpeed(1.5)
                .withVolume(0.25).withSubtitles(false);
        assertEquals(new VoiceSettings(true, "bm_george", 1.5, 0.25, false), changed);
        assertEquals(26, changed.voice().speakerId());
    }
}
