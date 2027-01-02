package dev.voidcraft.bootstrap.profile;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.model.profile.TickWork;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import org.junit.jupiter.api.Test;

/** Guard the composition root, including work outside the simulation-clock gates. */
class TickCoverageTest {
    @Test
    void allSystemsAreClassifiedAndTheExistingMeterStillHasOneReader() throws IOException {
        String source = Files.readString(Path.of("modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/"
                + "bootstrap/VoidcraftBootstrap.java"));
        String ticks = source.substring(source.indexOf("private void startTick("),
                source.indexOf("private void stopRuntime("));
        assertEquals(1, ticks.split("tickMeter.start", -1).length - 1);
        assertEquals(1, ticks.split("tickMeter.read", -1).length - 1);
        assertTrue(ticks.contains("profiles.start();"));
        assertTrue(ticks.contains("timing.outside();"));
        assertTrue(ticks.contains("profiles.end("));
        var missing = EnumSet.allOf(TickWork.class);
        missing.remove(TickWork.PROPULSION); // The propulsion batch owns its nested timing.
        // Voidcraft's work the ship engine calls is timed by the engine's marks (VsServerWork), inside its hooks.
        missing.remove(TickWork.SHIP_ENGINE);
        assertTrue(source.contains("timing.enter(null, TickWork.SHIP_ENGINE);"));
        assertTrue(source.contains("shipEngine.profile(engineTime);"));
        assertTrue(ticks.contains("profiles.close();"));
        for (int phase = 0; phase <= 10; phase++) {
            assertTrue(ticks.contains("timing.next(" + phase + ", "), "Missing phase " + phase);
        }
        var unclassified = new java.util.ArrayList<String>();
        boolean timed = false;
        for (String line : ticks.lines().map(String::strip).toList()) {
            if (line.startsWith("timing.next(")) {
                timed = true;
                missing.remove(TickWork.valueOf(line.split("TickWork[.]")[1].split("[,)]")[0]));
            }
            if (line.startsWith("timing.unassigned(")) {
                timed = false;
            }
            if (line.startsWith("active.") || line.matches("[a-zA-Z]+[.]tick[(].*")) {
                if (!timed) {
                    unclassified.add(line);
                }
            }
        }
        assertTrue(unclassified.isEmpty(), unclassified::toString);
        assertTrue(missing.isEmpty(), missing::toString);
    }

    @Test
    void registeredPublishersAndNestedSweepsAreCovered() throws IOException {
        Path modules = Path.of("modules");
        try (var files = Files.walk(modules.resolve("voidcraft-adapter-fabric/src/main/java"))) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String name = file.getFileName().toString();
                if (name.equals("IntegratedTerrainSnapshot.java") || name.equals("ProfileCallbacks.java")) {
                    continue;
                }
                String source = Files.readString(file);
                assertFalse(source.contains("ServerTickEvents.END_SERVER_TICK.register("), name);
            }
        }
        for (String unit : java.util.List.of("sensor/SensorSweep", "shield/ShieldSystem")) {
            String body = Files.readString(modules.resolve("voidcraft-domain/src/main/java/dev/voidcraft/domain/"
                    + unit + ".java"));
            if (unit.startsWith("sensor/")) {
                assertTrue(body.contains("probe.enabled() ? handles.apply(ship) : null"));
            }
            assertTrue(body.contains("probe.enter(") && body.contains("probe.leave()"), unit);
        }
    }
}
