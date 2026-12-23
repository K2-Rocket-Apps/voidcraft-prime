package dev.voidcraft.engine.force;

import dev.voidcraft.engine.body.BodyMass;
import dev.voidcraft.engine.body.BodyMotion;

/** Something that pushes on every body from outside, such as gravity, air or water. It is the same on any thread. */
public interface OutsideForce {

    /** The name the totals are reported under. */
    String name();

    /** Whether a body may lie still on it, as a ship lies on water. Nothing rests on gravity or on air. */
    default boolean supports() {
        return false;
    }

    /** What it does to a body in the step that starts with this motion. */
    OutsideLoad on(BodyMotion motion, BodyMass mass);
}
