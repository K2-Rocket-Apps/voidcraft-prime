package dev.voidcraft.model.weapon;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.OpenCells;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialId;
import dev.voidcraft.model.damage.MaterialProfile;

/**
 * Model-side copy of the domain {@code ProductionMaterialCatalog} rows the Nullstar terrain tests
 * price against (soil, masonry, hull plate, slag, capital armour). The model module cannot depend
 * on the domain; keep these numbers in step with it.
 */
final class ProductionMaterialCatalogFixture {
    private ProductionMaterialCatalogFixture() {}

    static MaterialCatalog create() {
        MaterialCatalog c = new MaterialCatalog();
        MaterialProfile soil = inert("soil", 1, 2, 0); // cost 2
        for (String p : new String[] {"dirt", "grass_block", "sand", "gravel"}) {
            c.register(new BlockTypeId("minecraft", p), soil);
        }
        MaterialProfile masonry = inert("masonry", 5, 2, 2); // cost 12
        for (String p : new String[] {"stone", "cobblestone", "deepslate"}) {
            c.register(new BlockTypeId("minecraft", p), masonry);
        }
        BlockTypeId slag = new BlockTypeId("voidcraft", "slag");
        c.register(slag, inert("slag", 2, 3, 4));
        c.register(new BlockTypeId("voidcraft", "hull_plate"), inert("hull_plate", 12, 5, 12)); // 72
        c.register(new BlockTypeId("voidcraft", "capital_armor"),
                new MaterialProfile(new MaterialId("voidcraft", "capital_armor"), 96, 24, 64, slag)); // 2368
        c.registerPassThrough(new BlockTypeId("voidcraft", "breach_field"));
        OpenCells.FILLINGS.forEach(c::registerPassThrough);
        return c;
    }

    private static MaterialProfile inert(String name, int integrity, int toughness, int armor) {
        return new MaterialProfile(new MaterialId("voidcraft", name), integrity, toughness, armor, BlockTypeId.AIR);
    }
}
