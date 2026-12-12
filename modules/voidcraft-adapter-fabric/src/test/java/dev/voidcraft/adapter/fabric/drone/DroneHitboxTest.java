package dev.voidcraft.adapter.fabric.drone;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class DroneHitboxTest {

    @BeforeAll
    static void initializeMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void aRollingCarrierRotatesTheMeasuredCapitalEnvelopeAndItsHangingLegs() {
        var pivot = new Vec3(30, 10, -21);
        var dims = DroneAirframeBounds.of(ComponentGrade.CAPITAL, true);
        var box = RepairDroneEntity.hitbox(pivot, new Vec3(1, 0, 0), dims);
        assertEquals(30 - 1.69, box.minX, 1e-8);
        assertEquals(30 + 1.02, box.maxX, 1e-8);
        assertEquals(10 - 1.63, box.minY, 1e-8);
        assertEquals(-21 + 1.63, box.maxZ, 1e-8);
    }
}
