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
 * @param engineShipId the Valkyrien Skies ship id the engine assigned
 * @param centreX the world x of the plate's centre block, before physics moved it
 * @param centreY the world y of the plate, before physics moved it
 * @param centreZ the world z of the plate's centre block, before physics moved it
 * @param blockCount how many blocks were handed to the assembler
 */
public record VsTestShipSpawn(
        long engineShipId,
        int centreX,
        int centreY,
        int centreZ,
        int blockCount) {
}
