package dev.voidcraft.bootstrap.transporter;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransportStage;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Every transporter fault and stage the console can show has its words (ADR-0152). */
class TransporterLangTest {

    @Test
    @DisplayName("each TransportFaultCode and each TransportStage has an en_us line")
    void everyFaultAndStageIsWorded() throws Exception {
        JsonObject lang;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("assets/voidcraft/lang/en_us.json")) {
            assertNotNull(in, "en_us.json is on the test classpath");
            lang = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        List<String> missing = new ArrayList<>();
        for (TransportFaultCode code : TransportFaultCode.values()) {
            if (!lang.has(code.translationKey())) {
                missing.add(code.translationKey());
            }
        }
        for (TransportStage stage : TransportStage.values()) {
            String key = "screen.voidcraft.transporter.stage." + stage.name().toLowerCase(Locale.ROOT);
            if (!lang.has(key)) {
                missing.add(key);
            }
        }
        assertTrue(missing.isEmpty(), "missing: " + missing);
    }
}
