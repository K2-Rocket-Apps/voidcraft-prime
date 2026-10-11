package dev.voidcraft.domain.content.structure;

import dev.voidcraft.model.content.LootStack;
import dev.voidcraft.model.content.SpaceMaterial;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What a block-built object is made of (ADR-0109 D7): a pure, deterministic function from a cell's offset
 * from the object's centre block to the material there, or nothing.
 *
 * <p>A blueprint never reads the world and never changes after it is built. It is a function of the
 * object's class, key, seed and radius alone, so a restart, a second server and a resumed realization all
 * agree on every block, and a verification pass can compare the world to it. It is expressed cell by cell
 * rather than as a list so that an object of a hundred metres is not held in memory: the placer asks for
 * the cells of one 16-cube section at a time.
 *
 * <p>Implementations use integer arithmetic and {@link StrictMath} only, never {@link Math}'s trigonometry,
 * so a cell is the same block on every JVM.
 */
public interface StructureBlueprint {

    /**
     * @return the box that holds every cell this blueprint places, inside {@code [-radius, radius]} on
     *     every axis
     */
    BlockBox bounds();

    /**
     * @param dx the cell's {@code x} offset from the object's centre block
     * @param dy the cell's {@code y} offset
     * @param dz the cell's {@code z} offset
     * @return the material to place there, or empty when the blueprint leaves the cell alone
     */
    Optional<SpaceMaterial> materialAt(int dx, int dy, int dz);

    /**
     * @param dx the cell's {@code x} offset
     * @param dy the cell's {@code y} offset
     * @param dz the cell's {@code z} offset
     * @return what a chest at this cell holds; empty for any cell that is not a loot chest
     */
    default Optional<List<LootStack>> lootAt(int dx, int dy, int dz) {
        return Optional.empty();
    }

    /**
     * A shared {@code Optional} for a material, so that a cell costs no allocation.
     *
     * @param material the material
     * @return {@code Optional.of(material)}, the same instance every time
     */
    static Optional<SpaceMaterial> some(SpaceMaterial material) {
        return Interned.OPTIONALS.get(material);
    }

    /** Holder so the table is built once, when first asked for. */
    final class Interned {

        private static final Map<SpaceMaterial, Optional<SpaceMaterial>> OPTIONALS = new EnumMap<>(SpaceMaterial.class);

        static {
            for (SpaceMaterial material : SpaceMaterial.values()) {
                OPTIONALS.put(material, Optional.of(material));
            }
        }

        private Interned() {
        }
    }
}
