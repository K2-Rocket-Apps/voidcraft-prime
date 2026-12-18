package dev.voidcraft.verification.contact;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog.Deformable;
import dev.voidcraft.model.block.BlockTypeId;
import java.util.Objects;

public final class ReplayMaterials {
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
            if (side != 1 && protectedTerrain) throw new IllegalArgumentException("not a terrain target");
            protectedTerrain |= side == 1 && state.equals("Block{minecraft:bedrock}");
            Objects.requireNonNull(resistance);
        }

        public Cell(int side, int x, int y, int z, String state, Resistance resistance) {
            this(side, x, y, z, state, resistance, false);
        }

        public Cell(int side, int x, int y, int z, String state) {
            this(side, x, y, z, state, fromState(state));
        }

        public long cost() {
            return resistance.crush();
        }

        // Historic dumps contain neither hardness nor the component registry. Keep their
        // original terrain estimates and machinery fallback out of the sampled live path.
        private static Resistance fromState(String state) {
            int split = state.indexOf(':');
            var type = new BlockTypeId(state.substring(state.indexOf('{') + 1, split),
                    state.substring(split + 1, state.indexOf('}')));
            var material = CATALOG.resolve(new Sample(type, true, Double.NaN, Double.NaN), false);
            if (!(material instanceof Deformable row))
                throw new IllegalArgumentException("not deformable: " + type);
            if (!row.profile().id().path().equals("hardness_fallback")) return Resistance.from(row);
            return new Resistance(type.namespace().equals("minecraft") ? terrain(type.path()) : 1_600_000, .375);
        }

        private static long terrain(String k) {
            return switch (k) {
                case "stone", "granite", "diorite", "andesite" -> 256000;
                case "snow", "snow_block", "oak_leaves", "spruce_leaves", "birch_leaves" -> 120200;
                case "packed_ice", "ice", "dirt" -> 150500;
                case "gravel", "grass_block" -> 160600;
                case "coal_ore", "iron_ore", "emerald_ore" -> 403000;
                case "spruce_log", "oak_log", "birch_log" -> 302000;
                default -> 1600000;
            };
        }
    }
}
