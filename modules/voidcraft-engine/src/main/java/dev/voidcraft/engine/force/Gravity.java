package dev.voidcraft.engine.force;

import dev.voidcraft.engine.body.BodyMass;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/** The same pull everywhere in the region. */
public record Gravity(WorldVector acceleration) implements OutsideForce {

    /** Straight down, 10 metres a second each second, as the game has it now. */
    public static final Gravity DOWN = new Gravity(new WorldVector(0.0, -10.0, 0.0));

    public Gravity {
        Objects.requireNonNull(acceleration, "acceleration");
    }

    @Override
    public String name() {
        return "gravity";
    }

    @Override
    public OutsideLoad on(BodyMotion motion, BodyMass mass) {
        return new OutsideLoad(acceleration.scaled(mass.kilograms()), WorldVector.ZERO, DragTable.NONE);
    }
}
