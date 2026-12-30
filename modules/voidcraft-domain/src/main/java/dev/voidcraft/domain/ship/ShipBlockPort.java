package dev.voidcraft.domain.ship;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * Authoritative reads of a ship's blocks, and the one way they are allowed to change.
 *
 * <p>Reading and writing are deliberately asymmetric. A read is a query in ship-local coordinates
 * available to any game-thread caller in any phase. A write is a whole {@link BlockMutationPlan}
 * submitted in phase P8 and nowhere else, which is what "block mutation is an authoritative
 * request/transaction surface, never direct arbitrary client or physics-thread access" means in
 * practice.
 *
 * <p>There is no method here that changes one block. That is the point: an interaction resolves
 * into one plan, and ADR-0002 arrived at that shape after a revision in which individually deferred
 * mutations silently reverted a completed repair.
 *
 * <p><b>What this port does not do.</b> It does not check protection, grief limits, salvage rules,
 * or rollback policy. ADR-0002 Decision D7 makes those a Voidcraft-owned gate on every mutation
 * plan, and a gate that lives inside the adapter would be a gate the domain could route around.
 * The application admits a plan; this port applies an admitted one.
 */
@CalledOn(ThreadRole.GAME)
public interface ShipBlockPort {

    /**
     * The ship-local region its blocks occupy.
     *
     * <p><b>This is where an index build starts.</b> ADR-0002 gates {@code DISCOVERED -> ACTIVE} on
     * an index build actually publishing, and ADR-0005 observed a ship loaded at server start with
     * no player present and no structure events to accumulate from — so a rehydrated ship has to be
     * read from scratch, and something has to say where. Without this, every consumer that builds
     * derived state would have to guess a region or be handed one out of band, which is the kind of
     * gap that gets closed by reaching around the API.
     *
     * <p>The region is a bound, not an occupancy map: most cells inside it are empty. A caller walks
     * it in {@link #maxSampleRegionCells()}-sized pieces rather than asking for it whole, which is
     * what keeps an index build proportional to a bounded job rather than to a mega-ship.
     *
     * @param ship the incarnation
     * @return the smallest region known to contain every block of the ship, or a fault
     */
    ShipResult<BlockRegion> extentOf(ShipHandle ship);

    /**
     * Exact occupied block count when the adapter can answer it from bounded resident indexes.
     * Empty means no bounded count is available; lint reports that explicitly.
     */
    default OptionalInt occupiedBlockCountOf(ShipHandle ship) {
        return OptionalInt.empty();
    }

    /**
     * Asks that the cells of {@code region} stay readable and writable for a while, though they are beyond the ship's
     * blocks. A backend need keep only a little round a ship resident (two chunks, on Valkyrien Skies: ADR-0030's
     * fifth amendment), so a caller that writes blocks where she has none yet, as a vessel spawner does with a
     * template wider than its plate, holds that place first. A hold lapses some ticks after the last call, so a
     * caller calls again every tick it is still wanted; a refused or not yet resident cell answers {@code
     * REGION_NOT_RESIDENT} as before, and the caller tries again on a later tick.
     *
     * <p>Grants nothing a write would not otherwise have: it is about what is loaded, not what is allowed.
     *
     * @param ship the incarnation
     * @param region ship-local cells, inclusive
     * @return whether the backend took the hold; a backend that keeps every cell resident takes every one
     */
    default boolean holdResident(ShipHandle ship, BlockRegion region) {
        Objects.requireNonNull(region, "region");
        return true;
    }

    /**
     * Gives the backend the occupied workload of an already materialized construction plan, before its
     * first section is committed. This prepares scale-dependent engine work; it writes no block and grants
     * no mutation permission. The count is the full planned hull, not a repeated section or mutation count.
     * Backends without such preparation keep their existing behavior.
     *
     * @return whether the current incarnation accepted the advisory
     */
    default boolean prepareConstruction(ShipHandle ship, long occupiedBlocks) {
        if (occupiedBlocks < 0) { throw new IllegalArgumentException("negative construction workload"); }
        return true;
    }

    /**
     * The largest region {@link #sampleRegion} will answer for, in cells.
     *
     * <p>ADR-0003 owns the number. This port owns the fact that there is one, that it is visible
     * before the call, and that exceeding it is refused rather than served slowly: a bulk read with
     * no bound is the "all-block-per-tick scan" every governing document in this repository
     * prohibits, wearing an API's clothes.
     *
     * @return the maximum cell count, positive
     */
    long maxSampleRegionCells();

    /**
     * What one ship-local cell contains.
     *
     * @param ship the incarnation
     * @param cell the ship-local cell
     * @return the sample, or {@code REGION_NOT_RESIDENT} when answering would require loading
     *     chunks, or another fault
     */
    ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell);

    /**
     * Movement collision geometry of one resident cell, relative to its cell origin.
     * Empty means no movement collision, distinct from an unreadable cell. A native adapter must
     * override this to report actual partial shapes; occupancy in {@link BlockSample#solid()} is
     * deliberately unchanged. The default supports simple adapters whose solid blocks are full cubes.
     * Like {@link #sample}, this must refuse rather than load a missing chunk.
     */
    default ShipResult<List<BlockCollisionBox>> collisionShape(ShipHandle ship, BlockCell cell) {
        return sample(ship, cell).map(sample -> sample.solid() ? List.of(BlockCollisionBox.FULL_CELL) : List.of());
    }

    /**
     * What a bounded region of ship-local cells contains.
     *
     * @param ship the incarnation
     * @param region the region, no larger than {@link #maxSampleRegionCells()}
     * @return one sample per cell in the region, or {@code REQUEST_TOO_LARGE}, or another fault
     */
    ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region);

    /**
     * Apply an admitted mutation plan, whole or not at all.
     *
     * <p>Legal only in phase P8. Committing anywhere else would change structure that phases P3
     * through P7 have already read as frozen, which is ADR-0002's guarantee G2.
     *
     * @param plan the plan, already admitted against this tick's commit budget
     * @return proof it committed, or {@code EPOCH_SUPERSEDED} when the plan names an incarnation
     *     that has ended, or another fault; a fault means nothing was changed
     */
    @CalledIn(TickPhase.P8_COMMIT)
    ShipResult<CommittedPlan> commit(BlockMutationPlan plan);

    /**
     * Apply an admitted plan without publishing the ordinary structure-listener event.
     *
     * <p>This narrow transaction primitive is only for an enclosing authoritative coordinator
     * which may still have to roll back another resource and which publishes an exact typed
     * invalidation after every resource commits. Using ordinary {@link #commit} inside such a
     * transaction could expose a structure event for blocks that a later component or shield
     * failure restores.
     *
     * @param plan the admitted plan
     * @return proof of the block commit, or a fault meaning nothing changed
     */
    @CalledIn(TickPhase.P8_COMMIT)
    ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan);

    /**
     * Whether {@link #readSection} answers on this port. A port that cannot read a section whole is
     * read a cell at a time through {@link #sampleRegion}, exactly as before (Issue #270).
     *
     * @return true when section reads are supported
     */
    default boolean supportsSectionReads() {
        return false;
    }

    /**
     * Reads one 16-cube section of a ship's block space whole: an empty section without touching its
     * cells, and any other as a palette and an index per cell.
     *
     * <p>Answers exactly what {@link #sampleRegion} would for the same 4,096 cells, and refuses the
     * same way: {@code REGION_NOT_RESIDENT} when the section is not loaded, never a guess. It answers more as well:
     * each palette entry also carries the block's state properties other than its facing
     * ({@link dev.voidcraft.model.block.BlockProperties}, ADR-0144), which a per-cell {@link BlockSample} does not.
     *
     * @param ship the ship
     * @param sectionX section x (cell x floor-divided by 16)
     * @param sectionY section y
     * @param sectionZ section z
     * @return the section, or the reason it could not be read
     * @throws UnsupportedOperationException when {@link #supportsSectionReads()} is false
     */
    default ShipResult<BlockSection> readSection(ShipHandle ship, int sectionX, int sectionY, int sectionZ) {
        throw new UnsupportedOperationException("this block port reads cells, not sections");
    }

    /**
     * Subscribe to structural changes.
     *
     * <p>Registration is a composition-root activity and belongs before the first tick. ADR-0005
     * measured several hundred connectivity events in about two seconds during a 49-block assembly,
     * so a subscriber must be dirty-driven and bounded rather than doing work per event.
     *
     * @param listener the subscriber
     */
    void addStructureListener(ShipStructureListener listener);
}
