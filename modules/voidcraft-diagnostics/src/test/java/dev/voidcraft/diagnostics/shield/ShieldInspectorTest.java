package dev.voidcraft.diagnostics.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldHitCause;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShieldInspectorTest {

    @Test
    @DisplayName("inspection is bounded to six region phrases and debug faces match those regions")
    void inspectAndDebug() {
        ComponentRegistry registry = new ComponentRegistry(ShieldEmitterTypes.catalog());
        ShieldSystem system = new ShieldSystem(registry);
        ShipKey ship = new ShipKey(1L);
        ShipHandle handle = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipFrame frame = new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN,
                new WorldPoint(10, 20, 30),
                Rotation.IDENTITY,
                1.0);
        system.install(new ShieldBankSnapshot(
                ship, 0L, ShieldFieldGeometry.unitBox(),
                ShieldBankSnapshot.charged(ship, 40).regions()));
        system.bindFrame(handle, 3L, frame);
        ShieldInspector inspector = new ShieldInspector(system);
        ShieldInspector.ShipInspection inspection = inspector.inspect(ship).orElseThrow();
        assertEquals(6, inspection.regionSummaries().size());
        assertTrue(inspection.regionSummaries().get(0).startsWith(ShieldRegion.FORWARD.name()));
        var debug = inspector.debugView(handle).orElseThrow();
        assertEquals(3L, debug.frameVersion());
        assertEquals(6, debug.faces().size());
        assertEquals(ShieldRegion.FORWARD, debug.faces().get(0).region());
        for (var face : debug.faces()) {
            assertEquals(
                    face.region(),
                    system.resolve(
                            handle, 3L, face.worldCentre(), Optional.empty(), Optional.empty(),
                            ShieldHitCause.FIXTURE, "debug")
                            .orElseThrow()
                            .classification()
                            .region());
        }
    }
}
