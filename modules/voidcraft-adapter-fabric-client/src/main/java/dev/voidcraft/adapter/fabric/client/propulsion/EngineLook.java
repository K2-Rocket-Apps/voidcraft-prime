package dev.voidcraft.adapter.fabric.client.propulsion;

import dev.voidcraft.client.propulsion.ThrusterTrailHistory;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;

/**
 * The four sorts of engine, as they burn. An attitude thruster spits cold straight needles, a maneuvering engine
 * blasts short and wide, a main engine throws a long tight lance with shock diamonds in it, a lift engine a heavy
 * column that breaks on the ground. Which one it is, and how big, comes from the block. How each of them lives is its
 * {@link Act}.
 *
 * @param spread how much wider the jet gets towards its tip
 * @param cells how plain its shock diamonds are, {@code [0, 1]}
 * @param torn how ragged it is, {@code [0, 1]}
 * @param speed how fast the gas runs through the picture
 * @param radius the nozzle's radius, metres
 * @param length how long it is at full thrust, metres
 * @param act how it lights, burns and surges
 */
record EngineLook(float spread, float cells, float torn, float speed, float radius, float length, Act act) {

    /**
     * How a sort of engine lives (owner, 2027-01-01). None of them outlives its cut: that is instant for all.
     * {@code engine_fire.fsh} tells them apart by their order here.
     */
    enum Act {
        /** Cold gas: one small sharp puff after the other, with next to no light. */
        PUFF(0.02, 0.10, 1.0, 7.0, 0.35, 18),
        /** Hard blasts: a flash and a ring of pressure as it snaps on, then a hammering flame. */
        BLAST(0.025, 0.10, 1.0, 11.0, 1.0, 34),
        /** A beam that builds up: a needle first, then its full width, with long pulses running out along it. */
        BEAM(0.35, 0.30, 0.15, 1.9, 1.0, 110),
        /** A heavy steady push: thick rings rolling down it, and dust off the ground below. */
        COLUMN(0.16, 0.22, 0.4, 2.4, 1.0, 64);

        /** Seconds its thrust takes to climb, and to ease off while it burns on. */
        final double climb;
        final double ease;
        /** How much of its thrust it lights with, {@code [0, 1]}. */
        final double first;
        /** Beats a second. The shader has the same ones. */
        final double beats;
        /** How much of its light it throws on what is round it. */
        final double glow;
        /** How long the streak it leaves glows, in ticks. {@code engine_trail.fsh} has the same. */
        final int streak;

        Act(double climb, double ease, double first, double beats, double glow, int streak) {
            this.climb = climb;
            this.ease = ease;
            this.first = first;
            this.beats = beats;
            this.glow = glow;
            this.streak = streak;
        }

        /** How bright its light is at this moment beside its mean, in the rhythm of the flame. */
        double beat(double seconds, double seed) {
            double at = seconds * beats + seed;
            double wave = Math.sin(at * 2.0 * Math.PI);
            return switch (this) {
                case PUFF -> 1.0 + 0.45 * wave;
                case BLAST -> 1.25 - 0.5 * (at - Math.floor(at));
                case BEAM -> 1.0 + 0.16 * wave;
                case COLUMN -> 1.0 + 0.08 * wave;
            };
        }
    }

    /** How far below itself, in lengths of its flame, a {@link Act#COLUMN} still raises dust. The shader has it too. */
    static final float DUST_REACH = 1.8f;

    static final EngineLook THRUSTER = new EngineLook(0.95f, 0.25f, 0.8f, 26.0f, 0.22f, 3.4f, Act.PUFF);
    static final EngineLook MANEUVERING = new EngineLook(0.45f, 0.7f, 0.9f, 20.0f, 0.34f, 6.5f,
            Act.BLAST);
    static final EngineLook MAIN = new EngineLook(0.16f, 1.0f, 0.7f, 24.0f, 0.46f, 12.0f, Act.BEAM);
    static final EngineLook SWIVEL = new EngineLook(0.18f, 1.0f, 0.55f, 26.0f, 0.5f, 14.0f, Act.BEAM);
    static final EngineLook LIFT = new EngineLook(0.55f, 0.5f, 1.0f, 18.0f, 0.42f, 7.0f, Act.COLUMN);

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
                case "swivel_engine":
                    return SWIVEL;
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
        return new EngineLook(spread, cells, torn, speed, radius * (float) Math.sqrt(by), length * by, act);
    }

    /** How long the jet is at this thrust, metres. */
    float lengthAt(double thrust) {
        return (float) (length * (0.35 + 0.65 * Math.max(0.0, Math.min(1.0, thrust))));
    }

    /** How far into its flame it leaves its streak, in lengths of the flame: the gas is thrown out before it stays. */
    static final double STREAK_FROM = 0.35;

    /** What it leaves behind it at this thrust, in the colours it burns in. */
    ThrusterTrailHistory.Kind streak(ThrusterPlumeStyle.Palette palette, double thrust) {
        return new ThrusterTrailHistory.Kind(palette, act.ordinal(), radius, lengthAt(thrust), act.streak);
    }
}
