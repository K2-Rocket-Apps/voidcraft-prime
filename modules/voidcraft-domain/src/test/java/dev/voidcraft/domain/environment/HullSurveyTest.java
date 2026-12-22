package dev.voidcraft.domain.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialId;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ENV-F7: the outer hull's material, from the existing catalog, sets what the hull stops. */
class HullSurveyTest {

    private static final BlockTypeId ARMOR = new BlockTypeId("voidcraft", "capital_armor");
    private static final BlockTypeId PLATE = new BlockTypeId("minecraft", "iron_block");
    private static final BlockRegion HULL = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(8, 8, 8));

    @Test
    @DisplayName("armour on the outside stops more radiation than plain plate, and the walk is bounded")
    void armourStopsMore() {
        MaterialCatalog catalog = new MaterialCatalog();
        catalog.register(ARMOR, new MaterialProfile(
                new MaterialId("voidcraft", "capital_armor"), 96, 24, 64, BlockTypeId.AIR));
        assertEquals(OptionalInt.of(400), HullSurvey.attenuation(HULL, cell -> Optional.of(PLATE), catalog, 400));
        assertEquals(OptionalInt.of(720), HullSurvey.attenuation(HULL, cell -> Optional.of(ARMOR), catalog, 400));
        // Half the faces armoured: the mean of the rays.
        int mixed = HullSurvey.attenuation(HULL, cell -> Optional.of(cell.x() == 0 || cell.y() == 0 || cell.z() == 0
                ? ARMOR : PLATE), catalog, 400).orElseThrow();
        assertTrue(mixed > 400 && mixed < 720, "mixed " + mixed);
        assertEquals(OptionalInt.empty(), HullSurvey.attenuation(HULL, cell -> Optional.empty(), catalog, 400));
        assertEquals(OptionalInt.of(950), HullSurvey.attenuation(HULL, cell -> Optional.of(ARMOR), catalog, 950),
                "armour never stops less than the configured hull");

        AtomicInteger reads = new AtomicInteger();
        BlockRegion huge = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(999, 999, 999));
        HullSurvey.attenuation(huge, cell -> {
            reads.incrementAndGet();
            return Optional.empty();
        }, catalog, 400);
        assertTrue(reads.get() <= HullSurvey.MAX_READS, "reads " + reads.get());
    }
}
