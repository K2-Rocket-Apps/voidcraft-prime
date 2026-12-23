package dev.voidcraft.engine.contact;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.model.space.BlockFacing;
import java.util.Map;
import java.util.Objects;

/** What each face of a {@link FacePool} spent in one step, in joules. */
public record FaceSpent(BodyId body, PatchKind kind, Map<BlockFacing, Double> joules) {

    public FaceSpent {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(kind, "kind");
        joules = FacePool.eachFace(joules);
    }
}
