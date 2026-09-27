package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.model.helm.HelmIntent;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The developer maneuver command and the console's own keys must ask for the same things.
 *
 * <p>{@code /voidcraftdev helm &lt;ship&gt; forward} is what {@code scripts/helm-flight-smoke.sh}
 * flies with, because a headless server has no player to stand at a console block. That makes it a
 * stand-in for the console, and a stand-in is only worth something while it stands in for the real
 * thing: the two preset tables are in different modules, so nothing but this test stops them
 * drifting. Rewire the console's Forward key and {@code HelmManeuversTest} fails — but the
 * developer command would keep flying a preset no console produces, and the live smoke would keep
 * passing green over it.
 *
 * <p>The direction of the dependency is why this lives here. {@code voidcraft-bootstrap} is the
 * composition root and may name {@code voidcraft-adapter-fabric}; the reverse is not true, and
 * {@code DevMutations} is package-private for good reason.
 */
class DevHelmManeuverParityTest {

    @Test
    @DisplayName("every developer maneuver is the intent the console key of the same name sends")
    void everyManeuverMatchesItsConsoleKey() {
        Map<String, HelmManeuvers.Key> pairs = new LinkedHashMap<>();
        pairs.put("forward", HelmManeuvers.FORWARD);
        pairs.put("back", HelmManeuvers.BACK);
        pairs.put("up", HelmManeuvers.UP);
        pairs.put("down", HelmManeuvers.DOWN);
        pairs.put("port", HelmManeuvers.PORT);
        pairs.put("starboard", HelmManeuvers.STARBOARD);
        pairs.put("yawleft", HelmManeuvers.YAW_LEFT);
        pairs.put("yawright", HelmManeuvers.YAW_RIGHT);
        pairs.put("pitchup", HelmManeuvers.PITCH_UP);
        pairs.put("pitchdown", HelmManeuvers.PITCH_DOWN);
        pairs.put("rollleft", HelmManeuvers.ROLL_LEFT);
        pairs.put("rollright", HelmManeuvers.ROLL_RIGHT);
        pairs.put("stop", HelmManeuvers.ALL_STOP);
        pairs.put("estop", HelmManeuvers.EMERGENCY_STOP);

        for (Map.Entry<String, HelmManeuvers.Key> pair : pairs.entrySet()) {
            HelmIntent console = HelmManeuvers.forButton(pair.getValue().buttonId()).orElseThrow();
            assertEquals(console, DevMutations.intentFor(pair.getKey()),
                    "'" + pair.getKey() + "' must be the same intent as the console's "
                            + pair.getValue().translationKey());
        }
    }
}
