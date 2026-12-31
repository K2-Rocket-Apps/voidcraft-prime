package dev.voidcraft.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Optional;

/**
 * What the block registration tests check now that the server's component types and discovery rules are one list,
 * {@link ProductionComponents} (c93293e5d). They used to look for each family's {@code registerInto} call in the
 * composition root's source; that call moved into the list, so they now ask the list the server actually composes
 * from, and check once that the composition root composes from it.
 */
public final class ProductionWiring {

    private ProductionWiring() {
    }

    /**
     * The composition root takes both of its catalogs from the one list, so what the list holds is what a game holds.
     *
     * @param compositionRootSource {@code VoidcraftBootstrap.java}'s source
     */
    public static void assertTheRootComposesFromTheOneList(String compositionRootSource) {
        assertTrue(compositionRootSource.contains("ComponentTypeCatalog componentTypes = ProductionComponents.types()"),
                "without this the server's component types are not the list these tests read");
        assertTrue(compositionRootSource.contains(
                "ComponentDiscoveryCatalog discoveryCatalog = ProductionComponents.discovery()"),
                "without this the server's discovery rules are not the list these tests read");
    }

    /**
     * @param type a component type the server must register
     * @param why what a game loses without it
     */
    public static void assertRegistered(ComponentTypeId type, String why) {
        assertTrue(ProductionComponents.types().contains(type), why);
    }

    /**
     * @param block a placed block the server must discover
     * @param type the component it must author
     * @param why what a game loses without it
     */
    public static void assertDiscovered(BlockTypeId block, ComponentTypeId type, String why) {
        assertEquals(Optional.of(type), ProductionComponents.discovery().find(block)
                .map(ComponentDiscoveryCatalog.Entry::componentType), why);
    }
}
