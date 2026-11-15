package dev.voidcraft.bootstrap.match;

import dev.voidcraft.bootstrap.scenario.Blueprint;
import dev.voidcraft.bootstrap.scenario.CrewedShip;
import dev.voidcraft.bootstrap.scenario.EndeavourHull;
import dev.voidcraft.bootstrap.scenario.SandboxScenario;
import dev.voidcraft.bootstrap.scenario.ScenarioStep;
import dev.voidcraft.bootstrap.scenario.StrakeHull;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;

/**
 * A hull ADR-0120 D3 admits to the alpha roster, and how the runtime builds one: by exactly the steps the sandbox
 * and {@code ship spawn} build her with (pad, plate, blueprint, discovery, cores capped by a setup engineer who then
 * stands down), so a match ship is the ship every other test and run has measured.
 */
public enum MatchHull {
    /** The Endeavour: 43 m, every console. */
    ENDEAVOUR("endeavour", "Endeavour", 8),
    /** The USS Strake, STANDARD: about 10k blocks. */
    STRAKE("strake", "Strake", 8);

    private final String id;
    private final String title;
    private final int seats;
    /** Her blocks' ship-local bounds, plate included, worked out once from her blueprint. */
    private volatile BlockRegion bounds;

    MatchHull(String id, String title, int seats) {
        this.id = id;
        this.title = title;
        this.seats = seats;
    }

    /** @return the hull's name in a definition */
    public String id() {
        return id;
    }

    /** @return the hull's name in a ship's match name */
    public String title() {
        return title;
    }

    /** @return the crew consoles she carries, each a seat (ADR-0120 D2) */
    public int seats() {
        return seats;
    }

    /**
     * Her blocks' bounds in her own frame, relative to her plate's centre, the plate included: ship-local {@code +Z}
     * is her bow (ADR-0062), so {@code max().z()} is how far her bow stands ahead of her plate.
     *
     * @return the bounds
     */
    public BlockRegion bounds() {
        BlockRegion known = bounds;
        if (known == null) {
            Blueprint blueprint = switch (this) {
                case ENDEAVOUR -> EndeavourHull.blueprint();
                case STRAKE -> StrakeHull.blueprint();
            };
            // The 7x7 plate she is assembled from is part of her (ADR-0111 D2).
            int minX = -3;
            int minY = 0;
            int minZ = -3;
            int maxX = 3;
            int maxY = 0;
            int maxZ = 3;
            for (BlockCell cell : blueprint.blocks().keySet()) {
                minX = Math.min(minX, cell.x());
                minY = Math.min(minY, cell.y());
                minZ = Math.min(minZ, cell.z());
                maxX = Math.max(maxX, cell.x());
                maxY = Math.max(maxY, cell.y());
                maxZ = Math.max(maxZ, cell.z());
            }
            known = BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ));
            bounds = known;
        }
        return known;
    }

    /**
     * The steps that build one at her spawn, with no pad under her (Issue #315: the arena is in space, where nothing
     * falls), turned so that her bow faces {@code bow}.
     *
     * @param ship her crew record, named with her match name
     * @param prefix the label prefix that keeps her steps apart from another slot's
     * @param dx blocks east of the arena origin
     * @param dz blocks south of the arena origin
     * @param bow where her bow points in the world
     * @return the steps
     */
    List<ScenarioStep> build(CrewedShip ship, String prefix, int dx, int dz, BlockFacing bow) {
        return switch (this) {
            case ENDEAVOUR -> SandboxScenario.endeavour(ship, prefix, dx, dz, bow, false);
            case STRAKE -> SandboxScenario.strake(ship, prefix, dx, dz, bow, false);
        };
    }
}
