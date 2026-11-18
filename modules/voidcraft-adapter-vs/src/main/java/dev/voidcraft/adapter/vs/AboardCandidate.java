package dev.voidcraft.adapter.vs;

/**
 * Whether a transform-found ship should replace the current spatial-index pick when deciding who
 * a player is aboard. The tightest voxel volume wins, including ships the index missed.
 */
final class AboardCandidate {

    private AboardCandidate() {
    }

    /**
     * @param currentBest volume of the current pick, or {@link Double#POSITIVE_INFINITY} when none
     * @param haveCurrent whether a spatial (or earlier) candidate already won
     * @param candidateVolume voxel volume of the transform candidate, or negative when not aboard
     * @return true when the transform candidate should become the pick
     */
    static boolean tighter(double currentBest, boolean haveCurrent, double candidateVolume) {
        return candidateVolume >= 0.0 && (!haveCurrent || candidateVolume < currentBest);
    }
}
