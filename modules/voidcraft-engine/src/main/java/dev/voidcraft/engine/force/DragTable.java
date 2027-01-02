package dev.voidcraft.engine.force;

import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;

/**
 * How hard something pushes back for each metre a second a body goes through it, along her own three axes, and for each
 * radian a second she turns about them. The solver uses it with the speed at the end of the step, so that no drag,
 * however strong, can turn a speed round.
 *
 * @param straight newtons for each metre a second
 * @param turning  newton metres for each radian a second
 * @param mostPush the most it can push in all, in newtons; a target that gives way pushes no harder than this
 */
public record DragTable(ModelVector straight, ModelVector turning, double mostPush) {

    /** No drag. */
    public static final DragTable NONE = new DragTable(ModelVector.ZERO, ModelVector.ZERO, Double.POSITIVE_INFINITY);

    public DragTable {
        Objects.requireNonNull(straight, "straight");
        Objects.requireNonNull(turning, "turning");
        double least = Math.min(Math.min(straight.x(), straight.y()), Math.min(straight.z(),
                Math.min(turning.x(), Math.min(turning.y(), turning.z()))));
        if (least < 0.0 || !(mostPush >= 0.0)) {
            throw new IllegalArgumentException("drag never speeds a body up: " + straight + ", " + turning + ", "
                    + mostPush);
        }
    }
}
