package dev.voidcraft.client.lumen.voice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.voice.VoiceCatalog.Accent;
import dev.voidcraft.client.lumen.voice.VoiceCatalog.Gender;
import dev.voidcraft.client.lumen.voice.VoiceCatalog.Voice;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VoiceCatalogTest {

    /**
     * The model's own {@code id2speaker} metadata for ids 0 to 27, as {@code sherpa-onnx-offline-tts --debug=1} printed
     * it for kokoro-multi-lang-v1_0 on 2026-10-24 (and as sherpa-onnx's Kokoro page lists it). An id that drifts here
     * speaks with somebody else's voice and no error, which is why the whole table is pinned.
     */
    private static final List<String> MODEL_ORDER = List.of(
            "af_alloy", "af_aoede", "af_bella", "af_heart", "af_jessica", "af_kore", "af_nicole", "af_nova",
            "af_river", "af_sarah", "af_sky", "am_adam", "am_echo", "am_eric", "am_fenrir", "am_liam", "am_michael",
            "am_onyx", "am_puck", "am_santa", "bf_alice", "bf_emma", "bf_isabella", "bf_lily", "bm_daniel",
            "bm_fable", "bm_george", "bm_lewis");

    @Test
    @DisplayName("the catalog is the model's 28 English speakers, each at its own speaker id")
    void speakerIds() {
        List<Voice> voices = VoiceCatalog.voices();
        assertEquals(MODEL_ORDER.size(), voices.size());
        for (int id = 0; id < MODEL_ORDER.size(); id++) {
            assertEquals(MODEL_ORDER.get(id), voices.get(id).id(), "speaker " + id);
            assertEquals(id, voices.get(id).speakerId(), MODEL_ORDER.get(id));
        }
        assertEquals(3, VoiceCatalog.byId("af_heart").orElseThrow().speakerId());
        assertEquals(21, VoiceCatalog.byId("bf_emma").orElseThrow().speakerId());
        assertEquals(26, VoiceCatalog.byId("bm_george").orElseThrow().speakerId());
    }

    @Test
    @DisplayName("accent and gender come from Kokoro's name, and each accent reads its own lexicon")
    void accentsAndGenders() {
        Voice heart = VoiceCatalog.byId("af_heart").orElseThrow();
        assertEquals(Accent.US, heart.accent());
        assertEquals(Gender.FEMALE, heart.gender());
        assertEquals("Heart", heart.displayName());
        Voice george = VoiceCatalog.byId("bm_george").orElseThrow();
        assertEquals(Accent.GB, george.accent());
        assertEquals(Gender.MALE, george.gender());
        assertEquals("George", george.displayName());
        assertEquals("lexicon-us-en.txt", Accent.US.lexiconFileName());
        assertEquals("lexicon-gb-en.txt", Accent.GB.lexiconFileName());
        long american = VoiceCatalog.voices().stream().filter(voice -> voice.accent() == Accent.US).count();
        long female = VoiceCatalog.voices().stream().filter(voice -> voice.gender() == Gender.FEMALE).count();
        assertEquals(20, american, "11 American women and 9 American men");
        assertEquals(15, female, "11 American and 4 British women");
    }

    @Test
    @DisplayName("the default is af_heart, and a name the catalog does not hold is not found")
    void lookups() {
        assertEquals("af_heart", VoiceCatalog.defaultVoice().id());
        assertTrue(VoiceCatalog.byId("ef_dora").isEmpty(), "the Spanish voices are left out");
        assertTrue(VoiceCatalog.byId("zm_yunyang").isEmpty(), "the Mandarin voices are left out");
        assertTrue(VoiceCatalog.byId(null).isEmpty());
        assertTrue(VoiceCatalog.byId("AF_HEART").isEmpty(), "names are exact");
    }
}
