package dev.voidcraft.client.shield;

/**
 * The four things Issue #151 says a crew must be able to tell apart at a glance: a region absorbed
 * a hit, is overloading, has collapsed, or has come back up.
 *
 * <p>Distinct from {@link dev.voidcraft.model.shield.ShieldImpactSeverity}, which grades one hit's
 * energy, and from {@link dev.voidcraft.model.shield.ShieldPresentationTransition}, which is the
 * wire's reason for sending a packet at all. This is the client's own vocabulary for what a region
 * currently looks like, used by {@link ShieldImpactEffects} to pick a drawing routine and by
 * {@link ShieldImpactEffects.ImpactCue} to give the audio pass a hook per outcome.
 */
public enum ShieldPresentationKind {

    /** An ordinary hit the region absorbed, including a per-hit overload-severity one. */
    ABSORPTION,

    /** The region's field flickering and desaturating under a committed, sustained alarm state. */
    OVERLOAD,

    /** A single hard flash, then the field held dark until the simulation says otherwise. */
    COLLAPSE,

    /** The field fading back in after a collapsed region recovers. */
    RECOVERY
}
