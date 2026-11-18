package dev.voidcraft.adapter.fabric.client.ownership;

import java.util.List;

/**
 * The last crew snapshot this client was sent. The Captain's page and the invitation inbox draw it and nothing else.
 */
public final class CrewClientState {

    /**
     * @param id the invitation
     * @param ship the ship's name
     * @param role the offered rank
     * @param inviter who offered it
     * @param expiresAtMillis when the invitation ends
     */
    public record Invite(long id, String ship, String role, String inviter, long expiresAtMillis) {
    }

    /**
     * @param ship the ship's name
     * @param from who offered ownership
     */
    public record TransferOffer(String ship, String from) {
    }

    private static List<Invite> inbox = List.of();
    private static List<TransferOffer> transfers = List.of();
    private static String roster = "";
    private static boolean crewHelm;
    private static boolean crewHull;
    private static boolean captainGrantsOfficer;
    private static String reply = "";
    private static int generation;

    private CrewClientState() {
    }

    /** Drops a previous server's rows when this client disconnects. */
    public static synchronized void clear() {
        inbox = List.of();
        transfers = List.of();
        roster = "";
        crewHelm = false;
        crewHull = false;
        captainGrantsOfficer = false;
        reply = "";
        generation++;
    }

    /**
     * @param rows the invitations just received
     * @param offers ownership offers just received
     */
    public static synchronized void inbox(List<Invite> rows, List<TransferOffer> offers) {
        List<Invite> copy = List.copyOf(rows);
        List<TransferOffer> offered = List.copyOf(offers);
        if (copy.equals(inbox) && offered.equals(transfers)) {
            return;
        }
        inbox = copy;
        transfers = offered;
        generation++;
    }

    /**
     * @param text the roster
     * @param helm whether Crew may open the Helm
     * @param hull whether Crew may edit the hull
     * @param officer whether a Captain may grant Officer
     */
    public static synchronized void desk(String text, boolean helm, boolean hull, boolean officer) {
        if (text.equals(roster) && helm == crewHelm && hull == crewHull && officer == captainGrantsOfficer) {
            return;
        }
        roster = text;
        crewHelm = helm;
        crewHull = hull;
        captainGrantsOfficer = officer;
        generation++;
    }

    /** @param text the server's last answer */
    public static synchronized void reply(String text) {
        reply = text;
        generation++;
    }

    /** @return invitations still open */
    public static synchronized List<Invite> inbox() {
        return inbox;
    }

    /** @return ownership offers still waiting */
    public static synchronized List<TransferOffer> transfers() {
        return transfers;
    }

    /** @return the roster text */
    public static synchronized String roster() {
        return roster;
    }

    /** @return whether Crew may open the Helm */
    public static synchronized boolean crewHelm() {
        return crewHelm;
    }

    /** @return whether Crew may edit the hull */
    public static synchronized boolean crewHull() {
        return crewHull;
    }

    /** @return whether a Captain may grant Officer */
    public static synchronized boolean captainGrantsOfficer() {
        return captainGrantsOfficer;
    }

    /** @return the server's last answer */
    public static synchronized String reply() {
        return reply;
    }

    /** @return a number that changes when the snapshot does */
    public static synchronized int generation() {
        return generation;
    }
}
