package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The Cosco's outside: airlocks, the shuttle bay's and hangars' doors, torpedo tubes, weapon, sensor,
 * camera, engine and thruster sites on every face, the ventral lift grid, and her lettering.
 *
 * <p>Every exterior site is a skin cell whose outward neighbour is open space, and every weapon site
 * is chosen only when a ray from it along its facing clears the whole hull for {@link #CLEAR_RANGE}
 * cells, so the systems pass can mount there and fire.
 */
final class LayoutExterior {

    /** How far a weapon site's line of fire must be clear of her own hull. */
    static final int CLEAR_RANGE = 192;

    private final CoscoLayout layout;
    private final LayoutFit fit;
    private final Set<BlockCell> taken = new LinkedHashSet<>();

    /**
     * Every label a site was asked for and no cell took, with why its first candidate was refused: the attempts
     * behind "named, never silent". A label a caller tries several candidate cells for (or asks again under, in a
     * loop that numbers its sites as it places them) is only in {@link #refusals()} if none of its attempts
     * placed it.
     */
    private final Map<String, String> attempted = new LinkedHashMap<>();

    /** The labels some attempt placed. */
    private final Set<String> placed = new HashSet<>();

    LayoutExterior(CoscoLayout layout, LayoutFit fit) {
        this.layout = layout;
        this.fit = fit;
    }

    // ------------------------------------------------------------------ probes

    private boolean inside(int x, int y, int z) {
        return layout.inside(x, y, z);
    }

    /** Whether a skin cell faces open space across a face. */
    boolean skinFacing(BlockCell cell, BlockFacing out) {
        return inside(cell.x(), cell.y(), cell.z())
                && !inside(cell.x() + out.stepX(), cell.y() + out.stepY(), cell.z() + out.stepZ());
    }

    /** Whether a ray from a cell along a facing clears the hull and every exterior fitting. */
    boolean clearRay(BlockCell from, BlockFacing out) {
        BlockRegion bounds = layout.shape().bounds();
        for (int step = 1; step <= CLEAR_RANGE; step++) {
            int x = from.x() + out.stepX() * step;
            int y = from.y() + out.stepY() * step;
            int z = from.z() + out.stepZ() * step;
            if (y < 0 && out == BlockFacing.DOWN) {
                return true;
            }
            if (x < bounds.min().x() - 8 || x > bounds.max().x() + 8 || y > bounds.max().y() + 8
                    || z < bounds.min().z() - 8 || z > bounds.max().z() + 8) {
                return true;
            }
            if (inside(x, y, z) || nearFitting(x, y, z)) {
                return false;
            }
            if (y == 0 && Math.abs(x) <= 3 && Math.abs(z) <= 3) {
                // The assembly plate under the keel.
                return false;
            }
        }
        return true;
    }

    private boolean nearFitting(int x, int y, int z) {
        for (AirlockModule lock : layout.airlocks) {
            if (CoscoLayout.contains(lock.box(), x, y, z)) {
                return true;
            }
        }
        return false;
    }

    /** The outermost hull cell along a line: scan inward from {@code start} along {@code -out}. */
    BlockCell outermost(BlockCell start, BlockFacing out, int limit) {
        BlockCell cell = start;
        for (int i = 0; i < limit; i++) {
            if (inside(cell.x(), cell.y(), cell.z())) {
                return cell;
            }
            cell = cell.offset(-out.stepX(), -out.stepY(), -out.stepZ());
        }
        return null;
    }

    private boolean free(BlockCell cell) {
        return free(cell, Set.of());
    }

    /** Whether a cell is free for a fitting, counting the cells in {@code own} as not in the way. */
    private boolean free(BlockCell cell, Set<BlockCell> own) {
        for (BlockCell t : taken) {
            if (!own.contains(t) && Math.abs(t.x() - cell.x()) <= 1 && Math.abs(t.y() - cell.y()) <= 1
                    && Math.abs(t.z() - cell.z()) <= 1) {
                return false;
            }
        }
        // A decal's rectangle is a patch of one part's face: it keeps fittings off the skin of that part
        // facing that way, not off every cell of the ship that projects onto it through the hull.
        CoscoShape.Region region = layout.shape().regionOf(cell.x(), cell.y(), cell.z());
        for (HullLettering.Decal decal : layout.decals) {
            HullLettering.Face face = decal.face();
            if (decal.part() == region && decal.covers(cell.x(), cell.y(), cell.z())
                    && !inside(cell.x() + face.nx(), cell.y() + face.ny(), cell.z() + face.nz())) {
                return false;
            }
        }
        for (BlockRegion door : layout.hullDoors) {
            if (CoscoLayout.contains(grow(door, 2), cell.x(), cell.y(), cell.z())) {
                return false;
            }
        }
        for (AirlockModule lock : layout.airlocks) {
            if (CoscoLayout.contains(grow(lock.box(), 3), cell.x(), cell.y(), cell.z())) {
                return false;
            }
        }
        return true;
    }

    static BlockRegion grow(BlockRegion box, int by) {
        return BlockRegion.between(box.min().offset(-by, -by, -by), box.max().offset(by, by, by));
    }

    private boolean site(CoscoLayout.ReservationKind kind, String label, BlockCell cell, BlockFacing out,
            boolean needsRay) {
        String why = cell == null ? "no skin cell found"
                : !skinFacing(cell, out) ? "the skin there does not face " + out
                : !free(cell) ? "the cell is taken or too near another fitting"
                : needsRay && !clearRay(cell, out) ? "the line of fire is blocked by her own hull" : null;
        if (why != null) {
            attempted.putIfAbsent(label, label + (cell == null ? "" : " at " + cell) + ": " + why);
            return false;
        }
        placed.add(label);
        taken.add(cell);
        fit.reserve(kind, label, cell, out, null, "exterior");
        return true;
    }

    /**
     * The sites that were asked for and placed nowhere: each label with why its first candidate was refused, in
     * the order they were first attempted. A site tried at several cells, or numbered by a loop that tries the
     * next candidate under the same label, is here only if every try failed.
     *
     * @return the refusals
     */
    List<String> refusals() {
        List<String> out = new ArrayList<>();
        attempted.forEach((label, why) -> {
            if (!placed.contains(label)) {
                out.add(why);
            }
        });
        return out;
    }

    /**
     * A phaser strip (ADR-0090): the site, and up to {@value #STRIP_WING} more segments either side of
     * it along {@code (tangentX, tangentZ)}, each the outermost skin cell there facing {@code out} with
     * a clear ray. Neighbouring segments touch — a curved skin puts them a cell in or out, still
     * adjacent — so the bank planner reads them as one strip and fires it from whichever segment bears
     * best. A segment the skin or another fitting refuses shortens the strip; the site itself is
     * placed exactly as {@link #site} places one.
     *
     * @return whether the strip's centre segment was placed
     */
    private boolean strip(CoscoLayout.ReservationKind kind, String label, BlockCell cell, BlockFacing out,
            int tangentX, int tangentZ) {
        if (!site(kind, label + "a", cell, out, true)) {
            return false;
        }
        Set<BlockCell> own = new LinkedHashSet<>();
        own.add(cell);
        char segment = 'b';
        for (int side : new int[] {1, -1}) {
            BlockCell last = cell;
            for (int step = 1; step <= STRIP_WING; step++) {
                BlockCell probe = new BlockCell(last.x() + side * tangentX + out.stepX() * 3,
                        last.y() + out.stepY() * 3, last.z() + side * tangentZ + out.stepZ() * 3);
                BlockCell next = outermost(probe, out, 7);
                if (next == null || Math.abs(next.x() - last.x()) > 1 || Math.abs(next.y() - last.y()) > 1
                        || Math.abs(next.z() - last.z()) > 1 || !skinFacing(next, out) || !free(next, own)
                        || !clearRay(next, out)) {
                    break;
                }
                taken.add(next);
                own.add(next);
                fit.reserve(kind, label + segment++, next, out, null, "exterior");
                last = next;
            }
        }
        return true;
    }

    /** How many segments a phaser strip reaches either side of its site. */
    static final int STRIP_WING = 1;

    /** The strip tangent along a saucer ring at a bearing: the step, of -1, 0 or 1 per axis, nearest it. */
    private static int[] ringTangent(double bearing) {
        double tx = Math.cos(bearing);
        double tz = -Math.sin(bearing);
        return new int[] {(int) Math.round(tx), (int) Math.round(tz)};
    }

    // ------------------------------------------------------------------ airlocks

    AirlockModule saucerAirlock(String name, BlockFacing out, BlockFacing along, int x, int z, int floor) {
        int y = floor + 1;
        BlockCell start = new BlockCell(x, y, z);
        BlockCell skin = outermost(start, out, 40);
        if (skin == null) {
            throw new IllegalStateException(name + ": no hull along " + out + " from " + start);
        }
        return fitted(name, skin.offset(0, -1, 0), out, along);
    }

    private AirlockModule fitted(String name, BlockCell anchor, BlockFacing out, BlockFacing along) {
        AirlockModule lock = tryFitted(name, anchor, out, along);
        if (lock == null) {
            throw new IllegalStateException(name + ": the hull is not flat enough at " + anchor + " facing " + out
                    + " (" + refusals(anchor, out, along) + ")");
        }
        return lock;
    }

    /** Why each nudge of an airlock at an anchor was refused, for the message of a plan that cannot fit one. */
    private String refusals(BlockCell anchor, BlockFacing out, BlockFacing along) {
        StringBuilder why = new StringBuilder();
        for (int shift : AIRLOCK_NUDGES) {
            BlockCell a = anchor.offset(out.stepX() * shift, 0, out.stepZ() * shift);
            int zone = layout.zoneOf(a.x() - 4 * out.stepX(), a.y() + 1, a.z() - 4 * out.stepZ());
            why.append(why.length() == 0 ? "" : "; ").append(shift).append(": ")
                    .append(flatness(new AirlockModule("probe", a, out, along, zone), false));
        }
        return why.toString();
    }

    /**
     * An airlock at a skin cell, nudged in or out until its face is flat, or null. The nearest nudges come
     * first, so a hull the first three suited is fitted as it always was; the farther ones are for a
     * shorter hull, whose skin curves more sharply under a lock's face.
     */
    private AirlockModule tryFitted(String name, BlockCell anchor, BlockFacing out, BlockFacing along) {
        // A lock with nothing in front of its face first, at the nearest nudge that has it; only when no nudge does,
        // one with a skin one block thick in front, which the lock's own blocks overpaint.
        for (boolean strict : new boolean[] {true, false}) {
            for (int shift : AIRLOCK_NUDGES) {
                BlockCell a = anchor.offset(out.stepX() * shift, 0, out.stepZ() * shift);
                int zone = layout.zoneOf(a.x() - 4 * out.stepX(), a.y() + 1, a.z() - 4 * out.stepZ());
                AirlockModule lock = new AirlockModule(name, a, out, along, zone);
                if (flat(lock, strict)) {
                    return lock;
                }
            }
        }
        return null;
    }

    /**
     * An airlock on a curved flank: the first of the deck nearest a height and the decks either side of
     * it, at the rows given, whose skin is flat enough for the lock's face.
     */
    private AirlockModule onFlank(String name, int x, double height, int[] rows, BlockFacing out) {
        int nearest = CoscoSpec.nearestFloor(height);
        for (int floor : new int[] {nearest, nearest - CoscoSpec.DECK_PITCH, nearest + CoscoSpec.DECK_PITCH}) {
            for (int z : rows) {
                BlockCell skin = outermost(new BlockCell(x, floor + 1, z), out, 40);
                if (skin != null) {
                    AirlockModule lock = tryFitted(name, skin.offset(0, -1, 0), out, BlockFacing.SOUTH);
                    if (lock != null) {
                        return lock;
                    }
                }
            }
        }
        throw new IllegalStateException(name + ": no flank flat enough near height " + height + " at x " + x);
    }

    /** How far in or out an airlock is nudged from its skin cell, nearest first. */
    private static final int[] AIRLOCK_NUDGES = {0, -1, 1, -2, 2, -3, 3};

    private boolean flat(AirlockModule lock, boolean strict) {
        return flatness(lock, strict) == null;
    }

    /**
     * What stops an airlock standing at its anchor, or null when its face is flat and its pad and threshold clear.
     *
     * @param lock the lock
     * @param strict whether any hull in front of the face stops it, rather than hull two blocks thick
     */
    private String flatness(AirlockModule lock, boolean strict) {
        for (int v = -1; v <= 2; v++) {
            for (int w = 1; w <= 3; w++) {
                BlockCell face = lock.at(0, v, w);
                BlockCell beyond = lock.at(1, v, w);
                if (!inside(face.x(), face.y(), face.z())) {
                    return "face " + face + " is outside the hull";
                }
                // A lip one block thick (the impulse deck overshoots the saucer's rim by 0.4, which rounds to a
                // block on some lengths) is overpainted by the lock's own blocks; anything thicker is hull.
                BlockCell past = lock.at(2, v, w);
                if (inside(beyond.x(), beyond.y(), beyond.z()) && (strict || inside(past.x(), past.y(), past.z()))) {
                    return "cell " + beyond + " behind the face is still hull";
                }
            }
        }
        BlockCell pad = lock.padStanding();
        BlockCell threshold = lock.innerThreshold();
        if (inside(pad.x(), pad.y(), pad.z()) || inside(pad.x(), pad.y() + 1, pad.z())) {
            return "pad " + pad + " is inside the hull";
        }
        if (!layout.standable(threshold.x(), threshold.y(), threshold.z())) {
            return "threshold " + threshold + " is not standable";
        }
        return null;
    }

    List<AirlockModule> secondaryAirlocks() {
        SecondaryPlan plan = layout.secondary;
        CoscoShape.Ellipsoid hull = layout.shape().secondary();
        int best = 1;
        double bestDistance = Double.MAX_VALUE;
        for (int zone = 1; zone < plan.zoneCount(); zone++) {
            double d = Math.abs(plan.crossCorridor(zone)[0] - hull.cz());
            if (d < bestDistance && zone != LayoutFit.engineeringZone(plan)) {
                bestDistance = d;
                best = zone;
            }
        }
        int z = plan.crossCorridor(best)[0];
        double pz = (z + 0.5 - hull.cz()) / hull.rz();
        double height = hull.centreYAt(pz) - 2.5;
        List<AirlockModule> locks = new ArrayList<>();
        for (BlockFacing out : new BlockFacing[] {BlockFacing.EAST, BlockFacing.WEST}) {
            int x = out == BlockFacing.EAST ? (int) Math.ceil(hull.rx()) + 4 : -(int) Math.ceil(hull.rx()) - 5;
            String name = out == BlockFacing.EAST ? "Secondary hull port airlock" : "Secondary hull starboard airlock";
            locks.add(onFlank(name, x, height, new int[] {z}, out));
        }
        return locks;
    }

    List<AirlockModule> nacelleAirlocks() {
        List<AirlockModule> locks = new ArrayList<>();
        for (NacellePlan plan : List.of(layout.portNacelle, layout.starboardNacelle)) {
            CoscoShape.Capsule capsule = plan.capsule();
            BlockFacing out = plan.mirrored() ? BlockFacing.WEST : BlockFacing.EAST;
            int z = plan.pylonCross()[0];
            int x = (int) Math.round(capsule.cx() + out.stepX() * (capsule.radius() + 4));
            locks.add(onFlank((plan.mirrored() ? "Starboard" : "Port") + " nacelle airlock", x, capsule.cy() - 2.5,
                    new int[] {z}, out));
        }
        return locks;
    }

    // ------------------------------------------------------------------ hull doors

    /** The shuttle bay's door: blast doors filling an opening in the transom. */
    void bayDoor(BoxRoom bay, int stern) {
        int floor = bay.lowFloor();
        // The largest opening the transom's flat face holds, up to twelve high and thirty-two wide, with
        // a cell of transom all round it, and never above the bay's own roof, where a shorter bay has the aft
        // torpedo room.
        int tallest = Math.min(12, bay.highFloor() + CoscoSpec.DECK_AIR - floor);
        for (int height = tallest; height >= 4; height--) {
            for (int half = 16; half >= 3; half--) {
                if (transomHolds(floor + 1, floor + height, half, stern)) {
                    HullDoor door = new HullDoor(layout, "Main shuttle bay door", BlockFacing.NORTH, -half, half - 1,
                            floor + 1, floor + height, stern - 4);
                    layout.features.add(door);
                    layout.hullDoors.add(door.box());
                    bayTractors(-half, half - 1, floor, height, stern);
                    return;
                }
            }
        }
        layout.notes.add("the transom is too small for a bay door");
    }

    /**
     * A tractor emitter either side of the shuttle bay door, looking astern: what brings a craft in to
     * the bay and holds a tow behind her. Clear of the door by the three cells {@link #free} keeps round it.
     */
    private void bayTractors(int x0, int x1, int floor, int height, int stern) {
        int y = floor + Math.max(2, height / 2);
        for (int[] xs : new int[][] {{x0 - 4, x0 - 6, x0 - 8}, {x1 + 4, x1 + 6, x1 + 8}}) {
            String name = xs[0] < 0 ? "Starboard" : "Port";
            if (!firstClearSite(CoscoLayout.ReservationKind.TRACTOR_EMITTER, name + " stern tractor emitter",
                    BlockFacing.NORTH, 16, new BlockCell(xs[0], y, stern - 4), new BlockCell(xs[1], y, stern - 4),
                    new BlockCell(xs[2], y, stern - 4), new BlockCell(xs[0], y + 3, stern - 4))) {
                layout.notes.add("no clear site for the " + name.toLowerCase(java.util.Locale.ROOT)
                        + " stern tractor emitter");
            }
        }
    }

    private boolean transomHolds(int y0, int y1, int half, int stern) {
        for (int y = y0; y <= y1 + 1; y++) {
            for (int x = -half - 1; x <= half; x++) {
                BlockCell skin = outermost(new BlockCell(x, y, stern - 4), BlockFacing.NORTH, 12);
                if (skin == null || skin.z() > stern + 1) {
                    return false;
                }
            }
        }
        return true;
    }

    /** A hangar's door in the flank. */
    void hangarDoor(BoxRoom hangar, boolean port) {
        BlockFacing out = port ? BlockFacing.EAST : BlockFacing.WEST;
        int floor = hangar.lowFloor();
        int x = port ? hangar.x1() + 4 : hangar.x1() - 4;
        HullDoor door = new HullDoor(layout, (port ? "Port" : "Starboard") + " hangar door", out, hangar.z0() + 3,
                hangar.z1() - 3, floor + 1, floor + 8, x);
        layout.features.add(door);
        layout.hullDoors.add(door.box());
    }

    /** The aft torpedo tubes: in the transom above the bay door, looking astern. */
    void aftTubes(BoxRoom room) {
        int y = room.lowFloor() + 2;
        int n = 0;
        for (int x : new int[] {-5, 4, -8, 7}) {
            if (n >= 2) {
                break;
            }
            BlockCell skin = outermost(new BlockCell(x, y, room.z0() - 6), BlockFacing.NORTH, 16);
            if (skin != null && site(CoscoLayout.ReservationKind.TORPEDO_LAUNCHER, "Aft torpedo tube " + (n + 1),
                    skin, BlockFacing.NORTH, true)) {
                magazines(skin, BlockFacing.NORTH, "Aft torpedo tube " + (n + 1));
                n++;
            }
        }
        // Her two aft capital beams, outboard of the tubes on the same transom.
        for (int side : new int[] {1, -1}) {
            String name = side > 0 ? "Port" : "Starboard";
            List<BlockCell> starts = new ArrayList<>(List.of(
                    new BlockCell(side * 12, y, room.z0() - 6), new BlockCell(side * 14, y, room.z0() - 6),
                    new BlockCell(side * 12, y + 3, room.z0() - 6), new BlockCell(side * 10, y + 3, room.z0() - 6),
                    new BlockCell(side * 16, y, room.z0() - 6), new BlockCell(side * 11, y - 2, room.z0() - 6),
                    new BlockCell(side * 13, y + 5, room.z0() - 6), new BlockCell(side * 18, y + 2, room.z0() - 6)));
            if (layout.shape().tuning().compactPlan()) {
                // A narrower transom is flat only nearer the centreline than those, so a compact hull searches
                // the face outward from beside the tubes.
                for (int rise : new int[] {0, 3, -2, 5, 2, -4, 6}) {
                    for (int across : new int[] {6, 7, 8, 9, 5, 10, 4, 11, 12, 3}) {
                        starts.add(new BlockCell(side * across, y + rise, room.z0() - 6));
                    }
                }
            }
            if (!firstClearSite(CoscoLayout.ReservationKind.BEAM, name + " stern beam", BlockFacing.NORTH, 16,
                    starts.toArray(new BlockCell[0]))) {
                layout.notes.add("no clear site for the " + name.toLowerCase(java.util.Locale.ROOT) + " stern beam");
            }
        }
        layout.belts.add(LayoutFit.grow(room.box(), 10, 10));
    }

    private void magazines(BlockCell tube, BlockFacing out, String label) {
        BlockCell behind = tube.offset(-out.stepX(), -out.stepY(), -out.stepZ());
        fit.reserve(CoscoLayout.ReservationKind.TORPEDO_MAGAZINE, label + " magazine", behind, null, null, label);
        fit.reserve(CoscoLayout.ReservationKind.TORPEDO_MAGAZINE, label + " magazine", beside(behind, out), null,
                null, label);
    }

    /** The magazine cell stacked with the first: above it behind a level tube, abeam of it behind a vertical one. */
    private static BlockCell beside(BlockCell behind, BlockFacing out) {
        return out.stepY() == 0 ? behind.offset(0, 1, 0) : behind.offset(1, 0, 0);
    }

    /**
     * A tube's site whose two magazine cells lie in her shell, not in a room or corridor, so a tube
     * placed from outside never stands a magazine in somebody's way.
     */
    private boolean tubeSite(String label, BlockCell skin, BlockFacing out) {
        if (skin == null) {
            return false;
        }
        BlockCell behind = skin.offset(-out.stepX(), -out.stepY(), -out.stepZ());
        BlockCell stacked = beside(behind, out);
        for (BlockCell magazine : new BlockCell[] {behind, stacked}) {
            if (!inside(magazine.x(), magazine.y(), magazine.z())
                    || layout.interiorAt(magazine.x(), magazine.y(), magazine.z()) || !free(magazine)) {
                return false;
            }
        }
        if (!site(CoscoLayout.ReservationKind.TORPEDO_LAUNCHER, label, skin, out, true)) {
            return false;
        }
        taken.add(behind);
        taken.add(stacked);
        magazines(skin, out, label);
        return true;
    }

    /**
     * Her broadside and vertical tubes (ADR-0090 D8): two a side on the secondary hull's flanks, two on
     * the saucer's top and two under it. The bow and stern tubes bear only within
     * {@code WeaponBankPlanner.TUBE_BEARING_DEGREES} of ahead and astern, so a ship off her beam, above or
     * below her was out of every tube's reach and TORPEDOES launched nothing. Each tube's lane is clear
     * and its magazines stand in her shell behind it.
     */
    private void broadsideTubes() {
        CoscoShape shape = layout.shape();
        CoscoShape.Ellipsoid hull = shape.secondary();
        for (BlockFacing out : new BlockFacing[] {BlockFacing.EAST, BlockFacing.WEST}) {
            String side = out == BlockFacing.EAST ? "Port" : "Starboard";
            int x = out == BlockFacing.EAST ? (int) Math.ceil(hull.rx()) + 4 : -(int) Math.ceil(hull.rx()) - 5;
            int n = 0;
            int lastZ = Integer.MIN_VALUE;
            for (int k = 0; k <= 16 && n < 2; k++) {
                int z = (int) Math.floor(hull.cz()) + (k % 2 == 0 ? 1 : -1) * ((k + 1) / 2) * 9;
                if (Math.abs(z - lastZ) < 18) {
                    continue;
                }
                double pz = (z + 0.5 - hull.cz()) / hull.rz();
                if (Math.abs(pz) > 0.8) {
                    continue;
                }
                for (int dy : new int[] {-3, -1, -5, 1}) {
                    int y = (int) Math.round(hull.centreYAt(pz)) + dy;
                    if (tubeSite(side + " torpedo tube " + (n + 1), outermost(new BlockCell(x, y, z), out, 40),
                            out)) {
                        n++;
                        lastZ = z;
                        break;
                    }
                }
            }
            if (n < 2) {
                layout.notes.add("only " + n + " " + side.toLowerCase(Locale.ROOT)
                        + " torpedo tubes found clear sites");
            }
        }
        CoscoShape.Saucer saucer = shape.saucer();
        for (BlockFacing out : new BlockFacing[] {BlockFacing.UP, BlockFacing.DOWN}) {
            String face = out == BlockFacing.UP ? "Dorsal" : "Ventral";
            int n = 0;
            // One either side of her centreline, clear of the phaser rings at 0.72 of her radius.
            for (int side : new int[] {1, -1}) {
                for (double fraction : new double[] {0.45, 0.35, 0.55, 0.25}) {
                    int x = (int) Math.floor(saucer.cx() + side * fraction * saucer.radius());
                    int z = (int) Math.floor(saucer.cz());
                    int y = out == BlockFacing.UP ? shape.bounds().max().y() + 2 : 1;
                    if (tubeSite(face + " torpedo tube " + (n + 1), outermost(new BlockCell(x, y, z), out, 200),
                            out)) {
                        n++;
                        break;
                    }
                }
            }
            if (n < 2) {
                layout.notes.add("only " + n + " " + face.toLowerCase(Locale.ROOT)
                        + " torpedo tubes found clear sites");
            }
        }
    }

    // ------------------------------------------------------------------ everything else outside

    void planExterior() {
        CoscoShape shape = layout.shape();
        planDecals();
        foreTubes();
        broadsideTubes();
        CoscoShape.Saucer saucer = shape.saucer();
        double r = saucer.radius();
        // Phaser arrays: rings on the saucer's top and belly, and round its rim.
        int n = 0;
        for (int i = 0; i < 16; i++) {
            double bearing = i * Math.PI / 8.0 + Math.PI / 16.0;
            int x = (int) Math.floor(saucer.cx() + 0.72 * r * Math.sin(bearing));
            int z = (int) Math.floor(saucer.cz() + 0.72 * r * Math.cos(bearing));
            BlockCell top = outermost(new BlockCell(x, shape.bounds().max().y() + 2, z), BlockFacing.UP, 200);
            int[] along = ringTangent(bearing);
            if (strip(CoscoLayout.ReservationKind.PHASER, "Dorsal phaser array " + (++n), top, BlockFacing.UP,
                    along[0], along[1])) {
                continue;
            }
            n--;
        }
        n = 0;
        for (int i = 0; i < 16; i++) {
            double bearing = i * Math.PI / 8.0 + Math.PI / 16.0;
            int x = (int) Math.floor(saucer.cx() + 0.72 * r * Math.sin(bearing));
            int z = (int) Math.floor(saucer.cz() + 0.72 * r * Math.cos(bearing));
            BlockCell bottom = outermost(new BlockCell(x, 1, z), BlockFacing.DOWN, 200);
            int[] along = ringTangent(bearing);
            if (strip(CoscoLayout.ReservationKind.PHASER, "Ventral phaser array " + (n + 1), bottom,
                    BlockFacing.DOWN, along[0], along[1])) {
                n++;
            }
        }
        rimSites(CoscoLayout.ReservationKind.PHASER, "Rim phaser array", 16, 0.0, 3);
        rimSites(CoscoLayout.ReservationKind.POINT_DEFENSE, "Rim point defense", 16, Math.PI / 16.0, 9);
        // The secondary hull: dorsal and ventral arrays along her spine and keel, and her flanks.
        CoscoShape.Ellipsoid hull = shape.secondary();
        int stern = (int) Math.floor(hull.sternZ());
        int saucerAft = (int) Math.floor(saucer.cz() - r) - 6;
        n = 0;
        for (int z = stern + 8; z < saucerAft; z += 14) {
            BlockCell top = outermost(new BlockCell(0, shape.bounds().max().y() + 2, z), BlockFacing.UP, 200);
            if (strip(CoscoLayout.ReservationKind.PHASER, "Secondary dorsal phaser " + (n + 1), top, BlockFacing.UP,
                    0, 1)) {
                n++;
            }
        }
        n = 0;
        for (int z = stern + 10; z < hull.bowZ() - 6; z += 16) {
            for (int x : new int[] {-8, 7}) {
                BlockCell bottom = outermost(new BlockCell(x, 1, z), BlockFacing.DOWN, 200);
                if (site(CoscoLayout.ReservationKind.POINT_DEFENSE, "Secondary ventral point defense " + (n + 1),
                        bottom, BlockFacing.DOWN, true)) {
                    n++;
                }
            }
        }
        n = 0;
        for (int z = stern + 12; z < hull.bowZ() - 8; z += 18) {
            for (BlockFacing out : new BlockFacing[] {BlockFacing.EAST, BlockFacing.WEST}) {
                int x = out == BlockFacing.EAST ? (int) Math.ceil(hull.rx()) + 4 : -(int) Math.ceil(hull.rx()) - 5;
                double pz = (z + 0.5 - hull.cz()) / hull.rz();
                int y = (int) Math.round(hull.centreYAt(pz) + 4.5);
                BlockCell side = outermost(new BlockCell(x, y, z), out, 40);
                CoscoLayout.ReservationKind kind = (n % 2 == 0) ? CoscoLayout.ReservationKind.PHASER
                        : CoscoLayout.ReservationKind.POINT_DEFENSE;
                String what = kind == CoscoLayout.ReservationKind.PHASER ? "phaser " : "point defense ";
                boolean placed = kind == CoscoLayout.ReservationKind.PHASER
                        ? strip(kind, "Secondary flank " + what + (n + 1), side, out, 0, 1)
                        : site(kind, "Secondary flank " + what + (n + 1), side, out, true);
                if (placed) {
                    n++;
                }
            }
        }
        // Astern: the transom's shoulders, the impulse deck's face, the nacelles' tails.
        n = 0;
        for (int x : new int[] {-12, 11, -6, 5}) {
            for (int y : new int[] {(int) Math.round(hull.centreYAt(-1.0) + 11), (int) Math.round(hull.centreYAt(-1.0)
                    - 11)}) {
                BlockCell aft = outermost(new BlockCell(x, y, stern - 6), BlockFacing.NORTH, 30);
                if (site(CoscoLayout.ReservationKind.POINT_DEFENSE, "Stern point defense " + (n + 1), aft,
                        BlockFacing.NORTH, true)) {
                    n++;
                }
            }
        }
        // And arrays on the transom's shoulders, above and beside the shuttle bay door, looking astern.
        n = 0;
        for (int x : new int[] {-20, 19, -16, 15, -24, 23}) {
            if (n >= 4) {
                break;
            }
            for (int dy : new int[] {5, -3}) {
                BlockCell aft = outermost(new BlockCell(x, (int) Math.round(hull.centreYAt(-1.0)) + dy, stern - 6),
                        BlockFacing.NORTH, 30);
                if (n < 4 && strip(CoscoLayout.ReservationKind.PHASER, "Stern phaser array " + (n + 1), aft,
                        BlockFacing.NORTH, 1, 0)) {
                    n++;
                }
            }
        }
        // The nacelles: outboard, dorsal, ventral, and their tails.
        for (NacellePlan plan : List.of(layout.portNacelle, layout.starboardNacelle)) {
            CoscoShape.Capsule c = plan.capsule();
            String side = plan.mirrored() ? "Starboard" : "Port";
            BlockFacing outboard = plan.mirrored() ? BlockFacing.WEST : BlockFacing.EAST;
            int k = 0;
            for (int z = (int) Math.ceil(c.rearZ()) + 10; z < c.capStartZ() - 6; z += 24) {
                int x = (int) Math.round(c.cx() + outboard.stepX() * (c.radius() + 4));
                BlockCell out = outermost(new BlockCell(x, (int) Math.floor(c.cy()), z), outboard, 20);
                strip(CoscoLayout.ReservationKind.PHASER, side + " nacelle outboard phaser " + (++k), out, outboard,
                        0, 1);
                // A short barrel's last mount would stand on the nacelle's tapering nose, where nothing behind the
                // skin can carry a conduit to it: it keeps to the barrel.
                int topZ = layout.shape().tuning().compactPlan()
                        ? Math.min(z + 12, (int) Math.floor(c.capStartZ()) - 8) : z + 12;
                BlockCell top = outermost(new BlockCell((int) Math.floor(c.cx()),
                        (int) Math.ceil(c.cy() + c.radius()) + 3, topZ), BlockFacing.UP, 20);
                site(CoscoLayout.ReservationKind.POINT_DEFENSE, side + " nacelle dorsal point defense " + k, top,
                        BlockFacing.UP, true);
                BlockCell bottom = outermost(new BlockCell((int) Math.floor(c.cx()),
                        (int) Math.floor(c.cy() - c.radius()) - 3, z + 6), BlockFacing.DOWN, 20);
                site(CoscoLayout.ReservationKind.POINT_DEFENSE, side + " nacelle ventral point defense " + k, bottom,
                        BlockFacing.DOWN, true);
            }
            for (int dy : new int[] {-6, 6}) {
                BlockCell tail = outermost(new BlockCell((int) Math.floor(c.cx()), (int) Math.floor(c.cy()) + dy,
                        (int) Math.floor(c.rearZ()) - 4), BlockFacing.NORTH, 10);
                site(CoscoLayout.ReservationKind.POINT_DEFENSE, side + " nacelle tail point defense", tail,
                        BlockFacing.NORTH, true);
            }
            // Her arcs astern (CoscoLineOfFireTest): an array either side of each nacelle's tail cap.
            int tx = (int) Math.floor(c.cx());
            int ty = (int) Math.floor(c.cy());
            int tz = (int) Math.floor(c.rearZ()) - 4;
            for (int dx : new int[] {-6, 6}) {
                String which = dx * outboard.stepX() > 0 ? "outboard" : "inboard";
                if (!firstClearSite(CoscoLayout.ReservationKind.PHASER, side + " nacelle tail phaser " + which,
                        BlockFacing.NORTH, 10, new BlockCell(tx + dx, ty, tz), new BlockCell(tx + dx, ty + 2, tz),
                        new BlockCell(tx + dx / 2, ty - 2, tz))) {
                    layout.notes.add("no clear site for a " + side.toLowerCase(java.util.Locale.ROOT)
                            + " nacelle tail phaser");
                }
            }
        }
        engines();
        sensorsAndCameras();
        heavyMounts();
        shieldEmitters();
        rcs();
        manoeuvringEngines();
        liftGrid();
        redundantEngines();
    }

    /**
     * The engines that keep her thrust with any one zone lost (Issue #279, {@code
     * CoscoSinglePointOfFailureTest}): her impulse engines all stand in the saucer's aft sector and her
     * retro engines mostly on the dish, so main engines are added on the secondary hull's transom and both
     * nacelles' tails, pushing her ahead, and retro engines further round the saucer's forward rim, in its
     * fore-port and fore-starboard sectors. No one zone then holds half her thrust along any axis.
     */
    private void redundantEngines() {
        CoscoShape shape = layout.shape();
        CoscoShape.Ellipsoid hull = shape.secondary();
        int stern = (int) Math.floor(hull.sternZ()) - 4;
        int n = 0;
        for (int y = (int) Math.floor(hull.cy() - 0.8 * hull.ry()); y <= hull.cy() + 0.8 * hull.ry() && n < 40;
                y += 3) {
            for (int x = -24; x <= 24 && n < 40; x += 3) {
                if (engineSite(CoscoLayout.ReservationKind.MAIN_ENGINE, "Transom main engine " + (n + 1),
                        "transom main", new BlockCell(x, y, stern), BlockFacing.NORTH, 60)) {
                    n++;
                }
            }
        }
        for (NacellePlan plan : List.of(layout.portNacelle, layout.starboardNacelle)) {
            CoscoShape.Capsule c = plan.capsule();
            String side = plan.mirrored() ? "Starboard" : "Port";
            int k = 0;
            for (int dy = -4; dy <= 4 && k < 14; dy += 2) {
                for (int dx = -4; dx <= 4 && k < 14; dx += 2) {
                    if (engineSite(CoscoLayout.ReservationKind.MAIN_ENGINE, side + " nacelle main engine " + (k + 1),
                            side.toLowerCase(Locale.ROOT) + " nacelle main",
                            new BlockCell((int) Math.floor(c.cx()) + dx, (int) Math.floor(c.cy()) + dy,
                                    (int) Math.floor(c.rearZ()) - 4), BlockFacing.NORTH, 12)) {
                        k++;
                    }
                }
            }
        }
        CoscoShape.Saucer s = shape.saucer();
        double r = s.radius();
        int mid = (int) Math.round(s.cy());
        for (int side : new int[] {1, -1}) {
            int k = 0;
            // A smaller saucer's forward shoulders are taken by the bow thrusters out to the Cosco's 44 degrees, so a
            // compact plan carries on round the rim to find the room.
            boolean compact = layout.shape().tuning().compactPlan();
            int furthest = compact ? 70 : 44;
            // The Cosco's plan stops at sixteen a side and finds eleven; a compact plan asks for the eleven.
            int most = compact ? 11 : 16;
            for (int degrees = 26; degrees <= furthest && k < most; degrees += 3) {
                double bearing = side * Math.toRadians(degrees);
                int x = (int) Math.floor(s.cx() + r * Math.sin(bearing));
                for (int y : layout.shape().tuning().compactPlan()
                        ? new int[] {mid - 3, mid, mid + 3, mid - 6, mid + 6, mid - 8, mid + 8}
                        : new int[] {mid - 3, mid, mid + 3}) {
                    if (k < most && engineSite(CoscoLayout.ReservationKind.RETRO_ENGINE,
                            (side > 0 ? "Port" : "Starboard") + " shoulder retro engine " + (k + 1),
                            side > 0 ? "port shoulder retro" : "starboard shoulder retro",
                            new BlockCell(x, y, (int) Math.floor(s.cz() + r) + 4), BlockFacing.SOUTH, 90)) {
                        k++;
                    }
                }
            }
        }
    }

    /** Sites round the saucer's rim, each facing out along the axis nearest its bearing. */
    private void rimSites(CoscoLayout.ReservationKind kind, String label, int count, double offset, int yOffset) {
        CoscoShape.Saucer s = layout.shape().saucer();
        int y = (int) Math.round(s.cy()) + yOffset - 5;
        int n = 0;
        for (int i = 0; i < count; i++) {
            double bearing = i * 2.0 * Math.PI / count + offset + Math.PI / 32.0;
            BlockFacing out = LayoutFit.axisToward(Math.sin(bearing), Math.cos(bearing));
            int x = (int) Math.floor(s.cx() + (s.radius() + 4) * Math.sin(bearing));
            int z = (int) Math.floor(s.cz() + (s.radius() + 4) * Math.cos(bearing));
            BlockCell rim = outermost(new BlockCell(x, y, z), out, 30);
            boolean placed = kind == CoscoLayout.ReservationKind.PHASER
                    ? strip(kind, label + " " + (n + 1), rim, out, out.stepZ() != 0 ? 1 : 0, out.stepX() != 0 ? 1 : 0)
                    : site(kind, label + " " + (n + 1), rim, out, true);
            if (placed) {
                n++;
            }
        }
    }

    private void foreTubes() {
        for (CoscoLayout.Room room : layout.rooms) {
            if (room.kind() != CoscoRooms.Kind.TORPEDO_ROOM || room.region() != CoscoShape.Region.SAUCER) {
                continue;
            }
            CoscoShape.Saucer s = layout.shape().saucer();
            int y = room.anchor().y() + 1;
            int n = 0;
            int step = room.anchor().x() >= 0 ? 3 : -3;
            for (int i = 1; i <= 10 && n < 2; i++) {
                int x = (int) Math.floor(s.cx() + step * (i + 5));
                BlockCell skin = outermost(new BlockCell(x, y, (int) Math.floor(s.cz() + s.radius() + 4)),
                        BlockFacing.SOUTH, 60);
                if (skin != null && room.anchor().x() * (skin.x() + 0.5) > 0 && site(
                        CoscoLayout.ReservationKind.TORPEDO_LAUNCHER, room.name() + " tube " + (n + 1), skin,
                        BlockFacing.SOUTH, true)) {
                    magazines(skin, BlockFacing.SOUTH, room.name() + " tube " + (n + 1));
                    n++;
                }
            }
        }
    }

    private void engines() {
        CoscoShape shape = layout.shape();
        CoscoShape.ImpulseDeck deck = shape.impulseDeck();
        int roof = (int) Math.floor(deck.roofY());
        int n = 0;
        for (int side : new int[] {1, -1}) {
            for (int x = 30; x <= 46; x += 2) {
                for (int y = roof - 7; y <= roof - 3; y += 2) {
                    int hx = side > 0 ? x : -1 - x;
                    int aft = (int) Math.floor(deck.cz() - deck.outerRadius()) - 4;
                    BlockCell face = outermost(new BlockCell(hx, y, aft), BlockFacing.NORTH, 20);
                    if (face != null && skinFacing(face, BlockFacing.NORTH) && free(face)) {
                        taken.add(face);
                        fit.reserve(CoscoLayout.ReservationKind.MAIN_ENGINE, "Impulse engine " + (++n), face,
                                BlockFacing.NORTH, null, side > 0 ? "port impulse" : "starboard impulse");
                    }
                }
            }
        }
    }

    private void sensorsAndCameras() {
        CoscoShape shape = layout.shape();
        CoscoShape.Saucer s = shape.saucer();
        int cx = (int) Math.floor(s.cx());
        int cz = (int) Math.floor(s.cz());
        site(CoscoLayout.ReservationKind.SENSOR, "Ventral sensor dome", outermost(new BlockCell(cx, 1, cz + 4),
                BlockFacing.DOWN, 200), BlockFacing.DOWN, false);
        site(CoscoLayout.ReservationKind.SENSOR, "Dorsal sensor array", outermost(new BlockCell(cx,
                shape.bounds().max().y() + 2, cz - (int) (0.3 * s.radius())), BlockFacing.UP, 200), BlockFacing.UP,
                false);
        site(CoscoLayout.ReservationKind.SENSOR, "Forward sensor array", outermost(new BlockCell(cx,
                (int) Math.round(s.cy()) + 3, (int) Math.floor(s.cz() + s.radius()) + 4), BlockFacing.SOUTH, 20),
                BlockFacing.SOUTH, false);
        CoscoShape.Ellipsoid hull = shape.secondary();
        // Just under the dish's rim, on the plated face rather than in the glowing dish itself.
        site(CoscoLayout.ReservationKind.SENSOR, "Deflector sensor", outermost(new BlockCell(0,
                (int) Math.round(hull.dishY() - hull.dishRadius()) - 3, (int) Math.ceil(hull.bowZ()) + 4),
                BlockFacing.SOUTH, 20), BlockFacing.SOUTH, false);
        for (NacellePlan plan : List.of(layout.portNacelle, layout.starboardNacelle)) {
            CoscoShape.Capsule c = plan.capsule();
            site(CoscoLayout.ReservationKind.SENSOR, (plan.mirrored() ? "Starboard" : "Port") + " nacelle sensor",
                    outermost(new BlockCell((int) Math.floor(c.cx()), (int) Math.ceil(c.cy() + c.radius()) + 3,
                            (int) Math.round(c.capStartZ()) - 10), BlockFacing.UP, 20), BlockFacing.UP, false);
        }
        firstSite(CoscoLayout.ReservationKind.SENSOR, "Aft sensor array", BlockFacing.NORTH, 20,
                aftStarts(new BlockCell(0, (int) Math.floor(shape.impulseDeck().roofY()) - 2,
                        (int) Math.floor(s.cz() - s.radius()) - 4), 0, 4, -4, 8, -8));
        site(CoscoLayout.ReservationKind.HULL_CAMERA, "Battle bridge camera", outermost(new BlockCell(0,
                (int) Math.round(hull.dishY() + hull.dishRadius() + 3), (int) Math.ceil(hull.bowZ()) + 4),
                BlockFacing.SOUTH, 20), BlockFacing.SOUTH, false);
        // A camera looking out of every face, for the viewscreen's one-click views (ADR-0078).
        int mid = (int) Math.round(s.cy());
        BlockCell[] aftCameraStarts = aftStarts(new BlockCell(-6, (int) Math.floor(shape.impulseDeck().roofY()) - 2,
                (int) Math.floor(s.cz() - s.radius()) - 4), -6, 5, -10, 9, -14, 13);
        firstSite(CoscoLayout.ReservationKind.HULL_CAMERA, "Aft camera", BlockFacing.NORTH, 20, aftCameraStarts);
        firstSite(CoscoLayout.ReservationKind.HULL_CAMERA, "Ventral camera", BlockFacing.DOWN, 200,
                new BlockCell(cx, 1, cz - 20), new BlockCell(cx + 6, 1, cz - 20), new BlockCell(cx, 1, cz - 30));
        firstSite(CoscoLayout.ReservationKind.HULL_CAMERA, "Dorsal camera", BlockFacing.UP, 200,
                new BlockCell(cx, shape.bounds().max().y() + 2, cz - (int) (0.5 * s.radius())),
                new BlockCell(cx + 6, shape.bounds().max().y() + 2, cz - (int) (0.5 * s.radius())));
        firstSite(CoscoLayout.ReservationKind.HULL_CAMERA, "Port camera", BlockFacing.EAST, 60,
                new BlockCell((int) Math.ceil(s.cx() + s.radius()) + 4, mid + 5, cz),
                new BlockCell((int) Math.ceil(s.cx() + s.radius()) + 4, mid - 5, cz));
        firstSite(CoscoLayout.ReservationKind.HULL_CAMERA, "Starboard camera", BlockFacing.WEST, 60,
                new BlockCell((int) Math.floor(s.cx() - s.radius()) - 5, mid + 5, cz),
                new BlockCell((int) Math.floor(s.cx() - s.radius()) - 5, mid - 5, cz));
    }

    /**
     * Where a fitting that looks astern may stand. The Cosco's is the saucer's trailing rim, one start (the
     * given one) and its mirror: {@code xs} beyond the first are only for a compact plan. A compact plan's name
     * runs across that rim (see {@link #planDecals}) and the decal keeps fittings off it, so an aft sensor or
     * camera would be refused there and the Tempest would have nothing looking astern. Her candidates are then
     * the secondary hull's transom, above the engines, at the given offsets.
     */
    private BlockCell[] aftStarts(BlockCell saucerStart, int... xs) {
        List<BlockCell> starts = new ArrayList<>();
        starts.add(saucerStart);
        if (layout.shape().tuning().compactPlan()) {
            CoscoShape.Ellipsoid hull = layout.shape().secondary();
            int stern = (int) Math.floor(hull.sternZ()) - 4;
            for (double rise : new double[] {0.55, 0.35, 0.7}) {
                int y = (int) Math.floor(hull.cy() + rise * hull.ry());
                for (int x : xs) {
                    starts.add(new BlockCell(x, y, stern));
                }
            }
        }
        return starts.toArray(new BlockCell[0]);
    }

    /**
     * Her heavy mounts at the bow (Issue #279, M5b): a capital spinal mount in the deflector dish's centre,
     * looking straight ahead under the saucer, and at the saucer's bow two capital beam mounts and two
     * tractor emitters, all facing forward. The aft pair of each is set into the transom beside the aft
     * torpedo tubes and the shuttle bay door ({@link #aftTubes}, {@link #bayDoor}).
     */
    private void heavyMounts() {
        CoscoShape shape = layout.shape();
        CoscoShape.Saucer s = shape.saucer();
        CoscoShape.Ellipsoid hull = shape.secondary();
        int bow = (int) Math.floor(s.cz() + s.radius()) + 4;
        int mid = (int) Math.round(s.cy());
        // On the plated bow below the deflector dish, under its sensor: the dish itself is glass, which no
        // conduit is laid through.
        int below = (int) Math.round(hull.dishY() - hull.dishRadius());
        int above = (int) Math.round(hull.dishY() + hull.dishRadius());
        int nose = (int) Math.ceil(hull.bowZ()) + 4;
        if (!firstClearSite(CoscoLayout.ReservationKind.SPINAL, "Spinal mount", BlockFacing.SOUTH, 20,
                new BlockCell(0, below - 6, nose), new BlockCell(0, below - 8, nose), new BlockCell(3, below - 5, nose),
                new BlockCell(0, above + 6, nose))) {
            layout.notes.add("no clear bow site for the spinal mount");
        }
        for (int side : new int[] {1, -1}) {
            String name = side > 0 ? "Port" : "Starboard";
            if (!firstClearSite(CoscoLayout.ReservationKind.BEAM, name + " bow beam", BlockFacing.SOUTH, 30,
                    new BlockCell(side * 24, mid - 2, bow), new BlockCell(side * 26, mid - 2, bow),
                    new BlockCell(side * 24, mid + 1, bow), new BlockCell(side * 30, mid - 2, bow))) {
                layout.notes.add("no clear site for the " + name.toLowerCase(java.util.Locale.ROOT) + " bow beam");
            }
            if (!firstClearSite(CoscoLayout.ReservationKind.TRACTOR_EMITTER, name + " bow tractor emitter",
                    BlockFacing.SOUTH, 30, new BlockCell(side * 32, mid - 2, bow),
                    new BlockCell(side * 34, mid - 2, bow), new BlockCell(side * 32, mid + 1, bow),
                    new BlockCell(side * 20, mid - 2, bow))) {
                layout.notes.add("no clear site for the " + name.toLowerCase(java.util.Locale.ROOT)
                        + " bow tractor emitter");
            }
        }
    }

    /** {@link #firstSite}, for a mount that must see clear along its facing: a weapon or an emitter. */
    private boolean firstClearSite(CoscoLayout.ReservationKind kind, String label, BlockFacing out, int limit,
            BlockCell... starts) {
        for (BlockCell start : starts) {
            if (site(kind, label, outermost(start, out, limit), out, true)) {
                return true;
            }
        }
        attempted.put(label, label + ": none of " + starts.length + " candidate cells would take it");
        return false;
    }

    /** The first of several candidate starts that yields a free skin cell facing {@code out}. */
    private boolean firstSite(CoscoLayout.ReservationKind kind, String label, BlockFacing out, int limit,
            BlockCell... starts) {
        for (BlockCell start : starts) {
            if (site(kind, label, outermost(start, out, limit), out, false)) {
                return true;
            }
        }
        attempted.put(label, label + ": none of " + starts.length + " candidate cells would take it");
        return false;
    }

    /**
     * Shield emitters on her skin (Issue #279, M5b): at least four looking out of every face of her
     * field, spread over the saucer, the secondary hull and both nacelles so no one zone carries a face.
     * ADR-0048 gives an emitter the region of the field its position falls in, so each sits at the far
     * end of her along that face's axis.
     */
    private void shieldEmitters() {
        CoscoShape shape = layout.shape();
        CoscoShape.Saucer s = shape.saucer();
        CoscoShape.Ellipsoid hull = shape.secondary();
        double r = s.radius();
        int mid = (int) Math.round(s.cy());
        int top = shape.bounds().max().y() + 2;
        int n = 0;
        // Fore: the saucer's bow, either side of the tubes and the sensor.
        for (int degrees : new int[] {-40, -30, 30, 40, -50, 50}) {
            double b = Math.toRadians(degrees);
            n += firstSite(CoscoLayout.ReservationKind.SHIELD_EMITTER, "Forward shield emitter " + (n + 1),
                    BlockFacing.SOUTH, 60, new BlockCell((int) Math.floor(s.cx() + r * Math.sin(b)), mid + 5,
                            (int) Math.floor(s.cz() + r) + 4),
                    new BlockCell((int) Math.floor(s.cx() + r * Math.sin(b)), mid - 5,
                            (int) Math.floor(s.cz() + r) + 4)) ? 1 : 0;
        }
        // Aft: the nacelles' tails and the secondary hull's transom.
        n = 0;
        for (NacellePlan plan : List.of(layout.portNacelle, layout.starboardNacelle)) {
            CoscoShape.Capsule c = plan.capsule();
            for (int dy : new int[] {-9, 9}) {
                n += firstSite(CoscoLayout.ReservationKind.SHIELD_EMITTER, "Aft shield emitter " + (n + 1),
                        BlockFacing.NORTH, 12, new BlockCell((int) Math.floor(c.cx()), (int) Math.floor(c.cy()) + dy,
                                (int) Math.floor(c.rearZ()) - 4),
                        new BlockCell((int) Math.floor(c.cx()) + 3, (int) Math.floor(c.cy()) + dy,
                                (int) Math.floor(c.rearZ()) - 4)) ? 1 : 0;
            }
        }
        int stern = (int) Math.floor(hull.sternZ());
        for (int x : new int[] {-16, 15}) {
            n += firstSite(CoscoLayout.ReservationKind.SHIELD_EMITTER, "Aft shield emitter " + (n + 1),
                    BlockFacing.NORTH, 40, new BlockCell(x, (int) Math.round(hull.centreYAt(-1.0)) + 14, stern - 6),
                    new BlockCell(x, (int) Math.round(hull.centreYAt(-1.0)) - 14, stern - 6)) ? 1 : 0;
        }
        // Port and starboard: the saucer's flanks and the nacelles' outboard sides.
        for (int side : new int[] {1, -1}) {
            BlockFacing out = side > 0 ? BlockFacing.EAST : BlockFacing.WEST;
            String name = side > 0 ? "Port" : "Starboard";
            int startX = side > 0 ? (int) Math.ceil(s.cx() + r) + 4 : (int) Math.floor(s.cx() - r) - 5;
            n = 0;
            // Across three of the saucer's outer sectors, so no one zone carries the face.
            for (int degrees : new int[] {60, 120, 80, 100}) {
                int z = (int) Math.floor(s.cz() + r * Math.cos(Math.toRadians(degrees)));
                n += firstSite(CoscoLayout.ReservationKind.SHIELD_EMITTER, name + " shield emitter " + (n + 1),
                        out, 60, new BlockCell(startX, mid + 5, z), new BlockCell(startX, mid - 5, z)) ? 1 : 0;
            }
            NacellePlan plan = side > 0 ? layout.portNacelle : layout.starboardNacelle;
            CoscoShape.Capsule c = plan.capsule();
            // Below the nacelle's axis: above it, her field's dorsal face is nearer than her side.
            for (int z : new int[] {-60, -20}) {
                n += firstSite(CoscoLayout.ReservationKind.SHIELD_EMITTER, name + " shield emitter " + (n + 1),
                        out, 20, new BlockCell((int) Math.round(c.cx() + side * (c.radius() + 4)),
                                (int) Math.floor(c.cy()) - 10, z),
                        new BlockCell((int) Math.round(c.cx() + side * (c.radius() + 4)),
                                (int) Math.floor(c.cy()) - 7, z)) ? 1 : 0;
            }
        }
        // Dorsal: the saucer's crown, and the nacelles' backs.
        n = 0;
        boolean compact = layout.shape().tuning().compactPlan();
        // Off to the sides of her crown, clear of her name and registry. A short hull's field is nearly as tall as it
        // is wide, so her crown emitters stand nearer her middle for her field to call them dorsal.
        double inner = compact ? 0.50 : 0.65;
        double outer = compact ? 0.55 : 0.70;
        for (int degrees : compact ? new int[] {50, 90, 130, 230, 270, 310} : new int[] {60, 120, 240, 300}) {
            double b = Math.toRadians(degrees);
            n += firstSite(CoscoLayout.ReservationKind.SHIELD_EMITTER, "Dorsal shield emitter " + (n + 1),
                    BlockFacing.UP, 200, new BlockCell((int) Math.floor(s.cx() + inner * r * Math.sin(b)), top,
                            (int) Math.floor(s.cz() + inner * r * Math.cos(b))),
                    new BlockCell((int) Math.floor(s.cx() + outer * r * Math.sin(b)), top,
                            (int) Math.floor(s.cz() + outer * r * Math.cos(b)) + 3)) ? 1 : 0;
        }
        for (NacellePlan plan : List.of(layout.portNacelle, layout.starboardNacelle)) {
            CoscoShape.Capsule c = plan.capsule();
            // The Cosco's nacelles lie far enough aft for -100 to be on their backs; a shorter hull's are found by
            // where the nacelle is.
            int backZ = compact ? (int) Math.ceil(c.rearZ()) + 12 : -100;
            n += firstSite(CoscoLayout.ReservationKind.SHIELD_EMITTER, "Dorsal shield emitter " + (n + 1),
                    BlockFacing.UP, 20,
                    new BlockCell((int) Math.floor(c.cx()), (int) Math.ceil(c.cy() + c.radius()) + 3, backZ),
                    new BlockCell((int) Math.floor(c.cx()), (int) Math.ceil(c.cy() + c.radius()) + 3, backZ + 6))
                    ? 1 : 0;
        }
        // Ventral: along the keel.
        n = 0;
        for (int z : compact ? keelStations(hull) : new int[] {-120, -60, 0, 60, 120}) {
            n += firstSite(CoscoLayout.ReservationKind.SHIELD_EMITTER, "Ventral shield emitter " + (n + 1),
                    BlockFacing.DOWN, 200, new BlockCell(-3, 1, z), new BlockCell(2, 1, z + 3),
                    new BlockCell(-3, 1, z + 5)) ? 1 : 0;
        }
    }

    /**
     * Five stations along the secondary hull's keel, from her stern to her bow. The decks along a short keel's belly
     * are mostly one pressure zone, her lowest, so the stations lie where the ends of the hull put the zones behind the
     * skin apart: a short hull's emitters back onto at least three zones all the same.
     */
    private static int[] keelStations(CoscoShape.Ellipsoid hull) {
        double[] fractions = {-0.85, -0.62, -0.05, 0.55, 0.92};
        int[] stations = new int[fractions.length];
        for (int i = 0; i < stations.length; i++) {
            stations[i] = (int) Math.round(hull.cz() + fractions[i] * hull.rz());
        }
        return stations;
    }

    private void rcs() {
        CoscoShape.Saucer s = layout.shape().saucer();
        int y = (int) Math.round(s.cy());
        int n = 0;
        for (int i = 0; i < 4; i++) {
            double bearing = Math.PI / 4.0 + i * Math.PI / 2.0;
            int x = (int) Math.floor(s.cx() + (s.radius() + 4) * Math.sin(bearing));
            int z = (int) Math.floor(s.cz() + (s.radius() + 4) * Math.cos(bearing));
            for (BlockFacing out : new BlockFacing[] {LayoutFit.axisToward(Math.sin(bearing), 0.0),
                LayoutFit.axisToward(0.0, Math.cos(bearing))}) {
                BlockCell cell = outermost(new BlockCell(x, y, z), out, 40);
                if (cell != null && skinFacing(cell, out) && free(cell)) {
                    taken.add(cell);
                    fit.reserve(CoscoLayout.ReservationKind.RCS, "Saucer RCS cluster " + (i + 1), cell, out, null,
                            "saucer RCS " + (i + 1));
                    n++;
                }
            }
        }
        CoscoShape.Ellipsoid hull = layout.shape().secondary();
        for (double pz : new double[] {-0.85, 0.85}) {
            int z = (int) Math.floor(hull.cz() + pz * hull.rz());
            int yy = (int) Math.round(hull.centreYAt(pz));
            for (BlockFacing out : new BlockFacing[] {BlockFacing.EAST, BlockFacing.WEST, BlockFacing.UP}) {
                BlockCell start = out == BlockFacing.UP ? new BlockCell(0, layout.shape().bounds().max().y(), z)
                        : new BlockCell(out.stepX() * ((int) Math.ceil(hull.rx()) + 4), yy, z);
                BlockCell cell = outermost(start, out, 200);
                if (cell != null && skinFacing(cell, out) && free(cell)) {
                    taken.add(cell);
                    fit.reserve(CoscoLayout.ReservationKind.RCS, "Secondary hull RCS " + (pz < 0 ? "aft" : "forward"),
                            cell, out, null, "secondary RCS " + (pz < 0 ? "aft" : "forward"));
                    n++;
                }
            }
        }
        if (n == 0) {
            throw new IllegalStateException("no RCS sites");
        }
    }

    /**
     * An engine site: the outermost hull cell scanning inward from {@code start} along {@code -out}, if it
     * faces open space that way and nothing else is fitted beside it.
     */
    private boolean engineSite(CoscoLayout.ReservationKind kind, String label, String group, BlockCell start,
            BlockFacing out, int limit) {
        BlockCell cell = outermost(start, out, limit);
        if (cell == null || !skinFacing(cell, out) || !free(cell)) {
            return false;
        }
        taken.add(cell);
        fit.reserve(kind, label, cell, out, null, group);
        return true;
    }

    /**
     * The engines that move her every way but forward and up (Issue #279, M5b): retro engines on the
     * saucer's forward rim and round the deflector dish, lateral engines on the saucer's flanks and the
     * nacelles' outboard sides aft, and dorsal engines on the saucer's crown and the nacelles' backs. The
     * forward groups sit ahead of her centre of mass (under the saucer's aft third) and the aft groups
     * behind it, so a translation can be flown without turning her and a turn without translating.
     */
    private void manoeuvringEngines() {
        CoscoShape shape = layout.shape();
        CoscoShape.Saucer s = shape.saucer();
        double r = s.radius();
        int mid = (int) Math.round(s.cy());
        int[] rows = {mid - 3, mid, mid + 3};
        int n = 0;
        // Retro: the saucer's forward rim, either side of the bow's tubes, sensor and airlock.
        for (int side : new int[] {1, -1}) {
            for (int degrees = 6; degrees <= 20; degrees += 3) {
                double bearing = side * Math.toRadians(degrees);
                int x = (int) Math.floor(s.cx() + r * Math.sin(bearing));
                for (int y : rows) {
                    if (engineSite(CoscoLayout.ReservationKind.RETRO_ENGINE, "Retro engine " + (n + 1),
                            side > 0 ? "port retro" : "starboard retro",
                            new BlockCell(x, y, (int) Math.floor(s.cz() + r) + 4), BlockFacing.SOUTH, 60)) {
                        n++;
                    }
                }
            }
        }
        // Retro: round the deflector dish on the secondary hull's blunt forward face.
        CoscoShape.Ellipsoid hull = shape.secondary();
        n = 0;
        for (double ring : new double[] {hull.dishRadius() + 2.5, hull.dishRadius() + 5.5}) {
            for (int i = 0; i < 16; i++) {
                double a = i * Math.PI / 8.0 + Math.PI / 16.0;
                int x = (int) Math.floor(hull.cx() + ring * Math.sin(a));
                int y = (int) Math.floor(hull.dishY() + ring * Math.cos(a));
                if (engineSite(CoscoLayout.ReservationKind.RETRO_ENGINE, "Dish retro engine " + (n + 1),
                        "dish retro", new BlockCell(x, y, (int) Math.ceil(hull.bowZ()) + 4), BlockFacing.SOUTH,
                        40)) {
                    n++;
                }
            }
        }
        // Lateral: the saucer's port and starboard flanks, ahead of her centre of mass.
        for (int side : new int[] {1, -1}) {
            BlockFacing out = side > 0 ? BlockFacing.EAST : BlockFacing.WEST;
            int startX = side > 0 ? (int) Math.ceil(s.cx() + r) + 4 : (int) Math.floor(s.cx() - r) - 5;
            n = 0;
            for (int degrees = -30; degrees <= 30; degrees += 6) {
                int z = (int) Math.floor(s.cz() + r * Math.cos(Math.toRadians(90 + degrees)));
                for (int y : new int[] {mid - 3, mid + 3}) {
                    if (engineSite(CoscoLayout.ReservationKind.LATERAL_ENGINE,
                            (side > 0 ? "Port" : "Starboard") + " saucer lateral engine " + (n + 1),
                            (side > 0 ? "port" : "starboard") + " forward lateral", new BlockCell(startX, y, z), out,
                            60)) {
                        n++;
                    }
                }
            }
            // Yaw thrusters at the bow's shoulders: the forward rim's flank-facing cells, as far ahead
            // of her centre of mass as the saucer reaches.
            n = 0;
            for (int degrees = 24; degrees <= 72; degrees += 2) {
                int z = (int) Math.floor(s.cz() + r * Math.cos(Math.toRadians(degrees)));
                for (int y = mid - 5; y <= mid + 5; y += 2) {
                    if (engineSite(CoscoLayout.ReservationKind.RCS,
                            (side > 0 ? "Port" : "Starboard") + " bow yaw thruster " + (n + 1),
                            (side > 0 ? "port" : "starboard") + " bow yaw", new BlockCell(startX, y, z), out, 60)) {
                        n++;
                    }
                }
            }
        }
        // Lateral, yaw and dorsal: the nacelles, behind her centre of mass. Lateral engines along the
        // outboard flank's middle, yaw thrusters on both flanks of the tail, dorsal engines on the back.
        for (NacellePlan plan : List.of(layout.portNacelle, layout.starboardNacelle)) {
            CoscoShape.Capsule c = plan.capsule();
            String side = plan.mirrored() ? "Starboard" : "Port";
            String group = side.toLowerCase(Locale.ROOT);
            BlockFacing outboard = plan.mirrored() ? BlockFacing.WEST : BlockFacing.EAST;
            BlockFacing inboard = plan.mirrored() ? BlockFacing.EAST : BlockFacing.WEST;
            int cy = (int) Math.floor(c.cy());
            int k = 0;
            for (int z = (int) Math.ceil(c.rearZ()) + 70; z < 0; z += 12) {
                int x = (int) Math.round(c.cx() + outboard.stepX() * (c.radius() + 4));
                for (int dy : new int[] {-5, 5}) {
                    if (engineSite(CoscoLayout.ReservationKind.LATERAL_ENGINE, side + " nacelle lateral engine "
                            + (k + 1), group + " aft lateral", new BlockCell(x, cy + dy, z), outboard, 20)) {
                        k++;
                    }
                }
            }
            int y0 = 0;
            for (BlockFacing out : new BlockFacing[] {outboard, inboard}) {
                int x = (int) Math.round(c.cx() + out.stepX() * (c.radius() + 4));
                y0 = 0;
                // The inboard flank carries the blue warp grille round the axis: its thrusters go above
                // and below the grille, on plate.
                int[] heights = out == outboard ? new int[] {-4, 4} : new int[] {-10, 10};
                for (int z = (int) Math.ceil(c.rearZ()) + 2; z < (int) Math.ceil(c.rearZ()) + 62; z += 3) {
                    for (int dy : heights) {
                        if (engineSite(CoscoLayout.ReservationKind.RCS, side + " nacelle yaw thruster " + (y0 + 1),
                                group + " tail yaw " + (out == outboard ? "outboard" : "inboard"),
                                new BlockCell(x, cy + dy, z), out, 20)) {
                            y0++;
                        }
                    }
                }
            }
            int d = 0;
            for (int z = (int) Math.ceil(c.rearZ()) + 8; z < 0; z += 16) {
                if (engineSite(CoscoLayout.ReservationKind.DORSAL_ENGINE, side + " nacelle dorsal engine " + (d + 1),
                        group + " nacelle dorsal", new BlockCell((int) Math.floor(c.cx()),
                                (int) Math.ceil(c.cy() + c.radius()) + 3, z), BlockFacing.UP, 20)) {
                    d++;
                }
            }
        }
        // Dorsal: a ring on the saucer's crown near the rim.
        n = 0;
        for (int i = 0; i < 16; i++) {
            double bearing = i * Math.PI / 8.0;
            int x = (int) Math.floor(s.cx() + 0.88 * r * Math.sin(bearing));
            int z = (int) Math.floor(s.cz() + 0.88 * r * Math.cos(bearing));
            if (engineSite(CoscoLayout.ReservationKind.DORSAL_ENGINE, "Saucer dorsal engine " + (n + 1),
                    "saucer dorsal", new BlockCell(x, shape.bounds().max().y() + 2, z), BlockFacing.UP, 200)) {
                n++;
            }
        }
    }

    /**
     * The ventral lift grid: skin cells on her belly, six apart, where lift engines can hang and push up
     * — under the saucer, along the keel and under the nacelles, clear of lettering, doors and other
     * fittings.
     */
    private void liftGrid() {
        for (NacellePlan plan : List.of(layout.portNacelle, layout.starboardNacelle)) {
            CoscoShape.Capsule c = plan.capsule();
            for (int z = (int) Math.ceil(c.rearZ()) + 6; z < c.capStartZ() - 6; z += 6) {
                for (int x : new int[] {(int) Math.floor(c.cx()) - 2, (int) Math.floor(c.cx()) + 2}) {
                    BlockCell cell = outermost(new BlockCell(x, (int) Math.floor(c.cy() - c.radius()) - 3, z),
                            BlockFacing.DOWN, 20);
                    if (cell == null || !skinFacing(cell, BlockFacing.DOWN) || !free(cell)) {
                        continue;
                    }
                    taken.add(cell);
                    fit.reserve(CoscoLayout.ReservationKind.LIFT_ENGINE, "Lift grid nacelle", cell, BlockFacing.DOWN,
                            null, "nacelle lift grid");
                }
            }
        }
        BlockRegion b = layout.shape().bounds();
        for (int x = b.min().x() + 3; x <= b.max().x(); x += 3) {
            for (int z = b.min().z() + 3; z <= b.max().z(); z += 3) {
                BlockCell cell = outermost(new BlockCell(x, 1, z), BlockFacing.DOWN, b.max().y() + 2);
                if (cell == null || !skinFacing(cell, BlockFacing.DOWN)) {
                    continue;
                }
                CoscoShape.Region region = layout.shape().regionOf(cell.x(), cell.y(), cell.z());
                if (region != CoscoShape.Region.SAUCER && region != CoscoShape.Region.SECONDARY) {
                    continue;
                }
                // Nine apart under the saucer, six along the keel: the saucer's grid is mostly ahead of
                // her centre of mass, where the keel's and the nacelles' must balance it.
                int spacing = region == CoscoShape.Region.SAUCER ? 9 : 6;
                if (Math.floorMod(x - b.min().x() - 3, spacing) != 0
                        || Math.floorMod(z - b.min().z() - 3, spacing) != 0) {
                    continue;
                }
                if (!free(cell) || !skinFacing(cell.offset(1, 0, 0), BlockFacing.DOWN)
                        || !skinFacing(cell.offset(0, 0, 1), BlockFacing.DOWN)) {
                    continue;
                }
                taken.add(cell);
                fit.reserve(CoscoLayout.ReservationKind.LIFT_ENGINE,
                        "Lift grid " + region.name().toLowerCase(Locale.ROOT), cell, BlockFacing.DOWN, null,
                        region == CoscoShape.Region.SAUCER ? "saucer lift grid" : "keel lift grid");
            }
        }
    }

    // ------------------------------------------------------------------ lettering

    private void planDecals() {
        CoscoShape shape = layout.shape();
        CoscoShape.Saucer s = shape.saucer();
        double moduleR = shape.bridgeModule().radius();
        String name = layout.profile().lettering();
        String registry = layout.profile().registry();
        // The saucer's top: the registry ahead of the bridge and the name behind it, as large as fits.
        int topScale = scaleFor(name, 2.0 * s.radius() * 0.62, 3);
        if (topScale > 0) {
            int h = HullLettering.height(topScale);
            int foreBottom = (int) Math.ceil(s.cz() + moduleR + 4);
            layout.decals.add(centred(registry, topScale, HullLettering.Face.TOP, CoscoShape.Region.SAUCER, 0,
                    foreBottom + h - 1));
            int aftTop = (int) Math.floor(s.cz() - moduleR - 4);
            layout.decals.add(centred(name, topScale, HullLettering.Face.TOP, CoscoShape.Region.SAUCER, 0, aftTop));
            // Her belly: both forward of the neck, clear of the secondary hull below.
            int foreTop = (int) Math.floor(s.cz() + 0.20 * s.radius()) + 2 * h + 4;
            layout.decals.add(centred(registry, topScale, HullLettering.Face.BOTTOM, CoscoShape.Region.SAUCER, 0,
                    foreTop));
            layout.decals.add(centred(name, topScale, HullLettering.Face.BOTTOM, CoscoShape.Region.SAUCER, 0,
                    foreTop - h - 3));
        }
        // Both flanks of the secondary hull: the name large and the registry under it, forward of amidships.
        CoscoShape.Ellipsoid hull = shape.secondary();
        int flankScale = scaleFor(name, hull.rz() * 0.75, 2);
        if (flankScale == 0 && shape.tuning().compactPlan()) {
            compactFlankDecals(name, registry, hull);
        }
        if (flankScale > 0) {
            double pz = 0.52;
            int zc = (int) Math.round(hull.cz() + pz * hull.rz());
            int yc = (int) Math.round(hull.centreYAt(pz));
            int nameH = HullLettering.height(flankScale);
            int regScale = Math.max(1, flankScale - 1);
            int top = yc + (nameH + 2 + HullLettering.height(regScale)) / 2;
            for (HullLettering.Face face : new HullLettering.Face[] {HullLettering.Face.PORT,
                HullLettering.Face.STARBOARD}) {
                int centreRight = face.right(0, 0, zc);
                layout.decals.add(new HullLettering.Decal(name, flankScale, face, CoscoShape.Region.SECONDARY,
                        centreRight - HullLettering.width(name, flankScale) / 2, top));
                layout.decals.add(new HullLettering.Decal(registry, regScale, face, CoscoShape.Region.SECONDARY,
                        centreRight - HullLettering.width(registry, regScale) / 2, top - nameH - 2));
            }
        }
        // The stern: along the saucer's trailing rim, the name to the viewer's left of the aft airlock and
        // the registry to its right, so the lock never stands in front of a letter.
        int sternTop = (int) Math.floor(shape.saucer().cy() + shape.saucer().rimHalf()) - 2;
        int lockLeft = -1;
        int lockRight = 1;
        for (AirlockModule lock : layout.airlocks) {
            if (lock.out() == BlockFacing.NORTH && lock.box().max().y() >= sternTop - HullLettering.height(1)
                    && lock.box().min().y() <= sternTop) {
                // Seen from astern the viewer's right is −x.
                lockLeft = Math.min(lockLeft, -lock.box().max().x());
                lockRight = Math.max(lockRight, -lock.box().min().x());
            }
        }
        int nameWidth = HullLettering.width(name, 1);
        boolean nameFitsBesideLock = !shape.tuning().compactPlan()
                || -lockLeft + 4 + nameWidth <= (int) Math.floor(s.radius()) - 1;
        if (nameFitsBesideLock) {
            layout.decals.add(new HullLettering.Decal(name, 1, HullLettering.Face.STERN, CoscoShape.Region.SAUCER,
                    lockLeft - 4 - nameWidth, sternTop));
            layout.decals.add(new HullLettering.Decal(registry, 1, HullLettering.Face.STERN,
                    CoscoShape.Region.SAUCER, lockRight + 4, sternTop));
        } else {
            // A smaller saucer's trailing rim is too short to carry the name beside the lock and keep it on the
            // hull, and her nacelles stand behind the rim beside it: the name runs across the rim above the lock,
            // and the registry, which would stand behind a nacelle, is left to her other faces.
            int lockTop = sternTop - HullLettering.height(1);
            for (AirlockModule lock : layout.airlocks) {
                if (lock.out() == BlockFacing.NORTH) {
                    lockTop = Math.max(lockTop, lock.box().max().y());
                }
            }
            // Two rows clear of the lock, above the pylons that stand behind the rim at the name's two ends.
            int nameTop = lockTop + HullLettering.height(1) + 3;
            layout.decals.add(centred(name, 1, HullLettering.Face.STERN, CoscoShape.Region.SAUCER, 0, nameTop));
            layout.notes.add("the registry is not painted on the stern: her nacelles stand behind the rim on either "
                    + "side of the airlock, and the rim above it carries her name");
        }
    }

    /**
     * A short hull's flanks: the name is longer than the hull's flank forward of the airlock, so it runs along the
     * flank above the airlock, where the hull is still a wall, and the registry under it.
     */
    private void compactFlankDecals(String name, String registry, CoscoShape.Ellipsoid hull) {
        int airlockTop = Integer.MIN_VALUE;
        int airlockBottom = Integer.MAX_VALUE;
        for (AirlockModule lock : layout.airlocks) {
            if (lock.name().startsWith("Secondary hull")) {
                airlockTop = Math.max(airlockTop, lock.box().max().y());
                airlockBottom = Math.min(airlockBottom, lock.box().min().y());
            }
        }
        if (airlockTop == Integer.MIN_VALUE) {
            layout.notes.add("the secondary hull's flanks carry no lettering: she has no secondary hull airlock to"
                    + " set it above");
            return;
        }
        int zc = (int) Math.round(hull.cz() + 0.05 * hull.rz());
        int nameTop = airlockTop + 1 + HullLettering.height(1);
        int registryTop = airlockBottom - 2;
        for (HullLettering.Face face : new HullLettering.Face[] {HullLettering.Face.PORT,
            HullLettering.Face.STARBOARD}) {
            int centreRight = face.right(0, 0, zc);
            layout.decals.add(new HullLettering.Decal(name, 1, face, CoscoShape.Region.SECONDARY,
                    centreRight - HullLettering.width(name, 1) / 2, nameTop));
            layout.decals.add(new HullLettering.Decal(registry, 1, face, CoscoShape.Region.SECONDARY,
                    centreRight - HullLettering.width(registry, 1) / 2, registryTop));
        }
    }

    private static int scaleFor(String text, double width, int max) {
        for (int scale = max; scale >= 1; scale--) {
            if (HullLettering.width(text, scale) <= width) {
                return scale;
            }
        }
        return 0;
    }

    /** A decal centred on the ship's centreline (x = −0.5) or a face's right coordinate 0. */
    private static HullLettering.Decal centred(String text, int scale, HullLettering.Face face,
            CoscoShape.Region region, int unused, int top) {
        int width = HullLettering.width(text, scale);
        // The centreline lies between cells −1 and 0, so a centred line starts half its width from it.
        int left = -width / 2;
        return new HullLettering.Decal(text, scale, face, region, left, top);
    }

    // ------------------------------------------------------------------ conduit channels

    void planChannels() {
        CoscoShape shape = layout.shape();
        SaucerPlan plan = layout.saucer;
        for (int floor = shape.keelDeckFloor(); floor <= shape.crownDeckFloor(); floor += CoscoSpec.DECK_PITCH) {
            int deck = layout.deckNumber(floor);
            for (SaucerPlan.Band band : plan.bands()) {
                if (band.type() == SaucerPlan.BandType.CORRIDOR) {
                    int[] xz = plan.cellAt(0.0, band.mid());
                    BlockCell at = new BlockCell(xz[0], floor, xz[1]);
                    layout.channels.add(new CoscoLayout.ConduitChannel(deck, String.format(Locale.ROOT,
                            "saucer ring corridor r=%.1f", band.mid()), at, at));
                }
            }
            for (int sector = 0; sector < SaucerPlan.SECTORS; sector++) {
                double bearing = SaucerPlan.avenueBearing(sector);
                int[] a = plan.cellAt(bearing, plan.coreRadius());
                int[] b = plan.cellAt(bearing, shape.saucer().radius() - 3);
                layout.channels.add(new CoscoLayout.ConduitChannel(deck, "saucer avenue " + sector,
                        new BlockCell(a[0], floor, a[1]), new BlockCell(b[0], floor, b[1])));
            }
        }
        SecondaryPlan secondary = layout.secondary;
        for (int floor = CoscoSpec.FLOOR_PHASE; floor <= 97; floor += CoscoSpec.DECK_PITCH) {
            int deck = layout.deckNumber(floor);
            if (!layout.interiorAt(0, floor + 1, (int) Math.round(shape.secondary().cz()))) {
                continue;
            }
            layout.channels.add(new CoscoLayout.ConduitChannel(deck, "secondary spine",
                    new BlockCell(0, floor, secondary.stern()), new BlockCell(0, floor, secondary.bow())));
            for (int zone = 0; zone < secondary.zoneCount(); zone++) {
                int z = secondary.crossCorridor(zone)[0] + 1;
                layout.channels.add(new CoscoLayout.ConduitChannel(deck, "secondary cross corridor " + (zone + 1),
                        new BlockCell(-40, floor, z), new BlockCell(40, floor, z)));
            }
        }
    }
}
