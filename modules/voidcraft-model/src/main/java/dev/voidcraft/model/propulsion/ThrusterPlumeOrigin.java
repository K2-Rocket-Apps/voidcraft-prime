package dev.voidcraft.model.propulsion;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;

/** Named boundary between raw ship-model coordinates and bounded publication-relative plume points. */
public final class ThrusterPlumeOrigin {

    public static final ModelPoint ZERO = new ModelPoint(0, 0, 0);
    /** Minecraft's coordinate bound, including Valkyrien Skies' shipyard placement region. */
    public static final double MAX_ANCHOR_METRES = 30_000_000;

    private ThrusterPlumeOrigin() {
    }

    public static boolean validAnchor(ModelPoint anchor) {
        Objects.requireNonNull(anchor, "anchor");
        return Math.abs(anchor.x()) <= MAX_ANCHOR_METRES
                && Math.abs(anchor.y()) <= ActuatorPlumeSample.MAX_POSITION_METRES
                && Math.abs(anchor.z()) <= MAX_ANCHOR_METRES;
    }

    /** Raw shipyard anchors have their own bound; sample quantization cannot be applied to them. */
    public static ModelPoint snapAnchor(ModelPoint anchor) {
        if (!validAnchor(anchor)) {
            throw new IllegalArgumentException("plume model anchor exceeds the shipyard coordinate bound");
        }
        double step = ActuatorPlumeSample.POSITION_STEP_METRES;
        return new ModelPoint(Math.round(anchor.x() / step) * step,
                Math.round(anchor.y() / step) * step, Math.round(anchor.z() / step) * step);
    }

    public static ModelPoint relative(ModelPoint rawPoint, ModelPoint anchor) {
        ModelVector offset = rawPoint.minus(anchor);
        return new ModelPoint(offset.x(), offset.y(), offset.z());
    }

    public static ModelPoint absolute(ModelPoint relativePoint, ModelPoint anchor) {
        return anchor.plus(new ModelVector(relativePoint.x(), relativePoint.y(), relativePoint.z()));
    }
}
