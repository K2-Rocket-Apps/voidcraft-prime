package dev.voidcraft.adapter.fabric.client.drone;

import dev.voidcraft.adapter.fabric.drone.RepairDroneIds;
import dev.voidcraft.adapter.fabric.drone.RepairDronePocBlockEntity;
import software.bernie.geckolib.model.DefaultedBlockGeoModel;

/**
 * The PoC stand's GeckoLib model (Issue #778): GeckoLib's defaulted block paths under
 * {@code assets/voidcraft/}, i.e. {@code geo/block/repair_drone_poc.geo.json},
 * {@code animations/block/repair_drone_poc.animation.json} and {@code textures/block/repair_drone_poc.png},
 * all exported from the Blockbench project.
 */
final class RepairDronePocModel extends DefaultedBlockGeoModel<RepairDronePocBlockEntity> {

    RepairDronePocModel() {
        super(RepairDroneIds.REPAIR_DRONE_POC);
    }
}
