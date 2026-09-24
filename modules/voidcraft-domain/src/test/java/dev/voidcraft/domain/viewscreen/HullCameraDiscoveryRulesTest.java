package dev.voidcraft.domain.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The hull-camera block must author one real, damageable component. */
class HullCameraDiscoveryRulesTest {

    @Test
    @DisplayName("the placed hull camera authors a power-invalidating physical camera")
    void cameraBlockAuthorsCameraComponent() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        HullCameraDiscoveryRules.registerInto(catalog);

        ComponentDiscoveryCatalog.Entry entry = catalog.find(HullCameraTypes.HULL_CAMERA_BLOCK)
                .orElseThrow();
        var camera = entry.rule().discover(new BlockSample(
                new BlockCell(4, 5, 6), HullCameraTypes.HULL_CAMERA_BLOCK, true)).orElseThrow();

        assertEquals(HullCameraTypes.HULL_CAMERA, entry.componentType());
        assertEquals(HullCameraTypes.HULL_CAMERA, camera.typeId());
        assertEquals(new BlockCell(4, 5, 6), camera.placement().cell());
        assertEquals(new ModelVector(0, 0, -1), camera.placement().forward());
        assertEquals(new dev.voidcraft.model.component.ComponentHealth(100, 100), camera.health());
        assertEquals(ComponentOperatingState.OPERATIONAL, camera.operatingState());
        assertTrue(entry.topics().contains(InvalidationTopic.POWER_TOPOLOGY));
    }
}
