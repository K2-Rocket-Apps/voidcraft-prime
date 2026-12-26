package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.CarriedLoad;
import dev.voidcraft.engine.body.CellMask;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Takes the pieces that came loose in one step out of their bodies. A big one is a body of its own from then on, and a
 * small one leaves the region as debris. Nobody is pushed by it: every block goes on at the speed it had.
 */
final class Breakup {

    /** A piece that is a body now. */
    static final class Piece {

        final Mover parent;
        /** The body that broke it off, or empty for the ground or the caller. */
        final Optional<BodyId> brokenBy;
        final CellMask cells;
        final CellMask rooms;
        /** The new body. It has the number of its parent until the whole region has been stepped. */
        EngineBody body;

        private Piece(Mover parent, Optional<BodyId> brokenBy, CellMask cells, EngineBody body) {
            this.parent = parent;
            this.brokenBy = brokenBy;
            this.cells = cells;
            this.rooms = Rooms.shutIn(body);
            this.body = body;
        }

        boolean has(BlockCell cell) {
            return body.materialAt(cell.x(), cell.y(), cell.z()) != 0;
        }

        Change told(long step) {
            return new Change.Split(step, parent.body.id(), body.id(), brokenBy, cells, rooms,
                    body.motion().velocity(), body.motion().spin());
        }
    }

    /** A piece that hangs on nothing, and the body it was part of. */
    record Loose(Mover parent, List<BlockCell> cells) {
    }

    final List<Piece> pieces = new ArrayList<>();
    final List<Change> debris = new ArrayList<>();
    /** The same pieces with the bodies they were part of. */
    final List<Loose> crumbs = new ArrayList<>();
    /** How many blocks went with it. */
    int lost;
    /** The motion that went with the debris. */
    double joules;
    WorldVector momentum = WorldVector.ZERO;
    private final long step;
    private final RegionConfig config;
    /** How many more wrecks the crash may make. */
    private int left;

    /**
     * @param made how many wrecks the crash has made so far
     */
    Breakup(long step, RegionConfig config, List<Mover> movers, int made) {
        this.step = step;
        this.config = config;
        this.left = config.wrecksPerCrash() - made;
        List<Loose> loose = new ArrayList<>();
        for (Mover mover : movers) {
            if (mover.body != null && !mover.gone && !mover.lost.isEmpty()) {
                new LoosePieces(mover.body).find(mover.lost.keySet())
                        .forEach(cells -> loose.add(new Loose(mover, cells)));
            }
        }
        // The biggest go first, because a crash makes only so many wrecks. The sort keeps the order of equal ones.
        loose.sort(Comparator.comparingInt(piece -> -piece.cells().size()));
        for (Loose piece : loose) {
            take(piece, false, body -> breaker(piece.parent(), body));
        }
    }

    /**
     * Tears all joints of a whole plane across a body. The biggest part is still the body. What has at least a quarter
     * of the ship she was is a body whatever the limits on wrecks say.
     */
    void snap(Mover mover, Snapping.Cut cut, Optional<BodyId> brokenBy) {
        List<List<BlockCell>> parts = new LoosePieces(mover.body).across(cut.axis(), cut.plane());
        parts.sort(Comparator.comparingInt(cells -> -cells.size()));
        mover.body.overloads(List.of());
        for (List<BlockCell> cells : parts) {
            take(new Loose(mover, cells), mover.body.half(cells), body -> brokenBy);
        }
    }

    private void take(Loose piece, boolean half, Function<EngineBody, Optional<BodyId>> breaker) {
        Mover parent = piece.parent();
        boolean wreck = half || piece.cells().size() >= config.blocksPerWreck() && left > 0;
        Set<String> loads = wreck ? loads(parent.body, piece.cells()) : Set.of();
        EngineBody body = parent.body.split(piece.cells(), loads);
        CellMask cells = CellMask.of(piece.cells());
        if (wreck) {
            left--;
            pieces.add(new Piece(parent, breaker.apply(body), cells, body));
        } else {
            crumbs.add(piece);
            debris.add(new Change.Debris(step, parent.body.id(), breaker.apply(body), cells,
                    body.motion().velocity(), body.motion().spin()));
            lost += piece.cells().size();
            joules += body.energy();
            momentum = momentum.plus(body.momentum());
        }
    }

    /** A load goes where the block next to it goes. What would fall with debris stays aboard. */
    private static Set<String> loads(EngineBody body, List<BlockCell> cells) {
        Set<String> names = new HashSet<>();
        if (!body.loads().isEmpty()) {
            Set<BlockCell> piece = new HashSet<>(cells);
            for (CarriedLoad load : body.loads()) {
                if (piece.contains(body.nearest(load.centre()))) {
                    names.add(load.id());
                }
            }
        }
        return names;
    }

    /** Who broke most of the lost blocks that a piece hung on. */
    private static Optional<BodyId> breaker(Mover parent, EngineBody piece) {
        Map<Mover, Integer> counts = new HashMap<>();
        parent.lost.forEach((cell, breaker) -> {
            if (breaker != null && beside(piece, cell)) {
                counts.merge(breaker, 1, Integer::sum);
            }
        });
        return counts.entrySet().stream().min(Comparator.<Map.Entry<Mover, Integer>>comparingInt(
                entry -> -entry.getValue()).thenComparingInt(entry -> entry.getKey().rank))
                .flatMap(entry -> entry.getKey().id());
    }

    private static boolean beside(EngineBody piece, BlockCell cell) {
        int x = cell.x();
        int y = cell.y();
        int z = cell.z();
        return piece.materialAt(x + 1, y, z) != 0 || piece.materialAt(x - 1, y, z) != 0
                || piece.materialAt(x, y + 1, z) != 0 || piece.materialAt(x, y - 1, z) != 0
                || piece.materialAt(x, y, z + 1) != 0 || piece.materialAt(x, y, z - 1) != 0;
    }
}
