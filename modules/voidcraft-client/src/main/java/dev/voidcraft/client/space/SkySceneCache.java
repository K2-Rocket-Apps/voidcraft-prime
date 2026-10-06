package dev.voidcraft.client.space;

import dev.voidcraft.contract.space.SkyProjection;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Remembers the last few frames the scene built (ADR-0108 D14).
 *
 * <p>{@link SkyScene#build} is a pure function of a projection and some settings, and the client holds the
 * same projection object from one packet to the next, so a frame already built for that pair is handed back
 * instead of being rebuilt: a review found that rebuilding allocated some ten thousand objects each time the
 * sky was drawn, almost all of them identical to the last time.
 *
 * <p>ADR-0060 forbids a <i>per-camera</i> cache because the viewscreen runs the registered sky again inside
 * the frame, from the hull's camera. This one is keyed by the projection and the settings, and the nested
 * pass has its own settings (it is flagged secondary), so it simply holds its own entry beside the main
 * pass's and neither evicts the other. It holds at most {@link #CAPACITY}, whatever the settings do, and
 * identifies a projection by identity: a packet is a new object even when it is equal, which costs one
 * rebuild and never a stale sky.
 *
 * <p>Thread ownership: the render thread. The methods are synchronized only so a misuse cannot corrupt it.
 */
public final class SkySceneCache {

    /** The most frames held: the main pass, the viewscreen's pass, and two spare for a field of view that moves. */
    static final int CAPACITY = 4;

    private record Entry(SkyProjection sky, SkySettings settings, SkyScene.Frame frame) {
    }

    /** Most recently used first. */
    private final List<Entry> entries = new ArrayList<>(CAPACITY + 1);

    /**
     * @param sky what the server last sent
     * @param settings this frame's settings
     * @return the frame for them, built now or remembered; the same as {@link SkyScene#build}
     */
    public synchronized SkyScene.Frame frame(SkyProjection sky, SkySettings settings) {
        Objects.requireNonNull(sky, "sky");
        Objects.requireNonNull(settings, "settings");
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            if (entry.sky() == sky && entry.settings().equals(settings)) {
                if (i > 0) {
                    entries.remove(i);
                    entries.add(0, entry);
                }
                return entry.frame();
            }
        }
        SkyScene.Frame built = SkyScene.build(sky, settings);
        entries.add(0, new Entry(sky, settings, built));
        while (entries.size() > CAPACITY) {
            entries.remove(entries.size() - 1);
        }
        return built;
    }

    /** @return how many frames are held now */
    public synchronized int size() {
        return entries.size();
    }
}
