package dev.voidcraft.contract.power;

/**
 * One ship's reactor/thermal aggregate for one observer, carried on the ADR-0003
 * {@code topology-summary} stream class.
 *
 * <p>Aggregate-only by ADR-0017 D9: reactor counts, summed watts, worst alarm, and per-mille
 * extremes. No node ids, cells, members, or routes — an opposing client cannot learn where a
 * reactor sits or which breaker is about to trip. An unauthorized observer receives
 * {@link #omitted()}.
 *
 * @param available whether the observer is entitled to this projection at all
 * @param reactorCount reactors on the ship
 * @param outputWatts summed ramped output ceilings
 * @param declaredWatts summed declared generation capacity
 * @param worstAlarmOrdinal the worst {@code ThermalAlarmLevel} ordinal any reactor reports
 * @param hottestHeatPermille hottest reactor's heat as per-mille of its damage threshold
 * @param lowestCoolantPermille lowest reactor coolant as per-mille of its capacity
 * @param overloadedNetworkCount published networks currently over their carrying rating
 * @param queuedTripCount protective breaker trips awaiting the bounded commit
 */
public record ReactorShipProjection(
        boolean available,
        int reactorCount,
        int outputWatts,
        int declaredWatts,
        int worstAlarmOrdinal,
        int hottestHeatPermille,
        int lowestCoolantPermille,
        int overloadedNetworkCount,
        int queuedTripCount) {

    public ReactorShipProjection {
        if (!available && (reactorCount != 0 || outputWatts != 0 || declaredWatts != 0
                || worstAlarmOrdinal != 0 || hottestHeatPermille != 0
                || lowestCoolantPermille != 0 || overloadedNetworkCount != 0
                || queuedTripCount != 0)) {
            throw new IllegalArgumentException("an omitted projection cannot carry any field");
        }
        if (reactorCount < 0 || outputWatts < 0 || declaredWatts < 0 || worstAlarmOrdinal < 0
                || hottestHeatPermille < 0 || lowestCoolantPermille < 0
                || overloadedNetworkCount < 0 || queuedTripCount < 0) {
            throw new IllegalArgumentException("projection terms must not be negative");
        }
    }

    /**
     * An omitted projection: unauthorized observers receive this, not redacted rows.
     *
     * @return no counts, no watts, no alarms
     */
    public static ReactorShipProjection omitted() {
        return new ReactorShipProjection(false, 0, 0, 0, 0, 0, 0, 0, 0);
    }
}
