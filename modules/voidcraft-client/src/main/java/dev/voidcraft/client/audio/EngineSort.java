package dev.voidcraft.client.audio;

import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.propulsion.ActuatorClass;
import java.util.Objects;
import java.util.Optional;

/**
 * The four sorts of engine, as they sound (ADR-0189). An attitude thruster hisses and puffs, a maneuvering engine
 * rasps, a main engine roars, a lift engine throbs.
 *
 * <p>Which one an engine is comes from its block, by the same rule the fire it burns with is chosen by
 * ({@code EngineLook.of} in the Fabric client): the block's path without its class suffix. While the client does not
 * have the block's chunk, the actuator class decides, a main engine or a thruster.
 */
public enum EngineSort {

    /** An attitude thruster: cold gas, a hiss when it holds, a puff for each new firing. */
    THRUSTER(CombatCue.ENGINE_THRUSTER_LOOP, null, null, 0.45),

    /** A maneuvering engine: a rasping blast. */
    MANEUVERING(CombatCue.ENGINE_MANEUVER_LOOP, CombatCue.ENGINE_MANEUVER_IGNITE, CombatCue.ENGINE_MANEUVER_CUT, 0.7),

    /** A main engine: a deep torn roar. */
    MAIN(CombatCue.ENGINE_MAIN_LOOP, CombatCue.ENGINE_MAIN_IGNITE, CombatCue.ENGINE_MAIN_CUT, 0.9),

    /** A lift engine: a heavy throb. */
    LIFT(CombatCue.ENGINE_LIFT_LOOP, CombatCue.ENGINE_LIFT_IGNITE, CombatCue.ENGINE_LIFT_CUT, 0.85);

    private final CombatCue loop;
    private final CombatCue ignite;
    private final CombatCue cut;
    private final double loopVolume;

    EngineSort(CombatCue loop, CombatCue ignite, CombatCue cut, double loopVolume) {
        this.loop = loop;
        this.ignite = ignite;
        this.cut = cut;
        this.loopVolume = loopVolume;
    }

    /**
     * The sort of the engine in a block, or of its actuator class while the block is not known.
     *
     * @param namespace the block's namespace, possibly empty or null
     * @param path the block's path, or null while the client does not have its chunk
     * @param type the actuator's class
     * @return the sort
     */
    public static EngineSort of(String namespace, String path, ActuatorClass type) {
        Objects.requireNonNull(type, "type");
        if ("voidcraft".equals(namespace) && path != null) {
            switch (path.replaceFirst("_(light|capital|supercapital|strategic)$", "")) {
                case "thruster":
                    return THRUSTER;
                case "maneuvering_engine":
                    return MANEUVERING;
                case "main_engine", "swivel_engine":
                    return MAIN;
                case "lift_engine":
                    return LIFT;
                default:
                    break;
            }
        }
        return type == ActuatorClass.MAIN_ENGINE ? MAIN : THRUSTER;
    }

    /** The loop this sort burns with. */
    public CombatCue loop() {
        return loop;
    }

    /** What it sounds as it lights; an attitude thruster puffs instead. */
    public Optional<CombatCue> ignite() {
        return Optional.ofNullable(ignite);
    }

    /** What it sounds as it goes out; an attitude thruster just stops. */
    public Optional<CombatCue> cut() {
        return Optional.ofNullable(cut);
    }

    /** The loop's volume at full burn and full viewer volume. */
    public double loopVolume() {
        return loopVolume;
    }

    /** How far it is heard, in blocks: its loop's reach, which its other sounds share. */
    public int audibleBlocks() {
        return CombatCueProfile.audibleBlocks(loop);
    }
}
