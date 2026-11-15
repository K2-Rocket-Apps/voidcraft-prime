package dev.voidcraft.client.lumen.voice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The Kokoro voices Lumen can speak with: the English speakers of {@code kokoro-multi-lang-v1_0} as sherpa-onnx 2.0.0
 * numbers them (ADR-0136 D11).
 *
 * <p>The order and the speaker ids are the model's own: {@code sherpa-onnx-offline-tts --debug=1} prints the model's
 * {@code id2speaker} metadata, and ids 0 to 27 there match the table on sherpa-onnx's Kokoro documentation page. An id
 * is what {@code --sid} is given, so a wrong one speaks with somebody else's voice without any error; that is why the
 * table is fixed here and checked by a test rather than computed from a count.
 *
 * <p>Kokoro names every voice {@code <language><gender>_<name>}: {@code a} is American English, {@code b} British
 * English, {@code f} female and {@code m} male. The accent decides which lexicon is passed: in sherpa-onnx 2.0.0 the
 * lexicon <em>is</em> the pronunciation (espeak-ng was removed), so an American voice reads {@code lexicon-us-en.txt}
 * and a British one {@code lexicon-gb-en.txt}.
 *
 * <p>The model's other 26 speakers (Spanish, French, Hindi, Italian, Japanese, Brazilian Portuguese and Mandarin,
 * ids 28 to 53, with {@code em_santa} appended last at 53) are left out. Each was trained on its own language, the
 * replies are English, and the lexicons those languages need are not in the model directory Lumen installs, which
 * carries only the two English ones.
 */
public final class VoiceCatalog {

    /** The voice a fresh install speaks with. */
    public static final String DEFAULT_VOICE_ID = "af_heart";

    /** Which English a voice speaks, and so which lexicon it reads. */
    public enum Accent {
        /** American English. */
        US("lexicon-us-en.txt"),
        /** British English. */
        GB("lexicon-gb-en.txt");

        private final String lexiconFileName;

        Accent(String lexiconFileName) {
            this.lexiconFileName = lexiconFileName;
        }

        /** @return the lexicon file in the Kokoro model directory that pronounces this accent */
        public String lexiconFileName() {
            return lexiconFileName;
        }
    }

    /** How Kokoro labels a voice. */
    public enum Gender {
        /** Labelled {@code f}. */
        FEMALE,
        /** Labelled {@code m}. */
        MALE
    }

    /**
     * One voice.
     *
     * @param id Kokoro's name for it, such as {@code af_heart}
     * @param speakerId the number sherpa-onnx's {@code --sid} takes
     * @param displayName the name a player picks it by
     * @param accent which English it speaks
     * @param gender how Kokoro labels it
     */
    public record Voice(String id, int speakerId, String displayName, Accent accent, Gender gender) {

        public Voice {
            if (id == null || id.isBlank() || displayName == null || displayName.isBlank() || accent == null
                    || gender == null || speakerId < 0) {
                throw new IllegalArgumentException("a voice needs an id, a speaker id, a name, an accent and a gender");
            }
        }
    }

    /** Kokoro's names, in the model's speaker order: the index is the speaker id. */
    private static final List<String> IDS = List.of(
            "af_alloy", "af_aoede", "af_bella", "af_heart", "af_jessica", "af_kore", "af_nicole", "af_nova",
            "af_river", "af_sarah", "af_sky", "am_adam", "am_echo", "am_eric", "am_fenrir", "am_liam", "am_michael",
            "am_onyx", "am_puck", "am_santa", "bf_alice", "bf_emma", "bf_isabella", "bf_lily", "bm_daniel",
            "bm_fable", "bm_george", "bm_lewis");

    private static final List<Voice> VOICES;
    private static final Map<String, Voice> BY_ID;

    static {
        List<Voice> voices = new ArrayList<>();
        Map<String, Voice> byId = new LinkedHashMap<>();
        for (int speakerId = 0; speakerId < IDS.size(); speakerId++) {
            Voice voice = parse(IDS.get(speakerId), speakerId);
            voices.add(voice);
            byId.put(voice.id(), voice);
        }
        VOICES = Collections.unmodifiableList(voices);
        BY_ID = Collections.unmodifiableMap(byId);
    }

    private VoiceCatalog() {
    }

    /** @return every voice, in speaker-id order */
    public static List<Voice> voices() {
        return VOICES;
    }

    /**
     * Finds a voice by its Kokoro name.
     *
     * @param id such as {@code bm_george}
     * @return the voice, empty when this catalog has none of that name
     */
    public static Optional<Voice> byId(String id) {
        return Optional.ofNullable(id == null ? null : BY_ID.get(id));
    }

    /** @return {@value #DEFAULT_VOICE_ID} */
    public static Voice defaultVoice() {
        return BY_ID.get(DEFAULT_VOICE_ID);
    }

    private static Voice parse(String id, int speakerId) {
        if (id.length() < 4 || id.charAt(2) != '_') {
            throw new IllegalStateException("not a Kokoro voice name: " + id);
        }
        Accent accent = switch (id.charAt(0)) {
            case 'a' -> Accent.US;
            case 'b' -> Accent.GB;
            default -> throw new IllegalStateException("not an English Kokoro voice: " + id);
        };
        Gender gender = switch (id.charAt(1)) {
            case 'f' -> Gender.FEMALE;
            case 'm' -> Gender.MALE;
            default -> throw new IllegalStateException("no gender in Kokoro voice name: " + id);
        };
        String name = id.substring(3);
        String displayName = name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
        return new Voice(id, speakerId, displayName, accent, gender);
    }
}
