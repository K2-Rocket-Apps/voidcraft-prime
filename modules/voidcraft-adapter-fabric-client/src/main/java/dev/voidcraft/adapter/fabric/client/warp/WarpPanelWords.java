package dev.voidcraft.adapter.fabric.client.warp;

/** Which words the warp panel has for her checks and for her factor. */
final class WarpPanelWords {

    private WarpPanelWords() {
    }

    /**
     * @param passed how many checks pass
     * @param failing how many do not
     * @param riding whether she is in another ship's bubble, whose drive carries her
     * @return the heading over her checks
     */
    static String checks(int passed, int failing, boolean riding) {
        return "voidcraft.warp.panel.checks."
                + (failing > 0 ? "bad" : riding ? "riding" : passed > 0 ? "good" : "none");
    }

    /**
     * @param riding whether she is in another ship's bubble: the top read is then the bubble's, its slowest ship's
     * @return the line under her factor
     */
    static String best(boolean riding) {
        return "voidcraft.warp.panel.factor." + (riding ? "riding" : "top");
    }
}
