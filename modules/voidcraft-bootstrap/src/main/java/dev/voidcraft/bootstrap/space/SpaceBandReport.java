package dev.voidcraft.bootstrap.space;

import dev.voidcraft.model.content.SlabBand;
import java.util.Locale;

/** The one line the space runtime logs at boot about a world's band and the dimension it has (ADR-0113 D3). */
final class SpaceBandReport {

    private SpaceBandReport() {
    }

    static String line(SlabBand band, int minBuildHeight, int maxBuildHeightExclusive) {
        return String.format(Locale.ROOT,
                "Voidcraft space band: generation=%d y=%d..%d (%d m) dimension y=%d..%d fits=%s",
                band.generation(), band.minY(), band.maxYExclusive() - 1, band.height(), minBuildHeight,
                maxBuildHeightExclusive - 1, band.containedIn(minBuildHeight, maxBuildHeightExclusive));
    }
}
