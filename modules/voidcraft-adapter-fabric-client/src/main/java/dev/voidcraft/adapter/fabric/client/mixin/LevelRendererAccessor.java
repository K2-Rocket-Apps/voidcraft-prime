package dev.voidcraft.adapter.fabric.client.mixin;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * The visibility state {@code LevelRenderer.setupRender} keeps between frames, which a secondary
 * pass must not leave pointing at its own camera.
 *
 * <p>Read and written only by {@code SecondaryPassVisibility} around the viewscreen's nested
 * {@code renderLevel}; see that class for what each field does to the main view when it leaks.
 */
@Mixin(LevelRenderer.class)
public interface LevelRendererAccessor {

    /**
     * ADR-0079: {@code setupRender} re-culls only when the camera's own angles step 2 degrees or it
     * moves 8 blocks. A held player's camera angles are their look in the ship's frame, so a ship
     * turning under a still mouse changes neither; the gravity view sets this when she has turned.
     */
    @Accessor("needsFrustumUpdate")
    AtomicBoolean voidcraft$needsFrustumUpdate();

    @Accessor("prevCamX")
    double voidcraft$prevCamX();

    @Accessor("prevCamX")
    void voidcraft$setPrevCamX(double value);

    @Accessor("prevCamY")
    double voidcraft$prevCamY();

    @Accessor("prevCamY")
    void voidcraft$setPrevCamY(double value);

    @Accessor("prevCamZ")
    double voidcraft$prevCamZ();

    @Accessor("prevCamZ")
    void voidcraft$setPrevCamZ(double value);

    @Accessor("prevCamRotX")
    double voidcraft$prevCamRotX();

    @Accessor("prevCamRotX")
    void voidcraft$setPrevCamRotX(double value);

    @Accessor("prevCamRotY")
    double voidcraft$prevCamRotY();

    @Accessor("prevCamRotY")
    void voidcraft$setPrevCamRotY(double value);

    @Accessor("needsFullRenderChunkUpdate")
    boolean voidcraft$needsFullRenderChunkUpdate();

    @Accessor("needsFullRenderChunkUpdate")
    void voidcraft$setNeedsFullRenderChunkUpdate(boolean value);

    @Accessor("nextFullUpdateMillis")
    AtomicLong voidcraft$nextFullUpdateMillis();

    @Accessor("xTransparentOld")
    double voidcraft$xTransparentOld();

    @Accessor("xTransparentOld")
    void voidcraft$setXTransparentOld(double value);

    @Accessor("yTransparentOld")
    double voidcraft$yTransparentOld();

    @Accessor("yTransparentOld")
    void voidcraft$setYTransparentOld(double value);

    @Accessor("zTransparentOld")
    double voidcraft$zTransparentOld();

    @Accessor("zTransparentOld")
    void voidcraft$setZTransparentOld(double value);

    @Accessor("cullingFrustum")
    Frustum voidcraft$cullingFrustum();

    @Accessor("cullingFrustum")
    void voidcraft$setCullingFrustum(Frustum value);

    @Accessor("recentlyCompiledChunks")
    BlockingQueue<ChunkRenderDispatcher.RenderChunk> voidcraft$recentlyCompiledChunks();

    @Accessor("chunkRenderDispatcher")
    ChunkRenderDispatcher voidcraft$chunkRenderDispatcher();
}
