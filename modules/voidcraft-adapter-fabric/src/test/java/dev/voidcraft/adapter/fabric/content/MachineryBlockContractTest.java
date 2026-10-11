package dev.voidcraft.adapter.fabric.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import dev.voidcraft.adapter.fabric.launcher.LauncherMountBlock;
import dev.voidcraft.adapter.fabric.pointdefense.PointDefenseMountBlock;
import dev.voidcraft.adapter.fabric.propulsion.ThrusterBlock;
import dev.voidcraft.adapter.fabric.sensor.SensorArrayBlock;
import dev.voidcraft.adapter.fabric.weapon.WeaponMountBlock;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.List;

/** Metadata-only: vanilla block constructors require a real Fabric launch. */
class MachineryBlockContractTest {

    @Test
    void everyDirectionalFamilyInheritsTheSamePresentationContract() {
        for (Class<?> type : new Class<?>[] {ThrusterBlock.class, WeaponMountBlock.class,
                LauncherMountBlock.class, PointDefenseMountBlock.class, SensorArrayBlock.class}) {
            assertEquals("MachineryBlock", type.getSuperclass().getSimpleName(), type.getName());
            assertFalse(Arrays.stream(type.getDeclaredMethods()).anyMatch(method ->
                    List.of("getShape", "getCollisionShape", "getInteractionShape").contains(method.getName())),
                    "a presentation change must not replace the physical full-cell shapes");
        }
    }

    @Test
    void serializedConditionValuesMatchTheSharedAssetVariants() {
        assertEquals(List.of("offline", "active", "damaged"),
                Arrays.stream(MachineryConditionProperty.Value.values())
                        .map(MachineryConditionProperty.Value::getSerializedName).toList());
        assertEquals("condition", MachineryConditionProperty.CONDITION.getName());
        for (var condition : MachineryConditionProperty.Value.values()) {
            assertEquals(condition.getSerializedName(), MachineryConditionProperty.CONDITION.getName(condition),
                    "client harnesses must read the serialized property value rather than Enum.toString()");
        }
        assertEquals(MachineryConditionProperty.Value.OFFLINE,
                MachineryConditionProperty.Value.of(dev.voidcraft.model.presentation.MachineryCondition.OFFLINE));
    }
}
