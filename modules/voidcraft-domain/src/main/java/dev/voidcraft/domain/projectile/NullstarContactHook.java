package dev.voidcraft.domain.projectile;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;

/**
 * Where an armed Nullstar warhead hands its locked budget at contact (ADR-0151).
 *
 * <p>{@link ProjectileSystem} calls this <em>instead of</em> submitting a BLAST {@code
 * DamageRequest} or a terrain explosion for a Nullstar round: on a foreign ship cell or shield
 * face, on a world block, and on lifetime expiry within {@code NullstarTuning.EXPIRY_FUSE_CELLS}
 * of a solid. The detonation system that spends the budget through shield, polarization, crew,
 * armour and the radial wave implements it; this interface only fixes the hand-off.
 *
 * <p>Called on the game thread in P7. An implementation must not re-enter {@link
 * ProjectileSystem}; a throw is swallowed and counted like an effect-hook failure.
 */
@FunctionalInterface
public interface NullstarContactHook {

    /** The unwired default: the round is consumed and its budget dropped. */
    NullstarContactHook NONE = (key, grade, budget, dimension, impact, velocity, struck, provenance, tick) -> {
    };

    /**
     * One Nullstar contact.
     *
     * @param key the consumed round
     * @param grade the launching mount's class, which selects its {@code NullstarTuning}
     * @param budget the locked shot EU the detonation may spend, never more
     * @param dimension where it detonated
     * @param impact the contact point (shield strike point, hull cell centre or world block hit)
     * @param velocity the round's world velocity at contact, the punch corridor's axis
     * @param struck the ship struck, empty for terrain contact
     * @param provenance the firing actor, carried onto every resulting damage request
     * @param tick the detonating tick
     */
    void onContact(
            ProjectileKey key,
            ComponentGrade grade,
            int budget,
            DimensionKey dimension,
            WorldPoint impact,
            WorldVector velocity,
            Optional<ShipHandle> struck,
            Optional<DamageProvenance> provenance,
            TickStamp tick);
}
