package dev.voidcraft.adapter.fabric.client.propulsion;

import dev.voidcraft.client.propulsion.ThrusterPlumeGeometry;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import java.util.Comparator;
import java.util.List;
import org.joml.Vector3dc;

/** Pure blending and color policy: saturated flame body, small emitted-light core. */
final class ThrusterFlameMaterial {

    /**
     * How far the mouths of the supercapital and strategic nozzles stand out of their blocks, in sixteenths of a
     * block. They come from the models {@code scripts/render-five-class-machines.py} draws, and
     * {@code scripts/test_five_class_machines.py} measures those models against these numbers.
     */
    private static final int THRUSTER_SUPERCAPITAL_REACH_PIXELS = 3;
    private static final int THRUSTER_STRATEGIC_REACH_PIXELS = 6;
    private static final int MAIN_ENGINE_SUPERCAPITAL_REACH_PIXELS = 4;
    private static final int MAIN_ENGINE_STRATEGIC_REACH_PIXELS = 6;
    private static final int LIFT_ENGINE_SUPERCAPITAL_REACH_PIXELS = 4;
    private static final int LIFT_ENGINE_STRATEGIC_REACH_PIXELS = 5;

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
            case TRAIL_CORE -> quad.impaired() ? 0xFFFFB482 : palette.coreColorArgb();
            case TRAIL_GLOW -> quad.impaired() ? 0xFFED4935 : palette.bodyColorArgb();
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
            if (path.equals("swivel_engine") || path.equals("thruster") || path.startsWith("thruster_")) {
                return ThrusterPlumeStyle.Palette.CYAN;
            }
        }
        return ThrusterPlumeStyle.defaultPalette(type);
    }

    /** How far a nozzle's mouth is from its block's centre, in metres: the block's own face unless it stands out. */
    static double nozzleOffsetMetres(String namespace, String path) {
        if (!"voidcraft".equals(namespace) || path == null) {
            return ThrusterPlumeStyle.NOZZLE_OFFSET_METRES;
        }
        if (path.equals("swivel_engine")) {
            return SwivelEngineRenderer.MOUTH;
        }
        int reach = switch (path) {
            case "thruster_supercapital" -> THRUSTER_SUPERCAPITAL_REACH_PIXELS;
            case "thruster_strategic" -> THRUSTER_STRATEGIC_REACH_PIXELS;
            case "main_engine_supercapital" -> MAIN_ENGINE_SUPERCAPITAL_REACH_PIXELS;
            case "main_engine_strategic" -> MAIN_ENGINE_STRATEGIC_REACH_PIXELS;
            case "lift_engine_supercapital" -> LIFT_ENGINE_SUPERCAPITAL_REACH_PIXELS;
            case "lift_engine_strategic" -> LIFT_ENGINE_STRATEGIC_REACH_PIXELS;
            default -> 0;
        };
        return ThrusterPlumeStyle.NOZZLE_OFFSET_METRES + reach / 16.0;
    }
}
