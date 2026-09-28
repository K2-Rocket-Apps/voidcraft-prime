package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.bootstrap.scenario.HullSource;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A stand-in for the USS Cosco at a chosen size, built to measure what a hull that large costs the
 * server before the real one is designed around those measurements (Issue #270, ADR-0069).
 *
 * <p>It has the Cosco's silhouette ({@link CoscoShape}) and roughly the Cosco's density: a one-block
 * shell, a deck floor every {@value #DECK_PITCH} blocks, a grid of room walls with doorways, ceiling
 * lights, a conduit spine and cross-trunks on every deck, reactor clusters, ventral lift engines,
 * and weapon mounts, shield emitters and point defense on the saucer rim. It is not the Cosco: its
 * rooms are a grid, nothing is named, and its lift engines are sized for component count rather than
 * for lift. What it measures is the engine: how long the blocks take to commit, how long discovery,
 * atmosphere and power take to publish, how much memory and tick time the hull holds, and whether
 * Valkyrien Skies keeps it loaded with a player at its extremities.
 */
public final class ScaleProbeHull implements HullSource {

    /** Floor to floor: a floor block and four of air, a ceiling light in the top one. */
    public static final int DECK_PITCH = 5;
    /** Room walls every this many cells. */
    static final int ROOM = 12;
    /** Cross-trunks and corridors every this many cells along the keel. */
    static final int FRAME = 48;

    static final BlockTypeId HULL = new BlockTypeId("voidcraft", "hull_plate");
    static final BlockTypeId FLOOR = new BlockTypeId("voidcraft", "catwalk");
    static final BlockTypeId WALL = new BlockTypeId("voidcraft", "wall_panel");
    static final BlockTypeId LIGHT = new BlockTypeId("voidcraft", "light_strip");
    static final BlockTypeId CONDUIT = PowerTypes.CONDUIT_BLOCK;
    static final BlockTypeId REACTOR = PowerTypes.REACTOR_CORE_BLOCK;
    static final BlockTypeId LIFT = ThrusterTypes.LIFT_ENGINE_BLOCK;
    static final BlockTypeId EMITTER = ShieldEmitterTypes.EMITTER_BLOCK;
    static final BlockTypeId BEAM = WeaponTypes.BEAM_MOUNT_BLOCK;
    static final BlockTypeId POINT_DEFENSE = PointDefenseTypes.MOUNT_BLOCK;
    static final BlockTypeId LIFE_SUPPORT = AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK;

    private final CoscoShape shape;
    private final List<SectionKey> sections;
    private final long blockCount;
    private final long componentCount;

    /**
     * A probe hull.
     *
     * @param length its overall length in blocks
     */
    public ScaleProbeHull(int length) {
        this.shape = new CoscoShape(length);
        List<SectionKey> occupied = new ArrayList<>();
        long[] counts = new long[2];
        BlockRegion bounds = shape.bounds();
        for (int sy = Math.floorDiv(bounds.min().y(), SECTION); sy <= Math.floorDiv(bounds.max().y(), SECTION); sy++) {
            for (int sz = Math.floorDiv(bounds.min().z(), SECTION); sz <= Math.floorDiv(bounds.max().z(), SECTION);
                    sz++) {
                for (int sx = Math.floorDiv(bounds.min().x(), SECTION);
                        sx <= Math.floorDiv(bounds.max().x(), SECTION); sx++) {
                    SectionKey key = new SectionKey(sx, sy, sz);
                    long[] section = new long[2];
                    fillSection(key, (x, y, z, type, facing) -> {
                        section[0]++;
                        if (isComponent(type)) {
                            section[1]++;
                        }
                    });
                    if (section[0] > 0) {
                        occupied.add(key);
                        counts[0] += section[0];
                        counts[1] += section[1];
                    }
                }
            }
        }
        occupied.sort(null);
        this.sections = List.copyOf(occupied);
        this.blockCount = counts[0];
        this.componentCount = counts[1];
    }

    /** @return the silhouette */
    public CoscoShape shape() {
        return shape;
    }

    /** @return how many of the hull's blocks author a component (walls and floors do not) */
    public long componentCount() {
        return componentCount;
    }

    @Override
    public BlockRegion bounds() {
        return shape.bounds();
    }

    @Override
    public List<SectionKey> sections() {
        return sections;
    }

    @Override
    public long blockCount() {
        return blockCount;
    }

    @Override
    public void fillSection(SectionKey section, Sink sink) {
        BlockRegion box = BlockRegion.between(new BlockCell(section.minX(), section.minY(), section.minZ()),
                new BlockCell(section.minX() + SECTION - 1, section.minY() + SECTION - 1,
                        section.minZ() + SECTION - 1));
        List<CoscoShape.Part> parts = shape.partsMeeting(box);
        if (parts.isEmpty()) {
            return;
        }
        // Inside-ness for the section and a one-cell halo, so the shell can be found without asking
        // any cell twice.
        int span = SECTION + 2;
        boolean[] inside = new boolean[span * span * span];
        boolean any = false;
        for (int dx = 0; dx < span; dx++) {
            for (int dy = 0; dy < span; dy++) {
                for (int dz = 0; dz < span; dz++) {
                    int x = section.minX() - 1 + dx;
                    int y = section.minY() - 1 + dy;
                    int z = section.minZ() - 1 + dz;
                    boolean in = y >= 1 && containedBy(parts, x, y, z);
                    inside[(dx * span + dy) * span + dz] = in;
                    any |= in;
                }
            }
        }
        if (!any) {
            return;
        }
        for (int dx = 1; dx <= SECTION; dx++) {
            for (int dy = 1; dy <= SECTION; dy++) {
                for (int dz = 1; dz <= SECTION; dz++) {
                    if (!inside[(dx * span + dy) * span + dz]) {
                        continue;
                    }
                    int x = section.minX() - 1 + dx;
                    int y = section.minY() - 1 + dy;
                    int z = section.minZ() - 1 + dz;
                    boolean shell = !inside[((dx - 1) * span + dy) * span + dz]
                            || !inside[((dx + 1) * span + dy) * span + dz]
                            || !inside[(dx * span + dy - 1) * span + dz]
                            || !inside[(dx * span + dy + 1) * span + dz]
                            || !inside[(dx * span + dy) * span + dz - 1]
                            || !inside[(dx * span + dy) * span + dz + 1];
                    boolean below = !inside[(dx * span + dy - 1) * span + dz];
                    place(sink, x, y, z, shell, below);
                }
            }
        }
    }

    private void place(Sink sink, int x, int y, int z, boolean shell, boolean openBelow) {
        if (shell) {
            if (openBelow && Math.floorMod(x, 6) == 0 && Math.floorMod(z, 6) == 0 && y > 1) {
                // The ventral lift grid: engines facing down, fed from the conduit laid above them.
                sink.place(x, y, z, LIFT, Optional.of(BlockFacing.DOWN));
                return;
            }
            if (onSaucerRim(x, y, z)) {
                sink.place(x, y, z, rimFitting(x, z), Optional.of(outward(x, z)));
                return;
            }
            sink.place(x, y, z, HULL, Optional.empty());
            return;
        }
        int deckY = Math.floorMod(y - 1, DECK_PITCH);
        if (deckY == 0) {
            boolean spine = x == 0;
            boolean trunk = Math.floorMod(z, FRAME) == 0;
            boolean liftFeed = Math.floorMod(x, 6) == 0 && Math.floorMod(z, 6) == 0 && y <= 12;
            if (spine || trunk || liftFeed) {
                sink.place(x, y, z, CONDUIT, Optional.empty());
            } else {
                sink.place(x, y, z, FLOOR, Optional.empty());
            }
            return;
        }
        if (deckY == 1 && x == 1 && Math.floorMod(z, FRAME) == 12) {
            sink.place(x, y, z, LIFE_SUPPORT, Optional.empty());
            return;
        }
        if (deckY == 1 && Math.abs(x) == 1 && Math.floorMod(z, FRAME) == 24 && y < 60) {
            sink.place(x, y, z, REACTOR, Optional.empty());
            return;
        }
        if (deckY == DECK_PITCH - 1) {
            if (Math.floorMod(x, 6) == 3 && Math.floorMod(z, 6) == 3) {
                sink.place(x, y, z, LIGHT, Optional.empty());
            }
            return;
        }
        boolean corridor = Math.abs(x) <= 2 || Math.floorMod(z + 2, FRAME) <= 4;
        boolean wallX = Math.floorMod(x, ROOM) == 0;
        boolean wallZ = Math.floorMod(z, ROOM) == 0;
        if (!corridor && (wallX || wallZ)) {
            boolean doorway = (wallX && Math.floorMod(z, ROOM) == 6) || (wallZ && Math.floorMod(x, ROOM) == 6);
            if (!(doorway && deckY <= 2)) {
                sink.place(x, y, z, WALL, Optional.empty());
            }
        }
    }

    private boolean onSaucerRim(int x, int y, int z) {
        CoscoShape.Saucer saucer = shape.saucer();
        double dx = x + 0.5 - saucer.cx();
        double dz = z + 0.5 - saucer.cz();
        double r = Math.sqrt(dx * dx + dz * dz);
        return r > saucer.radius() - 1.5 && Math.abs(y + 0.5 - saucer.cy()) < 1.0;
    }

    private BlockTypeId rimFitting(int x, int z) {
        int around = Math.floorMod(x * 7 + z * 13, 97);
        if (around == 0) {
            return BEAM;
        }
        if (around == 31 || around == 64) {
            return EMITTER;
        }
        if (around == 48) {
            return POINT_DEFENSE;
        }
        return HULL;
    }

    private BlockFacing outward(int x, int z) {
        CoscoShape.Saucer saucer = shape.saucer();
        double dx = x + 0.5 - saucer.cx();
        double dz = z + 0.5 - saucer.cz();
        if (Math.abs(dx) >= Math.abs(dz)) {
            return dx >= 0 ? BlockFacing.EAST : BlockFacing.WEST;
        }
        return dz >= 0 ? BlockFacing.SOUTH : BlockFacing.NORTH;
    }

    private static boolean containedBy(List<CoscoShape.Part> parts, int x, int y, int z) {
        for (CoscoShape.Part part : parts) {
            if (part.contains(x, y, z)) {
                return true;
            }
        }
        return false;
    }

    static boolean isComponent(BlockTypeId type) {
        return !(type.equals(HULL) || type.equals(FLOOR) || type.equals(WALL) || type.equals(LIGHT));
    }
}
