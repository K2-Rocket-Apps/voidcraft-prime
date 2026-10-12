package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.math.Axis;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import net.minecraft.core.Direction;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** The monitor's luminous front and text-right vector follow all four model facings. */
class BridgeMonitorRendererOrientationTest {

    @Test
    void frontNormalFacesTheBlockFacingForEveryRotation() {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            Vector3f front = new Vector3f(0, 0, 1)
                    .rotate(Axis.YP.rotationDegrees(BridgeMonitorRenderer.yawFor(facing)));
            assertEquals(facing.getStepX(), front.x(), 0.0001, facing.toString());
            assertEquals(facing.getStepZ(), front.z(), 0.0001, facing.toString());
        }
    }

    @Test
    void staleHeartbeatCannotLeaveLiveNumbersOnTheGlass() {
        assertFalse(BridgeMonitorRenderer.fresh(false, 100, 100));
        assertTrue(BridgeMonitorRenderer.fresh(true, 100, 0));
        assertTrue(BridgeMonitorRenderer.fresh(true, 140, 0));
        assertFalse(BridgeMonitorRenderer.fresh(true, 141, 0));
        assertTrue(BridgeMonitorRenderer.fresh(true, 0, 40));
        assertFalse(BridgeMonitorRenderer.fresh(true, 0, 41));
    }

    @Test
    void publicReadoutDoesNotMisrepresentPipsCriticalAlertOrUnpoweredSignal() {
        assertEquals("4/4/4", BridgeMonitorRenderer.pips(444));
        assertEquals("CRITICAL", BridgeMonitorRenderer.alert(3));
        assertEquals(0, BridgeMonitorRenderer.signalBar(ViewscreenSignalState.UNPOWERED.ordinal()));
        assertEquals(1000, BridgeMonitorRenderer.signalBar(ViewscreenSignalState.LIVE.ordinal()));
    }
}
