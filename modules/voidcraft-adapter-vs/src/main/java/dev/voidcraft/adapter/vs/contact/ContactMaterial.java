package dev.voidcraft.adapter.vs.contact;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog.Deformable;
import java.util.Objects;

/** A contact survey must carry a quote from the authoritative server sample. */
public final class ContactMaterial {
    private ContactMaterial() {}
    private static final MechanicalMaterialCatalog CATALOG =
            new MechanicalMaterialCatalog(new ComponentDiscoveryCatalog());

    public record Resistance(long crush, double slip) {
        public Resistance {
            if (crush <= 0 || !Double.isFinite(slip) || slip < 0)
                throw new IllegalArgumentException("invalid contact material");
        }

        /** Resolve the measured position, including its live hardness and blast resistance. */
        public static Resistance sampled(Sample sample, boolean protectedCell) {
            if (CATALOG.resolve(sample, protectedCell) instanceof Deformable material) return from(material);
            throw new IllegalArgumentException("not a deformable contact: " + sample.type());
        }

        public static Resistance from(Deformable material) {
            var profile = material.profile();
            long crush = profile.crushWork().value();
            return new Resistance(crush, Math.min(profile.frictionCoefficient(),
                    (double) profile.shearWork().value() / crush));
        }
    }

    public record Cell(int side, int x, int y, int z, String state, Resistance resistance,
                       boolean protectedTerrain) {
        public Cell {
            if (side != 0 && side != 1) throw new IllegalArgumentException("invalid contact side");
            Objects.requireNonNull(state);
            if (side != 1 && protectedTerrain) throw new IllegalArgumentException("not a terrain target");
            protectedTerrain |= side == 1 && state.equals("Block{minecraft:bedrock}");
            Objects.requireNonNull(resistance);
        }

        public Cell(int side, int x, int y, int z, String state, Resistance resistance) {
            this(side, x, y, z, state, resistance, false);
        }

        public long cost() {
            return resistance.crush();
        }
    }
}
