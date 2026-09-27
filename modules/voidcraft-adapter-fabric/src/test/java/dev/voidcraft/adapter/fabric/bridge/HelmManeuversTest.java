package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.space.ModelVector;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What the physical Helm console's keys actually ask for.
 *
 * <p>The first link of the live flight path, and until this existed it had no test of any kind:
 * {@code voidcraft-adapter-fabric} had no test source root, so nothing in the repository ever
 * called {@link HelmManeuvers}, {@code BridgeStationBlockEntity.handleButton}, or
 * {@code HelmConsoleMenu.clickMenuButton}. Every flight test built its own stick by hand, which
 * means a Forward key wired to the wrong preset — or to a zero one — would have passed the entire
 * suite while a live console did nothing.
 *
 * <p>These assertions are deliberately literal. {@code HelmManeuversTest} is what lets
 * {@code HelmForwardPublishedWrenchTest}'s hand-built forward stick stand in for the console's,
 * so the two have to be pinned to the same values rather than to each other.
 */
class HelmManeuversTest {

    private static final double FULL = 1.0;

    @Test
    @DisplayName("Forward is the console's own key, and it asks for full +Z at full throttle")
    void forwardIsFullPositiveZ() {
        HelmIntent forward = intent(BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE);
        assertEquals(new ModelVector(0, 0, FULL), forward.translation(),
                "ship +Z is forward; a console Forward key must ask for it");
        assertEquals(ModelVector.ZERO, forward.rotation(), "Forward must not also ask for spin");
        assertEquals(FULL, forward.throttle(),
                "FlightController multiplies translation by throttle, so a zero throttle is a zero"
                        + " demand however far the stick is pushed");
        assertFalse(forward.emergencyStop());
        assertEquals(AssistFlags.HOVER, forward.assists(), "every console maneuver carries her weight");
    }

    @Test
    @DisplayName("every translation key asks for its own axis and nothing else")
    void translationKeysCoverSixAxes() {
        int base = BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE;
        assertEquals(new ModelVector(0, 0, FULL), intent(base).translation());
        assertEquals(new ModelVector(0, 0, -FULL), intent(base + 1).translation());
        assertEquals(new ModelVector(0, FULL, 0), intent(base + 2).translation());
        assertEquals(new ModelVector(0, -FULL, 0), intent(base + 3).translation());
        assertEquals(new ModelVector(-FULL, 0, 0), intent(base + 4).translation());
        assertEquals(new ModelVector(FULL, 0, 0), intent(base + 5).translation());
        for (int offset = 0; offset <= 5; offset++) {
            assertEquals(ModelVector.ZERO, intent(base + offset).rotation(),
                    "translation key " + offset + " must not ask for rotation");
            assertEquals(FULL, intent(base + offset).throttle());
        }
    }

    @Test
    @DisplayName("the yaw keys ask for opposite yaw and no translation")
    void yawKeysAreOpposite() {
        int base = BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE;
        HelmIntent right = intent(base + 6);
        HelmIntent left = intent(base + 7);
        assertEquals(new ModelVector(0, FULL, 0), left.rotation());
        assertEquals(new ModelVector(0, -FULL, 0), right.rotation());
        assertEquals(ModelVector.ZERO, left.translation());
        assertEquals(ModelVector.ZERO, right.translation());
    }

    @Test
    @DisplayName("Stop centres the stick but keeps her weight carried, and Emergency Stop latches")
    void stopKeysAreNotManeuvers() {
        HelmIntent stop = intent(BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE + 8);
        assertEquals(ModelVector.ZERO, stop.translation());
        assertEquals(ModelVector.ZERO, stop.rotation());
        assertEquals(AssistFlags.HOVER, stop.assists(), "a ship in the air holds altitude on All Stop");
        assertFalse(stop.emergencyStop());

        HelmIntent emergency = intent(BridgeStationBlockEntity.BUTTON_HELM_EMERGENCY_STOP);
        assertTrue(emergency.emergencyStop());
        assertEquals(ModelVector.ZERO, emergency.translation());
        assertEquals(0.0, emergency.throttle());
        assertTrue(emergency.assists().hover(), "an emergency stop in the air stops her, not drops her");
    }

    @Test
    @DisplayName("every key sends what its own label promises")
    void everyKeySendsWhatItsLabelPromises() {
        // The screen renders HelmManeuvers.Key.translationKey() and sends
        // HelmManeuvers.Key.buttonId(), so this table is the whole label-to-intent contract. Before
        // the two shared these constants, the screen kept its own list of offsets and a key could
        // have said "Up" while sending "Down" with nothing to catch it.
        assertEquals(new ModelVector(0, 0, FULL), intent(HelmManeuvers.FORWARD.buttonId()).translation());
        assertEquals(new ModelVector(0, 0, -FULL), intent(HelmManeuvers.BACK.buttonId()).translation());
        assertEquals(new ModelVector(0, FULL, 0), intent(HelmManeuvers.UP.buttonId()).translation());
        assertEquals(new ModelVector(0, -FULL, 0), intent(HelmManeuvers.DOWN.buttonId()).translation());
        // Port is +X and a positive yaw about +Y swings the bow toward it (ADR-0062).
        assertEquals(new ModelVector(FULL, 0, 0), intent(HelmManeuvers.PORT.buttonId()).translation());
        assertEquals(
                new ModelVector(-FULL, 0, 0), intent(HelmManeuvers.STARBOARD.buttonId()).translation());
        assertEquals(new ModelVector(0, FULL, 0), intent(HelmManeuvers.YAW_LEFT.buttonId()).rotation());
        assertEquals(new ModelVector(0, -FULL, 0), intent(HelmManeuvers.YAW_RIGHT.buttonId()).rotation());
        // Pitch is about +X, whose positive turn drops the bow; roll about +Z lifts the port side.
        assertEquals(new ModelVector(-FULL, 0, 0), intent(HelmManeuvers.PITCH_UP.buttonId()).rotation());
        assertEquals(new ModelVector(FULL, 0, 0), intent(HelmManeuvers.PITCH_DOWN.buttonId()).rotation());
        assertEquals(new ModelVector(0, 0, -FULL), intent(HelmManeuvers.ROLL_LEFT.buttonId()).rotation());
        assertEquals(new ModelVector(0, 0, FULL), intent(HelmManeuvers.ROLL_RIGHT.buttonId()).rotation());
        assertEquals(ModelVector.ZERO, intent(HelmManeuvers.ALL_STOP.buttonId()).translation());
        assertTrue(intent(HelmManeuvers.EMERGENCY_STOP.buttonId()).emergencyStop());
    }

    @Test
    @DisplayName("no two keys share a label or a button id")
    void keysAreUnique() {
        HelmManeuvers.Key[] keys = {
            HelmManeuvers.FORWARD, HelmManeuvers.BACK, HelmManeuvers.UP, HelmManeuvers.DOWN,
            HelmManeuvers.PORT, HelmManeuvers.STARBOARD, HelmManeuvers.YAW_LEFT,
            HelmManeuvers.YAW_RIGHT, HelmManeuvers.PITCH_UP, HelmManeuvers.PITCH_DOWN, HelmManeuvers.ROLL_LEFT,
            HelmManeuvers.ROLL_RIGHT, HelmManeuvers.ALL_STOP, HelmManeuvers.EMERGENCY_STOP,
        };
        Set<String> labels = new HashSet<>();
        Set<Integer> ids = new HashSet<>();
        for (HelmManeuvers.Key key : keys) {
            assertTrue(labels.add(key.translationKey()), key.translationKey() + " is used twice");
            assertTrue(ids.add(key.buttonId()), "button id " + key.buttonId() + " is used twice");
        }
    }

    @Test
    @DisplayName("no two maneuver keys ask for the same thing, and nothing else is a key")
    void keysAreDistinctAndBounded() {
        Set<HelmIntent> distinct = new HashSet<>();
        int base = BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE;
        for (int offset = 0; offset <= 8; offset++) {
            assertTrue(distinct.add(intent(base + offset)),
                    "maneuver key " + offset + " duplicates another key's intent");
        }
        assertTrue(distinct.add(intent(BridgeStationBlockEntity.BUTTON_HELM_EMERGENCY_STOP)));
        for (int offset = 0; offset <= 3; offset++) {
            assertTrue(distinct.add(intent(BridgeStationBlockEntity.BUTTON_HELM_ATTITUDE_BASE + offset)),
                    "attitude key " + offset + " duplicates another key's intent");
        }

        // Reactor ids and anything past the maneuver block are not Helm keys, and the block entity
        // relies on that: an unmapped id must submit nothing rather than an idle stick, which
        // would silently cancel whatever the pilot was holding.
        for (int id : new int[]{-1, 0, 1, 7, 9, 20, 79, 84, 1000}) {
            assertTrue(HelmManeuvers.forButton(id).isEmpty(),
                    "button id " + id + " must not map to a Helm maneuver");
        }
    }

    private static HelmIntent intent(int buttonId) {
        Optional<HelmIntent> found = HelmManeuvers.forButton(buttonId);
        assertTrue(found.isPresent(), "button id " + buttonId + " maps to no intent");
        return found.orElseThrow();
    }
}
