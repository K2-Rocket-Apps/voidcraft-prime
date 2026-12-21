package dev.voidcraft.adapter.vs.contact;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog.Deformable;
import dev.voidcraft.model.block.BlockCollisionBox;
import java.util.Objects;
import java.util.regex.Pattern;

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
                       boolean protectedTerrain, BlockCollisionBox shape) {
        public Cell {
            if (side != 0 && side != 1) throw new IllegalArgumentException("invalid contact side");
            Objects.requireNonNull(state);
            if (side != 1 && protectedTerrain) throw new IllegalArgumentException("not a terrain target");
            protectedTerrain |= side == 1 && state.equals("Block{minecraft:bedrock}");
            Objects.requireNonNull(resistance);
            Objects.requireNonNull(shape);
            if (shape.minX() < 0 || shape.minY() < 0 || shape.minZ() < 0
                    || shape.maxX() > 1 || shape.maxY() > 1 || shape.maxZ() > 1)
                throw new IllegalArgumentException("shape extends outside indexed cell");
        }

        public Cell(int side, int x, int y, int z, String state, Resistance resistance, boolean protectedTerrain) {
            this(side, x, y, z, state, resistance, protectedTerrain, BlockCollisionBox.FULL_CELL);
        }

        /** Refuse unsupported shapes before claiming a pair. Do not fill cavities or duplicate work. */
        public static Cell sampled(int side, int x, int y, int z, String state, Sample sample) {
            if (sample.shape().size() != 1)
                throw new IllegalArgumentException("expected one solid box for " + sample.type());
            return new Cell(side, x, y, z, state, Resistance.sampled(sample, false), false, sample.shape().get(0));
        }

        // Exact idle states reported by the pad, emitter and machine block classes.
        // Losing power after a hull cut changes only the condition indicator.
        private static final String POWER = "condition=(?:active|offline)";
        private static final Pattern IDLE = Pattern.compile("Block[{]voidcraft:(?:"
                + "transporter_pad}\\[" + POWER
                + "|transporter_emitter}\\[" + POWER + ",facing=(?:up|down|north|south|east|west)"
                + "|(?:transporter_core_light|(?:transporter_core|pattern_buffer)"
                + "(?:_capital|_supercapital|_strategic)?)"
                + "}\\[charge=[0-4]," + POWER + ",facing=(?:north|south|east|west)"
                + "),motion=idle]");

        // ReactorCoreBlock.HEAT is the displayed band of an already committed heat value.
        private static final Pattern CORE = Pattern.compile(
                "Block[{]voidcraft:reactor_core(?:_light|_capital|_supercapital|_strategic)?}\\[heat=[0-3]]");

        // Preserve material history across display-only changes. Edit authorization
        // still requires a fresh survey and exact world identity.
        boolean sameStructure(String next) {
            if (state.equals(next)) return true;
            if (state.endsWith(",motion=idle]") && IDLE.matcher(state).matches()) {
                return state.contains("condition=active,")
                        ? state.replace("condition=active,", "condition=offline,").equals(next)
                        : state.replace("condition=offline,", "condition=active,").equals(next);
            }
            if (next.length() != state.length() || !state.startsWith("Block{voidcraft:")) return false;
            int level;
            if (state.startsWith("Block{voidcraft:power_conduit}[load=")
                    || state.startsWith("Block{voidcraft:power_conduit_supercapital}[load=")
                    || state.startsWith("Block{voidcraft:power_conduit_strategic}[load=")
                    || (state.startsWith("Block{voidcraft:reactor_core") && CORE.matcher(state).matches())) {
                level = state.indexOf('=') + 1;
                if (level + 2 != state.length() || !state.endsWith("]")) return false;
            } else if (state.contains("_console}[alert_level=")
                    || state.startsWith("Block{voidcraft:computer_station}[alert_level=")) {
                level = state.indexOf('=') + 1;
                if (level + 1 >= state.length() || state.charAt(level + 1) != ','
                        || !state.substring(0, level).endsWith("}[alert_level=")) return false;
            } else return false;
            return state.charAt(level) >= '0' && state.charAt(level) <= '3'
                    && next.charAt(level) >= '0' && next.charAt(level) <= '3'
                    && state.regionMatches(0, next, 0, level)
                    && state.regionMatches(level + 1, next, level + 1, state.length() - level - 1);
        }

        boolean fullCube() {
            return shape.equals(BlockCollisionBox.FULL_CELL);
        }

        double width(int axis) {
            return switch (axis) {
                case 0 -> shape.maxX() - shape.minX();
                case 1 -> shape.maxY() - shape.minY();
                case 2 -> shape.maxZ() - shape.minZ();
                default -> throw new IllegalArgumentException("axis");
            };
        }

        double shift(int axis) {
            return switch (axis) {
                case 0 -> .5 * (shape.maxX() + shape.minX() - 1);
                case 1 -> .5 * (shape.maxY() + shape.minY() - 1);
                case 2 -> .5 * (shape.maxZ() + shape.minZ() - 1);
                default -> throw new IllegalArgumentException("axis");
            };
        }

        public Cell(int side, int x, int y, int z, String state, Resistance resistance) {
            this(side, x, y, z, state, resistance, false);
        }

        public long cost() {
            return resistance.crush();
        }
    }
}
