package dev.voidcraft.domain.damage;

import dev.voidcraft.domain.collision.ContactDamagePlan;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;

/**
 * Server-only P7 input. The caller supplies current frame binding and residual EU after its
 * defensive phases. The crush plan itself uses joules and already fixes the per-cell integrity.
 */
public record ContactDamageRequest(ContactDamagePlan plan, long frameVersion, int hullEnergy,
        Layer shield, Layer hullField) {
    public enum Layer {
        NOT_CONSULTED,
        CONSULTED_UPSTREAM
    }

    public ContactDamageRequest {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(shield, "shield");
        Objects.requireNonNull(hullField, "hullField");
        if (!plan.absorption().isEmpty()) {
            hullField = Layer.CONSULTED_UPSTREAM;
        }
        if (frameVersion <= 0 || hullEnergy < 0 || hullEnergy > MaterialProfile.MAX_ENERGY) {
            throw new IllegalArgumentException("invalid CONTACT frame or energy");
        }
    }

    public ShipHandle ship() {
        return plan.patch().target();
    }

    public DamageKind kind() {
        return DamageKind.CONTACT;
    }

    public DamageProvenance provenance() {
        return DamageProvenance.collision(plan.patch().source());
    }
}
