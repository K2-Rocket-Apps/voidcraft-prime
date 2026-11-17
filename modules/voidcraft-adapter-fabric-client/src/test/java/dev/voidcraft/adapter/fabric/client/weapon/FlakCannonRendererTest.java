package dev.voidcraft.adapter.fabric.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import dev.voidcraft.client.weapon.FlakTurretLod;
import dev.voidcraft.model.component.ComponentGrade;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import org.junit.jupiter.api.Test;

class FlakCannonRendererTest {

    @Test
    void capitalBarrageKeepsSolidGlowAndMuzzleVerticesInTheirLayers() {
        VanillaRegistries.bootstrap();
        var mount = new FlakTurretClientState.Mount(3, ComponentGrade.CAPITAL);
        var pose = new FlakTurretClientState.Pose(0, 30, new double[] {1, 2, 1}, new double[] {1, 1, 1}, 0.5,
                1, true, new double[] {1, 1, 1});
        var buffers = new HeadlessBuffers();
        var poses = new PoseStack();
        try (SpriteContents contents = MissingTextureAtlasSprite.create()) {
            var sprite = new TestSprite(contents);
            FlakCannonRenderer.draw(mount, pose, poses, buffers, 0xF000F0, 0, FlakTurretLod.NEAR, id -> sprite);
            buffers.endLastBatch();
        }

        assertTrue(poses.clear(), "the renderer restores the caller's pose stack");
        assertEquals(240, buffers.vertices(RenderType.entityCutout(InventoryMenu.BLOCK_ATLAS)),
                "housing, two cheeks, mantlet and two parts per barrel");
        assertEquals(144, buffers.vertices(RenderType.lightning()), "three charge strips and three heated barrels");
        RenderType flash = RenderType.eyes(new ResourceLocation("voidcraft", "textures/effect/flak_fx_add.png"));
        RenderType smoke = RenderType.entityTranslucent(
                new ResourceLocation("voidcraft", "textures/effect/flak_fx.png"));
        assertEquals(384, buffers.vertices(flash), "muzzle flash from all three barrels");
        assertEquals(72, buffers.vertices(smoke), "muzzle smoke from all three barrels");
    }

    private static final class TestSprite extends TextureAtlasSprite {
        TestSprite(SpriteContents contents) {
            super(InventoryMenu.BLOCK_ATLAS, contents, 16, 16, 0, 0);
        }
    }

    /** Uses Minecraft's shared builder and format switching, and collects vertices before the OpenGL upload. */
    private static final class HeadlessBuffers extends MultiBufferSource.BufferSource {
        private final Map<RenderType, Integer> vertices = new HashMap<>();

        HeadlessBuffers() {
            super(new BufferBuilder(1024), Map.of());
        }

        @Override
        public void endBatch(RenderType type) {
            if (lastState.filter(type::equals).isPresent() && startedBuffers.remove(builder)) {
                BufferBuilder.RenderedBuffer rendered = builder.end();
                vertices.merge(type, rendered.drawState().vertexCount(), Integer::sum);
                rendered.release();
                lastState = Optional.empty();
            }
        }

        int vertices(RenderType type) {
            return vertices.getOrDefault(type, 0);
        }
    }
}
