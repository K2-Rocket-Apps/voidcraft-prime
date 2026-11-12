package dev.voidcraft.client.graphics;

import dev.voidcraft.client.seat.holo.RigPanel;
import java.util.Objects;

/** Texture dimensions for a fixed logical seat panel at a selected density. */
public record HologramTextureSize(int width, int height) {
    /** Scales existing baseline dimensions while preserving the logical painter's coordinate system. */
    public static HologramTextureSize forPanel(RigPanel panel, int pixelsPerMetre) {
        Objects.requireNonNull(panel, "panel");
        if (!panel.sheet() || pixelsPerMetre < 300 || pixelsPerMetre > 1200) {
            throw new IllegalArgumentException("invalid panel or density");
        }
        return new HologramTextureSize(Math.max(1, panel.pixelsWide() * pixelsPerMetre / 1200),
                Math.max(1, panel.pixelsHigh() * pixelsPerMetre / 1200));
    }
}
