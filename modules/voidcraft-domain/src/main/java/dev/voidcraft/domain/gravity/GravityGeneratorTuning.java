package dev.voidcraft.domain.gravity;

/**
 * What one gravity generator does and costs.
 *
 * @param radiusBlocks how far from the generator's cell its field reaches, in ship-local blocks
 * @param powerDrawWatts what it asks the power allocator for, continuously
 */
public record GravityGeneratorTuning(int radiusBlocks, int powerDrawWatts) {

    public GravityGeneratorTuning {
        if (radiusBlocks <= 0) {
            throw new IllegalArgumentException("a field reaches at least one block, got " + radiusBlocks);
        }
        if (powerDrawWatts < 0) {
            throw new IllegalArgumentException("a draw is not negative, got " + powerDrawWatts);
        }
    }
}
