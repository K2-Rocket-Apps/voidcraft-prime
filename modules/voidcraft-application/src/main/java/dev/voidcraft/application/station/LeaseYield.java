package dev.voidcraft.application.station;

import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.time.TickStamp;

/**
 * A server seat that gives its station up to the crew (ADR-0087).
 *
 * <p>ENGAGE ALL holds the Helm and Tactical leases through server seats, exactly as a scripted crew
 * does. A crew member who takes either console's controls must get them, and the automation must
 * stand down, because the crew outranks the automation. {@link StationGateway#acquire} asks this when
 * the station protocol refuses a crew seat {@code NO_CONTROL_LEASE}: if the seat holding the station is
 * one that yields, it stands down, releasing its lease, and the acquisition is tried once more. The
 * protocol itself is unchanged — an exclusive station held by anybody who does not yield is still
 * refused.
 */
@FunctionalInterface
public interface LeaseYield {

    /** Nothing yields: the protocol's answer stands. */
    LeaseYield NONE = (station, claimant, claim, tick) -> false;

    /** Why a crew seat is claiming a station. */
    enum Claim {
        /** It sat down at the console, or pressed one of its controls: it takes the controls. */
        TOOK_CONTROLS,
        /** It pressed Disengage: it asks the automation to stand down. */
        DISENGAGE
    }

    /**
     * Gives a station up to a crew seat, if a yielding seat holds it.
     *
     * @param station the station being claimed
     * @param claimant the crew seat claiming it
     * @param claim why
     * @param tick the claiming tick
     * @return true when a yielding seat held the station and has released it
     */
    boolean yieldStation(StationId station, SessionKey claimant, Claim claim, TickStamp tick);

    /**
     * Whether a seat that yields only to a deliberate claim holds a station: one a crew member who merely
     * sits down at the console watches rather than takes (ADR-0096 D5). ENGAGE ALL is one, so a player who
     * clicked out and comes back to see how the fight goes does not stop it by opening the console; a
     * DISENGAGE press, or any other control, still takes it back through {@link #yieldStation}.
     *
     * @param station the station
     * @return true when such a seat holds it; false by default, so sitting down takes the controls
     */
    default boolean watchedOnSit(StationId station) {
        return false;
    }

    /**
     * Several yielding seat owners asked in turn, the first that yields answering: ENGAGE ALL, then a
     * kept course (ADR-0091).
     *
     * @param owners the owners, in the order they are asked
     * @return the chain
     */
    static LeaseYield first(LeaseYield... owners) {
        java.util.List<LeaseYield> chain = java.util.List.of(owners);
        return new LeaseYield() {
            @Override
            public boolean yieldStation(StationId station, SessionKey claimant, Claim claim, TickStamp tick) {
                for (LeaseYield owner : chain) {
                    if (owner.yieldStation(station, claimant, claim, tick)) {
                        return true;
                    }
                }
                return false;
            }

            @Override
            public boolean watchedOnSit(StationId station) {
                for (LeaseYield owner : chain) {
                    if (owner.watchedOnSit(station)) {
                        return true;
                    }
                }
                return false;
            }
        };
    }
}
