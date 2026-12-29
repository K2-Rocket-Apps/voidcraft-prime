package dev.voidcraft.adapter.fabric.client.propulsion;

import dev.voidcraft.model.propulsion.ActuatorClass;

/**
 * The four sorts of engine, as they burn. An attitude thruster spits cold straight needles, a maneuvering engine
 * blasts short and wide, a main engine throws a long tight lance with shock diamonds in it, a lift engine a heavy
 * column that breaks on the ground. Which one it is, and how big, comes from the block.
 *
 * @param spread how much wider the jet gets towards its tip
 * @param cells how plain its shock diamonds are, {@code [0, 1]}
 * @param torn how ragged it is, {@code [0, 1]}
 * @param speed how fast the gas runs through the picture
 * @param radius the nozzle's radius, metres
 * @param length how long it is at full thrust, metres
 */
record EngineLook(float spread, float cells, float torn, float speed, float radius, float length) {

    static final EngineLook THRUSTER = new EngineLook(0.95f, 0.25f, 0.8f, 26.0f, 0.22f, 3.4f);
    static final EngineLook MANEUVERING = new EngineLook(0.45f, 0.7f, 0.9f, 20.0f, 0.34f, 6.5f);
    static final EngineLook MAIN = new EngineLook(0.16f, 1.0f, 0.7f, 24.0f, 0.46f, 12.0f);
    static final EngineLook LIFT = new EngineLook(0.55f, 0.5f, 1.0f, 18.0f, 0.42f, 7.0f);

    /** The look of the engine in a block, or of its class while the block is not known. */
    static EngineLook of(String namespace, String path, ActuatorClass type) {
        if ("voidcraft".equals(namespace) && path != null) {
            String name = path.replaceFirst("_(light|capital|supercapital|strategic)$", "");
            float scale = path.endsWith("_light") ? 0.8f : path.endsWith("_supercapital") ? 1.7f
                    : path.endsWith("_capital") ? 1.3f : path.endsWith("_strategic") ? 2.2f : 1.0f;
            switch (name) {
                case "thruster":
                    return THRUSTER.scaled(scale);
                case "maneuvering_engine":
                    return MANEUVERING.scaled(scale);
                case "main_engine":
                    return MAIN.scaled(scale);
                case "lift_engine":
                    return LIFT.scaled(scale);
                default:
                    break;
            }
        }
        return type == ActuatorClass.MAIN_ENGINE ? MAIN : THRUSTER;
    }

    /** The nozzle stays within its block; the fire grows with the class. */
    private EngineLook scaled(float by) {
        return new EngineLook(spread, cells, torn, speed, radius * (float) Math.sqrt(by), length * by);
    }

    /** How long the jet is at this thrust, metres. */
    float lengthAt(double thrust) {
        return (float) (length * (0.35 + 0.65 * Math.max(0.0, Math.min(1.0, thrust))));
    }
}
