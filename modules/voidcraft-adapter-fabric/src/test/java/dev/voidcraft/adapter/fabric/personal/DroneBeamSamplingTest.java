package dev.voidcraft.adapter.fabric.personal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.damage.BodyInterception;
import dev.voidcraft.model.damage.PersonnelCombatTuning;
import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class DroneBeamSamplingTest {

    @Test
    void emptySpaceAirframeStopsOnlyItsHealthShareAndCoverStopsTheRayBeforeIt() {
        Vec3 from = new Vec3(0, 1, 0);
        Vec3 to = new Vec3(0, 1, 40);
        AABB airframe = new AABB(-1, 0, 10, 1, 2, 12);
        var hit = FabricEntityImpact.bodyOnRay(41, airframe, from, to, 40,
                () -> PersonnelCombatTuning.energyFor(60)).orElseThrow();
        assertEquals(9.9 / 40, hit.body().entry(), 1e-9);
        var bodies = List.of(hit.body());
        assertEquals(50, BodyInterception.distribute(150, bodies, 1).remaining());
        assertEquals(150, BodyInterception.distribute(150, bodies, 0.20).remaining());
        assertTrue(FabricEntityImpact.bodyOnRay(41, airframe, from, to, 40, () -> 0).isEmpty());
        assertTrue(FabricEntityImpact.bodyOnRay(41, airframe.move(3, 0, 0), from, to, 40,
                () -> { throw new AssertionError("a missed airframe never enters the policy"); }).isEmpty());
    }
}
