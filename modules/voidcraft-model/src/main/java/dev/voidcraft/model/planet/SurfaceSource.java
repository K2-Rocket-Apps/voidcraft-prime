package dev.voidcraft.model.planet;

import java.util.Objects;
import java.util.Optional;

/**
 * A generated surface world's columns (ADR-0176 D4), as the chunk generator reads them. The domain's
 * {@code PlanetTerrain} implements it; the composition root hands one to the generator, so the platform adapter never
 * reaches the domain or the terrain files itself.
 */
public interface SurfaceSource {

    /**
     * One column: its chart, the top solid block's Y, its material class and the real height under it.
     *
     * @param face the face chart the column is on
     * @param s chart u over R, in [-1, 1]
     * @param t chart v over R, in [-1, 1]
     * @param surfaceY the top solid block's world Y
     * @param material the material class
     * @param realMetres the real height the terrain data gives, before procedural detail
     */
    record Column(CubeFace face, double s, double t, int surfaceY, int material, double realMetres) {
        public Column {
            Objects.requireNonNull(face, "face");
        }
    }

    /** @return the column at a block position, or empty in a gutter or outside the atlas */
    Optional<Column> column(int x, int z);

    /** @return where this surface's terrain came from, for logs and the debug screen */
    String describe();
}
