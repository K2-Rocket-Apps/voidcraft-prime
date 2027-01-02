package dev.voidcraft.engine.contact;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * A box around a body with six faces that pay for a crash before the blocks do: a shield, or polarized plating. Each
 * face may spend a number of joules in this step.
 *
 * @param kind   {@link PatchKind#SHIELD} or {@link PatchKind#POLARIZATION}
 * @param low    the low corner of the box in the body's axes
 * @param high   the high corner
 * @param joules what each face may spend in this step; a face that is not named has nothing
 */
public record FacePool(BodyId body, PatchKind kind, ModelPoint low, ModelPoint high, Map<BlockFacing, Double> joules) {

    public FacePool {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(low, "low");
        Objects.requireNonNull(high, "high");
        if (kind != PatchKind.SHIELD && kind != PatchKind.POLARIZATION) {
            throw new IllegalArgumentException("a face pool is a shield or polarization, not " + kind);
        }
        joules = eachFace(joules);
    }

    /** What is left of it after a step. */
    public FacePool after(Collection<FaceSpent> spent) {
        Map<BlockFacing, Double> left = new EnumMap<>(joules);
        spent.stream().filter(one -> one.body().equals(body) && one.kind() == kind).forEach(one -> one.joules()
                .forEach((face, used) -> left.merge(face, -used, Double::sum)));
        return new FacePool(body, kind, low, high, left);
    }

    static Map<BlockFacing, Double> eachFace(Map<BlockFacing, Double> given) {
        Map<BlockFacing, Double> every = new EnumMap<>(BlockFacing.class);
        for (BlockFacing face : BlockFacing.values()) {
            every.put(face, given.getOrDefault(face, 0.0));
        }
        return Collections.unmodifiableMap(every);
    }
}
