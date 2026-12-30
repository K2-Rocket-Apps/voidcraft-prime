package dev.voidcraft.model.sensor;

/**
 * One datum an observer can learn about a target.
 *
 * <p>This enum is the closed vocabulary of everything Voidcraft plans to disclose about a ship an
 * observer does not own. It is deliberately closed: {@link DisclosureMatrix} requires a row for
 * every constant, so adding a field without deciding its tier, its precision, and whether a role
 * gates it fails the matrix's own construction rather than review.
 *
 * <p>A field names what is disclosed, not how. The same underlying truth appears as several fields
 * when it is disclosed at more than one fidelity — {@link #SHIELD_STRENGTH_BAND} and
 * {@link #SHIELD_REGION_CHARGE} read the same shield bank — because "the observer earned the band
 * but not the number" has to be expressible as a set of fields, not as a note beside one.
 */
public enum KnowledgeField {

    /** Something is there. The one field a bare detection carries. */
    PRESENCE,

    /** The direction to the contact from the observer. */
    BEARING,

    /** How far away, as a band. Never the metre value at any tier. */
    RANGE_BAND,

    /** How large the hull is, as a band. */
    SIZE_BAND,

    /** Whether the contact is under way, as a coarse state. */
    MOTION_STATE,

    /** Estimated world position, quantised, with a stated uncertainty. */
    ESTIMATED_POSITION,

    /** Estimated world velocity, quantised, with a stated uncertainty. */
    ESTIMATED_VELOCITY,

    /** Believed allegiance. Believed, not authoritative: this is what spoofing targets. */
    IFF_RELATION,

    /** Remaining hull integrity, as a band. */
    HULL_INTEGRITY_BAND,

    /** Whether the contact has shields raised at all. */
    SHIELD_PRESENCE,

    /** Remaining shield strength, as a band. */
    SHIELD_STRENGTH_BAND,

    /** Whether the contact carries weapons at all. */
    WEAPON_PRESENCE,

    /** What class of weapon the contact carries. */
    WEAPON_CLASS,

    /** Whether the contact has drives at all. */
    ENGINE_PRESENCE,

    /** Drive output, as a band. */
    ENGINE_OUTPUT_BAND,

    /** The exact shield modulation frequency. Gated: this is what makes a shield bypassable. */
    SHIELD_FREQUENCY_EXACT,

    /** Per-region shield charge, exactly. Gated. */
    SHIELD_REGION_CHARGE,

    /** Ship-local cells of the contact's weapon mounts. Gated. */
    WEAPON_MOUNT_CELLS,

    /** Which components the contact carries. Gated. */
    SUBSYSTEM_INVENTORY,

    /** The health of each of those components. Gated. */
    SUBSYSTEM_HEALTH,

    /** Ship-local cells of those components. Gated, and never disclosed below {@code DEEP}. */
    SUBSYSTEM_CELLS,

    /** Exact reactor output. Gated. */
    REACTOR_OUTPUT_EXACT,

    /** The contact's power network shape. Gated. */
    POWER_TOPOLOGY,

    /** What the contact is carrying. Gated. */
    CARGO_MANIFEST,

    /** How many crew are aboard. Gated. */
    CREW_COUNT,

    /** Where the contact's structure is weakest. Gated. */
    STRUCTURAL_WEAKNESS,

    /** The contact's compartment layout. Gated. */
    INTERNAL_LAYOUT,

    /**
     * Whether the contact is still in the fight (Issue #312): a two-bucket coarse value, in the fight
     * or out of it, never which of mission-killed or destroyed and never why. Disclosed from a
     * classification scan up, like whether it carries weapons. Appended last so every ordinal a
     * contact payload already carries keeps its meaning.
     */
    COMBAT_STATUS,

    /**
     * Whether the contact's exterior shape may be sent to this observer (ADR-0134, milestone M-E): an existence
     * flag from a classification scan up, the gate on the {@code voidcraft:hull_silhouette} channel. The shape itself
     * is never a contact field: it is an exterior-only voxel shell, sent once per change on that channel, coarse
     * (16 cells along the longest axis) at {@code BETTER} and finer (32) at {@code DEEP}. Appended last, as
     * {@link #COMBAT_STATUS} was.
     */
    HULL_SILHOUETTE,

    /**
     * Whether anyone is aboard (ADR-0152 Amendment 9, personnel sensing level 1): an existence flag from a
     * classification scan up, for the SENSORS role. Appended last.
     */
    LIFE_SIGNS_PRESENT,

    /**
     * How many are aboard in each sixth of the hull (Amendment 9, level 2): her length in thirds, each split into an
     * upper and a lower half, banded, from a deep scan, for the SENSORS role. Appended last.
     */
    LIFE_SIGN_REGIONS,

    /**
     * Where each person aboard stands (ADR-0155 D2, personnel sensing level 3): per-person tracks, each quantized to a
     * 2-block grid of a disclosed compartment, at most twice a second, for the TRANSPORTER role from a deep scan with a
     * transporter scan lock held. Never a contact field: tracks travel only in the console's own view, built per
     * observer by {@code PersonnelSensing}, and this row is the gate it reads. Appended last.
     */
    PERSONNEL_TRACKS,

    /** One of six shield sectors facing the observing Tactical ship on its own deep return. */
    SHIELD_ASPECT,

    /** Power setting on an observed hull field emitter bank, only on a deep Tactical return. */
    HULL_POLARIZATION,

    /**
     * Another ship's forming warp field (ADR-0186): read by a warp scanner, by the scanner's class
     * ({@code WarpScannerClasses}), never by a scan tier. Never a contact field: the reading travels on
     * {@code voidcraft:warp_scan} alone, built per player, and her stealth keeps it from those she is hidden from.
     * Appended last.
     */
    WARP_FIELD
}
