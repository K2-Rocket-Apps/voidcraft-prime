package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.contact.ContactPatch;
import dev.voidcraft.engine.contact.EnergyLine;
import dev.voidcraft.engine.contact.FirstTouch;
import dev.voidcraft.engine.contact.PatchKind;
import dev.voidcraft.engine.contact.PatchSum;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** What one group did in one step, written down while it is solved. */
final class Notes {

    /** The pushes on one side of a contact within 4 x 4 x 4 cells of the body that gives, told as one patch. */
    static final class Spot {

        private final Touching pair;
        private final boolean firstGives;
        private double crushing;
        private double tearing;
        private double rubbing;
        private int lost;
        private double weight;
        private final double[] place = new double[3];
        private final double[] way = new double[3];
        private double sliding;
        /** The two blocks of the strongest push. */
        private double strongest = -1.0;
        private int giverRow;
        private int holderRow;
        private ContactPatch.Impact impact;
        /** What was touched here, when that is more than a block. */
        PatchKind kind;

        Spot(Touching pair, boolean firstGives) {
            this.pair = pair;
            this.firstGives = firstGives;
        }

        /** @param nx the way the block that gives is pushed, and so on */
        boolean push(double newtonSeconds, double x, double y, double z, double nx, double ny, double nz,
                double slides, int giver, int holder) {
            weight += newtonSeconds;
            place[0] += newtonSeconds * x;
            place[1] += newtonSeconds * y;
            place[2] += newtonSeconds * z;
            way[0] += newtonSeconds * nx;
            way[1] += newtonSeconds * ny;
            way[2] += newtonSeconds * nz;
            sliding += newtonSeconds * slides;
            if (newtonSeconds > strongest) {
                strongest = newtonSeconds;
                giverRow = giver;
                holderRow = holder;
                impact = null;
                return true;
            }
            return false;
        }

        void witness(BlockCell cell, double x, double y, double z) {
            double[] r = pair.first().r;
            double sign = firstGives ? 1.0 : -1.0;
            impact = new ContactPatch.Impact(cell, new ModelVector(
                    sign * (r[0] * x + r[3] * y + r[6] * z),
                    sign * (r[1] * x + r[4] * y + r[7] * z),
                    sign * (r[2] * x + r[5] * y + r[8] * z)));
        }

        private double work() {
            return crushing + tearing + rubbing;
        }
    }

    private record Side(Touching pair, boolean firstGives, long place) {
    }

    private record Cell(Mover owner, long key) {
    }

    /** Usually just one contact crushed this cell. Only allocate a breakdown for a shared cell. */
    private static final class Worked {

        private Spot first;
        private Map<Spot, Double> shares;
        private double joules;

        void record(Spot spot, double work) {
            if (first == null) {
                first = spot;
            } else if (spot != first && shares == null) {
                shares = new LinkedHashMap<>();
                shares.put(first, joules);
            }
            if (shares != null) {
                shares.merge(spot, work, Double::sum);
            }
            joules += work;
        }

        void assign(boolean torn) {
            if (shares == null) {
                assign(first, joules, torn);
            } else {
                shares.forEach((spot, work) -> assign(spot, work, torn));
            }
        }

        private static void assign(Spot spot, double work, boolean torn) {
            if (torn) {
                spot.tearing += work;
            } else {
                spot.crushing += work;
            }
        }
    }

    private final Materials materials;
    private final Map<EnergyLine, Double> spent = new EnumMap<>(EnergyLine.class);
    private int splitPlanes;
    private double splitWork;
    private final Map<Side, Spot> spots = new LinkedHashMap<>();
    private final Map<Cell, Worked> worked = new LinkedHashMap<>();
    /** For each body, or the ground, the cells that were touched in this step, each by whom. */
    final Map<Mover, Map<BlockCell, Touching>> damaged = new LinkedHashMap<>();
    final List<Change> lost = new ArrayList<>();
    final List<FirstTouch> touches = new ArrayList<>();
    double unpaid;
    WorldVector away = WorldVector.ZERO;

    Notes(Materials materials) {
        this.materials = materials;
    }

    void spend(EnergyLine line, double joules) {
        spent.merge(line, joules, Double::sum);
    }

    /** A fracture crosses a whole plane. There is no single surface cell at which it happened. */
    void snapped(double joules) {
        spend(EnergyLine.TEARING, joules);
        splitPlanes++;
        splitWork += joules;
    }

    /** Report only after the last loss. Classify each cell once instead of subtracting from a rounded sum. */
    private void settleWork() {
        for (Worked cell : worked.values()) {
            cell.assign(false);
            spend(EnergyLine.CRUSHING, cell.joules);
        }
        worked.clear();
    }

    Map<EnergyLine, Double> spent() {
        settleWork();
        return spent;
    }

    Spot spot(Touching pair, Mover owner, int x, int y, int z) {
        return spots.computeIfAbsent(new Side(pair, owner == pair.first(), owner.key(x >> 2, y >> 2, z >> 2)),
                side -> new Spot(pair, side.firstGives()));
    }

    /** What a face of a shield pushed. It is told with the block of the other body on both sides. */
    void shield(Faces.Face face, double push, PushSolve solve) {
        Patches.Patch patch = face.patch;
        boolean firstGives = patch.owner == patch.pair.first();
        int number = 8 * face.shield.kind.ordinal() + face.face;
        Spot spot = spots.computeIfAbsent(new Side(patch.pair, firstGives, -1L - number),
                side -> new Spot(patch.pair, firstGives));
        spot.kind = face.shield.kind;
        double[] apart = solve.apart(patch.number, patch.holder.before, patch.owner.before);
        double sliding = 0.0;
        for (double speed : apart) {
            sliding += speed * speed;
        }
        spot.push(push, patch.x, patch.y, patch.z, solve.normal[3 * patch.number], solve.normal[3 * patch.number + 1],
                solve.normal[3 * patch.number + 2], Math.sqrt(Math.max(0.0, sliding - patch.closing * patch.closing)),
                face.row, face.row);
    }

    void crushed(Spot spot, Mover owner, int x, int y, int z, double joules) {
        Worked cell = worked.computeIfAbsent(new Cell(owner, owner.key(x, y, z)), missing -> new Worked());
        cell.record(spot, joules);
    }

    /** Only undo pressure from this contact on this cell in this step. No earlier wear is available. */
    double retract(Spot spot, Mover owner, int x, int y, int z, double joules) {
        Worked cell = worked.get(new Cell(owner, owner.key(x, y, z)));
        if (cell == null) {
            return 0;
        }
        double available = cell.shares == null ? (cell.first == spot ? cell.joules : 0)
                : cell.shares.getOrDefault(spot, 0.0);
        double less = Math.min(joules, available);
        if (less > 0) {
            cell.record(spot, -less);
        }
        return less;
    }

    void rubbed(Spot spot, double joules) {
        spend(EnergyLine.RUBBING, joules);
        spot.rubbing += joules;
    }

    /** What a block cost that had to go before its work was used up. */
    void paid(Spot spot, boolean tearing, double joules) {
        spend(tearing ? EnergyLine.TEARING : EnergyLine.CRUSHING, joules);
        if (tearing) {
            spot.tearing += joules;
        } else {
            spot.crushing += joules;
        }
    }

    /** A block that was torn off: what was spent on it in this step was tearing. */
    void torn(Mover owner, int x, int y, int z) {
        Worked cell = worked.remove(new Cell(owner, owner.key(x, y, z)));
        if (cell != null) {
            spent.putIfAbsent(EnergyLine.CRUSHING, 0.0);
            spend(EnergyLine.TEARING, cell.joules);
            cell.assign(true);
        }
    }

    void lost(Touching pair, Mover owner, int x, int y, int z, int row, Mover breaker, int breakerRow, Change change) {
        Spot spot = named(pair, owner, x, y, z, row, breaker, breakerRow);
        spot.lost++;
        lost.add(change);
    }

    /** The spot of a block that goes or is held although no patch pushed it. */
    Spot named(Touching pair, Mover owner, int x, int y, int z, int row, Mover breaker, int breakerRow) {
        return named(pair, owner, x, y, z, row, breaker, breakerRow, null);
    }

    Spot named(Touching pair, Mover owner, int x, int y, int z, int row, Mover breaker, int breakerRow,
            BlockCell witness) {
        Spot spot = spot(pair, owner, x, y, z);
        if (spot.weight == 0.0) {
            WorldPoint middle = owner.middle(x, y, z);
            WorldVector way = owner.speedAt(middle).minus(breaker.speedAt(middle));
            double size = way.length();
            // Told as a push too weak to matter, so that a spot always has a place, a direction and two blocks.
            double nx = size > 0 ? -way.x() / size : 0;
            double ny = size > 0 ? -way.y() / size : 1;
            double nz = size > 0 ? -way.z() / size : 0;
            spot.push(1e-9, middle.x(), middle.y(), middle.z(), nx, ny, nz, 0.0, row, breakerRow);
            if (owner == pair.first()) {
                spot.witness(new BlockCell(x, y, z), nx, ny, nz);
            } else if (witness != null) {
                spot.witness(witness, nx, ny, nz);
            }
        }
        return spot;
    }

    /** The spots as patches, the one with the most work first, and the sum of those that are not in the list. */
    PatchSum patches(long step, int most, List<ContactPatch> out) {
        settleWork();
        List<Spot> all = new ArrayList<>(spots.values());
        // The sort keeps the order of two that are the same, and that order follows from the bodies' state.
        all.sort((a, b) -> Double.compare(b.work(), a.work()));
        int more = splitPlanes;
        double crushing = 0.0;
        double tearing = splitWork;
        double rubbing = 0.0;
        int cells = 0;
        for (Spot spot : all) {
            if (out.size() < most) {
                out.add(patch(spot, step));
            } else {
                more++;
                crushing += spot.crushing;
                tearing += spot.tearing;
                rubbing += spot.rubbing;
                cells += spot.lost;
            }
        }
        return more == 0 ? PatchSum.NONE : new PatchSum(more, crushing, tearing, rubbing, cells);
    }

    private ContactPatch patch(Spot spot, long step) {
        double sign = spot.firstGives ? 1.0 : -1.0;
        WorldVector way = new WorldVector(sign * spot.way[0], sign * spot.way[1], sign * spot.way[2]);
        double size = way.length();
        way = size > 1e-12 * spot.weight ? way.scaled(1.0 / size) : new WorldVector(0, 1, 0);
        BlockTypeId giver = materials.table.row(spot.giverRow).block();
        BlockTypeId holder = materials.table.row(spot.holderRow).block();
        LiveContact contact = spot.pair.contact;
        PatchKind kind = spot.kind != null ? spot.kind
                : contact.id.second().isEmpty() ? PatchKind.GROUND : PatchKind.HULL;
        return new ContactPatch(step, contact.id, kind,
                new WorldPoint(spot.place[0] / spot.weight, spot.place[1] / spot.weight, spot.place[2] / spot.weight),
                way, spot.sliding / spot.weight, spot.crushing, spot.tearing, spot.rubbing,
                spot.firstGives ? giver : holder, spot.firstGives ? holder : giver, spot.lost,
                Optional.ofNullable(spot.impact), contact.answer);
    }
}
