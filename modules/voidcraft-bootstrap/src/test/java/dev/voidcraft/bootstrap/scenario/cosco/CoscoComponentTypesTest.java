package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * What the sandbox promises her fitting from ({@link CoscoHull#componentCounts}) is what the production
 * discovery rules author: for every block of her palette the rule {@code VoidcraftBootstrap} registers
 * authors exactly the component type {@link CoscoBlocks#componentOf} names, or none where it names
 * none; and over her whole emitted hull, discovery authors exactly the counts she declares. A sandbox
 * that waited for a count discovery never reaches would stall rather than fail.
 */
class CoscoComponentTypesTest {

    @Test
    void everyPaletteBlockAuthorsTheComponentItsMappingNames() {
        ComponentDiscoveryCatalog catalog = CoscoComponents.discoveryCatalog();
        for (CoscoBlocks.Block block : CoscoBlocks.Block.values()) {
            Optional<ComponentTypeId> authored = catalog.find(block.id()).flatMap(entry -> entry.rule().discover(
                    new BlockSample(new BlockCell(0, 0, 0), block.id(), true, Optional.of(BlockFacing.NORTH))))
                    .map(component -> component.typeId());
            assertEquals(authored, CoscoBlocks.componentOf(block), block + " (" + block.id() + ")");
        }
    }

    @Test
    void discoveryAuthorsExactlyTheComponentsSheDeclares() {
        CoscoRaster raster = CoscoRaster.of(CoscoSpec.LENGTH);
        Map<ComponentTypeId, Long> authored = CoscoComponents.discover(raster).stream()
                .collect(Collectors.groupingBy(found -> found.component().typeId(), Collectors.counting()));
        assertEquals(raster.hull.componentCounts(), authored);
    }
}
