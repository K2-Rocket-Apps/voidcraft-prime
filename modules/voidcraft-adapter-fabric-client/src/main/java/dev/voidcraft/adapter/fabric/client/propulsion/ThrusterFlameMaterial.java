package dev.voidcraft.adapter.fabric.client.propulsion;

import dev.voidcraft.adapter.vs.client.propulsion.ThrusterPlumeGeometry;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import java.util.Comparator;
import java.util.List;
import org.joml.Vector3dc;

/** Pure blending and color policy: saturated flame body, small emitted-light core. */
final class ThrusterFlameMaterial {
    private ThrusterFlameMaterial() {
    }

    static List<ThrusterPlumeGeometry.Quad> sortedBody(
            List<ThrusterPlumeGeometry.Quad> quads, Vector3dc viewDirection) {
        return quads.stream().filter(q -> !additive(q.layer()))
                .sorted(Comparator.comparingDouble(
                        (ThrusterPlumeGeometry.Quad q) -> depth(q, viewDirection)).reversed())
                .toList();
    }

    private static double depth(ThrusterPlumeGeometry.Quad quad, Vector3dc viewDirection) {
        return (quad.a().dot(viewDirection) + quad.b().dot(viewDirection)
                + quad.c().dot(viewDirection) + quad.d().dot(viewDirection)) * 0.25;
    }

    static boolean additive(ThrusterPlumeGeometry.Layer layer) {
        return switch (layer) {
            case CORE, NOZZLE, SHOCK, TRAIL_CORE -> true;
            default -> false;
        };
    }

    static int color(ThrusterPlumeGeometry.Quad quad) {
        var palette = quad.palette();
        // Fault tones stay distinct even when the healthy nozzle already has an orange palette.
        return switch (quad.layer()) {
            case CORE, SHOCK -> quad.impaired() ? 0xFFFFB482 : palette.coreColorArgb();
            case NOZZLE -> quad.impaired() ? 0xFFFF8D57 : palette.flareColorArgb();
            case GLOW, AGGREGATE -> quad.impaired() ? 0xFFED4935 : palette.bodyColorArgb();
            case HALO -> quad.impaired() ? 0xFFA82E31 : palette.fringeColorArgb();
            case TRAIL_CORE -> 0xFFEAF3FF;
            case TRAIL_GLOW -> 0xFFDCE8F2;
        };
    }

    static double alpha(ThrusterPlumeGeometry.Quad quad) {
        double weight = switch (quad.layer()) {
            case GLOW -> 0.95;
            case HALO -> 0.70;
            case CORE -> 0.48;
            case SHOCK -> 0.70;
            case NOZZLE -> 0.55;
            case AGGREGATE -> 0.50;
            case TRAIL_CORE -> 0.60;
            case TRAIL_GLOW -> 0.60;
        };
        return quad.intensity() * weight;
    }

    static ThrusterPlumeStyle.Palette palette(String namespace, String path, ActuatorClass type) {
        if ("voidcraft".equals(namespace) && path != null) {
            if (path.equals("lift_engine") || path.startsWith("lift_engine_")) {
                return ThrusterPlumeStyle.Palette.MINT;
            }
            if (path.equals("maneuvering_engine") || path.startsWith("maneuvering_engine_")) {
                return ThrusterPlumeStyle.Palette.ORANGE;
            }
            if (path.equals("main_engine") || path.startsWith("main_engine_")) {
                return ThrusterPlumeStyle.Palette.PURPLE;
            }
            if (path.equals("thruster") || path.startsWith("thruster_")) {
                return ThrusterPlumeStyle.Palette.CYAN;
            }
        }
        return ThrusterPlumeStyle.defaultPalette(type);
    }
}
