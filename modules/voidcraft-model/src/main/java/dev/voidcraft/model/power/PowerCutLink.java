package dev.voidcraft.model.power;

import java.util.Objects;

/**
 * A metered link whose removal would disconnect its network: the one path between two segments.
 *
 * <p>Only a cut link is enforced. A metered link with an alternate route around it is not a
 * bottleneck the declared-capacity contract can resolve without choosing how much flows down each
 * parallel path, which is the flow solver ADR-0012 rejected.
 *
 * @param link the published edge
 * @param a the endpoint node in {@link #segmentA}
 * @param b the endpoint node in {@link #segmentB}
 * @param segmentA the segment {@link #a} belongs to
 * @param segmentB the segment {@link #b} belongs to
 * @param capacity the rating, in watts per tick, carried across this link
 */
public record PowerCutLink(
        PowerEdgeId link,
        PowerNodeId a,
        PowerNodeId b,
        PowerSegmentId segmentA,
        PowerSegmentId segmentB,
        int capacity) {

    public PowerCutLink {
        Objects.requireNonNull(link, "link");
        Objects.requireNonNull(a, "a");
        Objects.requireNonNull(b, "b");
        Objects.requireNonNull(segmentA, "segmentA");
        Objects.requireNonNull(segmentB, "segmentB");
        if (capacity <= 0) {
            throw new IllegalArgumentException("a cut link must carry something, got " + capacity);
        }
        if (segmentA.equals(segmentB)) {
            throw new IllegalArgumentException(
                    "a cut link must join two segments, both were " + segmentA);
        }
    }

    /**
     * The segment on the other side of this link.
     *
     * @param segment one of the two joined segments
     * @return the opposite segment
     */
    public PowerSegmentId other(PowerSegmentId segment) {
        Objects.requireNonNull(segment, "segment");
        if (segment.equals(segmentA)) {
            return segmentB;
        }
        if (segment.equals(segmentB)) {
            return segmentA;
        }
        throw new IllegalArgumentException(segment + " is not an endpoint of " + link);
    }
}
