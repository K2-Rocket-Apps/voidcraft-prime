package dev.voidcraft.contract.systems;

/**
 * The whole hull's power budget, summed over every network.
 *
 * <p>Watts ride rounded to three significant figures, so a solver answer that moves by a few watts a
 * tick is not a change a display can show, and change-only delivery does not see one.
 *
 * @param available whether the hull has a published power topology at all
 * @param networks how many power networks the topology holds
 * @param isolatedNodes power nodes cut off from every network
 * @param generationCapacityWatts the declared output of every connected generator
 * @param generationWatts what the generators were asked for this tick
 * @param demandWatts what every connected consumer declared
 * @param servedWatts what the consumers were given
 * @param storageCapacity the declared capacity of every connected store, in watt-ticks
 * @param storedPermille the energy held in those stores against their capacity, in
 *     {@link ShipSystemsProjection#DISPLAY_STEP_PERMILLE} steps
 */
public record SystemsPowerSummary(
        boolean available,
        int networks,
        int isolatedNodes,
        int generationCapacityWatts,
        int generationWatts,
        int demandWatts,
        int servedWatts,
        int storageCapacity,
        int storedPermille) {

    public SystemsPowerSummary {
        ShipSystemsProjection.requireRange(networks, 0, ShipSystemsProjection.MAXIMUM_COUNT, "networks");
        ShipSystemsProjection.requireRange(
                isolatedNodes, 0, ShipSystemsProjection.MAXIMUM_COUNT, "isolatedNodes");
        ShipSystemsProjection.requireRange(generationCapacityWatts, 0, Integer.MAX_VALUE, "generationCapacityWatts");
        ShipSystemsProjection.requireRange(generationWatts, 0, Integer.MAX_VALUE, "generationWatts");
        ShipSystemsProjection.requireRange(demandWatts, 0, Integer.MAX_VALUE, "demandWatts");
        ShipSystemsProjection.requireRange(servedWatts, 0, Integer.MAX_VALUE, "servedWatts");
        ShipSystemsProjection.requireRange(storageCapacity, 0, Integer.MAX_VALUE, "storageCapacity");
        ShipSystemsProjection.requirePermille(storedPermille, "storedPermille");
        if (!available && (networks != 0 || isolatedNodes != 0 || generationCapacityWatts != 0
                || generationWatts != 0 || demandWatts != 0 || servedWatts != 0 || storageCapacity != 0
                || storedPermille != 0)) {
            throw new IllegalArgumentException("an unavailable power summary cannot carry any field");
        }
    }

    /**
     * The summary of a hull with no published power topology.
     *
     * @return an unavailable summary
     */
    public static SystemsPowerSummary unavailable() {
        return new SystemsPowerSummary(false, 0, 0, 0, 0, 0, 0, 0, 0);
    }
}
