package dev.voidcraft.adapter.vs;

/**
 * What a successful developer test-ship spawn produced.
 *
 * <p>Every field is a primitive on purpose. The engine's ship id is a bare {@code long} for the
 * same reason {@link VsShipAdapter#engineIdFor} returns one — ADR-0002's
 * {@code signature-forbid org.valkyrienskies} rule means no Valkyrien Skies object may leave this
 * module, and a caller that wants the Voidcraft identity must wait for the normal discovery pass
 * to mint one rather than being handed a shortcut here.
 *
 * <p><b>There is deliberately no {@code ShipHandle} on this record.</b> At the moment the plate
 * becomes a ship, Voidcraft has no handle for it and must not invent one: the ship is discovered by
 * {@link VsShipAdapter#reconcileLifecycle()} on a later tick, exactly like a ship a player
 * assembled by hand, and it becomes addressable through {@code ShipDirectory} only once that pass
 * has promoted it. Returning an id a developer can correlate against the engine is the honest
 * amount of information this operation has.
 *
 * <h2>The counts are observations, not the plan restated</h2>
 *
 * <p>{@code blockCount} is how many of the plate's own cells the engine actually emptied, counted
 * from the world after assembly — not {@link VsTestShipPlan#PLATE_BLOCK_COUNT}. Reporting the
 * constant would have made the reply a restatement of what this code intended rather than of what
 * happened, and the footprint is the one Valkyrien Skies coupling here that could change without
 * breaking anything loudly: {@code ShipAssemblerItem} iterates hard-coded {@code -3..3} bounds that
 * no registry id or API signature protects.
 *
 * <p>{@code blocksAbsorbedOutsideFootprint} is the other half of that check: cells in the ring just
 * outside the plate that held something before assembly and hold nothing after. On 2.4.11 it is
 * always zero. If a release ever widened the assembler, it would stop being zero, and a developer
 * would be told that their surrounding terrain went into the ship instead of finding out later.
 *
 * @param engineShipId the Valkyrien Skies ship id the engine assigned
 * @param centreX the world x of the plate's centre block, before physics moved it
 * @param centreY the world y of the plate, before physics moved it
 * @param centreZ the world z of the plate's centre block, before physics moved it
 * @param blockCount how many of the plate's cells the engine actually consumed
 * @param blocksAbsorbedOutsideFootprint how many blocks outside the planned footprint disappeared
 */
public record VsTestShipSpawn(
        long engineShipId,
        int centreX,
        int centreY,
        int centreZ,
        int blockCount,
        int blocksAbsorbedOutsideFootprint) {

    /**
     * Whether the engine consumed exactly the footprint this command planned and nothing else.
     *
     * @return true when the assembly matched the plan
     */
    public boolean matchedThePlan() {
        return blockCount == VsTestShipPlan.PLATE_BLOCK_COUNT && blocksAbsorbedOutsideFootprint == 0;
    }
}
