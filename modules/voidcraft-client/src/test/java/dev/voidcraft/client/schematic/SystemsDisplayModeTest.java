package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import dev.voidcraft.client.schematic.SystemsDisplayMode.Overlay;
import java.io.IOException;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The Master Systems Display's modes, and how the display moves from one to the next. */
class SystemsDisplayModeTest {

    private static final double FRAME = 1.0 / 60.0;

    @Test
    @DisplayName("every mode is named, hinted and has a chip label in the lang file")
    void everyModeHasItsWords() throws IOException {
        JsonObject lang = SystemsFixtures.lang();
        Set<String> missing = new TreeSet<>();
        for (SystemsDisplayMode mode : SystemsDisplayMode.values()) {
            for (String key : new String[] {mode.key(), mode.hintKey(),
                SystemsDisplayPresentation.keyOf("voidcraft.systems.chip", mode)}) {
                if (!lang.has(key)) {
                    missing.add(key);
                }
            }
        }
        assertTrue(missing.isEmpty(), "mode keys with no string: " + missing);
    }

    @Test
    @DisplayName("each mode is its own view: its own overlays at full strength, its own camera")
    void eachModeIsItsOwnView() {
        for (SystemsDisplayMode mode : SystemsDisplayMode.values()) {
            for (Overlay overlay : Overlay.values()) {
                double weight = mode.weight(overlay);
                assertTrue(weight >= 0.0 && weight <= 1.0, mode + " " + overlay + " " + weight);
            }
        }
        assertEquals(1.0, SystemsDisplayMode.SHIELDS.weight(Overlay.SHIELD_LABELS));
        assertEquals(1.0, SystemsDisplayMode.POWER.weight(Overlay.POWER_FLOW));
        assertEquals(1.0, SystemsDisplayMode.WEAPONS.weight(Overlay.WEAPONS));
        assertEquals(1.0, SystemsDisplayMode.DAMAGE.weight(Overlay.DAMAGE));
        assertEquals(1.0, SystemsDisplayMode.ATMOSPHERE.weight(Overlay.ROOMS));
        assertEquals(1.0, SystemsDisplayMode.SENSORS.weight(Overlay.CONTACTS));
        for (SystemsDisplayMode mode : SystemsDisplayMode.values()) {
            if (mode != SystemsDisplayMode.SHIELDS) {
                assertEquals(0.0, mode.weight(Overlay.SHIELD_LABELS), mode + " does not label the faces");
            }
        }
        assertFalse(SystemsDisplayMode.SENSORS.turns(), "the plan view holds still, bow up");
        assertTrue(SystemsDisplayMode.SENSORS.pitch() > 1.0, "and looks down from nearly overhead");
        assertTrue(SystemsDisplayMode.SENSORS.fitRadius() > SystemsDisplayMode.OVERVIEW.fitRadius(),
                "drawn out far enough for the sensor ring");
        assertTrue(SystemsDisplayMode.POWER.fitRadius() < SystemsDisplayMode.OVERVIEW.fitRadius(),
                "drawn in on the hull to follow its conduits");
    }

    @Test
    @DisplayName("a mode brings its own systems forward and lets the others recede")
    void emphasis() {
        assertEquals(1.0, SystemsDisplayMode.POWER.emphasis(SchematicPalette.Family.POWER));
        assertEquals(SystemsDisplayMode.RECEDED, SystemsDisplayMode.POWER.emphasis(SchematicPalette.Family.WEAPONS));
        assertEquals(1.0, SystemsDisplayMode.POWER.emphasis(SchematicPalette.Family.HULL), "the hull never recedes");
        for (SchematicPalette.Family family : SchematicPalette.Family.values()) {
            assertEquals(1.0, SystemsDisplayMode.OVERVIEW.emphasis(family), "the overview shows every system");
        }
    }

    @Test
    @DisplayName("the tabs wrap both ways")
    void stepsWrap() {
        assertEquals(SystemsDisplayMode.SHIELDS, SystemsDisplayMode.OVERVIEW.step(1));
        // ADR-0158: Defense is the last tab.
        assertEquals(SystemsDisplayMode.DEFENSE, SystemsDisplayMode.OVERVIEW.step(-1));
        assertEquals(SystemsDisplayMode.DEFENSE, SystemsDisplayMode.SENSORS.step(1));
        assertEquals(SystemsDisplayMode.OVERVIEW, SystemsDisplayMode.DEFENSE.step(1));
    }

    @Test
    @DisplayName("choosing a mode eases every weight, the camera and the underline there, and stops there")
    void transitionEasesAndSettles() {
        DisplayTransition view = new DisplayTransition(SystemsDisplayMode.OVERVIEW, 0.0);
        assertEquals(SystemsDisplayMode.OVERVIEW.weight(Overlay.POWER_FLOW), view.weight(Overlay.POWER_FLOW),
                "it opens in its mode, not easing toward it");
        view.select(SystemsDisplayMode.POWER);
        view.advance(FRAME, false);
        double oneFrame = view.weight(Overlay.POWER_FLOW);
        assertTrue(oneFrame > SystemsDisplayMode.OVERVIEW.weight(Overlay.POWER_FLOW) && oneFrame < 1.0,
                "one frame in, the flow is on its way up: " + oneFrame);
        assertTrue(view.tabPosition() > 0.0 && view.tabPosition() < SystemsDisplayMode.POWER.ordinal(),
                "and the underline is sliding");
        for (int frame = 0; frame < 120; frame++) {
            view.advance(FRAME, false);
        }
        for (Overlay overlay : Overlay.values()) {
            assertEquals(SystemsDisplayMode.POWER.weight(overlay), view.weight(overlay), 1.0e-3, overlay.name());
        }
        assertEquals(SystemsDisplayMode.POWER.fitRadius(), view.fitRadius(), 1.0e-3);
        assertEquals(SystemsDisplayMode.POWER.pitch(), view.pitch(), 1.0e-3);
        assertEquals(SystemsDisplayMode.POWER.hullRgb(), view.hullRgb());
        assertEquals(SystemsDisplayMode.POWER.ordinal(), view.tabPosition(), 1.0e-3);
    }

    @Test
    @DisplayName("reduced motion changes mode at once and never turns the hologram by itself")
    void reducedMotionSnaps() {
        DisplayTransition view = new DisplayTransition(SystemsDisplayMode.OVERVIEW, 0.3);
        view.select(SystemsDisplayMode.ATMOSPHERE);
        view.advance(FRAME, true);
        for (Overlay overlay : Overlay.values()) {
            assertEquals(SystemsDisplayMode.ATMOSPHERE.weight(overlay), view.weight(overlay), 1.0e-12);
        }
        for (int frame = 0; frame < 600; frame++) {
            view.advance(FRAME, true);
        }
        assertEquals(0.3, view.yaw(), 1.0e-12, "ten seconds idle and it has not turned");

        // A plan that settles bow-up is put bow-up at once, rather than left where it opened.
        DisplayTransition plan = new DisplayTransition(SystemsDisplayMode.SENSORS, 0.75);
        plan.advance(FRAME, true);
        assertEquals(0.0, plan.yaw(), 1.0e-12, "the sensors plan reads bow-up under reduced motion");
    }

    @Test
    @DisplayName("idle, a turning mode turns at its rate; a drag holds it for the idle time")
    void turnsWhenIdle() {
        DisplayTransition view = new DisplayTransition(SystemsDisplayMode.OVERVIEW, 0.0);
        view.advance(1.0 / 4.0, false);
        assertEquals(DisplayTransition.TURN_RADIANS_PER_SECOND / 4.0, view.yaw(), 1.0e-9);
        view.drag(0.5, 0.0);
        double held = view.yaw();
        for (int frame = 0; frame < 120; frame++) {
            view.advance(FRAME, false);
        }
        assertEquals(held, view.yaw(), 1.0e-9, "two seconds after a drag it is still where it was left");
        for (int frame = 0; frame < 180; frame++) {
            view.advance(FRAME, false);
        }
        assertTrue(view.yaw() > held, "and past the idle time it turns again");
    }

    @Test
    @DisplayName("the sensor plan settles bow-up the nearest way round")
    void sensorsSettleBowUp() {
        DisplayTransition view = new DisplayTransition(SystemsDisplayMode.OVERVIEW, 2.0 * Math.PI * 3 + 0.4);
        view.select(SystemsDisplayMode.SENSORS);
        for (int frame = 0; frame < 240; frame++) {
            view.advance(FRAME, false);
        }
        assertEquals(2.0 * Math.PI * 3, view.yaw(), 1.0e-3);
    }

    @Test
    @DisplayName("the viewer's tilt and zoom stay in range, and a new mode clears them")
    void viewerOffsetsAreBounded() {
        DisplayTransition view = new DisplayTransition(SystemsDisplayMode.SENSORS, 0.0);
        view.drag(0.0, 10.0);
        view.zoom(100.0);
        for (int frame = 0; frame < 240; frame++) {
            view.advance(FRAME, false);
        }
        assertTrue(view.pitch() <= 1.45 + 1.0e-9, "never past looking straight down: " + view.pitch());
        assertEquals(SystemsDisplayMode.SENSORS.fitRadius() / DisplayTransition.MAX_ZOOM, view.fitRadius(), 1.0e-3);
        view.zoom(0.0);
        view.zoom(-3.0);
        view.select(SystemsDisplayMode.OVERVIEW);
        for (int frame = 0; frame < 240; frame++) {
            view.advance(FRAME, false);
        }
        assertEquals(SystemsDisplayMode.OVERVIEW.pitch(), view.pitch(), 1.0e-3);
        assertEquals(SystemsDisplayMode.OVERVIEW.fitRadius(), view.fitRadius(), 1.0e-3);
    }

    @Test
    @DisplayName("a long stall moves the display a quarter of a second, not the whole stall")
    void stallsAreCapped() {
        DisplayTransition view = new DisplayTransition(SystemsDisplayMode.OVERVIEW, 0.0);
        view.advance(30.0, false);
        assertEquals(DisplayTransition.TURN_RADIANS_PER_SECOND * 0.25, view.yaw(), 1.0e-9);
    }
}
