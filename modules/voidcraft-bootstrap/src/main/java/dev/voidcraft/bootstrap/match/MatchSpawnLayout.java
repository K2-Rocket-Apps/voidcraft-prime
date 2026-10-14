package dev.voidcraft.bootstrap.match;

import dev.voidcraft.bootstrap.scenario.SpawnOrientation;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Where each ship of a match spawns in the fixed arena, and which way she faces (Issue #315, ADR-0124 D3).
 *
 * <p>The two sides face each other along the arena's z axis: side A's bows point south ({@code +Z}), side B's north
 * ({@code -Z}), so opposing forwards are exactly opposite. Slot {@code i} of side A faces slot {@code i} of side B, and
 * the slots of one side stand {@value #SLOT_SPACING} blocks apart along x, centred on the arena. Each pair's plates are
 * set so the gap between the two bows (the bow face of each hull's foremost block) is exactly the arena's
 * {@link MatchArena#spawnGap()}: with {@code bow} the foremost ship-local {@code z} of her blocks, plate {@code zB} is
 * {@code zA + gap + 1 + bowA + bowB}. Every ship stands at the arena's centre height.
 *
 * <p>Pure arithmetic on a definition and an arena, so it is tested without a world.
 */
public final class MatchSpawnLayout {

    /** Blocks between the plates of one side's ships, along x. */
    public static final int SLOT_SPACING = 80;

    private MatchSpawnLayout() {
    }

    /**
     * One ship's spawn.
     *
     * @param side her side
     * @param index her slot on it, from 1
     * @param hull her hull
     * @param plate the world block her plate's centre is assembled on
     * @param bow where her bow points
     */
    public record Spawn(MatchSide side, int index, MatchHull hull, BlockCell plate, BlockFacing bow) {
        public Spawn {
            Objects.requireNonNull(side, "side");
            Objects.requireNonNull(hull, "hull");
            Objects.requireNonNull(plate, "plate");
            Objects.requireNonNull(bow, "bow");
        }

        /** @return the world blocks her hull covers once she is built and turned */
        public BlockRegion footprint() {
            BlockRegion offsets = SpawnOrientation.toWorldOffsets(hull.bounds(), bow);
            return BlockRegion.between(plate.offset(offsets.min().x(), offsets.min().y(), offsets.min().z()),
                    plate.offset(offsets.max().x(), offsets.max().y(), offsets.max().z()));
        }

        /** @return the world block face her bow stands on: her foremost block's outer face, along her facing */
        public double bowFace() {
            int bow = hull.bounds().max().z();
            return this.bow == BlockFacing.SOUTH ? plate.z() + bow + 1.0 : plate.z() - bow;
        }
    }

    /**
     * @param side a side
     * @return where its bows point: side A south, side B north
     */
    public static BlockFacing bowOf(MatchSide side) {
        return side == MatchSide.A ? BlockFacing.SOUTH : BlockFacing.NORTH;
    }

    /**
     * Every ship's spawn, side A's slots first.
     *
     * @param arena the arena
     * @param definition the match
     * @return the spawns
     */
    public static List<Spawn> of(MatchArena arena, MatchDefinition definition) {
        Objects.requireNonNull(arena, "arena");
        Objects.requireNonNull(definition, "definition");
        BlockCell centre = arena.centreCell();
        int perSide = definition.shipsPerSide();
        List<Spawn> spawns = new ArrayList<>();
        for (MatchSide side : MatchSide.values()) {
            List<MatchHull> hulls = definition.sides().get(side);
            for (int i = 0; i < hulls.size(); i++) {
                MatchHull mine = hulls.get(i);
                MatchHull theirs = definition.sides().get(side.other()).get(i);
                int x = centre.x() + (int) Math.round((i - (perSide - 1) / 2.0) * SLOT_SPACING);
                int a = side == MatchSide.A ? mine.bounds().max().z() : theirs.bounds().max().z();
                int b = side == MatchSide.A ? theirs.bounds().max().z() : mine.bounds().max().z();
                int apart = arena.spawnGap() + 1 + a + b;
                int zA = centre.z() - apart / 2;
                int z = side == MatchSide.A ? zA : zA + apart;
                spawns.add(new Spawn(side, i + 1, mine, new BlockCell(x, centre.y(), z), bowOf(side)));
            }
        }
        return spawns;
    }

    /**
     * Why a layout does not fit its arena: a hull whose footprint leaves the play volume or reaches within the edge
     * warning of it, or two footprints that overlap.
     *
     * @param arena the arena
     * @param spawns its spawns
     * @return the first problem, or empty when every ship fits
     */
    public static Optional<String> misfit(MatchArena arena, List<Spawn> spawns) {
        BlockRegion inner = arena.volume();
        int margin = arena.edgeWarning();
        BlockRegion allowed = BlockRegion.between(inner.min().offset(margin, margin, margin),
                inner.max().offset(-margin, -margin, -margin));
        for (Spawn spawn : spawns) {
            BlockRegion print = spawn.footprint();
            if (!allowed.contains(print.min()) || !allowed.contains(print.max())) {
                return Optional.of(spawn.hull().title() + " " + spawn.side().name() + spawn.index() + " at " + print
                        + " is not at least " + margin + " m inside the play volume " + inner);
            }
        }
        for (int i = 0; i < spawns.size(); i++) {
            for (int j = i + 1; j < spawns.size(); j++) {
                if (overlaps(spawns.get(i).footprint(), spawns.get(j).footprint())) {
                    return Optional.of("the spawns of " + spawns.get(i).hull().title() + " "
                            + spawns.get(i).side().name() + spawns.get(i).index() + " and "
                            + spawns.get(j).hull().title() + " " + spawns.get(j).side().name()
                            + spawns.get(j).index() + " overlap; widen the spawn gap");
                }
            }
        }
        return Optional.empty();
    }

    static boolean overlaps(BlockRegion a, BlockRegion b) {
        return a.max().x() >= b.min().x() && a.min().x() <= b.max().x() && a.max().y() >= b.min().y()
                && a.min().y() <= b.max().y() && a.max().z() >= b.min().z() && a.min().z() <= b.max().z();
    }
}
