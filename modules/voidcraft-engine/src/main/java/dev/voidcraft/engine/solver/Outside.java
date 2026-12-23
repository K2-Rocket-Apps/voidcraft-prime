package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.force.OutsideLoad;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Objects;

/**
 * Everything that pushes on one body in one step besides contacts.
 *
 * @param kicks pushes that come all at once, at the start of the step
 * @param loads steady pushes and drag, the same for the whole step
 */
public record Outside(List<Kick> kicks, List<Load> loads) {

    /** Nothing pushes. */
    public static final Outside NONE = new Outside(List.of(), List.of());

    public Outside {
        kicks = List.copyOf(kicks);
        loads = List.copyOf(loads);
    }

    /** Whether one of them can bear a body up while it lies still, as water does. */
    boolean supports() {
        return loads.stream().anyMatch(load -> load.supports() && !load.load().push().equals(WorldVector.ZERO));
    }

    /**
     * A push and a twist that come all at once.
     *
     * @param push  newton seconds
     * @param twist newton metre seconds
     */
    public record Kick(String name, WorldVector push, WorldVector twist) {

        public Kick {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(push, "push");
            Objects.requireNonNull(twist, "twist");
        }
    }

    /**
     * What one outside force does.
     *
     * @param own      whether it is the body's own doing: her engines are, gravity and air are not
     * @param supports whether a body may lie still on it, as a ship does on water
     */
    public record Load(String name, OutsideLoad load, boolean own, boolean supports) {

        public Load {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(load, "load");
        }
    }
}
