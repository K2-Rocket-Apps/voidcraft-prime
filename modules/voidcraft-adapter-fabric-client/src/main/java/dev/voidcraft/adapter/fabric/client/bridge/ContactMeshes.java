package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.sensor.HullSilhouetteClientState;
import dev.voidcraft.client.tactical.holo.BoxMesh;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The blocky hulls of the contacts whose exterior shell the server disclosed (ADR-0134), as the Tactical holo console
 * draws them: one mesh for the holotank's miniature and one for the Target page, built once for each shell.
 *
 * <p>A mesh is made of the disclosed shell and nothing else. A decoy's shell is its launcher's (ADR-0134), so its mesh
 * is too: nothing here can tell them apart.
 */
final class ContactMeshes {

    /** The most cells a miniature keeps along its longest side. */
    static final int MINIATURE = 12;

    private record Pair(HullSilhouetteProjection shell, BoxMesh miniature, BoxMesh whole) {
    }

    private static final Map<Long, Pair> MESHES = new LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Pair> eldest) {
            return size() > HullSilhouetteClientState.CAPACITY;
        }
    };

    /** The class glyph: what stands for a contact whose shape is not resolved. */
    static final BoxMesh GLYPH = BoxMesh.ofBoxes(new double[][] {{0, 0, 0, 0.7, 0.7, 0.7},
        {0, 0, 0.55, 0.3, 0.3, 0.5}});

    private ContactMeshes() {
    }

    /**
     * @param shell a disclosed shell
     * @param whole the Target page's full mesh, or the holotank's miniature
     * @return its mesh
     */
    static BoxMesh of(HullSilhouetteClientState.Shell shell, boolean whole) {
        HullSilhouetteProjection grid = shell.silhouette();
        long token = grid.contact().value();
        Pair pair = MESHES.get(token);
        if (pair == null || pair.shell() != grid) {
            pair = new Pair(grid,
                    BoxMesh.ofGrid(grid.sizeX(), grid.sizeY(), grid.sizeZ(), grid::occupied, MINIATURE),
                    BoxMesh.ofGrid(grid.sizeX(), grid.sizeY(), grid.sizeZ(), grid::occupied,
                            HullSilhouetteProjection.MAX_RESOLUTION));
            MESHES.put(token, pair);
        }
        return whole ? pair.whole() : pair.miniature();
    }
}
