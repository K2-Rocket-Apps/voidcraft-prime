package dev.voidcraft.domain.content.structure;

import dev.voidcraft.model.content.SpaceMaterial;
import java.util.Optional;

/**
 * A working station (see {@link StationDesign}): a hollow, sealed hub, ring, spokes and mast of hull plate,
 * with ribs at its corners, windows in the ring, lights, and a walkway along the ring's floor. It carries no
 * loot and nothing in it is damaged.
 */
public final class StationBlueprint implements StructureBlueprint {

    private final StationDesign design;

    /**
     * @param seed the object's seed, which picks the number and angle of the spokes
     * @param radius the radius, from 16 m (the least a station can be built in) to ContentType.MAX_RADIUS_METRES
     * @throws IllegalArgumentException when the radius is out of range
     */
    public StationBlueprint(long seed, long radius) {
        this.design = new StationDesign(seed, radius);
    }

    @Override
    public BlockBox bounds() {
        return design.bounds();
    }

    @Override
    public Optional<SpaceMaterial> materialAt(int dx, int dy, int dz) {
        if (!design.bounds().contains(dx, dy, dz)) {
            return Optional.empty();
        }
        int cell = design.classify(dx, dy, dz);
        if (cell == StationDesign.NONE) {
            return Optional.empty();
        }
        return StructureBlueprint.some(materialOf(StationDesign.piece(cell)));
    }

    /**
     * @param piece a {@link StationDesign} piece
     * @return the material it is built of
     */
    static SpaceMaterial materialOf(int piece) {
        return switch (piece) {
            case StationDesign.PLATE -> SpaceMaterial.HULL_PLATE;
            case StationDesign.RIB -> SpaceMaterial.HULL_RIB;
            case StationDesign.WINDOW -> SpaceMaterial.HULL_WINDOW;
            case StationDesign.LIGHT -> SpaceMaterial.HULL_LIGHT;
            case StationDesign.WALKWAY -> SpaceMaterial.WALKWAY;
            default -> throw new IllegalStateException("unknown station piece " + piece);
        };
    }
}
