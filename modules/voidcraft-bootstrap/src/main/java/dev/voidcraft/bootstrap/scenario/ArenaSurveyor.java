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
 * reach the build limit, touches shipyard space, or has an entity in it. The first survivor wins;
 * if none survives, the scenario refuses to start and says why each was refused.
 *
 * <p>The survey loads the chunks it reads, which on a fresh world means generating them: it is the
 * one slow part of starting a scenario.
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
                ox = sx > 0 ? px + GAP - plan.minDx() : px - GAP - plan.maxDx();
                oz = pz - centreDz;
            } else {
                ox = px - centreDx;
                oz = sz > 0 ? pz + GAP - plan.minDz() : pz - GAP - plan.maxDz();
            }
            origins.add(new int[] {ox, oz});
        }
        return origins;
    }

    /**
     * Surveys the candidates and returns the first usable site.
     *
     * @param stage the world
     * @param request who asked
     * @param plan the room needed
     * @param refusals receives one line per refused candidate
     * @return the site, or empty when none was usable
     */
    static Optional<ArenaSite> survey(
            ScenarioStage stage, ScenarioStartRequest request, ArenaPlan plan, List<String> refusals) {
        Objects.requireNonNull(stage, "stage");
        var limits = stage.buildLimits(request.dimension());
        if (limits.isEmpty()) {
            refusals.add("the dimension " + request.dimension() + " is not loaded");
            return Optional.empty();
        }
        for (int[] origin : candidates(request, plan)) {
            int minX = origin[0] + plan.minDx();
            int maxX = origin[0] + plan.maxDx();
            int minZ = origin[1] + plan.minDz();
            int maxZ = origin[1] + plan.maxDz();
            String where = "arena at x=" + origin[0] + " z=" + origin[1];
            if (stage.touchesShipyard(request.dimension(), minX, minZ, maxX, maxZ)) {
                refusals.add(where + " touches shipyard space");
                continue;
            }
            OptionalInt surface = stage.highestSurface(request.dimension(), minX, minZ, maxX, maxZ);
            if (surface.isEmpty()) {
                refusals.add(where + " could not be read");
                continue;
            }
            int padY = Math.max(surface.getAsInt() + 1, limits.orElseThrow().minY());
            if (padY + plan.height() >= limits.orElseThrow().maxY()) {
                refusals.add(where + " would need to start at y=" + padY + ", too close to the build limit");
                continue;
            }
            ArenaSite site = new ArenaSite(request.dimension(), origin[0], padY, origin[1], plan);
            BlockRegion volume = site.volume();
            if (stage.anyEntityIn(request.dimension(), volume, request.player())) {
                refusals.add(where + " has something standing in it");
                continue;
            }
            return Optional.of(site);
        }
        return Optional.empty();
    }
}
