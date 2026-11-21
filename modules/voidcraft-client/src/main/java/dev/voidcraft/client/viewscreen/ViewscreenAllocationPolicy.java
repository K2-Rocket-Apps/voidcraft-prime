package dev.voidcraft.client.viewscreen;

/** Remembers a failed allocation ceiling until a cap change or explicit resource reload. Render thread only. */
public final class ViewscreenAllocationPolicy {
    private int configured = -1;
    private long generation = -1;
    private int limit;

    public void configure(int capWidth, long resourceGeneration) {
        if (configured != capWidth || generation != resourceGeneration) {
            configured = capWidth;
            generation = resourceGeneration;
            limit = capWidth;
        }
    }

    public int limit() { return limit; }

    /** A failure also excludes every larger target; never retry it at frame frequency. */
    public void failed(int width) {
        limit = Math.min(limit, ViewscreenImage.supportedWidth(width - 1));
    }
}
