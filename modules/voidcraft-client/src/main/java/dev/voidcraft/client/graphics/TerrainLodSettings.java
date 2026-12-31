package dev.voidcraft.client.graphics;

/** Client-local terrain presentation limits. Zero distance disables the pass. */
public record TerrainLodSettings(
        int chunks, int gpuMiB, int uploadsPerFrame, int pendingMeshes, int drawsPerFrame, int samplingDutyPercent,
        int targetFps) {
    public static final int MAX_CHUNKS = 512;
    public static final int DEFAULT_SAMPLING_DUTY = 35;

    public TerrainLodSettings(int chunks, int gpuMiB, int uploadsPerFrame, int pendingMeshes, int drawsPerFrame) {
        this(chunks, gpuMiB, uploadsPerFrame, pendingMeshes, drawsPerFrame, DEFAULT_SAMPLING_DUTY);
    }

    public TerrainLodSettings(int chunks, int gpuMiB, int uploadsPerFrame, int pendingMeshes, int drawsPerFrame,
            int samplingDutyPercent) {
        this(chunks, gpuMiB, uploadsPerFrame, pendingMeshes, drawsPerFrame, samplingDutyPercent, 0);
    }

    public TerrainLodSettings {
        chunks = clamp(chunks, 0, MAX_CHUNKS);
        gpuMiB = clamp(gpuMiB, 8, 128);
        uploadsPerFrame = clamp(uploadsPerFrame, 1, 6);
        pendingMeshes = clamp(pendingMeshes, 4, 32);
        drawsPerFrame = clamp(drawsPerFrame, 128, 1536);
        samplingDutyPercent = clamp(samplingDutyPercent, 10, 75);
        if (targetFps != 60 && targetFps != 120 && targetFps != 144) {
            targetFps = 0;
        }
    }

    public static TerrainLodSettings defaults() {
        return new TerrainLodSettings(0, 32, 2, 16, 640);
    }

    public TerrainLodSettings withChunks(int distance) {
        return new TerrainLodSettings(distance, gpuMiB, uploadsPerFrame, pendingMeshes, drawsPerFrame,
                samplingDutyPercent, targetFps);
    }

    public TerrainLodSettings withTargetFps(int fps) {
        return new TerrainLodSettings(chunks, gpuMiB, uploadsPerFrame, pendingMeshes, drawsPerFrame,
                samplingDutyPercent, fps);
    }

    private static int clamp(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(value, maximum));
    }
}
