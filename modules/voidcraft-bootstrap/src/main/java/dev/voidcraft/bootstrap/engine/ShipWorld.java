package dev.voidcraft.bootstrap.engine;

import dev.voidcraft.application.scenario.ShipLoad;
import dev.voidcraft.domain.atmosphere.DecompressionEntityPort;
import dev.voidcraft.domain.collision.CollisionBodyPort;
import dev.voidcraft.domain.collision.CollisionGeometryPort;
import dev.voidcraft.domain.collision.CollisionMaterialPort;
import dev.voidcraft.domain.collision.CollisionStepRing;
import dev.voidcraft.domain.vessel.ShipConstructionPort;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * The ships of one running server. Only the composition root holds the whole of it: it hands each system the port, and
 * each hook the smallest of these interfaces, that covers what it does.
 */
public interface ShipWorld extends DistantShips, ProjectedShips, ShipMoves, ShipUpkeep, ShipDiagnostics {

    /**
     * Keeps the named ship's blocks available to a build or scan.
     *
     * @param ship the owner of the coordinates
     * @param box the rectangle in that ship's storage
     * @return a load to release when the caller is done
     */
    ShipLoad keepLoaded(ShipKey ship, ShipLoad.Box box);

    /** @return in-engine support when the ship simulation owns deck motion */
    Optional<CrewHold> crewSupport();

    /** @return what lost air does to whoever and whatever stands in it */
    DecompressionEntityPort entityEffects();

    /** @return the physics steps' recorded contacts, in the order they happened */
    CollisionStepRing collisionWitnessSteps();

    /** @return the shapes contacts are checked against; it never loads a chunk */
    CollisionGeometryPort collisionGeometry();

    /** @return what the blocks at a contact are made of */
    CollisionMaterialPort collisionMaterials();

    /** @return the bodies the developer collision range launches and measures, a new set on every call */
    CollisionBodyPort collisionRangeBodies();

    /** @return the builder of vessels declared as content (ADR-0111), a new one on every call */
    ShipConstructionPort construction();

    /** @return the builder of scenario, match and developer ships */
    ShipPlates plates();

    /**
     * Whether a place in a level is where the engine keeps ship blocks, loaded ship or not. A block that no live ship
     * owns asks this to tell "her ship is still loading" from "not on a ship at all" (ADR-0148).
     *
     * @param level the level
     * @param pos the block
     * @return whether it is ship storage
     */
    boolean inShipyard(ServerLevel level, BlockPos pos);
}
