package dev.voidcraft.adapter.fabric.client.appearance;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What one chunk-mesh region needs to know about restyled cells, taken on the main thread when the region is made
 * and read by the mesher's worker thread.
 *
 * <p>A region is a 3 by 3 block of chunk columns around the section being built; the window holds those nine
 * columns' views, so a lookup is an array read. A region made while this client knows of no restyled cell and shows
 * no preview gets no window at all, and the mesher pays one null check per block.
 */
public final class RegionWindow {

    private static final int SPAN = 3;

    private final int minChunkX;
    private final int minChunkZ;
    private final ClientAppearances.ChunkView[] views;
    private final ClientAppearances.Preview preview;

    private RegionWindow(int minChunkX, int minChunkZ, ClientAppearances.ChunkView[] views,
            ClientAppearances.Preview preview) {
        this.minChunkX = minChunkX;
        this.minChunkZ = minChunkZ;
        this.views = views;
        this.preview = preview;
    }

    /**
     * @param minChunkX the region's lowest chunk x
     * @param minChunkZ the region's lowest chunk z
     * @return the window, or null when nothing in or near the region is restyled or previewed
     */
    public static RegionWindow capture(int minChunkX, int minChunkZ) {
        if (!ClientAppearances.anything()) {
            return null;
        }
        ClientAppearances.ChunkView[] views = new ClientAppearances.ChunkView[SPAN * SPAN];
        boolean any = false;
        for (int dx = 0; dx < SPAN; dx++) {
            for (int dz = 0; dz < SPAN; dz++) {
                ClientAppearances.ChunkView view = ClientAppearances.view(minChunkX + dx, minChunkZ + dz);
                views[dx * SPAN + dz] = view;
                any |= view != null;
            }
        }
        ClientAppearances.Preview preview = ClientAppearances.preview();
        if (!any && preview == null) {
            return null;
        }
        return new RegionWindow(minChunkX, minChunkZ, views, preview);
    }

    /**
     * @param pos a cell in the region
     * @param real the block it holds
     * @return what to draw there
     */
    public BlockState drawn(BlockPos pos, BlockState real) {
        ClientAppearances.ChunkView view = viewAt(pos);
        if (view == null && preview == null) {
            return real;
        }
        return ClientAppearances.drawn(pos, real, view, preview);
    }

    /**
     * @param pos a cell in the region
     * @return whether it is restyled or previewed, so the mesher must not take its block entity from the drawn
     *     state
     */
    public boolean restyled(BlockPos pos) {
        if (preview != null && preview.cells().containsKey(pos.asLong())) {
            return true;
        }
        ClientAppearances.ChunkView view = viewAt(pos);
        return view != null && view.get(dev.voidcraft.model.appearance.ChunkCellKey.of(pos.getX(), pos.getY(),
                pos.getZ())) != null;
    }

    private ClientAppearances.ChunkView viewAt(BlockPos pos) {
        int chunkX = SectionPos.blockToSectionCoord(pos.getX());
        int chunkZ = SectionPos.blockToSectionCoord(pos.getZ());
        int ix = chunkX - minChunkX;
        int iz = chunkZ - minChunkZ;
        if (ix >= 0 && ix < SPAN && iz >= 0 && iz < SPAN) {
            return views[ix * SPAN + iz];
        }
        return ClientAppearances.view(chunkX, chunkZ);
    }
}
