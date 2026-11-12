package dev.voidcraft.client.graphics;

import java.util.List;
import java.util.Optional;

/** Stable serialized preset identifiers and the version-one profile table. */
public enum GraphicsPreset {
    LOW_PC("low_pc", 512, 288, false, false, 5),
    LOW("low", 768, 432, false, false, 7),
    MEDIUM("medium", 1280, 720, true, true, 10),
    HIGH("high", 1920, 1080, true, true, 10),
    ULTRA("ultra", 2560, 1440, true, true, 10),
    CINEMATIC("cinematic", 3840, 2160, true, true, 10),
    CUSTOM("custom", 1280, 720, true, true, 10);

    private static final List<GraphicsPreset> NAMED = List.of(LOW_PC, LOW, MEDIUM, HIGH, ULTRA, CINEMATIC);
    private final String id;
    private final GraphicsProfile profile;

    GraphicsPreset(String id, int width, int height, boolean motes, boolean sunlight, int share) {
        this.id = id;
        GraphicsTargets targets = switch (share) {
            case 5 -> new GraphicsTargets(50, 600, 8, 128, 6, 12);
            case 7 -> new GraphicsTargets(75, 900, 16, 256, 12, 24);
            default -> new GraphicsTargets(100, 1200, 24, 512, 24, 36);
        };
        this.profile = new GraphicsProfile(width, height, motes, sunlight, share, targets);
    }

    public String id() { return id; }
    public GraphicsProfile profile() { return profile; }
    public static List<GraphicsPreset> named() { return NAMED; }
    public static Optional<GraphicsPreset> fromId(String id) {
        for (GraphicsPreset preset : values()) {
            if (preset.id.equals(id)) {
                return Optional.of(preset);
            }
        }
        return Optional.empty();
    }
}
