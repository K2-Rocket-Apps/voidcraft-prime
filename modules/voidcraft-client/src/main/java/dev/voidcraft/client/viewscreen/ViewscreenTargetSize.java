package dev.voidcraft.client.viewscreen;

/** A pooled target size that grows on demand and shrinks when its cap falls. */
public record ViewscreenTargetSize(int width, int height) {
    public static ViewscreenTargetSize choose(int oldWidth, int oldHeight, int neededWidth, int neededHeight,
            int capWidth, int capHeight) {
        if (oldWidth < 0 || oldHeight < 0 || neededWidth < 1 || neededHeight < 1 || neededWidth > capWidth
                || neededHeight > capHeight) {
            throw new IllegalArgumentException("invalid target size");
        }
        return new ViewscreenTargetSize(Math.max(neededWidth, Math.min(oldWidth, capWidth)),
                Math.max(neededHeight, Math.min(oldHeight, capHeight)));
    }
}
