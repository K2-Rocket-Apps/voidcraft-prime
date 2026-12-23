package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.mojang.blaze3d.pipeline.RenderTarget;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.client.warp.WarpConductor;
import dev.voidcraft.client.warp.WarpLightMap;
import dev.voidcraft.client.warp.WarpVisuals;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Which of the two light maps the game draws by at which point of a frame, while the bore lights her rooms. */
class WarpLightOrderTest {

    /** A wall under no lamp, as the game was last told to draw it. */
    private final List<Integer> written = new ArrayList<>();

    @BeforeEach
    void theGamesMap() {
        WarpRoomPass.lightMap = texels -> written.add(texels[0] & 255);
    }

    @AfterEach
    void none() {
        RenderPass.exitSecondary();
        WarpRoomPass.lightMap = texels -> { };
        WarpRoomPass.MAP.tick(false, false);
        map(new WarpConductor.Frame());
    }

    private static void map(WarpConductor.Frame frame) {
        for (int texel = 0; texel < 256; texel++) {
            WarpRoomPass.MAP.texel(texel % 16, texel / 16, 0xFF808080, frame);
        }
    }

    private static WarpConductor.Frame transit() {
        WarpConductor.Frame frame = new WarpConductor.Frame();
        frame.stage = WarpVisuals.Stage.TRANSIT;
        frame.shown = true;
        frame.alpha = 1;
        Arrays.fill(frame.abeam, 1);
        Arrays.fill(frame.roomAhead, 1);
        Arrays.fill(frame.roomAbeam, 1);
        return frame;
    }

    @Test
    @DisplayName("her walls are drawn dark, and before anybody aboard is drawn the light is as it was")
    void wallsThenEverybody() {
        map(transit());
        WarpRoomPass.begin();
        WarpRoomPass.end();
        assertEquals(List.of(), written, "while the pass is not on there is one map, and nothing to write");

        for (int tick = 0; tick < WarpLightMap.FADE_TICKS; tick++) {
            WarpRoomPass.MAP.tick(true, true);
        }
        map(transit());
        int walls = WarpRoomPass.MAP.walls()[0] & 255;
        int crew = WarpRoomPass.MAP.rest()[0] & 255;
        assertNotEquals(walls, crew);
        WarpRoomPass.begin();
        assertEquals(List.of(walls), written, "the picture begins");
        WarpRoomPass.end();
        assertEquals(List.of(walls, crew), written, "before crew, glass and the player's hand");

        RenderPass.enterSecondary(new RenderTarget(false) { });
        WarpRoomPass.begin();
        WarpRoomPass.end();
        assertEquals(List.of(walls, crew), written, "a viewscreen's picture has no pass to light her walls");
    }
}
