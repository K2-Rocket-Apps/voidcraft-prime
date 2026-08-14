package dev.voidcraft.model.shield;

import dev.voidcraft.model.ship.ShipHandle;
import java.util.List;
import java.util.Objects;

/**
 * Derived debug visualisation of the six faces. Matches classification; it is not a source of
 * region assignment.
 *
 * @param ship the incarnation the frame belonged to
 * @param frameVersion the bound frame version the view was derived from
 * @param faces six faces in enum order
 */
public record ShieldDebugView(ShipHandle ship, long frameVersion, List<ShieldDebugFace> faces) {

    public ShieldDebugView {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(faces, "faces");
        faces = List.copyOf(faces);
        if (frameVersion <= 0L) {
            throw new IllegalArgumentException("frame version must be positive, got " + frameVersion);
        }
        if (faces.size() != ShieldRegion.values().length) {
            throw new IllegalArgumentException("debug view must contain six faces, got " + faces.size());
        }
        int index = 0;
        for (ShieldRegion region : ShieldRegion.values()) {
            if (faces.get(index).region() != region) {
                throw new IllegalArgumentException(
                        "debug face " + index + " is " + faces.get(index).region()
                                + " but enum order expects " + region);
            }
            index++;
        }
    }
}
