package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.shield.ShieldClassification;
import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldInteriorPolicy;
import dev.voidcraft.model.shield.ShieldOutsidePolicy;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.lang.reflect.Proxy;
import java.util.Optional;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.bodies.properties.BodyTransform;

/**
 * Classification against a {@link ShipFrame} produced by {@link VsConversions#frameOf} from a
 * Valkyrien Skies {@code BodyTransform}. A dedicated-server projectile is Issue #25; this is the
 * live conversion the adapter will use when one exists.
 */
class VsShieldFrameClassificationTest {

    private static final double TOLERANCE = 1.0e-9;
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    @Test
    @DisplayName("VsConversions.frameOf classifies model +Z as FORWARD after a VS yaw")
    void liveConversionClassifiesForward() {
        Quaterniond yaw = new Quaterniond().fromAxisAngleRad(0, 1, 0, Math.PI / 2);
        Vector3d world = new Vector3d(1000, 70, 2000);
        Vector3d model = new Vector3d(8, 8, 8);
        Vector3d scale = new Vector3d(1, 1, 1);
        BodyTransform transform = (BodyTransform) Proxy.newProxyInstance(
                BodyTransform.class.getClassLoader(),
                new Class<?>[] {BodyTransform.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getPosition" -> world;
                    case "getPositionInModel" -> model;
                    case "getRotation" -> yaw;
                    case "getScaling" -> scale;
                    default -> throw new UnsupportedOperationException(
                            "frameOf must not call " + method.getName());
                });
        ShipHandle handle = new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL);
        ShipFrame frame = VsConversions.frameOf(handle, OVERWORLD, transform).orElseThrow();
        ShieldFieldGeometry geometry = new ShieldFieldGeometry(
                frame.modelAnchor(),
                new ModelVector(1, 1, 1),
                1.0e-9,
                8.0,
                ShieldInteriorPolicy.CLASSIFY_BY_INCOMING,
                ShieldOutsidePolicy.CLASSIFY,
                ShieldRegion.DEFAULT_TIE_ORDER);
        WorldPoint impact = frame.toWorld(frame.modelAnchor().plus(new ModelVector(0, 0, 1)));
        ShieldClassification hit = ShieldClassifier.classify(
                geometry, frame, impact, Optional.empty(), Optional.empty()).orElseThrow();
        assertEquals(ShieldRegion.FORWARD, hit.region());
        assertEquals(0.0, hit.localImpact().minus(frame.modelAnchor()).x(), TOLERANCE);
        assertEquals(0.0, hit.localImpact().minus(frame.modelAnchor()).y(), TOLERANCE);
        assertEquals(1.0, hit.localImpact().minus(frame.modelAnchor()).z(), TOLERANCE);
        assertEquals(1000.0, frame.worldAnchor().x(), TOLERANCE);
        assertEquals(8.0, frame.modelAnchor().x(), TOLERANCE);
    }
}
