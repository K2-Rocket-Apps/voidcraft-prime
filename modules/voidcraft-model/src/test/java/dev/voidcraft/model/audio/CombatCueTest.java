package dev.voidcraft.model.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CombatCueTest {

    /** What a {@code sounds.json} key and a resource-location path may contain. */
    private static final Pattern VALID_EVENT_PATH = Pattern.compile("[a-z0-9_]+(\\.[a-z0-9_]+)+");

    @Test
    @DisplayName("every cue names a distinct, well-formed sound event path")
    void eventPathsAreDistinctAndWellFormed() {
        Set<String> seen = new HashSet<>();
        for (CombatCue cue : CombatCue.values()) {
            assertTrue(VALID_EVENT_PATH.matcher(cue.eventPath()).matches(),
                    cue + " has a malformed event path: " + cue.eventPath());
            assertTrue(seen.add(cue.eventPath()), "duplicate event path " + cue.eventPath());
        }
    }

    @Test
    @DisplayName("every event path lives under the combat namespace segment")
    void everyPathIsCombat() {
        for (CombatCue cue : CombatCue.values()) {
            assertTrue(cue.eventPath().startsWith("combat."), cue.eventPath());
        }
    }

    @Test
    @DisplayName("the engine burn and the tractor beam's hum are the only cues that loop")
    void onlyTheSustainedCuesLoop() {
        for (CombatCue cue : CombatCue.values()) {
            assertEquals(cue == CombatCue.THRUSTER_LOOP || cue == CombatCue.TRACTOR_LOOP, cue.looping(),
                    cue.toString());
        }
    }
}
