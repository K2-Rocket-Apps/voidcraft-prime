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
    @DisplayName("every event path lives under the combat segment, but for the power panel's power and life support")
    void everyPathIsCombat() {
        java.util.Set<CombatCue> power = java.util.EnumSet.of(CombatCue.POWER_BREAKER_OPEN,
                CombatCue.POWER_BREAKER_CLOSE, CombatCue.LIFE_SUPPORT_LOCK_ON, CombatCue.LIFE_SUPPORT_LOCK_OFF);
        for (CombatCue cue : CombatCue.values()) {
            String path = cue.eventPath();
            boolean powerPath = path.startsWith("power.") || path.startsWith("life_support.");
            assertEquals(power.contains(cue), powerPath, path);
            assertTrue(path.startsWith("combat.") || powerPath, path);
        }
    }

    @Test
    @DisplayName("only sustained sounds loop: engines, tractor, transporter core, turret motors, machines, Nullstar,"
            + " subspace and collision scrapes")
    void onlyTheSustainedCuesLoop() {
        java.util.Set<CombatCue> loops = java.util.EnumSet.of(CombatCue.ENGINE_MAIN_LOOP,
                CombatCue.ENGINE_MANEUVER_LOOP, CombatCue.ENGINE_LIFT_LOOP, CombatCue.ENGINE_THRUSTER_LOOP,
                CombatCue.TRACTOR_HUM, CombatCue.TRACTOR_PUSH, CombatCue.TRACTOR_REEL,
                CombatCue.TRACTOR_HUM_SECOND, CombatCue.TRACTOR_TOW,
                CombatCue.TRANSPORTER_CHARGE, CombatCue.TRANSPORTER_CORE_HUM, CombatCue.TRANSPORTER_SENSOR_SCAN,
                CombatCue.TURRET_TRAVERSE_LIGHT, CombatCue.TURRET_TRAVERSE_STANDARD, CombatCue.TURRET_TRAVERSE_CAPITAL,
                CombatCue.NULLSTAR_FLIGHT, CombatCue.REACTOR_HUM, CombatCue.MACHINERY_LOOP, CombatCue.VENT_LOOP,
                CombatCue.CONSOLE_LOOP, CombatCue.WARP_TRANSIT, CombatCue.WARP_MOVIE_TRANSIT,
                CombatCue.TRANSWARP_MOVIE_TRANSIT,
                CombatCue.RIPTIDE_MOVIE_TRANSIT,
                CombatCue.COLLISION_SCRAPE_LOOP);
        for (CombatCue cue : CombatCue.values()) {
            assertEquals(loops.contains(cue), cue.looping(), cue.toString());
        }
    }
}
