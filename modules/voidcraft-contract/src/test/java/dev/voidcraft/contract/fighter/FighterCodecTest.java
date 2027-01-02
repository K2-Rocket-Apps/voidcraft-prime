package dev.voidcraft.contract.fighter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.fighter.FighterActivity;
import dev.voidcraft.model.fighter.FighterEvent;
import dev.voidcraft.model.fighter.FighterInput;
import dev.voidcraft.model.fighter.FighterStyle;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The fighter scenario's wire format (ADR-0196). */
class FighterCodecTest {

    private static FighterControls controls() {
        return new FighterControls(FighterStyle.SIM_LITE, Optional.of(FighterActivity.ACE),
                new FighterInput(Rotation.IDENTITY, 1, -1, 1, 0, true, false, true, false, true), 123.25,
                Optional.of(new WorldVector(0, 1, 0)));
    }

    private static FighterScene scene(int drones, int events) {
        List<FighterScene.Drone> sky = new ArrayList<>();
        for (int i = 0; i < drones; i++) {
            sky.add(new FighterScene.Drone(i, FighterActivity.VETERAN, new WorldPoint(i, 2, 3),
                    new WorldVector(4, 5, 6), Rotation.IDENTITY, 0.5, true));
        }
        List<FighterEvent> happened = new ArrayList<>();
        for (int i = 0; i < events; i++) {
            happened.add(new FighterEvent(FighterEvent.Kind.DRONE_SHOT, i, new WorldPoint(1, 2, 3),
                    new WorldVector(7, 8, 9), 0));
        }
        return new FighterScene(77, new WorldPoint(0, 128, 0), new WorldPoint(1, 2, 3), new WorldVector(4, 5, 6),
                Rotation.IDENTITY, FighterStyle.DOGFIGHT, FighterActivity.WAVES, 50, true, 25, false, 75, 100, true,
                false, new FighterScene.Score(1, 2, 3, 4, 5, 6, -1, 8), sky, happened);
    }

    @Test
    @DisplayName("both messages come back as they went, at their largest too")
    void roundTrip() {
        assertEquals(controls(), FighterCodec.controls(FighterCodec.encode(controls())));
        for (FighterScene scene : List.of(scene(0, 0), scene(FighterScene.MAX_DRONES, FighterScene.MAX_EVENTS))) {
            byte[] bytes = FighterCodec.encode(scene);
            assertTrue(bytes.length <= FighterCodec.MAX_SCENE_BYTES);
            assertEquals(scene, FighterCodec.scene(bytes));
        }
        assertTrue(FighterCodec.encode(controls()).length <= FighterCodec.MAX_CONTROLS_BYTES);
        assertEquals(FighterScene.MAX_DRONES, scene(40, 0).drones().size());
    }

    @Test
    @DisplayName("a message cut short, run on or made up is refused")
    void malformed() {
        byte[] good = FighterCodec.encode(controls());
        for (int length = 0; length < good.length; length++) {
            byte[] cut = Arrays.copyOf(good, length);
            assertThrows(IllegalArgumentException.class, () -> FighterCodec.controls(cut));
        }
        assertThrows(IllegalArgumentException.class, () -> FighterCodec.controls(Arrays.copyOf(good,
                good.length + 1)));
        byte[] turned = good.clone();
        Arrays.fill(turned, 3, 19, (byte) 0);
        assertThrows(IllegalArgumentException.class, () -> FighterCodec.controls(turned));
        byte[] nan = good.clone();
        Arrays.fill(nan, 3, 7, (byte) 0xFF);
        assertThrows(IllegalArgumentException.class, () -> FighterCodec.controls(nan));
        byte[] scene = FighterCodec.encode(scene(2, 2));
        for (int length = 0; length < scene.length; length++) {
            byte[] cut = Arrays.copyOf(scene, length);
            assertThrows(IllegalArgumentException.class, () -> FighterCodec.scene(cut));
        }
    }
}
