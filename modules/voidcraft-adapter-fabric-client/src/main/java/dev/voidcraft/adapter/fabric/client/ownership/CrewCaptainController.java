package dev.voidcraft.adapter.fabric.client.ownership;

import dev.voidcraft.adapter.fabric.ownership.CrewChannels;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The Captain crew page's presses, without Minecraft widgets. The server still decides every permission; this only
 * chooses which {@link CrewChannels} verb to send and whether a transfer needs a second confirm click.
 */
public final class CrewCaptainController {

    /** How long a Transfer confirm stays armed. */
    public static final long CONFIRM_MILLIS = 3_000L;

    private static final List<String> ROLES = List.of("guest", "crew", "officer", "captain");

    private String role = "crew";
    private String transferArmed = "";
    private long transferArmedAt;
    private String removeArmed = "";
    private long removeArmedAt;

    /** @return the role a Set press would send */
    public String selectedRole() {
        return role;
    }

    /** @return the next role in the grantable cycle */
    public String cycleRole() {
        int at = ROLES.indexOf(role);
        role = ROLES.get((at + 1) % ROLES.size());
        return role;
    }

    /**
     * @param player the typed name
     * @return the invite action
     */
    public Optional<Action> invite(String player, String rank) {
        String name = clean(player);
        String chosen = clean(rank).toLowerCase(Locale.ROOT);
        if (name.isEmpty() || chosen.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Action(CrewChannels.INVITE, name, chosen, 0L));
    }

    /**
     * First press arms a confirm for {@link #CONFIRM_MILLIS}; the second press within that window removes.
     *
     * @param player the typed name
     * @param nowMillis wall clock
     * @return empty while armed, or the remove action once confirmed
     */
    public Optional<Action> remove(String player, long nowMillis) {
        String name = clean(player);
        if (name.isEmpty()) {
            removeArmed = "";
            return Optional.empty();
        }
        if (name.equals(removeArmed) && nowMillis - removeArmedAt < CONFIRM_MILLIS) {
            removeArmed = "";
            return Optional.of(new Action(CrewChannels.REMOVE, name, "", 0L));
        }
        removeArmed = name;
        removeArmedAt = nowMillis;
        return Optional.empty();
    }

    /**
     * Sends remove immediately. The live harness and `/shipcrew` already confirm out of band; the page button uses
     * {@link #remove(String, long)} instead.
     *
     * @param player the typed name
     * @return the remove action
     */
    public Optional<Action> removeNow(String player) {
        String name = clean(player);
        if (name.isEmpty()) {
            return Optional.empty();
        }
        removeArmed = "";
        return Optional.of(new Action(CrewChannels.REMOVE, name, "", 0L));
    }

    /** @return whether Remove is waiting for a second click for this name */
    public boolean removeConfirming(String player, long nowMillis) {
        String name = clean(player);
        return !name.isEmpty() && name.equals(removeArmed) && nowMillis - removeArmedAt < CONFIRM_MILLIS;
    }

    /**
     * @param player the typed name
     * @return the cancel-invitation action
     */
    public Optional<Action> cancel(String player) {
        String name = clean(player);
        if (name.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Action(CrewChannels.CANCEL, name, "", 0L));
    }

    /**
     * @param player the typed name
     * @return the role-change action using {@link #selectedRole()}
     */
    public Optional<Action> setRole(String player) {
        String name = clean(player);
        if (name.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Action(CrewChannels.ROLE, name, role, 0L));
    }

    /**
     * First press arms a confirm for {@link #CONFIRM_MILLIS}; the second press within that window sends the offer.
     *
     * @param player the typed member name
     * @param nowMillis wall clock
     * @return empty while armed, or the transfer action once confirmed
     */
    public Optional<Action> transfer(String player, long nowMillis) {
        String name = clean(player);
        if (name.isEmpty()) {
            transferArmed = "";
            return Optional.empty();
        }
        if (name.equals(transferArmed) && nowMillis - transferArmedAt < CONFIRM_MILLIS) {
            transferArmed = "";
            return Optional.of(new Action(CrewChannels.TRANSFER, name, "", 0L));
        }
        transferArmed = name;
        transferArmedAt = nowMillis;
        return Optional.empty();
    }

    /** @return whether Transfer is waiting for a second click for this name */
    public boolean transferConfirming(String player, long nowMillis) {
        String name = clean(player);
        return !name.isEmpty() && name.equals(transferArmed) && nowMillis - transferArmedAt < CONFIRM_MILLIS;
    }

    /** Clears an armed Transfer confirm without sending. */
    public void clearTransfer() {
        transferArmed = "";
        transferArmedAt = 0L;
    }

    /**
     * Withdraw invitation, or clear an armed Transfer when that confirm is showing.
     *
     * @param player the typed name
     * @param nowMillis wall clock
     * @return empty when only the transfer arm was cleared
     */
    public Optional<Action> withdrawOrClearTransfer(String player, long nowMillis) {
        if (transferConfirming(player, nowMillis)) {
            clearTransfer();
            return Optional.empty();
        }
        return cancel(player);
    }

    /** @return leave-ship action */
    public Action leave() {
        return new Action(CrewChannels.LEAVE, "", "", 0L);
    }

    /**
     * @param which helm, hull or officer
     * @param on the new switch state
     * @return the policy action
     */
    public Action policy(String which, boolean on) {
        return new Action(CrewChannels.POLICY, which, on ? "on" : "off", 0L);
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    /**
     * @param verb {@link CrewChannels} action
     * @param name player name or switch name
     * @param role rank or on/off
     * @param id invitation id
     */
    public record Action(int verb, String name, String role, long id) {
    }
}
