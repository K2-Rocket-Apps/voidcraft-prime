package dev.voidcraft.application.station;

import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.time.TickStamp;

/**
 * A server seat that gives its station up to the crew (ADR-0087).
 *
 * <p>ENGAGE ALL holds the Helm and Tactical leases through server seats, exactly as a scripted crew
 * does. A crew member who takes either console's controls must get them, and the automation must
 * stand down, because the crew outranks the automation. {@link StationGateway#acquire} and
 * {@link StationGateway#reclaim} ask this before they take a crew seat's lease.
 *
 * <p><b>A yielding seat holds a role of a ship, not one console (ADR-0100).</b> A hull may carry several Helm
 * or Tactical consoles — the USS Cosco has two bridges of seven — but her flight control is one token and her
 * automation one engagement, so the crew take them back at whichever console of the role they press. The
 * {@code station} a yield is asked about is the console the claimant is seated at; the seat that gives way may be
 * at another console of the same role on the same ship.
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
     * Gives a role up to a crew seat, if a yielding seat holds it: at this station, or at any other console of the
     * same role on the same ship (ADR-0100).
     *
     * @param station the station the crew seat is seated at, and is claiming
     * @param claimant the crew seat claiming it
     * @param claim why
     * @param tick the claiming tick
     * @return true when a yielding seat held the role and has released it
     */
    boolean yieldStation(StationId station, SessionKey claimant, Claim claim, TickStamp tick);

    /**
     * Whether a session is one of this owner's own seats, the kind {@link #yieldStation} gives up. The gateway asks
     * it so that a crew seat is made to wait for nobody but them: a claim at a console another crew member holds
     * stands nothing down, because it could not take the console afterwards (ADR-0100).
     *
     * @param session the session
     * @return true for a seat this owner holds a station through; false by default
     */
    default boolean ownsSession(SessionKey session) {
        return false;
    }

    /**
     * Whether a seat that yields only to a deliberate claim holds a station's role: one a crew member who merely
     * sits down at the console watches rather than takes (ADR-0096 D5). ENGAGE ALL is one, so a player who
     * clicked out and comes back to see how the fight goes does not stop it by opening the console — whichever of
     * the ship's consoles of that role it is (ADR-0100); a DISENGAGE press, or any other control, still takes it
     * back through {@link #yieldStation}.
     *
     * @param station the station
     * @return true when such a seat holds its role on the station's ship; false by default, so sitting down takes
     *     the controls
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

            @Override
            public boolean ownsSession(SessionKey session) {
                for (LeaseYield owner : chain) {
                    if (owner.ownsSession(session)) {
                        return true;
                    }
                }
                return false;
            }
        };
    }
}
