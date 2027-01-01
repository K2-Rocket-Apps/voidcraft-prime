package dev.voidcraft.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.persistence.hull.ShipPackage;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class ShipStoreCoverageTest {

    @Test
    void everyPerShipStoreHasItsOwnPackagePart() {
        var stores = new HashSet<>(VoidcraftBootstrap.PER_SHIP_STORES);
        stores.addAll(List.of("ownership", "hull-fields", "automation", "drone-fleets"));
        assertEquals(stores, Set.copyOf(ShipPackage.STORES));
        assertEquals(stores.size(), ShipPackage.STORES.size());
        for (String name : stores) {
            assertEquals(new ShipPackage.Format(1, true), ShipPackage.FORMATS.get("voidcraft/" + name));
        }
    }
}
