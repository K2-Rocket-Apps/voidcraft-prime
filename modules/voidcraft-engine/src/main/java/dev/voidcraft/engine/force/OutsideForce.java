package dev.voidcraft.engine.force;

import dev.voidcraft.engine.body.BodyMass;
import dev.voidcraft.engine.body.BodyMotion;

/** Something that pushes on every body from outside, such as gravity, air or water. It is the same on any thread. */
public interface OutsideForce {

    /** The name the totals are reported under. */
    String name();

    /** What it does to a body in the step that starts with this motion. */
    OutsideLoad on(BodyMotion motion, BodyMass mass);
}
