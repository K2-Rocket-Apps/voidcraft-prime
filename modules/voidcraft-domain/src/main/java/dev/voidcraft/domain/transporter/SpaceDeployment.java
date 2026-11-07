package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Where a space deployment may put its passengers (plan section 8, mode 6; ADR-0152 Amendment 21): places 4, 8 or 12 m
 * outside the source hull's box, in her own model space, one set of standing places for every side of her. The four
 * sides are tried nearest the source pad first, then above her and below her; the passengers stand side by side,
 * {@link #SPACING} apart, across the side they leave from. The caller turns each into world space and takes the first
 * set that is all open space. Pure.
 */
public final class SpaceDeployment {

    /** How far outside the hull's box a deployment slot may be, metres, nearest first: plan section 8's 4 to 12 m. */
    public static final double[] DISTANCES = {4.0, 8.0, 12.0};
    /** How far apart two passengers deployed together stand, metres. */
    public static final double SPACING = 2.0;

    private SpaceDeployment() {
    }

    /** One side of her box: its outward axis and the axis the passengers stand along. */
    private record Side(int axis, int sign, int across) {
    }

    /**
     * @param box the hull's block extent, model space
     * @param pad the source pad's standing slot, model space
     * @param count how many passengers go
     * @return every candidate set of {@code count} feet positions, in the order they are tried
     */
    public static List<List<ModelPoint>> candidates(BlockRegion box, ModelPoint pad, int count) {
        Objects.requireNonNull(box, "box");
        Objects.requireNonNull(pad, "pad");
        if (count < 1) {
            throw new IllegalArgumentException("a deployment takes at least one passenger, got " + count);
        }
        double[] min = {box.min().x(), box.min().y(), box.min().z()};
        double[] max = {box.max().x() + 1.0, box.max().y() + 1.0, box.max().z() + 1.0};
        double[] at = {pad.x(), pad.y(), pad.z()};
        List<Side> horizontal = new ArrayList<>(List.of(new Side(0, 1, 2), new Side(0, -1, 2), new Side(2, 1, 0),
                new Side(2, -1, 0)));
        // Nearest the pad first: the side whose face is closest to where the passengers stand.
        horizontal.sort(Comparator.comparingDouble(side -> side.sign() > 0 ? max[side.axis()] - at[side.axis()]
                : at[side.axis()] - min[side.axis()]));
        List<Side> sides = new ArrayList<>(horizontal);
        sides.add(new Side(1, 1, 0));
        sides.add(new Side(1, -1, 0));
        List<List<ModelPoint>> out = new ArrayList<>();
        for (Side side : sides) {
            for (double gap : DISTANCES) {
                List<ModelPoint> set = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    double[] feet = at.clone();
                    feet[side.axis()] = side.sign() > 0 ? max[side.axis()] + gap : min[side.axis()] - gap;
                    if (side.axis() != 1) {
                        // Beside her, the passengers stand at the pad's own height.
                        feet[1] = at[1];
                    } else if (side.sign() < 0) {
                        // Below her, their heads (1.8 m) clear her keel by the gap.
                        feet[1] = min[1] - gap - 2.0;
                    }
                    feet[side.across()] = at[side.across()] + (i - (count - 1) / 2.0) * SPACING;
                    set.add(new ModelPoint(feet[0], feet[1], feet[2]));
                }
                out.add(List.copyOf(set));
            }
        }
        return List.copyOf(out);
    }
}
