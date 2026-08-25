package dev.voidcraft.adapter.fabric.projectile;

/**
 * Which committed causal event {@link ProjectileEventPacket} carries.
 *
 * <p>This is a wire-layer type, not a domain type: {@code ProjectileEventPacket.Payload} carries
 * this enum's raw ordinal rather than an instance of it, the same way {@code ShieldImpactPacket}
 * carries {@code regionOrdinal}/{@code severityOrdinal} rather than importing {@code ShieldRegion}
 * or {@code ShieldImpactSeverity}. Its ordinal order is the wire format, so a member may be
 * appended but never reordered or removed.
 */
public enum ProjectileEventKind {

    /** A guided weapon left its tube. */
    LAUNCH,

    /** A guided weapon struck its target. */
    IMPACT,

    /** A guided weapon's flight ended without a hit: fuel, range, or self-destruct. */
    MISS,

    /** Point defense killed a guided weapon in flight. */
    INTERCEPT
}
