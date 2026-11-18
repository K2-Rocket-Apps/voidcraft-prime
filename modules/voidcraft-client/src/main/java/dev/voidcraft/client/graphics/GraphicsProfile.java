package dev.voidcraft.client.graphics;

/** An immutable graphics profile. Dimensions are adaptive viewscreen caps, not allocations. */
public record GraphicsProfile(int viewscreenWidth, int viewscreenHeight, boolean motes, boolean sunlight,
        int workSharePercent, GraphicsTargets targets) {
    public GraphicsProfile {
        java.util.Objects.requireNonNull(targets, "targets");
        if (viewscreenWidth < 512 || viewscreenWidth > 3840 || viewscreenHeight < 288 || viewscreenHeight > 2160
                || viewscreenWidth * 9 != viewscreenHeight * 16 || workSharePercent < 5 || workSharePercent > 10) {
            throw new IllegalArgumentException("invalid viewscreen cap");
        }
    }

    public boolean effectiveMotes(boolean propertyEnabled) { return motes && propertyEnabled; }

    public boolean effectiveSunlight(boolean propertyEnabled, boolean shaderPackActive) {
        return sunlight && propertyEnabled && !shaderPackActive;
    }

    public GraphicsProfile withMotes(boolean value) {
        return new GraphicsProfile(viewscreenWidth, viewscreenHeight, value, sunlight, workSharePercent, targets);
    }

    public GraphicsProfile withSunlight(boolean value) {
        return new GraphicsProfile(viewscreenWidth, viewscreenHeight, motes, value, workSharePercent, targets);
    }
    public GraphicsProfile withViewscreenCap(int width, int height) {
        return new GraphicsProfile(width, height, motes, sunlight, workSharePercent, targets);
    }

    public GraphicsProfile withTargets(GraphicsTargets value) {
        return new GraphicsProfile(viewscreenWidth, viewscreenHeight, motes, sunlight, workSharePercent, value);
    }

    public GraphicsProfile withWorkSharePercent(int value) {
        return new GraphicsProfile(viewscreenWidth, viewscreenHeight, motes, sunlight, value, targets);
    }
}
