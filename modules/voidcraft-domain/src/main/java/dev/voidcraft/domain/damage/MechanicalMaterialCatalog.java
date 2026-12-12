package dev.voidcraft.domain.damage;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.hullfield.HullFieldTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.collision.Joules;
import dev.voidcraft.model.collision.MechanicalMaterialProfile;
import dev.voidcraft.model.collision.MechanicalMaterialProfile.DeformationStages;
import dev.voidcraft.model.damage.MaterialId;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Versioned collision balance data, indexed by real block identity. */
public final class MechanicalMaterialCatalog {
    public static final int VERSION = 1;

    public sealed interface ContactMaterial permits Barrier, Deformable {
    }

    public enum Barrier implements ContactMaterial {
        NO_CONTACT,
        RIGID
    }

    public record Deformable(MechanicalMaterialProfile profile) implements ContactMaterial {
        public Deformable {
            Objects.requireNonNull(profile, "profile");
        }
    }

    private static final DeformationStages STAGES = new DeformationStages(25, 60);

    /**
     * Issue #677 (D1): the deformation thresholds of one block type. Every row of version 1 shares one set; the
     * lookup is by type so a later row may differ.
     *
     * @param type the block type
     * @return its thresholds
     */
    public static DeformationStages stagesOf(BlockTypeId type) {
        Objects.requireNonNull(type, "type");
        Deformable profile = PROFILES.get(type);
        return profile == null ? STAGES : profile.profile().deformationStages();
    }
    private static final BlockTypeId CHEST = new BlockTypeId("minecraft", "chest");
    private static final BlockTypeId TRAPPED_CHEST = new BlockTypeId("minecraft", "trapped_chest");
    private static final BlockTypeId BARREL = new BlockTypeId("minecraft", "barrel");
    private static final Deformable MACHINERY = row("machinery", 450, 320, 125, 1600, 600, 5000);
    private static final MaterialId FALLBACK = id("hardness_fallback");
    private static final Map<BlockTypeId, Deformable> PROFILES = profiles();

    private final ComponentDiscoveryCatalog components;

    public MechanicalMaterialCatalog(ComponentDiscoveryCatalog components) {
        this.components = Objects.requireNonNull(components, "components");
    }

    /** Protected and unbreakable occupiers block passage. Unsupported but occupied cells require finite work. */
    public ContactMaterial resolve(Sample sample, boolean protectedCell) {
        BlockTypeId type = sample.type();
        if (!sample.contact() || type.equals(BlockTypeId.AIR) || type.equals(HullFieldTypes.BREACH_FIELD_BLOCK)) {
            return Barrier.NO_CONTACT;
        }
        if (protectedCell || (Double.isFinite(sample.hardness()) && sample.hardness() < 0)) {
            return Barrier.RIGID;
        }
        Deformable known = PROFILES.get(type);
        if (known != null) {
            return known;
        }
        if (type.equals(CHEST) || type.equals(TRAPPED_CHEST) || type.equals(BARREL)
                || components.find(type).isPresent()) {
            return MACHINERY;
        }
        return fallback(sample.hardness(), sample.blastResistance());
    }

    private static Deformable fallback(double hardness, double blastResistance) {
        // D-19: mining hardness drives this bounded game scale. Blast resistance contributes at most
        // a quarter of the score range, and high-resistance modded blocks cannot become unbreakable.
        double hardnessScore = bounded(hardness, 2, 50);
        double resistanceScore = bounded(blastResistance, 6, 1200) / 100;
        long score = Math.round((hardnessScore + resistanceScore) * 1000);
        return new Deformable(new MechanicalMaterialProfile(FALLBACK,
                100_000 + 16 * score, 75_000 + 12 * score, 30_000 + 4 * score,
                new Joules(100_000 + 100 * score), new Joules(40_000 + 30 * score), 5500, STAGES));
    }

    private static double bounded(double value, double missing, double ceiling) {
        return Double.isFinite(value) ? Math.min(Math.max(value, 0), ceiling) : missing;
    }

    private static Map<BlockTypeId, Deformable> profiles() {
        Map<BlockTypeId, Deformable> rows = new HashMap<>();
        register(rows, row("hull_plate", 750, 500, 180, 4000, 1600, 4500), "hull_plate", "hull_plating",
                "hull_slope", "hull_slope_inverted", "hull_marking", "hull_marking_light");
        register(rows, row("canopy_glass", 180, 120, 55, 850, 240, 2500), "canopy_glass", "canopy_slope",
                "viewport_panel", "viewport");
        register(rows, row("ablative_plate", 400, 280, 95, 1800, 500, 6000), "ablative_plate");
        register(rows, row("belt_armor", 2000, 1500, 500, 20_000, 8000, 5000), "belt_armor");
        register(rows, row("spall_liner", 250, 170, 90, 950, 450, 6000), "spall_liner");
        register(rows, row("structural_rib", 1500, 850, 260, 6500, 2300, 5000), "structural_rib", "bulkhead_plating");
        register(rows, row("reactive_plate", 380, 270, 105, 1700, 550, 5000), "reactive_plate");
        register(rows, row("slag", 140, 100, 55, 720, 300, 7000), "slag");
        register(rows, row("interior_trim", 160, 100, 45, 550, 180, 4500), "grate", "catwalk", "wall_panel",
                "light_strip");
        register(rows, row("capital_hull_plate", 1800, 1100, 390, 12_000, 4600, 4500), "capital_hull_plate");
        register(rows, row("capital_armor", 9000, 6500, 2300, 80_000, 32_000, 5000), "capital_armor");
        register(rows, row("supercapital_hull_plate", 3000, 2000, 700, 24_000, 9000, 4500),
                "supercapital_hull_plate");
        register(rows, row("supercapital_armor", 14_000, 10_000, 3500, 160_000, 64_000, 5000), "supercapital_armor");
        register(rows, row("strategic_hull_plate", 5000, 3500, 1200, 48_000, 18_000, 4500), "strategic_hull_plate");
        register(rows, row("strategic_armor", 22_000, 16_000, 5600, 320_000, 128_000, 5000), "strategic_armor");
        register(rows, row("landing_gear", 7000, 4000, 200, 800, 350, 8500), "landing_gear");
        register(rows, MACHINERY, "command_chair", "command_chair_back", "conn_seat", "conn_seat_back",
                "emergency_cable", "bridge_station", "helm_console", "engineering_console", "tactical_console",
                "science_console", "captain_console", "damage_control_console", "viewscreen", "viewscreen_console",
                "operations_console", "computer_station", "automation_console", "defense_console",
                "transporter_console", "hangar_console", "hull_camera");
        return Map.copyOf(rows);
    }

    private static void register(Map<BlockTypeId, Deformable> rows, Deformable row, String... paths) {
        for (String path : paths) {
            if (rows.putIfAbsent(new BlockTypeId("voidcraft", path), row) != null) {
                throw new IllegalStateException("duplicate mechanical material for " + path);
            }
        }
    }

    private static Deformable row(String name, long staticKpa, long impactKpa, long shearKpa,
            long crushKj, long shearKj, int frictionBasisPoints) {
        return new Deformable(new MechanicalMaterialProfile(id(name), staticKpa * 1000, impactKpa * 1000,
                shearKpa * 1000, new Joules(crushKj * 1000), new Joules(shearKj * 1000), frictionBasisPoints, STAGES));
    }

    private static MaterialId id(String path) {
        return new MaterialId("voidcraft", path);
    }
}
