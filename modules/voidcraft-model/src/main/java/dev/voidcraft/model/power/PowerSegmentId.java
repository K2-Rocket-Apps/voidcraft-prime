package dev.voidcraft.model.power;

/**
 * One delivery segment: a maximal set of nodes reachable from each other without crossing a
 * metered cut link.
 *
 * <p>Segments are session-local like {@link PowerNetworkId} and are minted per published view.
 * Power moves freely inside a segment; it crosses between segments only through the rated cut
 * links of {@link PowerDeliveryLimits}.
 *
 * @param value monotonically minted, positive
 */
public record PowerSegmentId(long value) {

    public PowerSegmentId {
        if (value <= 0L) {
            throw new IllegalArgumentException("segment id must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "segment#" + value;
    }
}
