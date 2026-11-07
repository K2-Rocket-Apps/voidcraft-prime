package dev.voidcraft.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.audio.TransporterLoopController.Command;
import dev.voidcraft.client.audio.TransporterLoopController.Core;
import dev.voidcraft.client.audio.TransporterLoopController.Key;
import dev.voidcraft.client.audio.TransporterLoopController.Kind;
import dev.voidcraft.client.audio.TransporterLoopController.Motion;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.audio.CombatCue;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan sections 15.1 and 15.2: a transporter core's loops. */
class TransporterLoopControllerTest {

    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();
    private static final Key CORE = new Key(7, 1, 2, 3);

    @Test
    @DisplayName("idle hums, locking scans, locked charges louder as the capacitor fills, dark or settling is silent")
    void theLoopFollowsTheMotion() {
        assertEquals(CombatCue.TRANSPORTER_CORE_HUM, TransporterLoopController.soundOf(
                new Core(true, Motion.IDLE, 0, 1)).cue());
        assertEquals(CombatCue.TRANSPORTER_SENSOR_SCAN, TransporterLoopController.soundOf(
                new Core(true, Motion.SCANNING, 0, 1)).cue());
        TransporterLoopController.Sound low = TransporterLoopController.soundOf(new Core(true, Motion.CHARGING, 1, 1));
        TransporterLoopController.Sound high = TransporterLoopController.soundOf(new Core(true, Motion.CHARGING, 4, 1));
        assertEquals(CombatCue.TRANSPORTER_CHARGE, low.cue());
        assertTrue(high.level() > low.level() && high.pitch() > low.pitch(), "the charge swells with the capacitor");
        assertEquals(CombatCue.TRANSPORTER_CHARGE, TransporterLoopController.soundOf(
                new Core(true, Motion.BEAMING, 4, 1)).cue(), "through stages 1 and 2");
        assertNull(TransporterLoopController.soundOf(new Core(false, Motion.IDLE, 0, 1)).cue(), "dark");
        assertNull(TransporterLoopController.soundOf(new Core(true, Motion.SETTLING, 0, 1)).cue());
        assertTrue(CombatCue.TRANSPORTER_CHARGE.looping() && CombatCue.TRANSPORTER_CORE_HUM.looping()
                && CombatCue.TRANSPORTER_SENSOR_SCAN.looping());
    }

    @Test
    @DisplayName("a core changing loops winds the old one down before it starts the new, one loop at a time")
    void oneLoopAnInstallation() {
        TransporterLoopController controller = new TransporterLoopController();
        List<Command> first = controller.update(Map.of(CORE, new Core(true, Motion.IDLE, 0, 4)), DEFAULTS);
        assertEquals(Kind.START, first.get(0).kind());
        assertEquals(CombatCue.TRANSPORTER_CORE_HUM, first.get(0).cue());
        for (int tick = 0; tick < 10; tick++) {
            controller.update(Map.of(CORE, new Core(true, Motion.IDLE, 0, 4)), DEFAULTS);
        }
        boolean stopped = false;
        boolean restarted = false;
        for (int tick = 0; tick < 30 && !restarted; tick++) {
            for (Command command : controller.update(Map.of(CORE, new Core(true, Motion.SCANNING, 0, 4)),
                    DEFAULTS)) {
                if (command.kind() == Kind.STOP) {
                    assertEquals(CombatCue.TRANSPORTER_CORE_HUM, command.cue());
                    stopped = true;
                }
                if (command.kind() == Kind.START) {
                    assertTrue(stopped, "the hum stops before the scan starts");
                    assertEquals(CombatCue.TRANSPORTER_SENSOR_SCAN, command.cue());
                    restarted = true;
                }
            }
            assertTrue(controller.activeLoops() <= 1, "never two loops for one core");
        }
        assertTrue(restarted, "the scan started");
    }

    @Test
    @DisplayName("at most four loops, the nearest; out of earshot and gone cores wind down and stop")
    void theNearestFour() {
        TransporterLoopController controller = new TransporterLoopController();
        Map<Key, Core> cores = new HashMap<>();
        for (int index = 0; index < 8; index++) {
            cores.put(new Key(1, index, 0, 0), new Core(true, Motion.CHARGING, 2, index * index));
        }
        List<Command> commands = controller.update(cores, DEFAULTS);
        assertEquals(TransporterLoopController.MAX_LOOPS, commands.size());
        for (Command command : commands) {
            assertTrue(command.key().x() < 4, "the nearest four: " + command);
        }
        cores.put(new Key(1, 99, 0, 0), new Core(true, Motion.CHARGING, 2, 10_000));
        assertTrue(controller.update(cores, DEFAULTS).stream().noneMatch(command -> command.key().x() == 99),
                "a core past earshot asks for nothing");
        for (int tick = 0; tick < 20; tick++) {
            controller.update(Map.of(), DEFAULTS);
        }
        assertEquals(0, controller.activeLoops(), "every loop stopped once nothing asked for one");
        controller.update(Map.of(CORE, new Core(true, Motion.IDLE, 0, 4)), DEFAULTS);
        assertEquals(1, controller.stopAll().size());
        assertEquals(0, controller.activeLoops());
    }
}
