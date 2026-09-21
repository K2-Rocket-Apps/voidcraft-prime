package dev.voidcraft.client.lock;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.sensor.ScienceHudPresentation.LockRow;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ScanTier;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #163: every string the lock indicator can ask for exists.
 *
 * <p>A missing lang key does not fail; it renders as the key itself. On the one line that explains
 * why a lock failed, that is the worst place for it to happen quietly, so the whole space of rows the
 * indicator can be handed is walked and every key it produces is looked up.
 */
class LockLangKeysTest {

    private static JsonObject lang() throws IOException {
        try (InputStream stream = LockLangKeysTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream, "en_us.json is on the client classpath");
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        }
    }

    @Test
    @DisplayName("every key any lock row can produce has a string, from every state, cause, band, and memory")
    void everyProducedKeyHasAString() throws IOException {
        JsonObject lang = lang();
        Set<String> missing = new TreeSet<>();
        Set<String> produced = new TreeSet<>();
        int rows = 0;
        for (LockState state : LockState.values()) {
            // A non-guiding lock delivers nothing by contract; a guiding one is walked across every
            // quality band, or a missing low or high string would never be looked up.
            int[] qualities = state.guiding() ? new int[] {0, 300, 500, 900} : new int[] {0};
            for (int quality : qualities) {
                for (LockCause cause : LockCause.values()) {
                    for (InterferenceBand band : InterferenceBand.values()) {
                        for (Optional<LockCause> remembered : new Optional[] {
                            Optional.empty(), Optional.of(LockCause.SIGNAL_LOST),
                            Optional.of(LockCause.KNOWLEDGE_LOST), Optional.of(LockCause.GRACE_EXPIRED),
                            Optional.of(LockCause.UNDESIGNATED)}) {
                            for (Optional<ScanTier> tier : new Optional[] {
                                Optional.empty(), Optional.of(ScanTier.BASIC), Optional.of(ScanTier.DEEP)}) {
                                Readout readout = LockIndicatorPresentation.readoutOf(
                                        new LockRow(new ContactToken(1L), state, cause, quality, 0, band),
                                        remembered, tier);
                                rows++;
                                for (String key : new String[] {
                                    readout.stateKey(), readout.causeKey(), readout.qualityKey(), readout.jamKey()}) {
                                    produced.add(key);
                                    if (!lang.has(key)) {
                                        missing.add(key);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        assertTrue(rows > 1000, "the walk must actually cover the space, covered " + rows);
        for (String band : new String[] {"none", "low", "medium", "high"}) {
            assertTrue(produced.contains("voidcraft.lock.quality." + band), "the walk never reached " + band);
        }
        for (LockIndicatorPresentation.CauseKind kind : LockIndicatorPresentation.CauseKind.values()) {
            assertTrue(produced.contains("voidcraft.lock.reason." + kind.name().toLowerCase(java.util.Locale.ROOT)),
                    "the walk never reached the reason " + kind);
        }
        assertTrue(missing.isEmpty(), "lang keys with no string: " + missing);
    }

    @Test
    @DisplayName("the fixed keys the renderer composes its lines from have strings")
    void theFixedKeysHaveStrings() throws IOException {
        JsonObject lang = lang();
        for (String key : new String[] {
            LockIndicatorPresentation.HEAD_KEY,
            LockIndicatorPresentation.QUALITY_LABEL_KEY,
            LockIndicatorPresentation.PROGRESS_LABEL_KEY,
            LockIndicatorPresentation.JAM_LABEL_KEY}) {
            assertTrue(lang.has(key), "missing " + key);
        }
    }

    @Test
    @DisplayName("no string a crew reads is a raw enum name")
    void noStringIsARawEnumName() throws IOException {
        JsonObject lang = lang();
        Set<String> shouted = new TreeSet<>();
        for (String key : lang.keySet()) {
            if (!key.startsWith("voidcraft.lock.") && !key.startsWith("voidcraft.ewar.band.")) {
                continue;
            }
            String value = lang.get(key).getAsString();
            for (LockCause cause : LockCause.values()) {
                if (value.contains(cause.name())) {
                    shouted.add(key + " -> " + value);
                }
            }
            for (LockState state : LockState.values()) {
                if (value.contains(state.name())) {
                    shouted.add(key + " -> " + value);
                }
            }
        }
        assertTrue(shouted.isEmpty(), "strings that show an enum constant: " + shouted);
        assertFalse(lang.has("voidcraft.lock.line"),
                "the flat one-line readout this indicator replaces must not linger unused");
    }
}
