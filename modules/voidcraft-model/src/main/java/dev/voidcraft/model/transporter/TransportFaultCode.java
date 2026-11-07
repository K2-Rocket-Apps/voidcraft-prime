package dev.voidcraft.model.transporter;

import java.util.Locale;

/**
 * Why a transport was refused or cancelled (plan section 4.6).
 *
 * <p>Append only: the ordinal is carried on the console view's wire ({@code voidcraft:transporter_view}). Each value
 * has a lang key ({@link #translationKey()}) and, once Lumen's tools exist, an explanation. The values here are the
 * ones the first transport phases (T3, T4) can produce, including {@link #COOLING_DOWN} and
 * {@link #RELOCATION_FAILED}, which ADR-0152 amendment 1 adds to the plan's list; later phases append theirs.
 */
public enum TransportFaultCode {

    /** The installation's core is missing, destroyed or unserved. */
    CORE_OFFLINE,
    /** The core is too damaged for this operation. */
    CORE_DAMAGED,
    /** The core is not served enough to pre-charge or idle. */
    POWER_INSUFFICIENT,
    /** Power fell below the idle floor during the sequence. */
    POWER_INTERRUPTED,
    /** The installation is past its heat trip. */
    OVERHEATED,
    /** The installation is still cooling down from its last operation. */
    COOLING_DOWN,
    /** The station session lacks the role or lease. */
    NOT_AUTHORIZED,
    /** The requester is not crew of the ship. */
    NOT_CREW,
    /** The server's or match's rules forbid this transport. */
    MATCH_RULES,
    /** No operational pad is free for the passengers. */
    NO_PAD_FREE,
    /** A pad's standing cells are blocked. */
    PAD_OBSTRUCTED,
    /** A pad that needs an emitter has none working above it. */
    EMITTER_DAMAGED,
    /** The operation needs a working pattern buffer. */
    BUFFER_REQUIRED,
    /** The lock was lost. */
    LOCK_LOST,
    /** The lock is below the stable threshold. */
    LOCK_TOO_WEAK,
    /** The destination is beyond the core's range. */
    OUT_OF_RANGE,
    /** A raised shield region of the source ship is on the beam's path. */
    SHIELD_BLOCKED_SOURCE,
    /** A raised shield region of the destination ship is on the beam's path. */
    SHIELD_BLOCKED_DESTINATION,
    /** A shield region came up on the path before the commit. */
    SHIELD_RESTORED,
    /** The destination's standing cells are unsafe (solid, no floor, hazard). */
    DESTINATION_UNSAFE,
    /** Someone is standing in the destination's cells. */
    DESTINATION_OCCUPIED,
    /** The destination ship or level is not loaded or not ready. */
    TARGET_NOT_READY,
    /** The destination ship no longer exists. */
    TARGET_DESTROYED,
    /** A passenger moved off their slot, or did something that ends their part. */
    ACTOR_INTERRUPTED,
    /** A passenger died. */
    ACTOR_DEAD,
    /** A passenger disconnected. */
    ACTOR_DISCONNECTED,
    /** A passenger declined or did not confirm. */
    CONSENT_REVOKED,
    /** Moving this person would be involuntary, which this operation is not. */
    INVOLUNTARY_DISABLED,
    /** The journal intent was not durable in time. */
    JOURNAL_NOT_DURABLE,
    /** The request names an operation, target or epoch that is no longer current. */
    STALE_OPERATION,
    /** Too many requests. */
    RATE_LIMITED,
    /** The relocation itself failed in the adapter; the passenger is wherever it left them. */
    RELOCATION_FAILED,
    /** Nobody is standing on the source pad to send (ADR-0152 Amendment 3). */
    NO_PASSENGER,
    /** No source and destination pad has been chosen (ADR-0152 Amendment 3). */
    NO_TARGET,
    /** The installation already has an operation in its sequence (ADR-0152 Amendment 3). */
    OPERATION_IN_PROGRESS,
    /** The installation is in STANDBY (ADR-0152 Amendment 3). */
    STANDBY,
    /** A raised shield region of a ship between the two ends blocks the beam (ADR-0152 Amendment 4). */
    SHIELD_BLOCKED_PATH,
    /** The communicator is not paired, was revoked, or is not genuine (ADR-0152 Amendment 8). */
    COMMUNICATOR_UNPAIRED,
    /** The holder has not agreed to be beamed: a prompt was sent (Amendment 8). */
    CONSENT_REQUIRED,
    /** The holder refused, or did not answer in time (Amendment 8). */
    CONSENT_DENIED,
    /** No emergency condition holds for an emergency extraction (Amendment 8). */
    NO_EMERGENCY,
    /** A transporter inhibitor covers the passenger's end (Amendment 9). */
    INHIBITED_SOURCE,
    /** A transporter inhibitor covers the destination (Amendment 9). */
    INHIBITED_DESTINATION,
    /** No transporter scan of that ship is held, or not for long enough (ADR-0155 D2). */
    NO_SCAN,
    /** That life sign is not tracked now: never seen, lost, or in a room not disclosed (ADR-0155 D2). */
    NO_TRACK,
    /** An involuntary transport needs a level-4 pattern lock on the person (ADR-0155 D2, ADR-0156 D4). */
    PATTERN_LOCK_REQUIRED,
    /** The person carries an active scrambler (plan section 5.11). */
    SCRAMBLED,
    /** The observer's sensors are jammed too hard to track a person (ADR-0155 D4). */
    JAMMED,
    /** An involuntary transport needs the Captain's authorization within the last 60 s (ADR-0156 D4). */
    AUTHORIZATION_REQUIRED,
    /** That person was the target of an involuntary attempt too recently (ADR-0156 D4). */
    TARGET_IMMUNE,
    /** No brig receiver is free, powered and bound to the installation (plan section 5.12). */
    BRIG_UNAVAILABLE,
    /** A landing in open vacuum needs the server's involuntary.vacuum rule, or the person's sealed suit (11.4). */
    VACUUM_FORBIDDEN,
    /** No transport inhibitor has that key on the ship (plan section 5.8). */
    NO_INHIBITOR,
    /** The transport beacon is destroyed, depleted or not the side's (plan section 5.9). */
    BEACON_OFFLINE,
    /** The communicator's cell is empty: it must be recharged at an armory rack or a transporter console (5.10). */
    COMMUNICATOR_DEPLETED,
    /** The crew member is not carrying the communicator, so there is no signal to lock on (plan section 9.3). */
    COMMUNICATOR_NOT_CARRIED,
    /** The destination is in a room the server's rules mark {@code no_transport} (plan section 11.2, D-12). */
    NO_TRANSPORT_ROOM,
    /** The destination is a protected spawn or within 2 cells of a match side's respawn point (plan section 11.2). */
    PROTECTED_SPAWN,
    /** The landing is in vacuum and the operator has not acknowledged the hazard (plan section 7.2). */
    VACUUM_NOT_ACKNOWLEDGED,
    /** The landing turned to vacuum, or is in it, and a passenger wears no sealed suit (plan section 7.4). */
    VACUUM_UNSUITED,
    /** A space deployment from a ship that is not in space, where open space beside her would be a fall (T15). */
    NOT_IN_SPACE;

    /** @return the lang key, {@code voidcraft.transporter.fault.<name>} */
    public String translationKey() {
        return "voidcraft.transporter.fault." + name().toLowerCase(Locale.ROOT);
    }

    /** @return true for a fault that is the operator's or the ship's state, false for one a passenger caused */
    public boolean isInstallationFault() {
        return switch (this) {
            case ACTOR_INTERRUPTED, ACTOR_DEAD, ACTOR_DISCONNECTED, CONSENT_REVOKED, CONSENT_DENIED, SCRAMBLED,
                    TARGET_IMMUNE -> false;
            default -> true;
        };
    }
}
