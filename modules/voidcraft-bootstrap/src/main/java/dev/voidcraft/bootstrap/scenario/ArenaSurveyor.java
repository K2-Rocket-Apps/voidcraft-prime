package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Finds somewhere a scenario can be built without touching anything anybody built.
 *
 * <p>The rule is simple enough to be sure of. Candidate arenas are placed beside the player, one per
 * direction, each with its nearest edge {@link #GAP} blocks away so the player is never inside one.
 * For each, the pad layer goes one block above the highest surface block anywhere in its footprint,
 * read from the world-surface heightmap — so every cell of the arena's volume is air by
 * construction, over hills, trees and houses alike. A candidate is refused if that volume would
 * reach the build limit, touches shipyard space, or has an entity or a physics-engine ship in it —
 * neither of which a heightmap can see. A dimension with a roof is refused outright. A footprint with no
 * block in any column at all (open void, such as {@code voidcraft:space}) is air at every height, so its pad
 * floats level with the asker's feet instead. The first survivor wins; if none survives, the scenario refuses to
 * start and says why each was refused.
 *
 * <p>A candidate is only judged once every chunk under it is loaded: a heightmap of a chunk that is
 * not loaded reads as the build floor, which would put a pad through whatever is really there. The
 * survey step force-loads each candidate in turn and waits for it ({@link ScenarioBuild#survey}),
 * which on a fresh world means generating it: the one slow part of starting a scenario.
 */
final class ArenaSurveyor {

    /** Blocks between the player and the nearest edge of an arena. */
    static final int GAP = 24;

    private ArenaSurveyor() {
    }

    /**
     * The candidate origins for an arena, in the order they are tried: the direction the player
     * faces, then either side, then behind.
     *
     * @param request who asked, and from where
     * @param plan the room needed
     * @return candidate origin columns as {x, z}
     */
    static List<int[]> candidates(ScenarioStartRequest request, ArenaPlan plan) {
        return candidates(request, plan, GAP);
    }

    /**
     * The candidate origins for an arena at several distances from the player: every direction at
     * the nearest distance first, then every direction at the next. A player standing aboard a hull
     * larger than the first ring still has somewhere beyond it to try.
     *
     * @param request who asked, and from where
     * @param plan the room needed
     * @param gaps blocks between the player and each ring's nearest arena edge, nearest first
     * @return candidate origin columns as {x, z}
     */
    static List<int[]> candidates(ScenarioStartRequest request, ArenaPlan plan, int... gaps) {
        if (gaps.length == 0) {
            throw new IllegalArgumentException("a survey needs at least one distance");
        }
        List<int[]> origins = new ArrayList<>();
        for (int gap : gaps) {
            if (gap < GAP) {
                throw new IllegalArgumentException("an arena stays at least " + GAP + " blocks from the player, not "
                        + gap);
            }
            origins.addAll(ring(request, plan, gap));
        }
        return origins;
    }

    private static List<int[]> ring(ScenarioStartRequest request, ArenaPlan plan, int gap) {
        int px = (int) Math.floor(request.origin().x());
        int pz = (int) Math.floor(request.origin().z());
        // Minecraft yaw: 0 faces +Z, 90 faces -X.
        int facing = Math.floorMod(Math.round(request.yawDegrees() / 90.0f), 4);
        int[][] steps = {{0, 1}, {-1, 0}, {0, -1}, {1, 0}};
        int[] order = {facing, (facing + 1) % 4, (facing + 3) % 4, (facing + 2) % 4};
        List<int[]> origins = new ArrayList<>();
        int centreDx = (plan.minDx() + plan.maxDx()) / 2;
        int centreDz = (plan.minDz() + plan.maxDz()) / 2;
        for (int direction : order) {
            int sx = steps[direction][0];
            int sz = steps[direction][1];
            int ox;
            int oz;
            if (sx != 0) {
                ox = sx > 0 ? px + gap - plan.minDx() : px - gap - plan.maxDx();
                oz = pz - centreDz;
            } else {
                ox = px - centreDx;
                oz = sz > 0 ? pz + gap - plan.minDz() : pz - gap - plan.maxDz();
            }
            origins.add(new int[] {ox, oz});
        }
        return origins;
    }

    /**
     * Judges one candidate, whose chunks must already be loaded.
     *
     * @param stage the world
     * @param request who asked
     * @param plan the room needed
     * @param origin the candidate's origin column, {x, z}
     * @param refusals receives the reason when it is refused
     * @return the site, or empty when refused
     */
    static Optional<ArenaSite> evaluate(
            ScenarioStage stage, ScenarioStartRequest request, ArenaPlan plan, int[] origin, List<String> refusals) {
        Objects.requireNonNull(stage, "stage");
        var limits = stage.buildLimits(request.dimension());
        if (limits.isEmpty()) {
            refusals.add("the dimension " + request.dimension() + " is not loaded");
            return Optional.empty();
        }
        if (limits.orElseThrow().ceiling()) {
            refusals.add("this dimension has a roof, so the ground cannot be read from above; stage it in one"
                    + " with open sky");
            return Optional.empty();
        }
        int minX = origin[0] + plan.minDx();
        int maxX = origin[0] + plan.maxDx();
        int minZ = origin[1] + plan.minDz();
        int maxZ = origin[1] + plan.maxDz();
        String where = "arena at x=" + origin[0] + " z=" + origin[1];
        if (stage.touchesShipyard(request.dimension(), minX, minZ, maxX, maxZ)) {
            refusals.add(where + " touches shipyard space");
            return Optional.empty();
        }
        OptionalInt surface = stage.highestSurface(request.dimension(), minX, minZ, maxX, maxZ);
        if (surface.isEmpty()) {
            refusals.add(where + " could not be read: its chunks are not loaded");
            return Optional.empty();
        }
        int padY;
        if (surface.getAsInt() < limits.orElseThrow().minY()) {
            // No block in any column of the footprint: open void, as in voidcraft:space. Every cell of the volume is
            // air at any height, so the pad floats level with the asker's feet rather than on ground there is none of.
            padY = (int) Math.floor(request.origin().y());
            if (padY < limits.orElseThrow().minY()) {
                refusals.add(where + " has no ground under it and you are below the build floor");
                return Optional.empty();
            }
        } else {
            padY = surface.getAsInt() + 1;
        }
        if (padY + plan.height() >= limits.orElseThrow().maxY()) {
            refusals.add(where + " would need to start at y=" + padY + ", too close to the build limit");
            return Optional.empty();
        }
        ArenaSite site = new ArenaSite(request.dimension(), origin[0], padY, origin[1], plan);
        Optional<String> inTheWay = stage.obstruction(request.dimension(), site.volume(), request.player());
        if (inTheWay.isPresent()) {
            refusals.add(where + " has something in it: " + inTheWay.orElseThrow());
            return Optional.empty();
        }
        Optional<String> reserved = stage.reservedContent(request.dimension(), site.volume());
        if (reserved.isPresent()) {
            refusals.add(where + " would be built through space content not realized yet: " + reserved.orElseThrow());
            return Optional.empty();
        }
        return Optional.of(site);
    }

    /**
     * Judges the candidates in order and returns the first usable site, for a stage whose chunks
     * are all loaded (in-process tests; the live survey loads each candidate first).
     *
     * @param stage the world
     * @param request who asked
     * @param plan the room needed
     * @param refusals receives one line per refused candidate
     * @return the site, or empty when none was usable
     */
    static Optional<ArenaSite> survey(
            ScenarioStage stage, ScenarioStartRequest request, ArenaPlan plan, List<String> refusals) {
        for (int[] origin : candidates(request, plan)) {
            Optional<ArenaSite> site = evaluate(stage, request, plan, origin, refusals);
            if (site.isPresent()) {
                return site;
            }
        }
        return Optional.empty();
    }
}
